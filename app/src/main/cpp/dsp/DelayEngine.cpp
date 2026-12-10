#include "DelayEngine.h"

namespace ddm {

namespace {
constexpr float kTwoPi = 6.28318530718f;
constexpr float kHalfPi = 1.57079632679f;
} // namespace

void DualDelayEngine::prepare(float sampleRate) {
    mSampleRate = std::max(sampleRate, 8000.0f);
    mBufferSize = static_cast<int>(std::ceil((kMaxDelayMs / 1000.0f) * mSampleRate)) + 16;

    mBufferAL.assign(mBufferSize, 0.0f);
    mBufferAR.assign(mBufferSize, 0.0f);
    mBufferBL.assign(mBufferSize, 0.0f);
    mBufferBR.assign(mBufferSize, 0.0f);
    mWriteIndex = 0;

    // ~45ms click-free equal-power crossfade increment (zero "tiu-tiu" pitch bending)
    mCrossfadeInc = 1.0f / std::max(1.0f, 0.045f * mSampleRate);

    // ~52Hz gentle sub-rumble cleaner inside feedback loop only
    mFbHpCoeff = 1.0f - std::exp(-kTwoPi * 52.0f / mSampleRate);

    const float initSamplesA = std::clamp((mParamsA.delayTimeMs / 1000.0f) * mSampleRate, 4.0f, static_cast<float>(mBufferSize - 8));
    mCurrentDelaySamplesA = initSamplesA;
    mNextDelaySamplesA = initSamplesA;
    mPendingDelaySamplesA = initSamplesA;
    mIsCrossfadingA = false;
    mCrossfadePosA = 0.0f;

    const float initSamplesB = std::clamp((mParamsB.delayTimeMs / 1000.0f) * mSampleRate, 4.0f, static_cast<float>(mBufferSize - 8));
    mCurrentDelaySamplesB = initSamplesB;
    mNextDelaySamplesB = initSamplesB;
    mPendingDelaySamplesB = initSamplesB;
    mIsCrossfadingB = false;
    mCrossfadePosB = 0.0f;

    mSendGateSmoother.prepare(mSampleRate, 25.0f);
    mSendGateSmoother.reset(mBypass ? 0.0f : 1.0f);

    mOrbitDepthSmoother.prepare(mSampleRate, 40.0f);
    mOrbitDepthSmoother.reset(mOrbitDepth);

    mFeedbackASmoother.prepare(mSampleRate, 25.0f);
    mFeedbackASmoother.reset(mParamsA.feedback);
    mMixASmoother.prepare(mSampleRate, 20.0f);
    mMixASmoother.reset(mParamsA.mix);
    mPanASmoother.prepare(mSampleRate, 25.0f);
    mPanASmoother.reset(mParamsA.pan);

    mFeedbackBSmoother.prepare(mSampleRate, 25.0f);
    mFeedbackBSmoother.reset(mParamsB.feedback);
    mMixBSmoother.prepare(mSampleRate, 20.0f);
    mMixBSmoother.reset(mParamsB.mix);
    mPanBSmoother.prepare(mSampleRate, 25.0f);
    mPanBSmoother.reset(mParamsB.pan);

    mMasterMixSmoother.prepare(mSampleRate, 20.0f);
    mMasterMixSmoother.reset(0.72f);
    mStereoWidthSmoother.prepare(mSampleRate, 30.0f);
    mStereoWidthSmoother.reset(1.18f);

    clear();
}

void DualDelayEngine::clear() {
    std::fill(mBufferAL.begin(), mBufferAL.end(), 0.0f);
    std::fill(mBufferAR.begin(), mBufferAR.end(), 0.0f);
    std::fill(mBufferBL.begin(), mBufferBL.end(), 0.0f);
    std::fill(mBufferBR.begin(), mBufferBR.end(), 0.0f);

    mFbLpStateAL = 0.0f;
    mFbLpStateAR = 0.0f;
    mFbLpStateBL = 0.0f;
    mFbLpStateBR = 0.0f;

    mFbHpStateAL = 0.0f;
    mFbHpStateAR = 0.0f;
    mFbHpStateBL = 0.0f;
    mFbHpStateBR = 0.0f;

    mDuckInputEnv = 0.0f;
    mDuckGainA = 1.0f;
    mDuckGainB = 1.0f;
}

void DualDelayEngine::setDelayAParams(const DelayChannelParams& params) {
    mParamsA = params;
    mParamsA.mode = std::clamp(params.mode, 0, 8);
    const float clampedMs = std::clamp(params.delayTimeMs, 1.0f, 3200.0f);
    mPendingDelaySamplesA = std::clamp(
        (clampedMs / 1000.0f) * mSampleRate,
        4.0f,
        static_cast<float>(std::max(16, mBufferSize - 8))
    );
    mFeedbackASmoother.setTarget(std::clamp(params.feedback, 0.0f, 0.96f));
    mMixASmoother.setTarget(params.enabled ? std::clamp(params.mix, 0.0f, 1.0f) : 0.0f);
    mPanASmoother.setTarget(std::clamp(params.pan, -1.0f, 1.0f));
}

void DualDelayEngine::setDelayBParams(const DelayChannelParams& params) {
    mParamsB = params;
    mParamsB.mode = std::clamp(params.mode, 0, 8);
    const float clampedMs = std::clamp(params.delayTimeMs, 1.0f, 3200.0f);
    mPendingDelaySamplesB = std::clamp(
        (clampedMs / 1000.0f) * mSampleRate,
        4.0f,
        static_cast<float>(std::max(16, mBufferSize - 8))
    );
    mFeedbackBSmoother.setTarget(std::clamp(params.feedback, 0.0f, 0.96f));
    mMixBSmoother.setTarget(params.enabled ? std::clamp(params.mix, 0.0f, 1.0f) : 0.0f);
    mPanBSmoother.setTarget(std::clamp(params.pan, -1.0f, 1.0f));
}

void DualDelayEngine::setGlobalParams(
    bool bypass,
    bool pingPong,
    bool holdLoop,
    float masterMix,
    float lowCutHz,
    float highCutHz,
    float stereoWidth,
    float orbitDepth
) {
    mBypass = bypass;
    mPingPong = pingPong;
    mHoldLoop = holdLoop;
    mLastLowCutHz = lowCutHz;
    mLastHighCutHz = highCutHz;
    mOrbitDepth = std::clamp(orbitDepth, 0.0f, 1.0f);

    mSendGateSmoother.setTarget(bypass ? 0.0f : 1.0f);
    mMasterMixSmoother.setTarget(std::clamp(masterMix, 0.0f, 1.0f));
    mStereoWidthSmoother.setTarget(std::clamp(stereoWidth, 0.0f, 1.5f));
    mOrbitDepthSmoother.setTarget(mOrbitDepth);
}

float DualDelayEngine::readHermite(const std::vector<float>& buffer, float delaySamples) const {
    const float maxDelay = static_cast<float>(mBufferSize - 4);
    const float d = std::clamp(delaySamples, 2.0f, maxDelay);

    float readPos = static_cast<float>(mWriteIndex) - d;
    if (readPos < 0.0f) {
        readPos += static_cast<float>(mBufferSize);
    }

    const int i1 = static_cast<int>(readPos);
    const float frac = readPos - static_cast<float>(i1);

    const int i0 = (i1 - 1 + mBufferSize) % mBufferSize;
    const int i2 = (i1 + 1) % mBufferSize;
    const int i3 = (i1 + 2) % mBufferSize;

    const float y0 = buffer[i0];
    const float y1 = buffer[i1];
    const float y2 = buffer[i2];
    const float y3 = buffer[i3];

    // 4-point Catmull-Rom / Hermite interpolation (ultra clean, zero aliasing)
    const float c0 = y1;
    const float c1 = 0.5f * (y2 - y0);
    const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
    const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);

    return ((c3 * frac + c2) * frac + c1) * frac + c0;
}

float DualDelayEngine::computeFeedbackToneCoeff(float tone, int mode) const {
    // Wide-open musical lowpass inside feedback loop ONLY (keeps original repeats clear & silky)
    float cutoffHz = 5500.0f + std::clamp(tone, 0.0f, 1.0f) * 11500.0f; // 5.5kHz .. 17kHz

    switch (mode) {
        case 4: // ANLG: warm silky vintage repeats
            cutoffHz = 2800.0f + std::clamp(tone, 0.0f, 1.0f) * 3200.0f;
            break;
        case 5: // TAPE: rich harmonic tape warmth
            cutoffHz = 3600.0f + std::clamp(tone, 0.0f, 1.0f) * 4200.0f;
            break;
        case 6: // MOD: smooth chorus shimmer
            cutoffHz = 6500.0f + std::clamp(tone, 0.0f, 1.0f) * 7500.0f;
            break;
        case 7: // WARM: velvety Pakistani Mehfil-e-Naat vocal warmth
            cutoffHz = 3800.0f + std::clamp(tone, 0.0f, 1.0f) * 4400.0f;
            break;
        default: // 50, 200, 800, 3.2s, DUCK: crisp authentic BOSS digital clarity
            break;
    }

    cutoffHz = std::clamp(cutoffHz, 1200.0f, mSampleRate * 0.44f);
    return 1.0f - std::exp(-kTwoPi * cutoffHz / mSampleRate);
}

float DualDelayEngine::shapeWajdFeedback(float rawFb) const {
    // Musical Naat feedback curve: rich, flowing repeats in the sweet spot without sudden runaway
    const float x = std::clamp(rawFb, 0.0f, 0.96f);
    const float shaped = 0.92f * std::pow(x, 0.78f);
    return std::clamp(shaped, 0.0f, 0.93f);
}

float DualDelayEngine::softSaturateFeedback(float x, int mode) const {
    // Gentle analog/tape saturation in feedback loop so repeats stay melodic and never clip harshly
    const float drive = (mode == 4 || mode == 5) ? 1.25f : (mode == 7 ? 1.12f : 1.02f);
    const float driven = x * drive;
    if (std::fabs(driven) > 0.75f) {
        return std::tanh(driven) / std::tanh(drive);
    }
    return x;
}

void DualDelayEngine::processSample(float inL, float inR, float& outL, float& outR) {
    if (mBufferSize <= 16) {
        outL = inL;
        outR = inR;
        return;
    }

    // Smoothly ramp send gate for click-free Bypass Tails (echoes finish decaying naturally)
    const float sendGate = mSendGateSmoother.process();
    const float masterMix = mMasterMixSmoother.process();
    const float stereoWidth = mStereoWidthSmoother.process();
    const float orbitDepth = mOrbitDepthSmoother.process();

    // Advance slow, ultra-smooth LFO phases (zero pitch wobble, pure stereo beauty)
    mOrbitPhaseA += (kTwoPi * 0.27f) / mSampleRate; // Majestic ~3.7s circular stereo orbit
    if (mOrbitPhaseA >= kTwoPi) mOrbitPhaseA -= kTwoPi;

    mOrbitPhaseB -= (kTwoPi * 0.21f) / mSampleRate; // Counter-rotating 3D orbit for Dual Echo
    if (mOrbitPhaseB < 0.0f) mOrbitPhaseB += kTwoPi;

    mSwirlPhase += (kTwoPi * 0.42f) / mSampleRate;  // Subtle quadrature air swirl
    if (mSwirlPhase >= kTwoPi) mSwirlPhase -= kTwoPi;

    mModPhase += (kTwoPi * 0.62f) / mSampleRate;    // BOSS MOD stereo chorus LFO
    if (mModPhase >= kTwoPi) mModPhase -= kTwoPi;

    mTapePhase += (kTwoPi * 0.48f) / mSampleRate;   // Subtle TAPE wow/flutter LFO
    if (mTapePhase >= kTwoPi) mTapePhase -= kTwoPi;

    // Input envelope for Mode 8 (DUCK) ONLY
    const float inputMag = std::max(std::fabs(inL), std::fabs(inR));
    const float envAttack = 1.0f - std::exp(-1.0f / (0.015f * mSampleRate));
    const float envRelease = 1.0f - std::exp(-1.0f / (0.240f * mSampleRate));
    if (inputMag > mDuckInputEnv) {
        mDuckInputEnv += envAttack * (inputMag - mDuckInputEnv);
    } else {
        mDuckInputEnv += envRelease * (inputMag - mDuckInputEnv);
    }

    // Compute smooth Auto-Ducking target gain (1.0 for all modes 0..7; ducks ONLY in mode 8 = DUCK)
    const float duckThresh = 0.035f;
    const float duckExcess = std::max(0.0f, mDuckInputEnv - duckThresh);
    const float duckTargetRaw = std::clamp(1.0f / (1.0f + duckExcess * 11.0f), 0.26f, 1.0f);

    const float targetDuckA = (mParamsA.mode == 8) ? duckTargetRaw : 1.0f;
    const float targetDuckB = (mParamsB.mode == 8) ? duckTargetRaw : 1.0f;
    const float duckSmoothA = (targetDuckA < mDuckGainA) ? envAttack : envRelease;
    const float duckSmoothB = (targetDuckB < mDuckGainB) ? envAttack : envRelease;
    mDuckGainA += duckSmoothA * (targetDuckA - mDuckGainA);
    mDuckGainB += duckSmoothB * (targetDuckB - mDuckGainB);

    // =========================================================================
    // ECHO 1 (DELAY A) — Dual-Head Crossfade (Zero "Tiu-Tiu") + 9 Modes + Orbit
    // =========================================================================
    if (!mIsCrossfadingA && std::fabs(mPendingDelaySamplesA - mCurrentDelaySamplesA) > 1.0f) {
        mNextDelaySamplesA = mPendingDelaySamplesA;
        mIsCrossfadingA = true;
        mCrossfadePosA = 0.0f;
    }

    float modOffsetAL = 0.0f;
    float modOffsetAR = 0.0f;
    if (mParamsA.mode == 6) { // MOD: lush stereo quadrature chorus shimmer
        const float depthSamples = 0.00095f * mSampleRate; // +/- 0.95ms musical shimmer
        modOffsetAL = std::sin(mModPhase) * depthSamples;
        modOffsetAR = std::cos(mModPhase) * depthSamples;
    } else if (mParamsA.mode == 5) { // TAPE: very subtle silky tape warmth movement
        const float depthSamples = 0.00030f * mSampleRate;
        modOffsetAL = std::sin(mTapePhase) * depthSamples;
        modOffsetAR = std::sin(mTapePhase + 0.7f) * depthSamples;
    } else if (mPingPong) { // Subtle quadrature stereo swirl for floating Owais-style feel
        const float swirlSamples = 0.00022f * mSampleRate * orbitDepth;
        modOffsetAL = std::sin(mSwirlPhase) * swirlSamples;
        modOffsetAR = std::cos(mSwirlPhase) * swirlSamples;
    }

    float tapAL = 0.0f;
    float tapAR = 0.0f;
    float activeDelayA = mCurrentDelaySamplesA;

    if (mIsCrossfadingA) {
        const float g1 = std::cos(mCrossfadePosA * kHalfPi);
        const float g2 = std::sin(mCrossfadePosA * kHalfPi);

        const float oldL = readHermite(mBufferAL, mCurrentDelaySamplesA + modOffsetAL);
        const float oldR = readHermite(mBufferAR, mCurrentDelaySamplesA + modOffsetAR);
        const float newL = readHermite(mBufferAL, mNextDelaySamplesA + modOffsetAL);
        const float newR = readHermite(mBufferAR, mNextDelaySamplesA + modOffsetAR);

        tapAL = oldL * g1 + newL * g2;
        tapAR = oldR * g1 + newR * g2;
        activeDelayA = mNextDelaySamplesA;

        mCrossfadePosA += mCrossfadeInc;
        if (mCrossfadePosA >= 1.0f) {
            mCurrentDelaySamplesA = mNextDelaySamplesA;
            mIsCrossfadingA = false;
            mCrossfadePosA = 0.0f;
        }
    } else {
        tapAL = readHermite(mBufferAL, mCurrentDelaySamplesA + modOffsetAL);
        tapAR = readHermite(mBufferAR, mCurrentDelaySamplesA + modOffsetAR);
    }

    // Secondary harmonic dotted layer (0.75x) for continuous, gap-free Pakistani Naat flow
    float layerAL = 0.0f;
    float layerAR = 0.0f;
    if (activeDelayA > (0.075f * mSampleRate)) {
        const float dottedDelay = activeDelayA * 0.75f;
        layerAL = readHermite(mBufferAL, dottedDelay);
        layerAR = readHermite(mBufferAR, dottedDelay);
    }

    // Smooth feedback tone & gentle sub-rumble cleaning
    const float fbLpCoeffA = computeFeedbackToneCoeff(mParamsA.tone, mParamsA.mode);
    mFbLpStateAL += fbLpCoeffA * (tapAL - mFbLpStateAL);
    mFbLpStateAR += fbLpCoeffA * (tapAR - mFbLpStateAR);

    mFbHpStateAL += mFbHpCoeff * (mFbLpStateAL - mFbHpStateAL);
    mFbHpStateAR += mFbHpCoeff * (mFbLpStateAR - mFbHpStateAR);
    const float cleanFbAL = softSaturateFeedback(mFbLpStateAL - mFbHpStateAL, mParamsA.mode);
    const float cleanFbAR = softSaturateFeedback(mFbLpStateAR - mFbHpStateAR, mParamsA.mode);

    const float rawFbA = mFeedbackASmoother.process();
    const float fbGainA = mHoldLoop ? 0.985f : shapeWajdFeedback(rawFbA);
    const float writeInputScale = mHoldLoop ? 0.0f : sendGate;

    const float monoIn = 0.5f * (inL + inR);
    float writeAL = 0.0f;
    float writeAR = 0.0f;

    if (mPingPong) {
        // Owais-style Circular Stereo Orbit Ping-Pong:
        // Smooth rotating injection + cross-channel bounce + velvet warmth bridge (no harsh gaps)
        const float orbitSin = std::sin(mOrbitPhaseA) * orbitDepth;
        const float injectL = 0.5f * (1.0f + 0.78f * orbitSin);
        const float injectR = 0.5f * (1.0f - 0.78f * orbitSin);

        const float crossL = 0.78f * cleanFbAR + 0.22f * cleanFbAL;
        const float crossR = 0.78f * cleanFbAL + 0.22f * cleanFbAR;

        writeAL = (monoIn * injectL * 1.35f) * writeInputScale + crossL * fbGainA;
        writeAR = (monoIn * injectR * 1.35f) * writeInputScale + crossR * fbGainA;
    } else {
        writeAL = inL * writeInputScale + (0.86f * cleanFbAL + 0.14f * cleanFbAR) * fbGainA;
        writeAR = inR * writeInputScale + (0.86f * cleanFbAR + 0.14f * cleanFbAL) * fbGainA;
    }

    mBufferAL[mWriteIndex] = std::clamp(writeAL, -1.8f, 1.8f);
    mBufferAR[mWriteIndex] = std::clamp(writeAR, -1.8f, 1.8f);

    // Combine primary repeat + flowing harmonic opposite-side layer
    const float layerBlendA = (mParamsA.mode == 7 || mParamsA.mode == 6) ? 0.26f : 0.20f;
    float wetAL = tapAL + layerAR * layerBlendA;
    float wetAR = tapAR + layerAL * layerBlendA;

    // Apply circular stereo orbit glide to wet echo output when Ping-Pong is ON
    if (mPingPong) {
        const float glide = std::sin(mOrbitPhaseA) * 0.45f * orbitDepth;
        const float panL = std::sqrt(std::clamp(0.5f - glide, 0.12f, 0.88f)) * 1.4142135f;
        const float panR = std::sqrt(std::clamp(0.5f + glide, 0.12f, 0.88f)) * 1.4142135f;
        wetAL *= panL;
        wetAR *= panR;
    }

    const float mixA = mMixASmoother.process() * mDuckGainA;
    const float panA = mPanASmoother.process();
    const float panAL = std::cos((panA + 1.0f) * 0.25f * 3.14159265f) * 1.4142135f;
    const float panAR = std::sin((panA + 1.0f) * 0.25f * 3.14159265f) * 1.4142135f;
    wetAL *= mixA * panAL;
    wetAR *= mixA * panAR;

    // =========================================================================
    // ECHO 2 (DELAY B — Dual Echo 2nd Row) — Independent 9 Modes + 3D Counter-Orbit
    // =========================================================================
    const float mixB = mMixBSmoother.process() * mDuckGainB;
    float wetBL = 0.0f;
    float wetBR = 0.0f;

    if (mParamsB.enabled || mixB > 0.0005f) {
        if (!mIsCrossfadingB && std::fabs(mPendingDelaySamplesB - mCurrentDelaySamplesB) > 1.0f) {
            mNextDelaySamplesB = mPendingDelaySamplesB;
            mIsCrossfadingB = true;
            mCrossfadePosB = 0.0f;
        }

        float modOffsetBL = 0.0f;
        float modOffsetBR = 0.0f;
        if (mParamsB.mode == 6) {
            const float depthSamples = 0.00105f * mSampleRate;
            modOffsetBL = std::cos(mModPhase * 1.13f) * depthSamples;
            modOffsetBR = -std::sin(mModPhase * 1.13f) * depthSamples;
        } else if (mParamsB.mode == 5) {
            const float depthSamples = 0.00032f * mSampleRate;
            modOffsetBL = std::cos(mTapePhase * 0.91f) * depthSamples;
            modOffsetBR = std::sin(mTapePhase * 0.91f) * depthSamples;
        }

        float tapBL = 0.0f;
        float tapBR = 0.0f;
        float activeDelayB = mCurrentDelaySamplesB;

        if (mIsCrossfadingB) {
            const float g1 = std::cos(mCrossfadePosB * kHalfPi);
            const float g2 = std::sin(mCrossfadePosB * kHalfPi);

            const float oldL = readHermite(mBufferBL, mCurrentDelaySamplesB + modOffsetBL);
            const float oldR = readHermite(mBufferBR, mCurrentDelaySamplesB + modOffsetBR);
            const float newL = readHermite(mBufferBL, mNextDelaySamplesB + modOffsetBL);
            const float newR = readHermite(mBufferBR, mNextDelaySamplesB + modOffsetBR);

            tapBL = oldL * g1 + newL * g2;
            tapBR = oldR * g1 + newR * g2;
            activeDelayB = mNextDelaySamplesB;

            mCrossfadePosB += mCrossfadeInc;
            if (mCrossfadePosB >= 1.0f) {
                mCurrentDelaySamplesB = mNextDelaySamplesB;
                mIsCrossfadingB = false;
                mCrossfadePosB = 0.0f;
            }
        } else {
            tapBL = readHermite(mBufferBL, mCurrentDelaySamplesB + modOffsetBL);
            tapBR = readHermite(mBufferBR, mCurrentDelaySamplesB + modOffsetBR);
        }

        float layerBL = 0.0f;
        float layerBR = 0.0f;
        if (activeDelayB > (0.075f * mSampleRate)) {
            const float dottedDelayB = activeDelayB * 0.75f;
            layerBL = readHermite(mBufferBL, dottedDelayB);
            layerBR = readHermite(mBufferBR, dottedDelayB);
        }

        const float fbLpCoeffB = computeFeedbackToneCoeff(mParamsB.tone, mParamsB.mode);
        mFbLpStateBL += fbLpCoeffB * (tapBL - mFbLpStateBL);
        mFbLpStateBR += fbLpCoeffB * (tapBR - mFbLpStateBR);

        mFbHpStateBL += mFbHpCoeff * (mFbLpStateBL - mFbHpStateBL);
        mFbHpStateBR += mFbHpCoeff * (mFbLpStateBR - mFbHpStateBR);
        const float cleanFbBL = softSaturateFeedback(mFbLpStateBL - mFbHpStateBL, mParamsB.mode);
        const float cleanFbBR = softSaturateFeedback(mFbLpStateBR - mFbHpStateBR, mParamsB.mode);

        const float rawFbB = mFeedbackBSmoother.process();
        const float fbGainB = mHoldLoop ? 0.985f : shapeWajdFeedback(rawFbB);

        float writeBL = 0.0f;
        float writeBR = 0.0f;

        if (mPingPong) {
            // Opposite-direction 3D orbit for rich Dual Echo Mehfil width
            const float orbitSinB = std::sin(mOrbitPhaseB) * orbitDepth;
            const float injectBL = 0.5f * (1.0f - 0.80f * orbitSinB);
            const float injectBR = 0.5f * (1.0f + 0.80f * orbitSinB);

            const float crossBL = 0.80f * cleanFbBR + 0.20f * cleanFbBL;
            const float crossBR = 0.80f * cleanFbBL + 0.20f * cleanFbBR;

            writeBL = (monoIn * injectBL * 1.35f) * writeInputScale + crossBL * fbGainB;
            writeBR = (monoIn * injectBR * 1.35f) * writeInputScale + crossBR * fbGainB;
        } else {
            // Subtle opposite stereo tilt when Dual Echo is active without Ping-Pong
            writeBL = (inL * 0.85f) * writeInputScale + (0.85f * cleanFbBL + 0.15f * cleanFbBR) * fbGainB;
            writeBR = (inR * 1.10f) * writeInputScale + (0.85f * cleanFbBR + 0.15f * cleanFbBL) * fbGainB;
        }

        mBufferBL[mWriteIndex] = std::clamp(writeBL, -1.8f, 1.8f);
        mBufferBR[mWriteIndex] = std::clamp(writeBR, -1.8f, 1.8f);

        wetBL = tapBL + layerBR * 0.18f;
        wetBR = tapBR + layerBL * 0.18f;

        if (mPingPong) {
            const float glideB = std::sin(mOrbitPhaseB) * 0.45f * orbitDepth;
            const float panBL = std::sqrt(std::clamp(0.5f + glideB, 0.12f, 0.88f)) * 1.4142135f;
            const float panBR = std::sqrt(std::clamp(0.5f - glideB, 0.12f, 0.88f)) * 1.4142135f;
            wetBL *= panBL;
            wetBR *= panBR;
        }

        const float panB = mPanBSmoother.process();
        const float panBL = std::cos((panB + 1.0f) * 0.25f * 3.14159265f) * 1.4142135f;
        const float panBR = std::sin((panB + 1.0f) * 0.25f * 3.14159265f) * 1.4142135f;
        wetBL *= mixB * panBL;
        wetBR *= mixB * panBR;
    } else {
        mBufferBL[mWriteIndex] = 0.0f;
        mBufferBR[mWriteIndex] = 0.0f;
    }

    // Advance circular write index
    mWriteIndex = (mWriteIndex + 1) % mBufferSize;

    // Combine Dual Echo wet layers with Mid-Side Stereo Width (Center vocal stays strong, echo wraps around)
    float totalWetL = wetAL + wetBL;
    float totalWetR = wetAR + wetBR;

    const float mid = 0.5f * (totalWetL + totalWetR);
    const float side = 0.5f * (totalWetL - totalWetR) * stereoWidth;
    totalWetL = mid + side;
    totalWetR = mid - side;

    // Dry vocal stays 100% full, clear, and centered; wet echo blends cleanly on top
    const float wetLevel = masterMix * 1.10f;
    outL = inL + totalWetL * wetLevel;
    outR = inR + totalWetR * wetLevel;
}

} // namespace ddm
