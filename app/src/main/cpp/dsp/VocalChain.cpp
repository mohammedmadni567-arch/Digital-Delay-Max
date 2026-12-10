#include "VocalChain.h"

namespace ddm {

void VocalChain::prepare(float sampleRate) {
    mSampleRate = (sampleRate > 0.0f) ? sampleRate : 48000.0f;

    mRumbleHpfL.setParameters(BiquadFilter::Type::HighPass, mSampleRate, 80.0f, 0.707f);
    mRumbleHpfR.setParameters(BiquadFilter::Type::HighPass, mSampleRate, 80.0f, 0.707f);

    mMakeupGainSmoother.prepare(mSampleRate, 15.0f);
    mMakeupGainSmoother.reset(std::pow(10.0f, mCompParams.makeupGainDb / 20.0f));

    mLastLowGain = -999.0f;
    mLastMidFreq = -999.0f;
    mLastMidGain = -999.0f;
    mLastHighGain = -999.0f;
    mLastAttackMs = -1.0f;
    mLastReleaseMs = -1.0f;

    reset();
    setEqParams(mEqParams);
    setCompParams(mCompParams);
}

void VocalChain::reset() {
    mRumbleHpfL.reset();
    mRumbleHpfR.reset();
    mLowShelfL.reset();
    mLowShelfR.reset();
    mMidPeakL.reset();
    mMidPeakR.reset();
    mHighShelfL.reset();
    mHighShelfR.reset();

    mEnvLinear = 0.0f;
    mCurrentGrDb = 0.0f;
}

void VocalChain::setEqParams(const VocalEqParams& params) {
    mEqParams = params;

    const float lowGain = std::clamp(params.lowGainDb, -12.0f, 12.0f);
    if (std::fabs(lowGain - mLastLowGain) > 0.05f) {
        mLastLowGain = lowGain;
        mLowShelfL.setParameters(BiquadFilter::Type::LowShelf, mSampleRate, 180.0f, 0.707f, mLastLowGain);
        mLowShelfR.setParameters(BiquadFilter::Type::LowShelf, mSampleRate, 180.0f, 0.707f, mLastLowGain);
    }

    const float midFreq = std::clamp(params.midFreqHz, 600.0f, 5000.0f);
    const float midGain = std::clamp(params.midGainDb, -12.0f, 12.0f);
    if (std::fabs(midFreq - mLastMidFreq) > 1.0f || std::fabs(midGain - mLastMidGain) > 0.05f) {
        mLastMidFreq = midFreq;
        mLastMidGain = midGain;
        mMidPeakL.setParameters(BiquadFilter::Type::Peaking, mSampleRate, mLastMidFreq, 1.2f, mLastMidGain);
        mMidPeakR.setParameters(BiquadFilter::Type::Peaking, mSampleRate, mLastMidFreq, 1.2f, mLastMidGain);
    }

    const float highGain = std::clamp(params.highGainDb, -12.0f, 12.0f);
    if (std::fabs(highGain - mLastHighGain) > 0.05f) {
        mLastHighGain = highGain;
        mHighShelfL.setParameters(BiquadFilter::Type::HighShelf, mSampleRate, 7500.0f, 0.707f, mLastHighGain);
        mHighShelfR.setParameters(BiquadFilter::Type::HighShelf, mSampleRate, 7500.0f, 0.707f, mLastHighGain);
    }
}

void VocalChain::setCompParams(const VocalCompParams& params) {
    mCompParams = params;
    mCompParams.thresholdDb = std::clamp(params.thresholdDb, -40.0f, 0.0f);
    mCompParams.ratio = std::clamp(params.ratio, 1.0f, 12.0f);
    mCompParams.attackMs = std::clamp(params.attackMs, 1.0f, 80.0f);
    mCompParams.releaseMs = std::clamp(params.releaseMs, 20.0f, 500.0f);
    mCompParams.makeupGainDb = std::clamp(params.makeupGainDb, 0.0f, 18.0f);

    if (std::fabs(mCompParams.attackMs - mLastAttackMs) > 0.1f) {
        mLastAttackMs = mCompParams.attackMs;
        const float attackSec = mLastAttackMs * 0.001f;
        mAttackCoeff = 1.0f - std::exp(-1.0f / (attackSec * mSampleRate));
    }

    if (std::fabs(mCompParams.releaseMs - mLastReleaseMs) > 0.1f) {
        mLastReleaseMs = mCompParams.releaseMs;
        const float releaseSec = mLastReleaseMs * 0.001f;
        mReleaseCoeff = 1.0f - std::exp(-1.0f / (releaseSec * mSampleRate));
    }

    const float makeupLinear = std::pow(10.0f, mCompParams.makeupGainDb / 20.0f);
    mMakeupGainSmoother.setTarget(makeupLinear);
}

void VocalChain::processSample(float inL, float inR, float& outL, float& outR) {
    float sigL = inL;
    float sigR = inR;

    // 1. 3-Band Vocal EQ + 80Hz Sub-Rumble Clean Filter
    if (mEqParams.enabled) {
        sigL = mRumbleHpfL.process(sigL);
        sigR = mRumbleHpfR.process(sigR);

        sigL = mLowShelfL.process(sigL);
        sigR = mLowShelfR.process(sigR);

        sigL = mMidPeakL.process(sigL);
        sigR = mMidPeakR.process(sigR);

        sigL = mHighShelfL.process(sigL);
        sigR = mHighShelfR.process(sigR);
    }

    // 2. Studio Vocal Compressor (Smooth Soft-Knee)
    const float makeupLinear = mMakeupGainSmoother.process();
    if (mCompParams.enabled) {
        const float detector = std::max(std::fabs(sigL), std::fabs(sigR));
        const float coeff = (detector > mEnvLinear) ? mAttackCoeff : mReleaseCoeff;
        mEnvLinear += coeff * (detector - mEnvLinear);

        const float envSafe = std::max(mEnvLinear, 1e-6f);
        const float envDb = 20.0f * std::log10(envSafe);

        const float thresh = mCompParams.thresholdDb;
        const float ratio = mCompParams.ratio;
        constexpr float kneeWidth = 6.0f;
        const float halfKnee = kneeWidth * 0.5f;
        const float overshoot = envDb - thresh;

        float gainReductionDb = 0.0f;
        if (overshoot <= -halfKnee) {
            gainReductionDb = 0.0f;
        } else if (overshoot < halfKnee) {
            const float kneeFactor = overshoot + halfKnee;
            gainReductionDb = ((1.0f / ratio) - 1.0f) * (kneeFactor * kneeFactor) / (2.0f * kneeWidth);
        } else {
            gainReductionDb = (thresh + overshoot / ratio) - envDb;
        }

        mCurrentGrDb = -gainReductionDb;
        const float compGainLinear = std::pow(10.0f, gainReductionDb / 20.0f) * makeupLinear;

        sigL *= compGainLinear;
        sigR *= compGainLinear;
    } else {
        mCurrentGrDb = 0.0f;
    }

    outL = sigL;
    outR = sigR;
}

} // namespace ddm
