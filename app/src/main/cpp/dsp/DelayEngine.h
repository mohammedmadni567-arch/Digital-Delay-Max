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
    float delayTimeMs = 390.0f;  // 1 ms to 10000 ms (DD-8 Standard/Loop range)
    float feedback = 0.42f;      // 0.0 to 0.96
    float mix = 0.68f;           // 0.0 to 1.0
    float tone = 0.85f;          // 0.0 (warm) to 1.0 (full un-cut clarity)
    float pan = 0.0f;            // -1.0 (left) to +1.0 (right)
};

class DualDelayEngine {
public:
    // All 11 Authentic BOSS DD-8 Modes:
    // 0 = STANDARD (Crystal clear digital delay up to 10s)
    // 1 = ANALOG   (Classic BBD warm analog echo)
    // 2 = TAPE     (Vintage Space Echo tape delay with subtle flutter)
    // 3 = MOD      (Modulate - lush stereo chorus repeats for Naat)
    // 4 = WARM     (Smooth mellow high-end vocal delay)
    // 5 = +RV      (Delay + lush stereo reverb simultaneously)
    // 6 = SHIMMER  (+1 Octave crystalline pitch-shifted repeats)
    // 7 = REVERSE  (Backwards atmospheric echo)
    // 8 = GLT      (Glitch rhythmic stutter repeat)
    // 9 = WARP     (Ambient swell when Hold/Warp is pressed)
    // 10 = LOOP    (Phrase Looper with overdub)
    static constexpr float kMaxDelayMs = 10200.0f;

    void prepare(float sampleRate);
    void clear();

    void setDelayAParams(const DelayChannelParams& params);
    void setDelayBParams(const DelayChannelParams& params);
    void setGlobalParams(
        bool bypass,
        bool pingPong,
        bool holdLoop,
        int mode,
        float masterMix,
        float lowCutHz,
        float highCutHz,
        float stereoWidth
    );

    void processSample(float inL, float inR, float& outL, float& outR);

private:
    float readHermite(const std::vector<float>& buffer, float delaySamples) const;
    float computeFeedbackToneCoeff(float tone) const;

    float mSampleRate = 48000.0f;
    int mBufferSize = 0;
    int mWriteIndex = 0;

    // Stereo circular buffers for Delay A and Delay B (up to 10+ seconds)
    std::vector<float> mBufferAL;
    std::vector<float> mBufferAR;
    std::vector<float> mBufferBL;
    std::vector<float> mBufferBR;

    // One-pole tone filters inside feedback loop
    float mFbFilterStateAL = 0.0f;
    float mFbFilterStateAR = 0.0f;
    float mFbFilterStateBL = 0.0f;
    float mFbFilterStateBR = 0.0f;

    // Optional output filters (disabled by default so echo is never cut)
    BiquadFilter mLowCutL;
    BiquadFilter mLowCutR;
    BiquadFilter mHighCutL;
    BiquadFilter mHighCutR;
    float mLastLowCutHz = 20.0f;
    float mLastHighCutHz = 19500.0f;

    // LFO & special mode states (Modulate, Tape Flutter, Shimmer, Reverse, Warp)
    float mModPhase = 0.0f;
    float mShimmerPhase = 0.0f;
    float mReversePos = 0.0f;
    float mWarpEnv = 0.0f;

    // Click-free parameter smoothers
    OnePoleSmoother mDelayASamplesSmoother;
    OnePoleSmoother mFeedbackASmoother;
    OnePoleSmoother mMixASmoother;
    OnePoleSmoother mPanASmoother;

    OnePoleSmoother mDelayBSamplesSmoother;
    OnePoleSmoother mFeedbackBSmoother;
    OnePoleSmoother mMixBSmoother;
    OnePoleSmoother mPanBSmoother;

    OnePoleSmoother mMasterMixSmoother;
    OnePoleSmoother mStereoWidthSmoother;

    DelayChannelParams mParamsA;
    DelayChannelParams mParamsB;
    bool mBypass = false;
    bool mPingPong = false;
    bool mHoldLoop = false;
    int mMode = 0; // Default 0 = DD-8 STANDARD
};

} // namespace ddm

#endif // DDM_DELAY_ENGINE_H
