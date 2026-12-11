#ifndef DDM_DELAY_ENGINE_H
#define DDM_DELAY_ENGINE_H

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

#include "Smoother.h"

namespace ddm {

struct DelayChannelParams {
    bool enabled = true;
    int32_t mode = 2; // 0..8 (50, 200, 800, 3.2s, ANLG, TAPE, MOD, WARM, DUCK)
    float delayTimeMs = 390.0f;
    float feedback = 0.48f;
    float mix = 1.0f;
    float tone = 0.88f;
    float pan = 0.0f;
};

class DualDelayEngine {
public:
    static constexpr float kMaxDelayMs = 3250.0f;

    void prepare(float sampleRate);
    void clear();

    void setDelayAParams(const DelayChannelParams& params);
    void setDelayBParams(const DelayChannelParams& params);

    void setGlobalParams(
        bool bypass,
        bool pingPong,
        bool holdLoop,
        float masterMix,
        float lowCutHz,
        float highCutHz,
        float stereoWidth,
        float orbitDepth
    );

    void processSample(float inL, float inR, float& outL, float& outR);

private:
    float readHermite(const std::vector<float>& buffer, float delaySamples) const;
    float computeFeedbackToneCoeff(float tone, int mode) const;
    float shapeWajdFeedback(float rawFb) const;
    float softSaturateFeedback(float x, int mode) const;

    float mSampleRate = 48000.0f;
    int mBufferSize = 0;

    std::vector<float> mBufferAL;
    std::vector<float> mBufferAR;
    std::vector<float> mBufferBL;
    std::vector<float> mBufferBR;
    int mWriteIndex = 0;

    DelayChannelParams mParamsA;
    DelayChannelParams mParamsB;

    bool mBypass = false;
    bool mPingPong = true;
    bool mHoldLoop = false;
    float mLastLowCutHz = 20.0f;
    float mLastHighCutHz = 19500.0f;
    float mOrbitDepth = 0.85f;

    float mCrossfadeInc = 0.0005f;
    float mFbHpCoeff = 0.003f;

    float mCurrentDelaySamplesA = 18720.0f;
    float mNextDelaySamplesA = 18720.0f;
    float mPendingDelaySamplesA = 18720.0f;
    bool mIsCrossfadingA = false;
    float mCrossfadePosA = 0.0f;

    float mCurrentDelaySamplesB = 28080.0f;
    float mNextDelaySamplesB = 28080.0f;
    float mPendingDelaySamplesB = 28080.0f;
    bool mIsCrossfadingB = false;
    float mCrossfadePosB = 0.0f;

    OnePoleSmoother mSendGateSmoother;
    OnePoleSmoother mOrbitDepthSmoother;

    OnePoleSmoother mFeedbackASmoother;
    OnePoleSmoother mMixASmoother;
    OnePoleSmoother mPanASmoother;

    OnePoleSmoother mFeedbackBSmoother;
    OnePoleSmoother mMixBSmoother;
    OnePoleSmoother mPanBSmoother;

    OnePoleSmoother mMasterMixSmoother;
    OnePoleSmoother mStereoWidthSmoother;

    float mFbLpStateAL = 0.0f;
    float mFbLpStateAR = 0.0f;
    float mFbLpStateBL = 0.0f;
    float mFbLpStateBR = 0.0f;

    float mFbHpStateAL = 0.0f;
    float mFbHpStateAR = 0.0f;
    float mFbHpStateBL = 0.0f;
    float mFbHpStateBR = 0.0f;

    float mOrbitPhaseA = 0.0f;
    float mOrbitPhaseB = 0.0f;
    float mSwirlPhase = 0.0f;
    float mModPhase = 0.0f;
    float mTapePhase = 0.0f;

    float mDuckInputEnv = 0.0f;
    float mDuckGainA = 1.0f;
    float mDuckGainB = 1.0f;
};

} // namespace ddm

#endif // DDM_DELAY_ENGINE_H
