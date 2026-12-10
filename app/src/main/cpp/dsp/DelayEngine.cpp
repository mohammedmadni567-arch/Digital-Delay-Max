#include "DelayEngine.h"

namespace ddm {

void DualDelayEngine::prepare(float sampleRate) {
    mSampleRate = (sampleRate > 0.0f) ? sampleRate : 48000.0f;
    mBufferSize = static_cast<int>((kMaxDelayMs / 1000.0f) * mSampleRate) + 32;
    mWriteIndex = 0;

    mBufferAL.assign(mBufferSize, 0.0f);
    mBufferAR.assign(mBufferSize, 0.0f);
    mBufferBL.assign(mBufferSize, 0.0f);
    mBufferBR.assign(mBufferSize, 0.0f);

    mFbFilterStateAL = 0.0f;
    mFbFilterStateAR = 0.0f;
    mFbFilterStateBL = 0.0f;
    mFbFilterStateBR = 0.0f;

    mModPhase = 0.0f;
    mShimmerPhase = 0.0f;
    mReversePos = 0.0f;
    mWarpEnv = 0.0f;

    // Smooth click-free parameter transitions
    mDelayASamplesSmoother.prepare(mSampleRate, 40.0f);
    mDelayASamplesSmoother.reset((mParamsA.delayTimeMs * 0.001f) * mSampleRate);

    mFeedbackASmoother.prepare(mSampleRate, 15.0f);
    mFeedbackASmoother.reset(mParamsA.feedback);

    mMixASmoother.prepare(mSampleRate, 15.0f);
    mMixASmoother.reset(mParamsA.enabled ? mParamsA.mix : 0.0f);

    mPanASmoother.prepare(mSampleRate, 15.0f);
    mPanASmoother.reset(mParamsA.pan);

    mDelayBSamplesSmoother.prepare(mSampleRate, 40.0f);
    mDelayBSamplesSmoother.reset((mParamsB.delayTimeMs * 0.001f) * mSampleRate);

    mFeedbackBSmoother.prepare(mSampleRate, 15.0f);
    mFeedbackBSmoother.reset(mParamsB.feedback);

    mMixBSmoother.prepare(mSampleRate, 15.0f);
    mMixBSmoother.reset(mParamsB.enabled ? mParamsB.mix : 0.0f);

    mPanBSmoother.prepare(mSampleRate, 15.0f);
    mPanBSmoother.reset(mParamsB.pan);

    mMasterMixSmoother.prepare(mSampleRate, 15.0f);
    mMasterMixSmoother.reset(0.68f);

    mStereoWidthSmoother.prepare(mSampleRate, 15.0f);
    mStereoWidthSmoother.reset(1.10f);

    mLastLowCutHz = 20.0f;
    mLastHighCutHz = 19500.0f;
}

void DualDelayEngine::clear() {
    std::fill(mBufferAL.begin(), mBufferAL.end(), 0.0f);
    std::fill(mBufferAR.begin(), mBufferAR.end(), 0.0f);
    std::fill(mBufferBL.begin(), mBufferBL.end(), 0.0f);
    std::fill(mBufferBR.begin(), mBufferBR.end(), 0.0f);

    mFbFilterStateAL = 0.0f;
    mFbFilterStateAR = 0.0f;
    mFbFilterStateBL = 0.0f;
    mFbFilterStateBR = 0.0f;

    mReversePos = 0.0f;
    mWarpEnv = 0.0f;

    mLowCutL.reset();
    mLowCutR.reset();
    mHighCutL.reset();
    mHighCutR.reset();
}

void DualDelayEngine::setDelayAParams(const DelayChannelParams& params) {
    mParamsA = params;
    const float clampedMs = std::clamp(params.delayTimeMs, 1.0f, 10000.0f);
    mDelayASamplesSmoother.setTarget((clampedMs * 0.001f) * mSampleRate);
    mFeedbackASmoother.setTarget(std::clamp(params.feedback, 0.0f, 0.96f));
    mMixASmoother.setTarget(params.enabled ? std::clamp(params.mix, 0.0f, 1.0f) : 0.0f);
    mPanASmoother.setTarget(std::clamp(params.pan, -1.0f, 1.0f));
}

void DualDelayEngine::setDelayBParams(const DelayChannelParams& params) {
    mParamsB = params;
    const float clampedMs = std::clamp(params.delayTimeMs, 1.0f, 10000.0f);
    mDelayBSamplesSmoother.setTarget((clampedMs * 0.001f) * mSampleRate);
    mFeedbackBSmoother.setTarget(std::clamp(params.feedback, 0.0f, 0.96f));
    mMixBSmoother.setTarget(params.enabled ? std::clamp(params.mix, 0.0f, 1.0f) : 0.0f);
    mPanBSmoother.setTarget(std::clamp(params.pan, -1.0f, 1.0f));
}

void DualDelayEngine::setGlobalParams(
    bool bypass,
    bool pingPong,
    bool holdLoop,
    int mode,
    float masterMix,
    float lowCutHz,
    float highCutHz,
    float stereoWidth
) {
    mBypass = bypass;
    mPingPong = pingPong;
    mHoldLoop = holdLoop;
    mMode = std::clamp(mode, 0, 10);

    mMasterMixSmoother.setTarget(std::clamp(masterMix, 0.0f, 1.0f));
    mStereoWidthSmoother.setTarget(std::clamp(stereoWidth, 0.0f, 1.5f));

    // Wide open by default so echo frequencies and tail are NEVER cut
    const float safeLow = std::clamp(lowCutHz, 20.0f, 800.0f);
    if (std::fabs(safeLow - mLastLowCutHz) > 0.5f) {
        mLastLowCutHz = safeLow;
        mLowCutL.setParameters(BiquadFilter::Type::HighPass, mSampleRate, mLastLowCutHz, 0.707f);
        mLowCutR.setParameters(BiquadFilter::Type::HighPass, mSampleRate, mLastLowCutHz, 0.707f);
    }

    const float safeHigh = std::clamp(highCutHz, 1500.0f, 19500.0f);
    if (std::fabs(safeHigh - mLastHighCutHz) > 1.0f) {
        mLastHighCutHz = safeHigh;
        mHighCutL.setParameters(BiquadFilter::Type::LowPass, mSampleRate, mLastHighCutHz, 0.707f);
        mHighCutR.setParameters(BiquadFilter::Type::LowPass, mSampleRate, mLastHighCutHz, 0.707f);
    }
}

float DualDelayEngine::computeFeedbackToneCoeff(float tone) const {
    float effectiveTone = std::clamp(tone, 0.0f, 1.0f);

    // Shape character per BOSS DD-8 Mode without cutting natural body
    switch (mMode) {
        case 1: // ANALOG (Classic warm BBD bucket-brigade tone)
            effectiveTone *= 0.45f;
            break;
        case 2: // TAPE (Vintage Space Echo warm tape response)
            effectiveTone *= 0.55f;
            break;
        case 4: // WARM (Smooth silky vocal repeats)
            effectiveTone *= 0.50f;
            break;
        default: // STANDARD, MOD, +RV, SHIMMER, REVERSE, GLT, WARP, LOOP: Full crystal clarity
            break;
    }

    const float cutoffHz = 2600.0f + effectiveTone * 16500.0f;
    const float x = std::exp(-2.0f * 3.14159265f * cutoffHz / mSampleRate);
    return 1.0f - x;
}

float DualDelayEngine::readHermite(const std::vector<float>& buffer, float delaySamples) const {
    if (mBufferSize <= 4) return 0.0f;

    const float maxDelay = static_cast<float>(mBufferSize - 4);
    const float clampedDelay = std::clamp(delaySamples, 1.0f, maxDelay);

    float readPos = static_cast<float>(mWriteIndex) - clampedDelay;
    while (readPos < 0.0f) {
        readPos += static_cast<float>(mBufferSize);
    }

    const int i1 = static_cast<int>(readPos) % mBufferSize;
    const int i0 = (i1 - 1 + mBufferSize) % mBufferSize;
    const int i2 = (i1 + 1) % mBufferSize;
    const int i3 = (i1 + 2) % mBufferSize;

    const float frac = readPos - std::floor(readPos);

    const float y0 = buffer[i0];
    const float y1 = buffer[i1];
    const float y2 = buffer[i2];
    const float y3 = buffer[i3];

    const float c0 = y1;
    const float c1 = 0.5f * (y2 - y0);
    const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
    const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);

    return ((c3 * frac + c2) * frac + c1) * frac + c0;
}

void DualDelayEngine::processSample(float inL, float inR, float& outL, float& outR) {
    const float delaySamplesA = mDelayASamplesSmoother.process();
    float fbA = mFeedbackASmoother.process();
    const float mixA = mMixASmoother.process();
    const float panA = mPanASmoother.process();

    const float delaySamplesB = mDelayBSamplesSmoother.process();
    float fbB = mFeedbackBSmoother.process();
    const float mixB = mMixBSmoother.process();
    const float panB = mPanBSmoother.process();

    float masterMix = mMasterMixSmoother.process();
    const float width = mStereoWidthSmoother.process();

    if (mBypass || mBufferSize <= 4) {
        outL = inL;
        outR = inR;
        return;
    }

    constexpr float kTwoPi = 6.28318530f;

    // 1. LFO Modulation for DD-8 MOD (3) and TAPE Flutter (2)
    float modOffsetL = 0.0f;
    float modOffsetR = 0.0f;
    if (mMode == 3) {
        // DD-8 MOD: Lush stereo chorus shimmer on delay repeats
        mModPhase += (kTwoPi * 0.85f) / mSampleRate;
        if (mModPhase >= kTwoPi) mModPhase -= kTwoPi;
        const float depthSamples = 0.0018f * mSampleRate; // ~1.8ms stereo chorus sweep
        modOffsetL = std::sin(mModPhase) * depthSamples;
        modOffsetR = std::cos(mModPhase) * depthSamples;
    } else if (mMode == 2) {
        // DD-8 TAPE: Subtle organic tape flutter
        mModPhase += (kTwoPi * 1.45f) / mSampleRate;
        if (mModPhase >= kTwoPi) mModPhase -= kTwoPi;
        const float flutterSamples = 0.00055f * mSampleRate;
        modOffsetL = std::sin(mModPhase) * flutterSamples;
        modOffsetR = std::sin(mModPhase + 0.7f) * flutterSamples;
    }

    // 2. Read Delay Taps (Standard vs Reverse Mode 7)
    float tapAL = 0.0f;
    float tapAR = 0.0f;
    float tapBL = 0.0f;
    float tapBR = 0.0f;

    if (mMode == 7) {
        // DD-8 REVERSE: Smooth windowed backwards read
        const float windowLen = std::max(delaySamplesA, 64.0f);
        mReversePos += 2.0f; // Advances twice as fast backwards relative to write pointer
        if (mReversePos >= windowLen) {
            mReversePos -= windowLen;
        }
        const float normPos = mReversePos / windowLen;
        const float env = std::sin(3.14159265f * normPos); // Click-free Hann-like window
        const float revDelay = std::max(2.0f, mReversePos);

        tapAL = readHermite(mBufferAL, revDelay) * env;
        tapAR = readHermite(mBufferAR, revDelay) * env;
        tapBL = readHermite(mBufferBL, std::min(revDelay, std::max(delaySamplesB, 64.0f))) * env;
        tapBR = readHermite(mBufferBR, std::min(revDelay, std::max(delaySamplesB, 64.0f))) * env;
    } else {
        tapAL = readHermite(mBufferAL, delaySamplesA + modOffsetL);
        tapAR = readHermite(mBufferAR, delaySamplesA + modOffsetR);
        tapBL = readHermite(mBufferBL, delaySamplesB + modOffsetL);
        tapBR = readHermite(mBufferBR, delaySamplesB + modOffsetR);
    }

    // 3. DD-8 SHIMMER (6): +1 Octave crystalline harmonic overtone in repeats
    if (mMode == 6) {
        const float grainSamples = 0.036f * mSampleRate; // 36ms dual-tap octave up shifter
        mShimmerPhase += 1.0f / grainSamples;
        if (mShimmerPhase >= 1.0f) mShimmerPhase -= 1.0f;

        const float phase2 = (mShimmerPhase + 0.5f >= 1.0f) ? (mShimmerPhase - 0.5f) : (mShimmerPhase + 0.5f);
        const float w1 = 1.0f - std::fabs(2.0f * mShimmerPhase - 1.0f);
        const float w2 = 1.0f - std::fabs(2.0f * phase2 - 1.0f);

        const float shiftDelay1 = delaySamplesA + (1.0f - mShimmerPhase) * grainSamples;
        const float shiftDelay2 = delaySamplesA + (1.0f - phase2) * grainSamples;

        const float octL = readHermite(mBufferAL, shiftDelay1) * w1 + readHermite(mBufferAL, shiftDelay2) * w2;
        const float octR = readHermite(mBufferAR, shiftDelay1) * w1 + readHermite(mBufferAR, shiftDelay2) * w2;

        tapAL = tapAL * 0.65f + octL * 0.48f;
        tapAR = tapAR * 0.65f + octR * 0.48f;
    }

    // 4. DD-8 WARP (9): Ambient swell when Hold/Loop button is active
    if (mMode == 9) {
        const float targetWarp = mHoldLoop ? 1.0f : 0.0f;
        const float warpCoeff = mHoldLoop ? (1.0f - std::exp(-1.0f / (0.18f * mSampleRate)))
                                          : (1.0f - std::exp(-1.0f / (0.45f * mSampleRate)));
        mWarpEnv += warpCoeff * (targetWarp - mWarpEnv);
        fbA = std::min(0.97f, fbA + mWarpEnv * (0.96f - fbA));
        fbB = std::min(0.97f, fbB + mWarpEnv * (0.96f - fbB));
        masterMix = std::min(1.0f, masterMix + mWarpEnv * 0.28f);
    }

    // 5. Feedback Tone Shaping
    const float toneCoeffA = computeFeedbackToneCoeff(mParamsA.tone);
    mFbFilterStateAL += toneCoeffA * (tapAL - mFbFilterStateAL);
    mFbFilterStateAR += toneCoeffA * (tapAR - mFbFilterStateAR);

    const float toneCoeffB = computeFeedbackToneCoeff(mParamsB.tone);
    mFbFilterStateBL += toneCoeffB * (tapBL - mFbFilterStateBL);
    mFbFilterStateBR += toneCoeffB * (tapBR - mFbFilterStateBR);

    float fbSigAL = mFbFilterStateAL;
    float fbSigAR = mFbFilterStateAR;
    float fbSigBL = mFbFilterStateBL;
    float fbSigBR = mFbFilterStateBR;

    // Warm saturation for ANALOG (1) and TAPE (2)
    if (mMode == 1 || mMode == 2) {
        fbSigAL = std::tanh(fbSigAL * 1.18f);
        fbSigAR = std::tanh(fbSigAR * 1.18f);
        fbSigBL = std::tanh(fbSigBL * 1.18f);
        fbSigBR = std::tanh(fbSigBR * 1.18f);
    }

    // 6. Write to Delay Buffers (Hold/Loop/Glitch vs Ping-Pong vs Standard Stereo)
    const bool isInfiniteHold = mHoldLoop && (mMode != 9);
    if (isInfiniteHold) {
        if (mMode == 10) {
            // DD-8 LOOP: Phrase loop playback + live vocal overdub
            mBufferAL[mWriteIndex] = std::tanh(tapAL * 0.998f + inL * 0.85f);
            mBufferAR[mWriteIndex] = std::tanh(tapAR * 0.998f + inR * 0.85f);
            mBufferBL[mWriteIndex] = std::tanh(tapBL * 0.998f + inL * 0.85f);
            mBufferBR[mWriteIndex] = std::tanh(tapBR * 0.998f + inR * 0.85f);
        } else {
            // Hold / Glitch (GLT=8) infinite repeat freeze
            mBufferAL[mWriteIndex] = std::tanh(tapAL * 0.999f);
            mBufferAR[mWriteIndex] = std::tanh(tapAR * 0.999f);
            mBufferBL[mWriteIndex] = std::tanh(tapBL * 0.999f);
            mBufferBR[mWriteIndex] = std::tanh(tapBR * 0.999f);
        }
    } else if (mPingPong) {
        // Ping-Pong Stereo: Left <-> Right bounce
        const float monoIn = 0.5f * (inL + inR);
        mBufferAL[mWriteIndex] = std::tanh(monoIn + fbSigAR * fbA);
        mBufferAR[mWriteIndex] = std::tanh(fbSigAL * fbA);

        mBufferBL[mWriteIndex] = std::tanh(monoIn + fbSigBR * fbB);
        mBufferBR[mWriteIndex] = std::tanh(fbSigBL * fbB);
    } else {
        // Standard Dual Stereo Delay
        mBufferAL[mWriteIndex] = std::tanh(inL + fbSigAL * fbA);
        mBufferAR[mWriteIndex] = std::tanh(inR + fbSigAR * fbA);

        mBufferBL[mWriteIndex] = std::tanh(inL + fbSigBL * fbB);
        mBufferBR[mWriteIndex] = std::tanh(inR + fbSigBR * fbB);
    }

    mWriteIndex = (mWriteIndex + 1) % mBufferSize;

    // 7. Equal-power Stereo Panning for Delay A & B
    const float panAngleA = (panA + 1.0f) * 0.25f * 3.14159265f;
    const float gainAL = std::cos(panAngleA);
    const float gainAR = std::sin(panAngleA);

    const float panAngleB = (panB + 1.0f) * 0.25f * 3.14159265f;
    const float gainBL = std::cos(panAngleB);
    const float gainBR = std::sin(panAngleB);

    float wetL = (tapAL * gainAL * mixA) + (tapBL * gainBL * mixB);
    float wetR = (tapAR * gainAR * mixA) + (tapBR * gainBR * mixB);

    // 8. Only filter if explicitly set by user (never cut natural echo by default)
    if (mLastLowCutHz > 25.0f) {
        wetL = mLowCutL.process(wetL);
        wetR = mLowCutR.process(wetR);
    }
    if (mLastHighCutHz < 18500.0f) {
        wetL = mHighCutL.process(wetL);
        wetR = mHighCutR.process(wetR);
    }

    // 9. Mid/Side Stereo Width
    const float mid = 0.5f * (wetL + wetR);
    const float side = 0.5f * (wetL - wetR) * width;
    const float stereoWetL = mid + side;
    const float stereoWetR = mid - side;

    outL = inL + (stereoWetL * masterMix);
    outR = inR + (stereoWetR * masterMix);
}

} // namespace ddm
