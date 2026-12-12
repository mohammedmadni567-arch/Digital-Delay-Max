#include "ReverbEngine.h"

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

// Clean 2nd-order peaking filter for sweetening reverb tail (removes boxy/nasal comb glare)
struct ReverbToneBiquad {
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

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitize(y);
    }
};

// Sweet, open, velvety reverb conditioning (no dull boxiness, no harsh metallic splash)
struct ReverbSweetener {
    float inLpState = 0.0f;
    float inLpCoeff = 0.72f;

    float outLpL = 0.0f;
    float outLpR = 0.0f;
    float outLpCoeff = 0.65f;

    // Gentle -2.2 dB dip at 2.6 kHz on wet tail eliminates ear-fatiguing metallic/nasal comb ring
    ReverbToneBiquad sweetDipL;
    ReverbToneBiquad sweetDipR;

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);
        // Open 9.5 kHz input sheen keeps vocal sweetness while keeping harsh ultrasonic hiss out
        inLpCoeff = 1.0f - std::exp(-kTwoPi * 9500.0f / sr);
        outLpCoeff = 1.0f - std::exp(-kTwoPi * 8200.0f / sr);

        sweetDipL.reset();
        sweetDipR.reset();
        sweetDipL.setPeaking(sr, 2600.0f, 1.15f, -2.2f);
        sweetDipR.setPeaking(sr, 2600.0f, 1.15f, -2.2f);
        reset();
    }

    void updateModeCutoff(float sampleRate, int32_t mode) {
        const float sr = std::max(sampleRate, 8000.0f);
        float outHz = 8200.0f; // 0 = Hall (sweet, warm, open cathedral bloom)
        if (mode == 1) {
            outHz = 9600.0f;   // 1 = Plate (silky studio shimmer)
        } else if (mode == 2) {
            outHz = 6800.0f;   // 2 = Room (warm natural intimacy)
        }
        outLpCoeff = 1.0f - std::exp(-kTwoPi * outHz / sr);
    }

    void reset() {
        inLpState = 0.0f;
        outLpL = 0.0f;
        outLpR = 0.0f;
        sweetDipL.reset();
        sweetDipR.reset();
    }

    inline float processInput(float x) {
        inLpState += inLpCoeff * (x - inLpState);
        return sanitize(inLpState);
    }

    inline void processOutput(float& l, float& r) {
        l = sweetDipL.process(l);
        r = sweetDipR.process(r);
        outLpL += outLpCoeff * (l - outLpL);
        outLpR += outLpCoeff * (r - outLpR);
        l = sanitize(outLpL);
        r = sanitize(outLpR);
    }
};

ReverbSweetener gRevSweet;
} // namespace

void ReverbEngine::prepare(float sampleRate) {
    mSampleRate = std::max(sampleRate, 8000.0f);
    const float scale = mSampleRate / 44100.0f;
    const int stereoSpread = std::max(1, static_cast<int>(std::round(kStereoSpread44k * scale)));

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

    // Allocate up to 130ms pre-delay buffer
    const int preDelayBufSize = static_cast<int>(std::ceil(0.130f * mSampleRate)) + 8;
    mPreDelayBuf.assign(preDelayBufSize, 0.0f);
    mPreDelayWriteIdx = 0;

    mSmoothCoeff = 1.0f - std::exp(-1.0f / (0.020f * mSampleRate));
    // 115 Hz floor keeps lush lower-mid warmth in hall tail while staying mud-free
    const float warmLowCut = std::clamp(mParams.lowCutHz, 115.0f, 600.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * warmLowCut / mSampleRate);

    gRevSweet.prepare(mSampleRate);
    gRevSweet.updateModeCutoff(mSampleRate, mParams.mode);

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
    gRevSweet.reset();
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

    const float warmLowCut = std::max(mParams.lowCutHz, 115.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * warmLowCut / mSampleRate);
    gRevSweet.updateModeCutoff(mSampleRate, mParams.mode);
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

    // Mono sum -> clean 115 Hz low-cut -> open 9.5 kHz silky pre-filter
    const float rawMono = sanitize(0.5f * (inL + inR));
    mLowCutState += mLowCutCoeff * (rawMono - mLowCutState);
    const float cleanIn = gRevSweet.processInput(sanitize(rawMono - mLowCutState));

    // Pre-delay lets vocal articulation shine clearly before the lush hall tail blooms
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

    // Lush, sweet studio Naat voicing (smooth silky decay without boxiness or metallic splash)
    float feedback = 0.72f + mParams.roomSize * 0.19f;
    float damp1 = 0.18f + mParams.damping * 0.36f;
    float tankGain = 0.022f;

    if (mParams.mode == 1) { // Plate (silky bright studio sheen)
        feedback = 0.68f + mParams.roomSize * 0.20f;
        damp1 = 0.12f + mParams.damping * 0.30f;
        tankGain = 0.023f;
    } else if (mParams.mode == 2) { // Room (warm intimate hall)
        feedback = 0.56f + mParams.roomSize * 0.21f;
        damp1 = 0.26f + mParams.damping * 0.36f;
        tankGain = 0.025f;
    }

    feedback = std::clamp(feedback, 0.20f, 0.91f);
    damp1 = std::clamp(damp1, 0.10f, 0.72f);
    const float damp2 = 1.0f - damp1;

    const float feed = preDelayed * tankGain;

    float wetL = 0.0f;
    float wetR = 0.0f;
    for (int i = 0; i < kNumCombs; ++i) {
        wetL += mCombL[i].process(feed, feedback, damp1, damp2);
        wetR += mCombR[i].process(feed, feedback, damp1, damp2);
    }

    for (int i = 0; i < kNumAllpasses; ++i) {
        wetL = mAllpassL[i].process(wetL);
        wetR = mAllpassR[i].process(wetR);
    }

    // Sweet velvet EQ + silky top-end polish
    gRevSweet.processOutput(wetL, wetR);

    // Rich stereo spread that also folds down cleanly to mono speakers
    const float safeWidth = std::clamp(mParams.width, 0.0f, 1.25f);
    const float mid = 0.5f * (wetL + wetR);
    const float side = 0.5f * (wetL - wetR) * safeWidth;
    wetL = sanitize(mid + side);
    wetR = sanitize(mid - side);

    // Cohesive, sweet studio blend
    const float wetScale = mCurrentMix * 0.95f;
    outL = sanitize(inL + wetL * wetScale);
    outR = sanitize(inR + wetR * wetScale);
}

} // namespace ddm
