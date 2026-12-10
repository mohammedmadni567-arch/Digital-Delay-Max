#ifndef DDM_DELAY_ENGINE_H
#define DDM_DELAY_ENGINE_H

#include <vector>
#include <cmath>
#include <algorithm>
#include "Smoother.h"
#include "BiquadFilter.h"

namespace ddm {

struct DelayChannelParams {
    bool enabled = true;
    float delayTimeMs = 360.0f;
    float feedback = 0.35f;
    float mix = 0.35f;
    float tone = 0.5f;   // 0.0 = Warm Naat Tape, 0.5 = Natural, 1.0 = Clear Crisp
    float pan = 0.0f;    // -1.0 = Full Left, 0.0 = Center, +1.0 = Full Right
};

class SingleDelayUnit {
public:
    void prepare(float sampleRate, float maxDelaySec = 2.5f);
    void clear();

    void updateParameters(
        const DelayChannelParams& params,
        bool pingPong,
        float lowCutHz,
        float highCutHz,
        float stereoWidth
    );

    // Processes one stereo frame and adds wet output to wetOutL / wetOutR
    void processSample(float inL, float inR, float& wetOutL, float& wetOutR);

private:
    float readInterpolated(const std::vector<float>& buffer, float delaySamples) const;
    inline float softFeedbackLimit(float sample) const;

    float mSampleRate = 48000.0f;
    int mBufferSize = 120000;
    int mWriteIndex = 0;

    std::vector<float> mBufferL;
    std::vector<float> mBufferR;

    bool mEnabled = true;
    bool mPingPong = false;

    OnePoleSmoother mDelaySamplesSmoother;
    OnePoleSmoother mFeedbackSmoother;
    OnePoleSmoother mMixSmoother;
    OnePoleSmoother mPanSmoother;
    OnePoleSmoother mWidthSmoother;

    BiquadFilter mLowCutL;
    BiquadFilter mLowCutR;
    BiquadFilter mHighCutL;
    BiquadFilter mHighCutR;
    BiquadFilter mToneFilterL;
    BiquadFilter mToneFilterR;

    float mLastLowCut = -1.0f;
    float mLastHighCut = -1.0f;
    float mLastTone = -1.0f;
};

class DualDelayEngine {
public:
    void prepare(float sampleRate);
    void clear();

    void setDelayAParams(const DelayChannelParams& params);
    void setDelayBParams(const DelayChannelParams& params);

    void setGlobalParams(
        bool bypass,
        bool pingPong,
        float masterMix,
        float lowCutHz,
        float highCutHz,
        float stereoWidth
    );

    void processSample(float inL, float inR, float& outL, float& outR);

private:
    float mSampleRate = 48000.0f;

    DelayChannelParams mParamsA;
    DelayChannelParams mParamsB;

    bool mBypass = false;
    bool mPingPong = false;
    float mLowCutHz = 110.0f;
    float mHighCutHz = 7500.0f;
    float mStereoWidth = 1.0f;

    OnePoleSmoother mMasterMixSmoother;

    SingleDelayUnit mUnitA;
    SingleDelayUnit mUnitB;
};

} // namespace ddm

#endif // DDM_DELAY_ENGINE_H
