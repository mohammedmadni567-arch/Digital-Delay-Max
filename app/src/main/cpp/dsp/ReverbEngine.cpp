#include "ReverbEngine.h"

namespace ddm {

void ReverbEngine::prepare(float sampleRate) {
    mSampleRate = (sampleRate > 0.0f) ? sampleRate : 48000.0f;
    const float scale = mSampleRate / 44100.0f;

    // 8 mutually prime Freeverb-style comb lengths + 23-sample stereo spread
    static constexpr int kCombTunings[kNumCombs] = {
        1116, 1188, 1277, 1356, 1422, 1491, 1557, 1617
    };
    static constexpr int kAllpassTunings[kNumAllpasses] = {
        556, 441, 341, 225
    };
    constexpr int kStereoSpread = 23;

    for (int i = 0; i < kNumCombs; ++i) {
        mCombsL[i].init(static_cast<int>(kCombTunings[i] * scale));
        mCombsR[i].init(static_cast<int>((kCombTunings[i] + kStereoSpread) * scale));
    }

    for (int i = 0; i < kNumAllpasses; ++i) {
        mAllpassesL[i].init(static_cast<int>(kAllpassTunings[i] * scale));
        mAllpassesR[i].init(static_cast<int>((kAllpassTunings[i] + kStereoSpread) * scale));
    }

    // Up to 150ms pre-delay buffer
    const int preDelayCap = static_cast<int>(mSampleRate * 0.15f) + 8;
    mPreDelayBuf.assign(preDelayCap, 0.0f);
    mPreDelayWriteIdx = 0;

    mPreDelaySmoother.prepare(mSampleRate, 20.0f);
    mPreDelaySmoother.reset((mParams.preDelayMs * 0.001f) * mSampleRate);

    mMixSmoother.prepare(mSampleRate, 15.0f);
    mMixSmoother.reset(mParams.mix);

    mWidthSmoother.prepare(mSampleRate, 15.0f);
    mWidthSmoother.reset(mParams.width);

    mLastLowCutHz = -1.0f;
    clear();
    setParams(mParams);
}

void ReverbEngine::clear() {
    std::fill(mPreDelayBuf.begin(), mPreDelayBuf.end(), 0.0f);
    mPreDelayWriteIdx = 0;

    for (auto& comb : mCombsL) comb.clear();
    for (auto& comb : mCombsR) comb.clear();
    for (auto& ap : mAllpassesL) ap.clear();
    for (auto& ap : mAllpassesR) ap.clear();

    mLowCutL.reset();
    mLowCutR.reset();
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

    // Shape decay, high-frequency damping, and density per Reverb Mode
    switch (mParams.mode) {
        case 0: // Hall (Grand Mehfil / Cathedral Depth)
            mFeedback = 0.72f + (mParams.roomSize * 0.25f); // up to 0.97
            mDamp1 = mParams.damping * 0.65f;
            mModeGain = 0.017f;
            break;

        case 1: // Plate (Bright Dense Studio Vocal Sheen)
            mFeedback = 0.68f + (mParams.roomSize * 0.24f); // up to 0.92
            mDamp1 = mParams.damping * 0.42f;
            mModeGain = 0.021f;
            break;

        case 2: // Room (Tight Natural Acoustic Space)
        default:
            mFeedback = 0.58f + (mParams.roomSize * 0.25f); // up to 0.83
            mDamp1 = 0.15f + (mParams.damping * 0.60f);
            mModeGain = 0.023f;
            break;
    }

    mDamp2 = 1.0f - mDamp1;

    if (std::fabs(mParams.lowCutHz - mLastLowCutHz) > 0.5f) {
        mLastLowCutHz = mParams.lowCutHz;
        mLowCutL.setParameters(BiquadFilter::Type::HighPass, mSampleRate, mLastLowCutHz, 0.707f);
        mLowCutR.setParameters(BiquadFilter::Type::HighPass, mSampleRate, mLastLowCutHz, 0.707f);
    }

    const float maxPreDelaySamples = static_cast<float>(std::max(1, static_cast<int>(mPreDelayBuf.size()) - 4));
    const float targetPreDelaySamples = std::clamp((mParams.preDelayMs * 0.001f) * mSampleRate, 0.0f, maxPreDelaySamples);

    mPreDelaySmoother.setTarget(targetPreDelaySamples);
    mMixSmoother.setTarget(mParams.mix);
    mWidthSmoother.setTarget(mParams.width);
}

void ReverbEngine::processSample(float inL, float inR, float& outL, float& outR) {
    const float preDelaySamples = mPreDelaySmoother.process();
    const float mix = mMixSmoother.process();
    const float width = mWidthSmoother.process();

    if (!mParams.enabled || mix <= 0.0001f || mPreDelayBuf.empty()) {
        outL = inL;
        outR = inR;
        return;
    }

    // Write mono sum into Pre-Delay ring buffer so consonants stay crisp before reverb bloom
    const int bufSize = static_cast<int>(mPreDelayBuf.size());
    const float monoIn = 0.5f * (inL + inR);
    mPreDelayBuf[mPreDelayWriteIdx] = monoIn;

    float readPos = static_cast<float>(mPreDelayWriteIdx) - preDelaySamples;
    while (readPos < 0.0f) {
        readPos += static_cast<float>(bufSize);
    }
    const int idx0 = static_cast<int>(readPos) % bufSize;
    const int idx1 = (idx0 + 1) % bufSize;
    const float frac = readPos - std::floor(readPos);
    const float preDelayed = mPreDelayBuf[idx0] + frac * (mPreDelayBuf[idx1] - mPreDelayBuf[idx0]);

    mPreDelayWriteIdx = (mPreDelayWriteIdx + 1) % bufSize;

    const float inputScaled = preDelayed * mModeGain;

    // 8 Parallel Comb Filters (Left & Right)
    float accL = 0.0f;
    float accR = 0.0f;
    for (int i = 0; i < kNumCombs; ++i) {
        accL += mCombsL[i].process(inputScaled, mFeedback, mDamp1, mDamp2);
        accR += mCombsR[i].process(inputScaled, mFeedback, mDamp1, mDamp2);
    }

    // 4 Series Allpass Diffusers
    for (int i = 0; i < kNumAllpasses; ++i) {
        accL = mAllpassesL[i].process(accL);
        accR = mAllpassesR[i].process(accR);
    }

    // Clean low end of reverb tail so vocals never turn muddy
    accL = mLowCutL.process(accL);
    accR = mLowCutR.process(accR);

    // Stereo Width (Mid/Side)
    const float mid = 0.5f * (accL + accR);
    const float side = 0.5f * (accL - accR) * width;
    const float wetL = mid + side;
    const float wetR = mid - side;

    outL = inL + wetL * mix;
    outR = inR + wetR * mix;
}

} // namespace ddm
