#ifndef DDM_VOCAL_CHAIN_H
#define DDM_VOCAL_CHAIN_H

#include <cmath>
#include <algorithm>
#include "BiquadFilter.h"
#include "Smoother.h"

namespace ddm {

struct VocalEqParams {
    bool enabled = true;
    float lowGainDb = 0.0f;     // Low shelf warmth (-12 to +12 dB at 180 Hz)
    float midFreqHz = 2400.0f;  // Vocal presence frequency (600 to 5000 Hz)
    float midGainDb = 1.5f;     // Presence boost/cut (-12 to +12 dB)
    float highGainDb = 1.0f;    // High shelf air/clarity (-12 to +12 dB at 7500 Hz)
};

struct VocalCompParams {
    bool enabled = true;
    float thresholdDb = -18.0f; // -40 to 0 dB
    float ratio = 3.0f;         // 1.0 to 12.0
    float attackMs = 12.0f;     // 1.0 to 80.0 ms
    float releaseMs = 120.0f;   // 20.0 to 500.0 ms
    float makeupGainDb = 2.0f;  // 0.0 to +18.0 dB
};

class VocalChain {
public:
    void prepare(float sampleRate);
    void reset();

    void setEqParams(const VocalEqParams& params);
    void setCompParams(const VocalCompParams& params);

    void processSample(float inL, float inR, float& outL, float& outR);
    float getGainReductionDb() const { return mCurrentGrDb; }

private:
    float mSampleRate = 48000.0f;

    VocalEqParams mEqParams;
    VocalCompParams mCompParams;

    // 80 Hz Sub-Rumble High-Pass + 3-Band Vocal EQ (Stereo)
    BiquadFilter mRumbleHpfL;
    BiquadFilter mRumbleHpfR;
    BiquadFilter mLowShelfL;
    BiquadFilter mLowShelfR;
    BiquadFilter mMidPeakL;
    BiquadFilter mMidPeakR;
    BiquadFilter mHighShelfL;
    BiquadFilter mHighShelfR;

    float mLastLowGain = -999.0f;
    float mLastMidFreq = -999.0f;
    float mLastMidGain = -999.0f;
    float mLastHighGain = -999.0f;

    // Compressor Envelope & Smoothing
    float mEnvLinear = 0.0f;
    float mAttackCoeff = 0.01f;
    float mReleaseCoeff = 0.001f;
    float mLastAttackMs = -1.0f;
    float mLastReleaseMs = -1.0f;
    float mCurrentGrDb = 0.0f;

    OnePoleSmoother mMakeupGainSmoother;
};

} // namespace ddm

#endif // DDM_VOCAL_CHAIN_H
