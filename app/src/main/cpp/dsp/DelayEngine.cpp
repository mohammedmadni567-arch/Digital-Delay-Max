#include "DelayEngine.h"

namespace ddm {

void SingleDelayUnit::prepare(float sampleRate, float maxDelaySec) {
    mSampleRate = (sampleRate > 0.0f) ? sampleRate : 48000.0f;
    mBufferSize = static_cast<int>(mSampleRate * maxDelaySec) + 4;

    mBufferL.assign(mBufferSize, 0.0f);
    mBufferR.assign(mBufferSize, 0.0f);
    mWriteIndex = 0;

    // 45ms smoother on delay time gives smooth tape-style glide with zero clicks
    mDelaySamplesSmoother.prepare(mSampleRate, 45.0f);
    mFeedbackSmoother.prepare(mSampleRate, 15.0f);
    mMixSmoother.prepare(mSampleRate, 15.0f);
    mPanSmoother.prepare(mSampleRate, 15.0f);
    mWidthSmoother.prepare(mSampleRate, 15.0f);

    mDelaySamplesSmoother.reset(0.36f * mSampleRate);
    mFeedbackSmoother.reset(0.35f);
    mMixSmoother.reset(0.35f);
    mPanSmoother.reset(0.0f);
    mWidthSmoother.reset(1.0f);

    mLastLowCut = -1.0f;
    mLastHighCut = -1.0f;
    mLastTone = -1.0f;

    clear();
}

void SingleDelayUnit::clear() {
    std::fill(mBufferL.begin(), mBufferL.end(), 0.0f);
    std::fill(mBufferR.begin(), mBufferR.end(), 0.0f);
    mWriteIndex = 0;

    mLowCutL.reset();
    mLowCutR.reset();
    mHighCutL.reset();
    mHighCutR.reset();
    mToneFilterL.reset();
    mToneFilterR.reset();
}

void SingleDelayUnit::updateParameters(
    const DelayChannelParams& params,
    bool pingPong,
    float lowCutHz,
    float highCutHz,
    float stereoWidth
) {
    mEnabled = params.enabled;
    mPingPong = pingPong;

    const float clampedMs = std::clamp(params.delayTimeMs, 10.0f, 2400.0f);
    const float targetSamples = (clampedMs * 0.001f) * mSampleRate;
    const float maxSamples = static_cast<float>(mBufferSize - 4);

    mDelaySamplesSmoother.setTarget(std::clamp(targetSamples, 1.0f, maxSamples));
    // User has full control over feedback up to 96% (no automatic feedback suppression)
    mFeedbackSmoother.setTarget(std::clamp(params.feedback, 0.0f, 0.96f));
    mMixSmoother.setTarget(std::clamp(params.mix, 0.0f, 1.0f));
    mPanSmoother.setTarget(std::clamp(params.pan, -1.0f, 1.0f));
    mWidthSmoother.setTarget(std::clamp(stereoWidth, 0.0f, 1.5f));

    const float clampedLowCut = std::clamp(lowCutHz, 20.0f, 1000.0f);
    if (std::fabs(clampedLowCut - mLastLowCut) > 0.5f) {
        mLastLowCut = clampedLowCut;
        mLowCutL.setParameters(BiquadFilter::Type::HighPass, mSampleRate, mLastLowCut, 0.707f);
        mLowCutR.setParameters(BiquadFilter::Type::HighPass, mSampleRate, mLastLowCut, 0.707f);
    }

    const float clampedHighCut = std::clamp(highCutHz, 1200.0f, 18000.0f);
    if (std::fabs(clampedHighCut - mLastHighCut) > 0.5f) {
        mLastHighCut = clampedHighCut;
        mHighCutL.setParameters(BiquadFilter::Type::LowPass, mSampleRate, mLastHighCut, 0.707f);
        mHighCutR.setParameters(BiquadFilter::Type::LowPass, mSampleRate, mLastHighCut, 0.707f);
    }

    const float clampedTone = std::clamp(params.tone, 0.0f, 1.0f);
    if (std::fabs(clampedTone - mLastTone) > 0.005f) {
        mLastTone = clampedTone;
        // Maps 0.0..1.0 to -6dB (Warm Naat Tape) .. +6dB (Crisp Clear) at 3.2 kHz
        const float tiltDb = (mLastTone - 0.5f) * 12.0f;
        mToneFilterL.setParameters(BiquadFilter::Type::HighShelf, mSampleRate, 3200.0f, 0.707f, tiltDb);
        mToneFilterR.setParameters(BiquadFilter::Type::HighShelf, mSampleRate, 3200.0f, 0.707f, tiltDb);
    }
}

float SingleDelayUnit::readInterpolated(const std::vector<float>& buffer, float delaySamples) const {
    float readPos = static_cast<float>(mWriteIndex) - delaySamples;
    while (readPos < 0.0f) {
        readPos += static_cast<float>(mBufferSize);
    }

    const int idx1 = static_cast<int>(readPos) % mBufferSize;
    const float frac = readPos - std::floor(readPos);

    const int idx0 = (idx1 - 1 + mBufferSize) % mBufferSize;
    const int idx2 = (idx1 + 1) % mBufferSize;
    const int idx3 = (idx1 + 2) % mBufferSize;

    const float y0 = buffer[idx0];
    const float y1 = buffer[idx1];
    const float y2 = buffer[idx2];
    const float y3 = buffer[idx3];

    // 4-point Hermite interpolation for crisp, click-free delay modulation
    const float c0 = y1;
    const float c1 = 0.5f * (y2 - y0);
    const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
    const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);

    return ((c3 * frac + c2) * frac + c1) * frac + c0;
}

inline float SingleDelayUnit::softFeedbackLimit(float sample) const {
    // Gentle analog-style ceiling only near full scale to prevent runaway clipping
    if (sample > 1.1f || sample < -1.1f) {
        return 1.1f * std::tanh(sample / 1.1f);
    }
    return sample;
}

void SingleDelayUnit::processSample(float inL, float inR, float& wetOutL, float& wetOutR) {
    const float delaySamples = mDelaySamplesSmoother.process();
    const float feedback = mFeedbackSmoother.process();
    const float mix = mMixSmoother.process();
    const float pan = mPanSmoother.process();
    const float width = mWidthSmoother.process();

    if (!mEnabled || mix <= 0.0001f || mBufferSize <= 4) {
        mBufferL[mWriteIndex] = 0.0f;
        mBufferR[mWriteIndex] = 0.0f;
        mWriteIndex = (mWriteIndex + 1) % mBufferSize;
        return;
    }

    const float delayedL = readInterpolated(mBufferL, delaySamples);
    const float delayedR = readInterpolated(mBufferR, delaySamples);

    // Shape repeat warmth and clarity inside the feedback path
    const float filteredL = mToneFilterL.process(mHighCutL.process(mLowCutL.process(delayedL)));
    const float filteredR = mToneFilterR.process(mHighCutR.process(mLowCutR.process(delayedR)));

    float nextL = 0.0f;
    float nextR = 0.0f;

    if (mPingPong) {
        const float monoIn = 0.5f * (inL + inR);
        nextL = monoIn + filteredR * feedback;
        nextR = filteredL * feedback;
    } else {
        nextL = inL + filteredL * feedback;
        nextR = inR + filteredR * feedback;
    }

    mBufferL[mWriteIndex] = softFeedbackLimit(nextL);
    mBufferR[mWriteIndex] = softFeedbackLimit(nextR);
    mWriteIndex = (mWriteIndex + 1) % mBufferSize;

    // Mid/Side Stereo Width control
    const float mid = 0.5f * (filteredL + filteredR);
    const float side = 0.5f * (filteredL - filteredR) * width;
    const float wideL = mid + side;
    const float wideR = mid - side;

    // Stereo Pan placement (-1.0 Left to +1.0 Right)
    const float panL = std::clamp(1.0f - std::max(0.0f, pan), 0.0f, 1.0f);
    const float panR = std::clamp(1.0f + std::min(0.0f, pan), 0.0f, 1.0f);

    wetOutL += wideL * panL * mix;
    wetOutR += wideR * panR * mix;
}

void DualDelayEngine::prepare(float sampleRate) {
    mSampleRate = (sampleRate > 0.0f) ? sampleRate : 48000.0f;
    mUnitA.prepare(mSampleRate, 2.5f);
    mUnitB.prepare(mSampleRate, 2.5f);

    mMasterMixSmoother.prepare(mSampleRate, 15.0f);
    mMasterMixSmoother.reset(0.45f);
}

void DualDelayEngine::clear() {
    mUnitA.clear();
    mUnitB.clear();
}

void DualDelayEngine::setDelayAParams(const DelayChannelParams& params) {
    mParamsA = params;
    mUnitA.updateParameters(mParamsA, mPingPong, mLowCutHz, mHighCutHz, mStereoWidth);
}

void DualDelayEngine::setDelayBParams(const DelayChannelParams& params) {
    mParamsB = params;
    mUnitB.updateParameters(mParamsB, mPingPong, mLowCutHz, mHighCutHz, mStereoWidth);
}

void DualDelayEngine::setGlobalParams(
    bool bypass,
    bool pingPong,
    float masterMix,
    float lowCutHz,
    float highCutHz,
    float stereoWidth
) {
    mBypass = bypass;
    mPingPong = pingPong;
    mLowCutHz = lowCutHz;
    mHighCutHz = highCutHz;
    mStereoWidth = stereoWidth;

    mMasterMixSmoother.setTarget(std::clamp(masterMix, 0.0f, 1.0f));
    mUnitA.updateParameters(mParamsA, mPingPong, mLowCutHz, mHighCutHz, mStereoWidth);
    mUnitB.updateParameters(mParamsB, mPingPong, mLowCutHz, mHighCutHz, mStereoWidth);
}

void DualDelayEngine::processSample(float inL, float inR, float& outL, float& outR) {
    const float masterMix = mMasterMixSmoother.process();

    if (mBypass) {
        outL = inL;
        outR = inR;
        return;
    }

    float wetL = 0.0f;
    float wetR = 0.0f;

    mUnitA.processSample(inL, inR, wetL, wetR);
    mUnitB.processSample(inL, inR, wetL, wetR);

    outL = inL + wetL * masterMix;
    outR = inR + wetR * masterMix;
}

} // namespace ddm
