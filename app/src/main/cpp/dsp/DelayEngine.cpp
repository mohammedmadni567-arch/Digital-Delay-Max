#include "DelayEngine.h"
#include <algorithm>
#include <cmath>

namespace ddm {

namespace {
constexpr float kTwoPi = 6.28318530718f;
constexpr float kHalfPi = 1.57079632679f;

inline float sanitize(float x) {
    if (!std::isfinite(x) || std::fabs(x) < 1e-20f) {
        return 0.0f;
    }
    return x;
}

// Transparent unity ceiling inside feedback loop (zero harsh buzz or runaway ringing)
inline float cleanFeedbackGuard(float x) {
    x = sanitize(x);
    const float ax = std::fabs(x);
    if (ax <= 0.86f) return x;
    const float excess = ax - 0.86f;
    const float out = 0.86f + 0.12f * std::tanh(excess * 4.5f);
    return (x >= 0.0f) ? out : -out;
}

// Clean 2nd-order peaking EQ applied strictly OUTSIDE the feedback loop
// Keeps every repeated word crisp & intelligible with zero resonance buildup
struct DelayToneBiquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void reset() {
        z1 = 0.0f;
        z2 = 0.0f;
    }

    void setPeaking(float sampleRate, float freqHz, float q, float gainDb) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 60.0f, sr * 0.42f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(0.2f, q));

        const float a0 = 1.0f + alpha / A;
        b0 = (1.0f + alpha * A) / a0;
        b1 = (-2.0f * cosW) / a0;
        b2 = (1.0f - alpha * A) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha / A) / a0;
    }

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitize(y);
    }
};

struct DelayWetClarity {
    DelayToneBiquad boxCleanL, boxCleanR;
    DelayToneBiquad wordCrispL, wordCrispR;

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);
        boxCleanL.reset(); boxCleanR.reset();
        wordCrispL.reset(); wordCrispR.reset();

        // Clears boxy clutter on repeats so echoed Naat words stay crystal clear & distinct
        boxCleanL.setPeaking(sr, 420.0f, 1.05f, -1.4f);
        boxCleanR.setPeaking(sr, 420.0f, 1.05f, -1.4f);
        wordCrispL.setPeaking(sr, 3100.0f, 0.95f, 1.8f);
        wordCrispR.setPeaking(sr, 3100.0f, 0.95f, 1.8f);
    }

    void reset() {
        boxCleanL.reset(); boxCleanR.reset();
        wordCrispL.reset(); wordCrispR.reset();
    }

    inline void process(float& l, float& r) {
        l = wordCrispL.process(boxCleanL.process(l));
        r = wordCrispR.process(boxCleanR.process(r));
    }
};

DelayWetClarity gDelayClarity;
} // namespace

void DualDelayEngine::prepare(float sampleRate) {
    mSampleRate = std::max(sampleRate, 8000.0f);
    mBufferSize = static_cast<int>(std::ceil((kMaxDelayMs / 1000.0f) * mSampleRate)) + 16;

    mBufferAL.assign(mBufferSize, 0.0f);
    mBufferAR.assign(mBufferSize, 0.0f);
    mBufferBL.assign(mBufferSize, 0.0f);
    mBufferBR.assign(mBufferSize, 0.0f);
    mWriteIndex = 0;

    // 40ms click-free equal-power crossfade when turning TIME knob
    mCrossfadeInc = 1.0f / std::max(1.0f, 0.040f * mSampleRate);

    // Crisp 210 Hz low-cut on repeats ONLY:
    // Keeps feedback super clean and understandable behind the fuller lead vocal
    mFbHpCoeff = 1.0f - std::exp(-kTwoPi * 210.0f / mSampleRate);

    gDelayClarity.prepare(mSampleRate);

    const float initSamplesA = std::clamp(
        (mParamsA.delayTimeMs / 1000.0f) * mSampleRate,
        4.0f,
        static_cast<float>(mBufferSize - 8)
    );
    mCurrentDelaySamplesA = initSamplesA;
    mNextDelaySamplesA = initSamplesA;
    mPendingDelaySamplesA = initSamplesA;
    mIsCrossfadingA = false;
    mCrossfadePosA = 0.0f;

    const float initSamplesB = std::clamp(
        (mParamsB.delayTimeMs / 1000.0f) * mSampleRate,
        4.0f,
        static_cast<float>(mBufferSize - 8)
    );
    mCurrentDelaySamplesB = initSamplesB;
    mNextDelaySamplesB = initSamplesB;
    mPendingDelaySamplesB = initSamplesB;
    mIsCrossfadingB = false;
    mCrossfadePosB = 0.0f;

    mSendGateSmoother.prepare(mSampleRate, 20.0f);
    mSendGateSmoother.reset(mBypass ? 0.0f : 1.0f);

    mOrbitDepthSmoother.prepare(mSampleRate, 35.0f);
    mOrbitDepthSmoother.reset(mOrbitDepth);

    mFeedbackASmoother.prepare(mSampleRate, 20.0f);
    mFeedbackASmoother.reset(mParamsA.feedback);
    mMixASmoother.prepare(mSampleRate, 18.0f);
    mMixASmoother.reset(mParamsA.mix);
    mPanASmoother.prepare(mSampleRate, 20.0f);
    mPanASmoother.reset(mParamsA.pan);

    mFeedbackBSmoother.prepare(mSampleRate, 20.0f);
    mFeedbackBSmoother.reset(mParamsB.feedback);
    mMixBSmoother.prepare(mSampleRate, 18.0f);
    mMixBSmoother.reset(mParamsB.mix);
    mPanBSmoother.prepare(mSampleRate, 20.0f);
    mPanBSmoother.reset(mParamsB.pan);

    mMasterMixSmoother.prepare(mSampleRate, 18.0f);
    mMasterMixSmoother.reset(0.52f);
    mStereoWidthSmoother.prepare(mSampleRate, 25.0f);
    mStereoWidthSmoother.reset(1.0f);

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

    gDelayClarity.reset();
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
    mStereoWidthSmoother.setTarget(std::clamp(stereoWidth, 0.0f, 1.15f));
    mOrbitDepthSmoother.setTarget(mOrbitDepth);
}

float DualDelayEngine::readHermite(const std::vector<float>& buffer, float delaySamples) const {
    const int size = static_cast<int>(buffer.size());
    if (size <= 8 || !std::isfinite(delaySamples)) {
        return 0.0f;
    }

    const float maxDelay = static_cast<float>(size - 4);
    const float d = std::clamp(delaySamples, 2.0f, maxDelay);

    double readPos = static_cast<double>(mWriteIndex) - static_cast<double>(d);
    while (readPos < 0.0) {
        readPos += static_cast<double>(size);
    }
    while (readPos >= static_cast<double>(size)) {
        readPos -= static_cast<double>(size);
    }

    const int i1 = static_cast<int>(readPos) % size;
    const float frac = static_cast<float>(readPos - std::floor(readPos));

    const int i0 = (i1 - 1 + size) % size;
    const int i2 = (i1 + 1) % size;
    const int i3 = (i1 + 2) % size;

    const float y0 = buffer[i0];
    const float y1 = buffer[i1];
    const float y2 = buffer[i2];
    const float y3 = buffer[i3];

    const float c0 = y1;
    const float c1 = 0.5f * (y2 - y0);
    const float c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3;
    const float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);

    const float out = ((c3 * frac + c2) * frac + c1) * frac + c0;
    return std::isfinite(out) ? out : 0.0f;
}

float DualDelayEngine::computeFeedbackToneCoeff(float tone, int mode) const {
    const float t = std::clamp(tone, 0.0f, 1.0f);
    // Crisp, intelligible BOSS DD digital repeat band (~6.6k - 9.2kHz):
    // Keeps echoed words razor clear while stopping >9.5 kHz hiss accumulation
    float cutoffHz = 6600.0f + t * 2600.0f;

    switch (mode) {
        case 4: // ANLG — Warm analog decay
            cutoffHz = 2500.0f + t * 1800.0f;
            break;
        case 5: // TAPE — Warm Space Echo tape decay
            cutoffHz = 3300.0f + t * 2200.0f;
            break;
        case 6: // MOD — Clean modulated stereo shimmer
            cutoffHz = 6400.0f + t * 2600.0f;
            break;
        case 7: // WARM — Smooth Naat Mehfil warmth
            cutoffHz = 4500.0f + t * 2400.0f;
            break;
        case 8: // DUCK — Crisp studio auto-ducking
            cutoffHz = 7000.0f + t * 2400.0f;
            break;
        default:
            break;
    }

    cutoffHz = std::clamp(cutoffHz, 1400.0f, mSampleRate * 0.42f);
    return 1.0f - std::exp(-kTwoPi * cutoffHz / mSampleRate);
}

float DualDelayEngine::shapeWajdFeedback(float rawFb) const {
    // Musical, clearly audible step-down repeat curve (smooth decay, zero sudden howling)
    const float x = std::clamp(rawFb, 0.0f, 0.96f);
    if (x <= 0.002f) return 0.0f;
    const float shaped = 0.87f * std::pow(x, 0.63f);
    return std::clamp(shaped, 0.0f, 0.86f);
}

float DualDelayEngine::softSaturateFeedback(float x, int mode) const {
    (void)mode;
    return cleanFeedbackGuard(x);
}

void DualDelayEngine::processSample(float inL, float inR, float& outL, float& outR) {
    if (mBufferSize <= 16 || static_cast<int>(mBufferAL.size()) < mBufferSize) {
        outL = inL;
        outR = inR;
        return;
    }

    const float sendGate = mSendGateSmoother.process();
    const float masterMix = mMasterMixSmoother.process();
    const float stereoWidth = mStereoWidthSmoother.process();
    const float orbitDepth = mOrbitDepthSmoother.process();

    // Gentle stereo chorus ONLY used in MOD (mode 6)
    mModPhase += (kTwoPi * 0.56f) / mSampleRate;
    if (mModPhase >= kTwoPi) mModPhase -= kTwoPi;

    // Auto-Ducking envelope (ONLY active in Mode 8 = DUCK; 100% static in modes 0-7)
    const float inputMag = std::max(std::fabs(inL), std::fabs(inR));
    const float envAtk = 1.0f - std::exp(-1.0f / (0.014f * mSampleRate));
    const float envRel = 1.0f - std::exp(-1.0f / (0.240f * mSampleRate));
    if (inputMag > mDuckInputEnv) {
        mDuckInputEnv += envAtk * (inputMag - mDuckInputEnv);
    } else {
        mDuckInputEnv += envRel * (inputMag - mDuckInputEnv);
    }

    const float duckThresh = 0.035f;
    const float duckExcess = std::max(0.0f, mDuckInputEnv - duckThresh);
    const float duckTarget = std::clamp(1.0f / (1.0f + duckExcess * 12.0f), 0.26f, 1.0f);

    const float targetDuckA = (mParamsA.mode == 8) ? duckTarget : 1.0f;
    const float targetDuckB = (mParamsB.mode == 8) ? duckTarget : 1.0f;
    mDuckGainA += ((targetDuckA < mDuckGainA) ? envAtk : envRel) * (targetDuckA - mDuckGainA);
    mDuckGainB += ((targetDuckB < mDuckGainB) ? envAtk : envRel) * (targetDuckB - mDuckGainB);

    const float monoIn = 0.5f * (inL + inR);
    const float writeInputScale = mHoldLoop ? 0.0f : sendGate;

    // True discrete Ping-Pong separation controlled by Ping-Pong L <-> R Separation slider:
    // 100% slider -> pure hard L -> R -> L -> R bounce (never collapses to mono!)
    const float ppCrossBleed = 0.34f * (1.0f - std::pow(std::clamp(orbitDepth, 0.0f, 1.0f), 0.70f));
    const float ppKeepGain = 1.0f - ppCrossBleed;

    // =========================================================================
    // ECHO 1 (DELAY A) — Crystal-Clear Repeats + Crisp Alternating L -> R Ping-Pong
    // =========================================================================
    if (!mIsCrossfadingA && std::fabs(mPendingDelaySamplesA - mCurrentDelaySamplesA) > 1.0f) {
        mNextDelaySamplesA = mPendingDelaySamplesA;
        mIsCrossfadingA = true;
        mCrossfadePosA = 0.0f;
    }

    float modOffsetAL = 0.0f;
    float modOffsetAR = 0.0f;
    if (mParamsA.mode == 6) {
        const float depthSamples = 0.00090f * mSampleRate;
        modOffsetAL = std::sin(mModPhase) * depthSamples;
        modOffsetAR = std::cos(mModPhase) * depthSamples;
    }

    float tapAL = 0.0f;
    float tapAR = 0.0f;

    if (mIsCrossfadingA) {
        const float g1 = std::cos(mCrossfadePosA * kHalfPi);
        const float g2 = std::sin(mCrossfadePosA * kHalfPi);

        const float oldL = readHermite(mBufferAL, mCurrentDelaySamplesA + modOffsetAL);
        const float oldR = readHermite(mBufferAR, mCurrentDelaySamplesA + modOffsetAR);
        const float newL = readHermite(mBufferAL, mNextDelaySamplesA + modOffsetAL);
        const float newR = readHermite(mBufferAR, mNextDelaySamplesA + modOffsetAR);

        tapAL = oldL * g1 + newL * g2;
        tapAR = oldR * g1 + newR * g2;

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

    // Clean repeat conditioning: hiss-free HF tone + 210 Hz clean low-cut
    const float fbLpCoeffA = computeFeedbackToneCoeff(mParamsA.tone, mParamsA.mode);
    mFbLpStateAL += fbLpCoeffA * (tapAL - mFbLpStateAL);
    mFbLpStateAR += fbLpCoeffA * (tapAR - mFbLpStateAR);

    mFbHpStateAL += mFbHpCoeff * (mFbLpStateAL - mFbHpStateAL);
    mFbHpStateAR += mFbHpCoeff * (mFbLpStateAR - mFbHpStateAR);
    const float crispRepeatAL = sanitize(mFbLpStateAL - mFbHpStateAL);
    const float crispRepeatAR = sanitize(mFbLpStateAR - mFbHpStateAR);

    const float cleanFbAL = softSaturateFeedback(crispRepeatAL, mParamsA.mode);
    const float cleanFbAR = softSaturateFeedback(crispRepeatAR, mParamsA.mode);

    const float rawFbA = mFeedbackASmoother.process();
    const float fbGainA = mHoldLoop ? 0.985f : shapeWajdFeedback(rawFbA);

    float writeAL = 0.0f;
    float writeAR = 0.0f;

    if (mPingPong) {
        // Discrete alternating stereo bounce: Tap 1 LEFT -> Tap 2 RIGHT -> Tap 3 LEFT -> Tap 4 RIGHT
        writeAL = monoIn * writeInputScale + cleanFbAR * fbGainA;
        writeAR = cleanFbAL * fbGainA;
    } else {
        writeAL = monoIn * writeInputScale + cleanFbAL * fbGainA;
        writeAR = monoIn * writeInputScale + cleanFbAR * fbGainA;
    }

    mBufferAL[mWriteIndex] = std::isfinite(writeAL) ? std::clamp(writeAL, -1.6f, 1.6f) : 0.0f;
    mBufferAR[mWriteIndex] = std::isfinite(writeAR) ? std::clamp(writeAR, -1.6f, 1.6f) : 0.0f;

    float wetAL = crispRepeatAL;
    float wetAR = crispRepeatAR;

    if (mPingPong) {
        // Pure discrete Left <-> Right separation (never smears into mono!)
        const float sepL = wetAL * ppKeepGain + wetAR * ppCrossBleed;
        const float sepR = wetAR * ppKeepGain + wetAL * ppCrossBleed;
        wetAL = sepL;
        wetAR = sepR;
    }

    const float mixA = mMixASmoother.process() * mDuckGainA;
    const float panA = mPanASmoother.process();
    const float panAL = std::cos((panA + 1.0f) * 0.25f * 3.14159265f) * 1.4142135f;
    const float panAR = std::sin((panA + 1.0f) * 0.25f * 3.14159265f) * 1.4142135f;
    wetAL *= mixA * panAL;
    wetAR *= mixA * panAR;

    // =========================================================================
    // ECHO 2 (DELAY B — Dual Echo 2nd Row) — Counter-Alternating R -> L Bounce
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
            const float depthSamples = 0.00100f * mSampleRate;
            modOffsetBL = std::cos(mModPhase * 1.07f) * depthSamples;
            modOffsetBR = -std::sin(mModPhase * 1.07f) * depthSamples;
        }

        float tapBL = 0.0f;
        float tapBR = 0.0f;

        if (mIsCrossfadingB) {
            const float g1 = std::cos(mCrossfadePosB * kHalfPi);
            const float g2 = std::sin(mCrossfadePosB * kHalfPi);

            const float oldL = readHermite(mBufferBL, mCurrentDelaySamplesB + modOffsetBL);
            const float oldR = readHermite(mBufferBR, mCurrentDelaySamplesB + modOffsetBR);
            const float newL = readHermite(mBufferBL, mNextDelaySamplesB + modOffsetBL);
            const float newR = readHermite(mBufferBR, mNextDelaySamplesB + modOffsetBR);

            tapBL = oldL * g1 + newL * g2;
            tapBR = oldR * g1 + newR * g2;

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

        const float fbLpCoeffB = computeFeedbackToneCoeff(mParamsB.tone, mParamsB.mode);
        mFbLpStateBL += fbLpCoeffB * (tapBL - mFbLpStateBL);
        mFbLpStateBR += fbLpCoeffB * (tapBR - mFbLpStateBR);

        mFbHpStateBL += mFbHpCoeff * (mFbLpStateBL - mFbHpStateBL);
        mFbHpStateBR += mFbHpCoeff * (mFbLpStateBR - mFbHpStateBR);
        const float crispRepeatBL = sanitize(mFbLpStateBL - mFbHpStateBL);
        const float crispRepeatBR = sanitize(mFbLpStateBR - mFbHpStateBR);

        const float cleanFbBL = softSaturateFeedback(crispRepeatBL, mParamsB.mode);
        const float cleanFbBR = softSaturateFeedback(crispRepeatBR, mParamsB.mode);

        const float rawFbB = mFeedbackBSmoother.process();
        const float fbGainB = mHoldLoop ? 0.985f : shapeWajdFeedback(rawFbB);

        float writeBL = 0.0f;
        float writeBR = 0.0f;

        if (mPingPong) {
            // Counter-alternating bounce: Tap 1 RIGHT -> Tap 2 LEFT -> Tap 3 RIGHT
            writeBR = monoIn * writeInputScale + cleanFbBL * fbGainB;
            writeBL = cleanFbBR * fbGainB;
        } else {
            writeBL = monoIn * writeInputScale + cleanFbBL * fbGainB;
            writeBR = monoIn * writeInputScale + cleanFbBR * fbGainB;
        }

        mBufferBL[mWriteIndex] = std::isfinite(writeBL) ? std::clamp(writeBL, -1.6f, 1.6f) : 0.0f;
        mBufferBR[mWriteIndex] = std::isfinite(writeBR) ? std::clamp(writeBR, -1.6f, 1.6f) : 0.0f;

        wetBL = crispRepeatBL;
        wetBR = crispRepeatBR;

        if (mPingPong) {
            const float sepBL = wetBL * ppKeepGain + wetBR * ppCrossBleed;
            const float sepBR = wetBR * ppKeepGain + wetBL * ppCrossBleed;
            wetBL = sepBL;
            wetBR = sepBR;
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

    mWriteIndex = (mWriteIndex + 1) % mBufferSize;

    float totalWetL = wetAL + wetBL;
    float totalWetR = wetAR + wetBR;

    // Polish combined wet output so echoed words stay intelligible & clean
    gDelayClarity.process(totalWetL, totalWetR);

    if (!mPingPong) {
        const float mid = 0.5f * (totalWetL + totalWetR);
        const float side = 0.5f * (totalWetL - totalWetR) * stereoWidth;
        totalWetL = mid + side;
        totalWetR = mid - side;
    }

    // Authentic BOSS DD-6 E. LEVEL loudness
    const float wetLevel = (masterMix <= 0.001f) ? 0.0f : (std::pow(masterMix, 0.72f) * 1.42f);
    outL = sanitize(inL + totalWetL * wetLevel);
    outR = sanitize(inR + totalWetR * wetLevel);
}

} // namespace ddm
