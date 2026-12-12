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

// Clean 2nd-order Biquad Filter for live mixer reverb tone shaping
struct ReverbBiquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void reset() {
        z1 = 0.0f;
        z2 = 0.0f;
    }

    void setPeaking(float sampleRate, float freqHz, float q, float gainDb) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 60.0f, sr * 0.42f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(0.2f, q));

        const float a0 = 1.0f + alpha / A;
        b0 = (1.0f + alpha * A) / a0;
        b1 = (-2.0f * cosW) / a0;
        b2 = (1.0f - alpha * A) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha / A) / a0;
    }

    void setLowPass(float sampleRate, float freqHz, float q = 0.7071f) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 80.0f, sr * 0.44f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(0.2f, q));
        const float a0 = 1.0f + alpha;

        b0 = ((1.0f - cosW) * 0.5f) / a0;
        b1 = (1.0f - cosW) / a0;
        b2 = ((1.0f - cosW) * 0.5f) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitize(y);
    }
};

// Unit-magnitude Schroeder Allpass Diffuser (smears vocal transients before tank to kill "chhang-chhang")
struct InputDiffuser {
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

// Modulated FDN Delay Line (breaks standing-wave metallic ringing on sustained Naat notes)
struct ModulatedTankLine {
    std::vector<float> buf;
    int writeIdx = 0;
    float baseDelay = 1200.0f;
    float lfoPhase = 0.0f;
    float lfoInc = 0.0f;
    float lfoDepth = 6.0f;
    float dampState = 0.0f;
    float dcState = 0.0f;

    void prepare(float sampleRate, int baseSamples48k, float lfoHz, float depthSamples48k, float initPhase) {
        const float scale = std::max(sampleRate, 8000.0f) / 48000.0f;
        const int base = std::max(32, static_cast<int>(std::round(baseSamples48k * scale)));
        lfoDepth = std::clamp(depthSamples48k * scale, 1.5f, 12.0f);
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

        // Smooth air damping + per-line 45 Hz DC guard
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

// Pro Live-Mixer Modulated Hall/Plate Reverb (Dynacord / Lexicon Inspired):
// - 4-stage input diffusion eliminates flutter & "chhang-chhang" on sustained notes
// - 8-channel unitary Householder FDN with subtle pitch-stable modulation -> silky smooth decay
// - Crisp, slightly sharp glass-clear vocal halo (3.8 kHz polish, 1.35 kHz honk dip, hiss-safe top-end)
struct LiveMixerReverbCore {
    static constexpr int kNumDiff = 4;
    static constexpr int kNumLines = 8;

    InputDiffuser diff[kNumDiff];
    ModulatedTankLine lines[kNumLines];

    ReverbBiquad sharpGlossL, sharpGlossR;
    ReverbBiquad honkCleanL, honkCleanR;
    ReverbBiquad topSilkL, topSilkR;

    float sampleRate = 48000.0f;
    float dcCoeff = 0.0058f;
    int32_t lastMode = -1;

    void prepare(float sr, int32_t initialMode) {
        sampleRate = std::max(sr, 8000.0f);
        const float scale = sampleRate / 48000.0f;
        dcCoeff = 1.0f - std::exp(-kTwoPi * 45.0f / sampleRate);

        // Mutually prime diffuser lengths smear voice smoothly before tank entry
        constexpr int kDiffLengths48k[kNumDiff] = { 149, 211, 317, 439 };
        constexpr float kDiffGains[kNumDiff] = { 0.60f, 0.58f, 0.55f, 0.52f };
        for (int i = 0; i < kNumDiff; ++i) {
            diff[i].resize(static_cast<int>(std::round(kDiffLengths48k[i] * scale)), kDiffGains[i]);
        }

        // Mutually prime FDN tank lengths + subtle slow LFOs (completely pitch-stable, zero metallic ring)
        constexpr int kLineLengths48k[kNumLines] = {
            1123, 1307, 1511, 1733, 1979, 2237, 2503, 2797
        };
        constexpr float kLfoRatesHz[kNumLines] = {
            0.37f, 0.43f, 0.51f, 0.59f, 0.67f, 0.73f, 0.41f, 0.53f
        };
        constexpr float kLfoDepths48k[kNumLines] = {
            5.0f, 6.2f, 5.5f, 7.0f, 6.4f, 7.8f, 5.8f, 6.8f
        };
        for (int i = 0; i < kNumLines; ++i) {
            const float phase = (kTwoPi * static_cast<float>(i)) / static_cast<float>(kNumLines);
            lines[i].prepare(sampleRate, kLineLengths48k[i], kLfoRatesHz[i], kLfoDepths48k[i], phase);
        }

        sharpGlossL.reset(); sharpGlossR.reset();
        honkCleanL.reset(); honkCleanR.reset();
        topSilkL.reset(); topSilkR.reset();

        // Live mixer glossy sharpness (+1.6 dB @ 3.8 kHz) & hollow-honk cleanup (-1.2 dB @ 1.35 kHz)
        sharpGlossL.setPeaking(sampleRate, 3800.0f, 0.95f, 1.6f);
        sharpGlossR.setPeaking(sampleRate, 3800.0f, 0.95f, 1.6f);
        honkCleanL.setPeaking(sampleRate, 1350.0f, 1.10f, -1.2f);
        honkCleanR.setPeaking(sampleRate, 1350.0f, 1.10f, -1.2f);

        lastMode = -1;
        updateMode(initialMode);
    }

    void updateMode(int32_t mode) {
        if (mode == lastMode) return;
        lastMode = mode;

        float topHz = 8800.0f; // 0 = Hall (crisp, sharp, glass-clear live Naat hall)
        if (mode == 1) {
            topHz = 9800.0f;   // 1 = Plate (extra bright studio vocal shimmer)
        } else if (mode == 2) {
            topHz = 7500.0f;   // 2 = Room (natural clear acoustic space)
        }
        topSilkL.setLowPass(sampleRate, topHz, 0.7071f);
        topSilkR.setLowPass(sampleRate, topHz, 0.7071f);
    }

    void clear() {
        for (int i = 0; i < kNumDiff; ++i) diff[i].clear();
        for (int i = 0; i < kNumLines; ++i) lines[i].clear();
        sharpGlossL.reset(); sharpGlossR.reset();
        honkCleanL.reset(); honkCleanR.reset();
        topSilkL.reset(); topSilkR.reset();
    }

    inline void process(float monoIn, int32_t mode, float roomSize, float damping, float& wetL, float& wetR) {
        // 1. 4-Stage Smooth Input Diffusion (eliminates metallic flutter on held notes)
        float diffused = monoIn;
        for (int i = 0; i < kNumDiff; ++i) {
            diffused = diff[i].process(diffused);
        }

        // 2. Mode-calibrated feedback & air-damping cutoff
        float feedback = 0.64f + roomSize * 0.25f;
        float dampHz = 9200.0f - damping * 5600.0f;
        if (mode == 1) { // Plate (tight, glossy, sharp clarity)
            feedback = 0.60f + roomSize * 0.26f;
            dampHz = 10600.0f - damping * 5400.0f;
        } else if (mode == 2) { // Room (intimate, clear)
            feedback = 0.48f + roomSize * 0.26f;
            dampHz = 7800.0f - damping * 4600.0f;
        }

        feedback = std::clamp(feedback, 0.25f, 0.89f);
        dampHz = std::clamp(dampHz, 2200.0f, sampleRate * 0.40f);
        const float dampCoeff = 1.0f - std::exp(-kTwoPi * dampHz / sampleRate);

        // 3. Read all 8 modulated FDN lines
        float y[kNumLines];
        float sum = 0.0f;
        for (int i = 0; i < kNumLines; ++i) {
            y[i] = lines[i].read(dampCoeff, dcCoeff);
            sum += y[i];
        }

        // 4. Unitary Householder Feedback Matrix (H = I - 0.25 * 1*1^T)
        const float house = sum * 0.25f;
        constexpr float kInWeights[kNumLines] = {
            0.38f, -0.34f, 0.32f, -0.38f, 0.34f, -0.32f, 0.36f, -0.34f
        };
        for (int i = 0; i < kNumLines; ++i) {
            const float fb = (y[i] - house) * feedback + diffused * kInWeights[i];
            lines[i].write(fb);
        }

        // 5. Decorrelated wide stereo output taps + Live Mixer Crisp Gloss EQ
        float outL = (y[0] - y[2] + y[4] - y[6]) * 0.42f;
        float outR = (y[1] - y[3] + y[5] - y[7]) * 0.42f;

        outL = topSilkL.process(honkCleanL.process(sharpGlossL.process(outL)));
        outR = topSilkR.process(honkCleanR.process(sharpGlossR.process(outR)));

        wetL = sanitize(outL);
        wetR = sanitize(outR);
    }
};

LiveMixerReverbCore gMixerRev;
} // namespace

void ReverbEngine::prepare(float sampleRate) {
    mSampleRate = std::max(sampleRate, 8000.0f);
    const float scale = mSampleRate / 44100.0f;
    const int stereoSpread = std::max(1, static_cast<int>(std::round(kStereoSpread44k * scale)));

    // Keep header buffers initialized cleanly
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
    // Clean 150 Hz low-cut keeps the bolder dry vocal clear & prevents hall muddiness
    const float cleanLowCut = std::clamp(mParams.lowCutHz, 150.0f, 600.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * cleanLowCut / mSampleRate);

    gMixerRev.prepare(mSampleRate, mParams.mode);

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
    gMixerRev.clear();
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

    const float cleanLowCut = std::max(mParams.lowCutHz, 150.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * cleanLowCut / mSampleRate);
    gMixerRev.updateMode(mParams.mode);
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

    // Mono sum -> clean 150 Hz low-cut
    const float rawMono = sanitize(0.5f * (inL + inR));
    mLowCutState += mLowCutCoeff * (rawMono - mLowCutState);
    const float cleanIn = sanitize(rawMono - mLowCutState);

    // Pre-delay keeps the bold, sharp dry voice crystal clear right in front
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

    // Process through 8-Channel Modulated Live-Mixer Hall/Plate Reverb
    float wetL = 0.0f;
    float wetR = 0.0f;
    gMixerRev.process(preDelayed, mParams.mode, mParams.roomSize, mParams.damping, wetL, wetR);

    // Rich stereo spread that also stays solid & clean on mono speakers
    const float safeWidth = std::clamp(mParams.width, 0.0f, 1.30f);
    const float mid = 0.5f * (wetL + wetR);
    const float side = 0.5f * (wetL - wetR) * safeWidth;
    wetL = sanitize(mid + side);
    wetR = sanitize(mid - side);

    const float wetScale = mCurrentMix * 0.92f;
    outL = sanitize(inL + wetL * wetScale);
    outR = sanitize(inR + wetR * wetScale);
}

} // namespace ddm
