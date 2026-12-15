#include "ReverbEngine.h"
#include <algorithm>
#include <cmath>
#include <vector>

namespace ddm {

namespace {
constexpr float kTwoPi = 6.28318530718f;
constexpr int kCombTunings44k[ReverbEngine::kNumCombs] = {
    1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617
};
constexpr int kAllpassTunings44k[ReverbEngine::kNumAllpasses] = {
    556, 441, 341, 225
};
constexpr int kStereoSpread44k = 23;

inline float sanitize(float x) {
    if (!std::isfinite(x) || std::fabs(x) < 1e-20f) {
        return 0.0f;
    }
    return x;
}

// Smooth 1st-order allpass diffuser (builds dense hardware-mixer hall bloom with zero metallic ping)
struct MixerDiffuser {
    std::vector<float> buf;
    int idx = 0;
    float g = 0.58f;

    void resize(int samples, float gain) {
        const int sz = std::max(8, samples);
        buf.assign(sz, 0.0f);
        idx = 0;
        g = std::clamp(gain, 0.1f, 0.72f);
    }

    void clear() {
        std::fill(buf.begin(), buf.end(), 0.0f);
        idx = 0;
    }

    inline float process(float x) {
        const int sz = static_cast<int>(buf.size());
        if (sz <= 1) return x;
        const float delayed = buf[idx];
        const float v = sanitize(x + delayed * g);
        buf[idx] = std::clamp(v, -3.0f, 3.0f);
        if (++idx >= sz) idx = 0;
        return sanitize(delayed - v * g);
    }
};

// Authentic Hardware Mixer Early Reflections (Dynacord / Yamaha SPX spatial realism)
struct MixerEarlyReflections {
    std::vector<float> buf;
    int writeIdx = 0;
    int tapsL[4] = { 380, 740, 1160, 1680 };
    int tapsR[4] = { 490, 910, 1390, 1920 };

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float ms = sr / 1000.0f;

        // Prime-spaced stereo hall reflections (8ms - 41ms)
        tapsL[0] = std::max(8, static_cast<int>(std::round(8.3f * ms)));
        tapsL[1] = std::max(16, static_cast<int>(std::round(15.7f * ms)));
        tapsL[2] = std::max(24, static_cast<int>(std::round(24.9f * ms)));
        tapsL[3] = std::max(32, static_cast<int>(std::round(35.3f * ms)));

        tapsR[0] = std::max(8, static_cast<int>(std::round(10.7f * ms)));
        tapsR[1] = std::max(16, static_cast<int>(std::round(19.1f * ms)));
        tapsR[2] = std::max(24, static_cast<int>(std::round(29.3f * ms)));
        tapsR[3] = std::max(32, static_cast<int>(std::round(40.9f * ms)));

        const int sz = tapsR[3] + 16;
        buf.assign(sz, 0.0f);
        writeIdx = 0;
    }

    void clear() {
        std::fill(buf.begin(), buf.end(), 0.0f);
        writeIdx = 0;
    }

    inline void process(float monoIn, float& erL, float& erR) {
        const int sz = static_cast<int>(buf.size());
        if (sz <= 16) {
            erL = 0.0f;
            erR = 0.0f;
            return;
        }

        buf[writeIdx] = sanitize(monoIn);

        constexpr float kWeights[4] = { 0.42f, -0.33f, 0.25f, -0.18f };
        float sumL = 0.0f;
        float sumR = 0.0f;
        for (int i = 0; i < 4; ++i) {
            int idxL = writeIdx - tapsL[i];
            if (idxL < 0) idxL += sz;
            int idxR = writeIdx - tapsR[i];
            if (idxR < 0) idxR += sz;

            sumL += buf[idxL] * kWeights[i];
            sumR += buf[idxR] * kWeights[i];
        }

        if (++writeIdx >= sz) writeIdx = 0;
        erL = sanitize(sumL * 0.45f);
        erR = sanitize(sumR * 0.45f);
    }
};

// Pitch-Stable Modulated FDN Tank Line (smooth hardware hall tail, zero ringing on sustained notes)
struct MixerTankLine {
    std::vector<float> buf;
    int writeIdx = 0;
    float baseDelay = 1200.0f;
    float lfoPhase = 0.0f;
    float lfoInc = 0.0f;
    float lfoDepth = 5.0f;
    float dampState = 0.0f;
    float dcState = 0.0f;

    void prepare(float sampleRate, int baseSamples48k, float lfoHz, float depthSamples48k, float initPhase) {
        const float scale = std::max(sampleRate, 8000.0f) / 48000.0f;
        const int base = std::max(32, static_cast<int>(std::round(baseSamples48k * scale)));
        lfoDepth = std::clamp(depthSamples48k * scale, 1.5f, 10.0f);
        const int totalSize = base + static_cast<int>(std::ceil(lfoDepth)) + 16;

        buf.assign(totalSize, 0.0f);
        writeIdx = 0;
        baseDelay = static_cast<float>(base);
        lfoPhase = initPhase;
        lfoInc = (kTwoPi * lfoHz) / std::max(sampleRate, 8000.0f);
        dampState = 0.0f;
        dcState = 0.0f;
    }

    void clear() {
        std::fill(buf.begin(), buf.end(), 0.0f);
        writeIdx = 0;
        dampState = 0.0f;
        dcState = 0.0f;
    }

    inline float read(float dampCoeff, float dcCoeff) {
        const int sz = static_cast<int>(buf.size());
        if (sz <= 8) return 0.0f;

        const float mod = std::sin(lfoPhase) * lfoDepth;
        lfoPhase += lfoInc;
        if (lfoPhase >= kTwoPi) lfoPhase -= kTwoPi;

        const float d = std::clamp(baseDelay + mod, 4.0f, static_cast<float>(sz - 4));
        const float fSize = static_cast<float>(sz);
        float readPos = static_cast<float>(writeIdx) - d;
        while (readPos < 0.0f) readPos += fSize;
        while (readPos >= fSize) readPos -= fSize;

        int i0 = static_cast<int>(readPos);
        if (i0 >= sz) i0 = 0;
        const int i1 = (i0 + 1 >= sz) ? 0 : (i0 + 1);
        const float frac = readPos - static_cast<float>(i0);

        const float raw = buf[i0] * (1.0f - frac) + buf[i1] * frac;

        // Smooth acoustic air damping + 45 Hz DC guard
        dampState += dampCoeff * (raw - dampState);
        dcState += dcCoeff * (dampState - dcState);
        return sanitize(dampState - dcState);
    }

    inline void write(float sample) {
        const int sz = static_cast<int>(buf.size());
        if (sz <= 8) return;
        buf[writeIdx] = std::clamp(sanitize(sample), -2.5f, 2.5f);
        if (++writeIdx >= sz) writeIdx = 0;
    }
};

// Pure Live PA Mixer Reverb Engine (Dynacord PowerMate / Yamaha SPX Inspired):
// - Zero artificial EQ bumps or weird coloring
// - Crisp stereo Early Reflections + 4-stage Input Diffusion + 8-Channel Modulated Householder FDN
// - Open, crystal-clear top end (10.5 kHz Hall / 12.0 kHz Plate / 8.5 kHz Room) so "seen" & melodies shine!
struct LivePaMixerReverbCore {
    static constexpr int kNumDiff = 4;
    static constexpr int kNumLines = 8;

    MixerEarlyReflections earlyRef;
    MixerDiffuser diff[kNumDiff];
    MixerTankLine lines[kNumLines];

    float sampleRate = 48000.0f;
    float dcCoeff = 0.0058f;
    float outLpL = 0.0f;
    float outLpR = 0.0f;
    float outLpCoeff = 0.72f;
    int32_t lastMode = -1;

    void prepare(float sr, int32_t initialMode) {
        sampleRate = std::max(sr, 8000.0f);
        const float scale = sampleRate / 48000.0f;
        dcCoeff = 1.0f - std::exp(-kTwoPi * 45.0f / sampleRate);

        earlyRef.prepare(sampleRate);

        // Mutually prime diffuser lengths create dense, silky mixer decay
        constexpr int kDiffLengths48k[kNumDiff] = { 149, 211, 317, 439 };
        constexpr float kDiffGains[kNumDiff] = { 0.62f, 0.59f, 0.56f, 0.52f };
        for (int i = 0; i < kNumDiff; ++i) {
            diff[i].resize(static_cast<int>(std::round(kDiffLengths48k[i] * scale)), kDiffGains[i]);
        }

        // Prime-length FDN tank lines with subtle, pitch-pure LFOs
        constexpr int kLineLengths48k[kNumLines] = {
            1153, 1361, 1571, 1789, 2029, 2287, 2557, 2851
        };
        constexpr float kLfoRatesHz[kNumLines] = {
            0.31f, 0.37f, 0.43f, 0.51f, 0.57f, 0.63f, 0.35f, 0.47f
        };
        constexpr float kLfoDepths48k[kNumLines] = {
            4.5f, 5.5f, 5.0f, 6.2f, 5.6f, 6.8f, 5.2f, 6.0f
        };
        for (int i = 0; i < kNumLines; ++i) {
            const float phase = (kTwoPi * static_cast<float>(i)) / static_cast<float>(kNumLines);
            lines[i].prepare(sampleRate, kLineLengths48k[i], kLfoRatesHz[i], kLfoDepths48k[i], phase);
        }

        outLpL = 0.0f;
        outLpR = 0.0f;
        lastMode = -1;
        updateMode(initialMode);
    }

    void updateMode(int32_t mode) {
        if (mode == lastMode) return;
        lastMode = mode;

        // Open, clear hardware mixer top-end (never muffled!)
        float topHz = 10500.0f; // 0 = HALL (classic Dynacord / Yamaha bright warm Vocal Hall)
        if (mode == 1) {
            topHz = 12000.0f;   // 1 = PLATE (crystal-clear bright studio plate)
        } else if (mode == 2) {
            topHz = 8500.0f;    // 2 = ROOM (natural warm acoustic room)
        }
        topHz = std::clamp(topHz, 2000.0f, sampleRate * 0.42f);
        outLpCoeff = 1.0f - std::exp(-kTwoPi * topHz / sampleRate);
    }

    void clear() {
        earlyRef.clear();
        for (int i = 0; i < kNumDiff; ++i) diff[i].clear();
        for (int i = 0; i < kNumLines; ++i) lines[i].clear();
        outLpL = 0.0f;
        outLpR = 0.0f;
    }

    inline void process(float monoIn, int32_t mode, float roomSize, float damping, float& wetL, float& wetR) {
        // 1. Live Mixer Stereo Early Reflections (gives immediate open hall presence)
        float erL = 0.0f;
        float erR = 0.0f;
        earlyRef.process(monoIn, erL, erR);

        // 2. 4-Stage Smooth Input Diffusion into Late Tank
        float diffused = monoIn;
        for (int i = 0; i < kNumDiff; ++i) {
            diffused = diff[i].process(diffused);
        }

        // 3. Hardware Mixer Decay & Air-Damping Calibration
        float feedback = 0.66f + roomSize * 0.24f;
        float dampHz = 10200.0f - damping * 5600.0f;
        float erBlend = 0.22f;

        if (mode == 1) { // PLATE — dense, sparkling, crystal-clear
            feedback = 0.62f + roomSize * 0.25f;
            dampHz = 11800.0f - damping * 5200.0f;
            erBlend = 0.14f;
        } else if (mode == 2) { // ROOM — natural close-space hall feel
            feedback = 0.50f + roomSize * 0.26f;
            dampHz = 8400.0f - damping * 4600.0f;
            erBlend = 0.34f;
        }

        feedback = std::clamp(feedback, 0.25f, 0.90f);
        dampHz = std::clamp(dampHz, 2200.0f, sampleRate * 0.41f);
        const float dampCoeff = 1.0f - std::exp(-kTwoPi * dampHz / sampleRate);

        // 4. Read 8 Modulated FDN Lines
        float y[kNumLines];
        float sum = 0.0f;
        for (int i = 0; i < kNumLines; ++i) {
            y[i] = lines[i].read(dampCoeff, dcCoeff);
            sum += y[i];
        }

        // 5. Unitary Householder Feedback Matrix (H = I - 0.25 * 1*1^T)
        const float house = sum * 0.25f;
        constexpr float kInWeights[kNumLines] = {
            0.38f, -0.34f, 0.32f, -0.38f, 0.34f, -0.32f, 0.36f, -0.34f
        };
        for (int i = 0; i < kNumLines; ++i) {
            const float fb = (y[i] - house) * feedback + diffused * kInWeights[i];
            lines[i].write(fb);
        }

        // 6. Wide Decorrelated Late Tail + Early Reflections + Gentle Open Top Polish
        const float lateL = (y[0] - y[2] + y[4] - y[6]) * 0.44f;
        const float lateR = (y[1] - y[3] + y[5] - y[7]) * 0.44f;

        const float rawOutL = lateL + erL * erBlend;
        const float rawOutR = lateR + erR * erBlend;

        outLpL += outLpCoeff * (rawOutL - outLpL);
        outLpR += outLpCoeff * (rawOutR - outLpR);

        wetL = sanitize(outLpL);
        wetR = sanitize(outLpR);
    }
};

LivePaMixerReverbCore gPaRev;
} // namespace

void ReverbEngine::prepare(float sampleRate) {
    mSampleRate = std::max(sampleRate, 8000.0f);
    const float scale = mSampleRate / 44100.0f;
    const int stereoSpread = std::max(1, static_cast<int>(std::round(kStereoSpread44k * scale)));

    // Keep header buffers cleanly initialized
    for (int i = 0; i < kNumCombs; ++i) {
        const int baseSize = std::max(16, static_cast<int>(std::round(kCombTunings44k[i] * scale)));
        mCombL[i].resize(baseSize);
        mCombR[i].resize(baseSize + stereoSpread);
    }
    for (int i = 0; i < kNumAllpasses; ++i) {
        const int baseSize = std::max(8, static_cast<int>(std::round(kAllpassTunings44k[i] * scale)));
        mAllpassL[i].resize(baseSize);
        mAllpassR[i].resize(baseSize + stereoSpread);
    }

    const int preDelayBufSize = static_cast<int>(std::ceil(0.130f * mSampleRate)) + 8;
    mPreDelayBuf.assign(preDelayBufSize, 0.0f);
    mPreDelayWriteIdx = 0;

    mSmoothCoeff = 1.0f - std::exp(-1.0f / (0.020f * mSampleRate));
    // Clean 140 Hz low-cut keeps the warm dry vocal completely clear upfront
    const float cleanLowCut = std::clamp(mParams.lowCutHz, 140.0f, 600.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * cleanLowCut / mSampleRate);

    gPaRev.prepare(mSampleRate, mParams.mode);

    mTargetPreDelaySamples = std::clamp(
        (mParams.preDelayMs / 1000.0f) * mSampleRate,
        0.0f,
        static_cast<float>(preDelayBufSize - 4)
    );
    mCurrentPreDelaySamples = mTargetPreDelaySamples;

    mTargetMix = mParams.enabled ? std::clamp(mParams.mix, 0.0f, 1.0f) : 0.0f;
    mCurrentMix = mTargetMix;

    clear();
}

void ReverbEngine::clear() {
    for (int i = 0; i < kNumCombs; ++i) {
        mCombL[i].clear();
        mCombR[i].clear();
    }
    for (int i = 0; i < kNumAllpasses; ++i) {
        mAllpassL[i].clear();
        mAllpassR[i].clear();
    }
    std::fill(mPreDelayBuf.begin(), mPreDelayBuf.end(), 0.0f);
    mLowCutState = 0.0f;
    gPaRev.clear();
}

void ReverbEngine::setParams(const ReverbParams& params) {
    mParams = params;
    mParams.mode = std::clamp(params.mode, 0, 2);
    mParams.roomSize = std::clamp(params.roomSize, 0.0f, 1.0f);
    mParams.damping = std::clamp(params.damping, 0.0f, 1.0f);
    mParams.preDelayMs = std::clamp(params.preDelayMs, 0.0f, 120.0f);
    mParams.lowCutHz = std::clamp(params.lowCutHz, 20.0f, 600.0f);
    mParams.width = std::clamp(params.width, 0.0f, 1.5f);
    mParams.mix = std::clamp(params.mix, 0.0f, 1.0f);

    const float maxPreDelay = static_cast<float>(std::max(1, static_cast<int>(mPreDelayBuf.size()) - 4));
    mTargetPreDelaySamples = std::clamp((mParams.preDelayMs / 1000.0f) * mSampleRate, 0.0f, maxPreDelay);
    mTargetMix = mParams.enabled ? mParams.mix : 0.0f;

    const float cleanLowCut = std::max(mParams.lowCutHz, 140.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * cleanLowCut / mSampleRate);
    gPaRev.updateMode(mParams.mode);
}

void ReverbEngine::processSample(float inL, float inR, float& outL, float& outR) {
    mCurrentMix += mSmoothCoeff * (mTargetMix - mCurrentMix);
    mCurrentPreDelaySamples += mSmoothCoeff * (mTargetPreDelaySamples - mCurrentPreDelaySamples);

    if (mCurrentMix <= 0.0002f && !mParams.enabled) {
        outL = inL;
        outR = inR;
        return;
    }

    const int preSize = static_cast<int>(mPreDelayBuf.size());
    if (preSize <= 4) {
        outL = inL;
        outR = inR;
        return;
    }

    // Mono sum -> clean 140 Hz low-cut
    const float rawMono = sanitize(0.5f * (inL + inR));
    mLowCutState += mLowCutCoeff * (rawMono - mLowCutState);
    const float cleanIn = sanitize(rawMono - mLowCutState);

    // Pre-delay keeps the dry voice crisp and real in front before the mixer hall opens up
    mPreDelayBuf[mPreDelayWriteIdx] = cleanIn;
    float readPos = static_cast<float>(mPreDelayWriteIdx) - mCurrentPreDelaySamples;
    while (readPos < 0.0f) readPos += static_cast<float>(preSize);
    while (readPos >= static_cast<float>(preSize)) readPos -= static_cast<float>(preSize);

    const int idx0 = static_cast<int>(readPos) % preSize;
    const int idx1 = (idx0 + 1) % preSize;
    const float frac = readPos - std::floor(readPos);
    const float preDelayed = mPreDelayBuf[idx0] * (1.0f - frac) + mPreDelayBuf[idx1] * frac;

    if (++mPreDelayWriteIdx >= preSize) {
        mPreDelayWriteIdx = 0;
    }

    // Process through authentic Live PA Mixer Hall/Plate/Room Reverb
    float wetL = 0.0f;
    float wetR = 0.0f;
    gPaRev.process(preDelayed, mParams.mode, mParams.roomSize, mParams.damping, wetL, wetR);

    // Wide stereo hall image that stays solid and clear on mono speakers too
    const float safeWidth = std::clamp(mParams.width, 0.0f, 1.30f);
    const float mid = 0.5f * (wetL + wetR);
    const float side = 0.5f * (wetL - wetR) * safeWidth;
    wetL = sanitize(mid + side);
    wetR = sanitize(mid - side);

    const float wetScale = mCurrentMix * 0.94f;
    outL = sanitize(inL + wetL * wetScale);
    outR = sanitize(inR + wetR * wetScale);
}

} // namespace ddm
