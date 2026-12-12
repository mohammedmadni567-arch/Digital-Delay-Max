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

// Smooth pre-tank & post-tank silk low-pass filters:
// Eliminates metallic "chhan-chhan" splash and live PA whistling resonances cleanly
struct ReverbSilkFilter {
    float inLpState = 0.0f;
    float inLpCoeff = 0.45f;

    float outLpL = 0.0f;
    float outLpR = 0.0f;
    float outLpCoeff = 0.42f;

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);
        // Keep harsh >5 kHz mic hiss & sharp sibilance out of comb tank
        inLpCoeff = 1.0f - std::exp(-kTwoPi * 5000.0f / sr);
        outLpCoeff = 1.0f - std::exp(-kTwoPi * 4600.0f / sr);
        reset();
    }

    void updateModeCutoff(float sampleRate, int32_t mode) {
        const float sr = std::max(sampleRate, 8000.0f);
        float outHz = 4600.0f; // 0 = Hall (velvet warm)
        if (mode == 1) {
            outHz = 5600.0f;   // 1 = Plate (smooth clear)
        } else if (mode == 2) {
            outHz = 4100.0f;   // 2 = Room (natural tight)
        }
        outLpCoeff = 1.0f - std::exp(-kTwoPi * outHz / sr);
    }

    void reset() {
        inLpState = 0.0f;
        outLpL = 0.0f;
        outLpR = 0.0f;
    }

    inline float processInput(float x) {
        inLpState += inLpCoeff * (x - inLpState);
        return sanitize(inLpState);
    }

    inline void processOutput(float& l, float& r) {
        outLpL += outLpCoeff * (l - outLpL);
        outLpR += outLpCoeff * (r - outLpR);
        l = sanitize(outLpL);
        r = sanitize(outLpR);
    }
};

ReverbSilkFilter gRevSilk;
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
    const float safeLowCut = std::clamp(mParams.lowCutHz, 150.0f, 600.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * safeLowCut / mSampleRate);

    gRevSilk.prepare(mSampleRate);
    gRevSilk.updateModeCutoff(mSampleRate, mParams.mode);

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
    gRevSilk.reset();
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

    // Keep reverb tank clean above 150 Hz so mud never builds up behind close-up vocals
    const float safeLowCut = std::max(mParams.lowCutHz, 150.0f);
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * safeLowCut / mSampleRate);
    gRevSilk.updateModeCutoff(mSampleRate, mParams.mode);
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

    // Mono sum -> 150 Hz low-cut -> 5 kHz silk pre-filter (eliminates metallic splash & mud)
    const float rawMono = sanitize(0.5f * (inL + inR));
    mLowCutState += mLowCutCoeff * (rawMono - mLowCutState);
    const float cleanIn = gRevSilk.processInput(sanitize(rawMono - mLowCutState));

    // Pre-delay keeps the dry voice right up front before the hall tail blooms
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

    // Feedback-safe silky studio voicing:
    // Higher damping floor removes ringing "chhan-chhan" & prevents live PA whistling
    float feedback = 0.70f + mParams.roomSize * 0.18f;
    float damp1 = 0.34f + mParams.damping * 0.42f;
    float tankGain = 0.019f;

    if (mParams.mode == 1) { // Plate
        feedback = 0.66f + mParams.roomSize * 0.19f;
        damp1 = 0.26f + mParams.damping * 0.36f;
        tankGain = 0.020f;
    } else if (mParams.mode == 2) { // Room
        feedback = 0.54f + mParams.roomSize * 0.20f;
        damp1 = 0.42f + mParams.damping * 0.38f;
        tankGain = 0.022f;
    }

    feedback = std::clamp(feedback, 0.20f, 0.89f);
    damp1 = std::clamp(damp1, 0.24f, 0.82f);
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

    // Final velvet smoothing on reverb tail
    gRevSilk.processOutput(wetL, wetR);

    // Controlled stereo width (stays natural & solid even on mono PA speakers)
    const float safeWidth = std::clamp(mParams.width, 0.0f, 1.15f);
    const float mid = 0.5f * (wetL + wetR);
    const float side = 0.5f * (wetL - wetR) * safeWidth;
    wetL = sanitize(mid + side);
    wetR = sanitize(mid - side);

    // Balanced wet blend: keeps dry voice 100% close-up & forward
    const float wetScale = mCurrentMix * 0.85f;
    outL = sanitize(inL + wetL * wetScale);
    outR = sanitize(inR + wetR * wetScale);
}

} // namespace ddm
