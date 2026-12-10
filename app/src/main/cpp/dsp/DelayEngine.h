#ifndef DDM_DELAY_ENGINE_H
#define DDM_DELAY_ENGINE_H

#include <vector>
#include <cmath>
#include <algorithm>
#include "Smoother.h"
#include "BiquadFilter.h"

namespace ddm {

// 9 Authentic Modes (Photo 8 Modes + 9th Auto-Ducking Mode):
// 0 = 50    (Tight vocal doubling / slapback, up to 50ms)
// 1 = 200   (Short crisp rhythmic echo, up to 200ms)
// 2 = 800   (Classic BOSS 800ms Naat sweet spot)
// 3 = 3.2s  (Long grand Mehfil-e-Naat echo, up to 3200ms)
// 4 = ANLG  (Warm silky vintage analog vocal echo)
// 5 = TAPE  (Rich harmonic tape echo with smooth warmth)
// 6 = MOD   (Lush stereo chorus shimmer on repeats)
// 7 = WARM  (Deep velvety Pakistani Naat vocal warmth)
// 8 = DUCK  (Auto-Ducking: soft while reciting, swells up on pause)
struct DelayChannelParams {
    bool enabled = true;
    int mode = 2;                // 0..8 (default 2 = 800ms)
    float delayTimeMs = 390.0f;  // 1 ms to 3200 ms
    float feedback = 0.56f;      // 0.0 to 0.96
    float mix = 0.80f;           // 0.0 to 1.0
    float tone = 0.90f;          // 0.0 (warm) to 1.0 (crystal clear)
    float pan = 0.0f;            // -1.0 (left) to +1.0 (right)
};

class DualDelayEngine {
public:
    static constexpr float kMaxDelayMs = 3600.0f;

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
    int mWriteIndex = 0;

    // Stereo circular delay buffers for Echo 1 (A) and Echo 2 (B)
    std::vector<float> mBufferAL;
    std::vector<float> mBufferAR;
    std::vector<float> mBufferBL;
    std::vector<float> mBufferBR;

    // Dual-head equal-power crossfade for Delay A & B
    // (100% eliminates "tiu-tiu" pitch bending on Tap Tempo & Time knob)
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

    float mCrossfadeInc = 0.00046f; // ~45ms click-free equal-power crossfade

    // Smooth velvet feedback tone & sub-rumble cleaner (feedback loop only, zero metallic hiss)
    float mFbLpStateAL = 0.0f;
    float mFbLpStateAR = 0.0f;
    float mFbLpStateBL = 0.0f;
    float mFbLpStateBR = 0.0f;

    float mFbHpStateAL = 0.0f;
    float mFbHpStateAR = 0.0f;
    float mFbHpStateBL = 0.0f;
    float mFbHpStateBR = 0.0f;
    float mFbHpCoeff = 0.0068f; // ~52Hz gentle rumble cleaner inside feedback only

    // Wide-open output filters (20Hz - 19.5kHz default = zero echo cut)
    BiquadFilter mLowCutL;
    BiquadFilter mLowCutR;
    BiquadFilter mHighCutL;
    BiquadFilter mHighCutR;
    float mLastLowCutHz = 20.0f;
    float mLastHighCutHz = 19500.0f;

    // Owais-style Circular Stereo Orbit + Quadrature Swirl + Mod/Tape LFO phases
    float mOrbitPhaseA = 0.0f;
    float mOrbitPhaseB = 1.5707963f; // 90 deg offset for rich 3D Dual Echo counter-orbit
    float mSwirlPhase = 0.0f;
    float mModPhase = 0.0f;
    float mTapePhase = 0.0f;

    // Auto-Ducking envelope follower (active ONLY in Mode 8 = DUCK)
    float mDuckInputEnv = 0.0f;
    float mDuckGainA = 1.0f;
    float mDuckGainB = 1.0f;

    // Click-free parameter smoothers
    OnePoleSmoother mSendGateSmoother; // Smooth Bypass Tails (0 = bypassed, 1 = active)
    OnePoleSmoother mOrbitDepthSmoother;

    OnePoleSmoother mFeedbackASmoother;
    OnePoleSmoother mMixASmoother;
    OnePoleSmoother mPanASmoother;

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
    float mOrbitDepth = 0.72f;
};

} // namespace ddm

#endif // DDM_DELAY_ENGINE_H
