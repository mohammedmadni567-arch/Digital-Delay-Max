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
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * std::clamp(mParams.lowCutHz, 20.0f, 600.0f) / mSampleRate);

    mTargetPreDelaySamples = std::clamp((mParams.preDelayMs / 1000.0f) * mSampleRate, 0.0f, static_cast<float>(preDelayBufSize - 4));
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
    mLowCutCoeff = 1.0f - std::exp(-kTwoPi * mParams.lowCutHz / mSampleRate);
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

    // Mono sum with clean low-cut so reverb stays clear and never gets muddy
    const float rawMono = sanitize(0.5f * (inL + inR));
    mLowCutState += mLowCutCoeff * (rawMono - mLowCutState);
    const float cleanIn = sanitize(rawMono - mLowCutState);

    // Write into pre-delay line and read delayed vocal feed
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

    // Mode character tuning: 0 = Hall (spacious), 1 = Plate (smooth bright), 2 = Room (natural tight)
    float feedback = 0.72f + mParams.roomSize * 0.20f;
    float damp1 = mParams.damping * 0.48f;
    float tankGain = 0.022f;

    if (mParams.mode == 1) { // Plate
        feedback = 0.68f + mParams.roomSize * 0.21f;
        damp1 = mParams.damping * 0.30f;
        tankGain = 0.024f;
    } else if (mParams.mode == 2) { // Room
        feedback = 0.56f + mParams.roomSize * 0.22f;
        damp1 = mParams.damping * 0.58f;
        tankGain = 0.026f;
    }

    feedback = std::clamp(feedback, 0.20f, 0.93f);
    damp1 = std::clamp(damp1, 0.05f, 0.80f);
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

    // Apply stereo width cleanly via Mid/Side
    const float mid = 0.5f * (wetL + wetR);
    const float side = 0.5f * (wetL - wetR) * mParams.width;
    wetL = sanitize(mid + side);
    wetR = sanitize(mid - side);

    // Blend cleanly with dry signal (100% original voice preserved)
    outL = sanitize(inL + wetL * mCurrentMix);
    outR = sanitize(inR + wetR * mCurrentMix);
}

} // namespace ddm
