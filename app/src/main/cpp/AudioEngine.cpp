#include "AudioEngine.h"
#include <algorithm>
#include <cmath>
#include <android/log.h>

#define LOG_TAG "DDM_AudioEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace ddm {

AudioEngine::AudioEngine() {
    // Pre-allocate scratch buffer outside audio callback (zero allocation in RT thread)
    mInputScratch.resize(kMaxBufferFrames * 2, 0.0f);
}

AudioEngine::~AudioEngine() {
    stop();
}

bool AudioEngine::start(int32_t requestedSampleRate, int32_t inputDeviceId, int32_t outputDeviceId) {
    std::lock_guard<std::mutex> lock(mEngineMutex);

    closeStreamsLocked();

    mRequestedSampleRate = requestedSampleRate;
    mInputDeviceId = (inputDeviceId > 0) ? inputDeviceId : oboe::kUnspecified;
    mOutputDeviceId = (outputDeviceId > 0) ? outputDeviceId : oboe::kUnspecified;
    mShouldRun.store(true, std::memory_order_relaxed);

    if (!openStreamsLocked()) {
        mShouldRun.store(false, std::memory_order_relaxed);
        return false;
    }

    return true;
}

bool AudioEngine::openStreamsLocked() {
    // 1. Open Low-Latency Output Stream
    oboe::AudioStreamBuilder outBuilder;
    outBuilder.setDirection(oboe::Direction::Output)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Stereo)
        ->setDataCallback(this)
        ->setErrorCallback(this);

    if (mRequestedSampleRate == 44100 || mRequestedSampleRate == 48000) {
        outBuilder.setSampleRate(mRequestedSampleRate);
    }
    if (mOutputDeviceId != oboe::kUnspecified) {
        outBuilder.setDeviceId(mOutputDeviceId);
    }

    oboe::Result outResult = outBuilder.openStream(mOutputStream);
    if (outResult != oboe::Result::OK || !mOutputStream) {
        LOGE("Output stream open failed: %s", oboe::convertToText(outResult));
        return false;
    }

    int32_t actualRate = mOutputStream->getSampleRate();
    int32_t burstFrames = mOutputStream->getFramesPerBurst();
    mOutputChannelCount = mOutputStream->getChannelCount();

    // Tune buffer size to 2 bursts for minimum stable latency
    mOutputStream->setBufferSizeInFrames(burstFrames * 2);

    mSampleRate.store(actualRate, std::memory_order_relaxed);
    mFramesPerBurst.store(burstFrames, std::memory_order_relaxed);

    // Prepare click-free smoothers and full DSP chain at actual hardware sample rate
    const float sampleRateFloat = static_cast<float>(actualRate);
    mInputGainSmoother.prepare(sampleRateFloat, 15.0f);
    mInputGainSmoother.reset(mTargetInputGain.load(std::memory_order_relaxed));

    mOutputGainSmoother.prepare(sampleRateFloat, 15.0f);
    mOutputGainSmoother.reset(mTargetOutputGain.load(std::memory_order_relaxed));

    mVocalChain.prepare(sampleRateFloat);
    mDualDelay.prepare(sampleRateFloat);
    mReverb.prepare(sampleRateFloat);

    // 2. Open Matching Low-Latency Input Stream
    oboe::AudioStreamBuilder inBuilder;
    inBuilder.setDirection(oboe::Direction::Input)
        ->setPerformanceMode(oboe::PerformanceMode::LowLatency)
        ->setSharingMode(oboe::SharingMode::Exclusive)
        ->setFormat(oboe::AudioFormat::Float)
        ->setChannelCount(oboe::ChannelCount::Mono)
        ->setSampleRate(actualRate)
        ->setInputPreset(oboe::InputPreset::Unprocessed);

    if (mInputDeviceId != oboe::kUnspecified) {
        inBuilder.setDeviceId(mInputDeviceId);
    }

    oboe::Result inResult = inBuilder.openStream(mInputStream);
    if (inResult != oboe::Result::OK || !mInputStream) {
        LOGE("Input stream open failed: %s", oboe::convertToText(inResult));
        closeStreamsLocked();
        return false;
    }

    mInputChannelCount = mInputStream->getChannelCount();

    oboe::Result startIn = mInputStream->requestStart();
    oboe::Result startOut = mOutputStream->requestStart();

    if (startIn != oboe::Result::OK || startOut != oboe::Result::OK) {
        LOGE("Failed to start streams. In=%s Out=%s",
             oboe::convertToText(startIn), oboe::convertToText(startOut));
        closeStreamsLocked();
        return false;
    }

    mIsRunning.store(true, std::memory_order_relaxed);
    LOGI("DDM DD-8 Engine Started | Rate=%d Hz | Burst=%d | InCh=%d | OutCh=%d",
         actualRate, burstFrames, mInputChannelCount, mOutputChannelCount);
    return true;
}

void AudioEngine::closeStreamsLocked() {
    mIsRunning.store(false, std::memory_order_relaxed);

    if (mOutputStream) {
        mOutputStream->stop();
        mOutputStream->close();
        mOutputStream.reset();
    }
    if (mInputStream) {
        mInputStream->stop();
        mInputStream->close();
        mInputStream.reset();
    }

    mInputPeak.store(0.0f, std::memory_order_relaxed);
    mOutputPeak.store(0.0f, std::memory_order_relaxed);
    mCompGainReductionDb.store(0.0f, std::memory_order_relaxed);
    mIsClipping.store(false, std::memory_order_relaxed);
}

void AudioEngine::stop() {
    std::lock_guard<std::mutex> lock(mEngineMutex);
    mShouldRun.store(false, std::memory_order_relaxed);
    closeStreamsLocked();
    LOGI("DDM Engine Stopped");
}

void AudioEngine::reset() {
    mInputGainSmoother.reset(mTargetInputGain.load(std::memory_order_relaxed));
    mOutputGainSmoother.reset(mTargetOutputGain.load(std::memory_order_relaxed));
    mClearDelayRequested.store(true, std::memory_order_relaxed);
    mClearReverbRequested.store(true, std::memory_order_relaxed);
}

// Master controls
void AudioEngine::setInputGain(float gain) {
    mTargetInputGain.store(std::clamp(gain, 0.0f, 4.0f), std::memory_order_relaxed);
}

void AudioEngine::setOutputGain(float gain) {
    mTargetOutputGain.store(std::clamp(gain, 0.0f, 2.0f), std::memory_order_relaxed);
}

void AudioEngine::setBypass(bool bypass) {
    mBypass.store(bypass, std::memory_order_relaxed);
}

// 3-Band Vocal EQ Controls
void AudioEngine::setEqEnabled(bool enabled) {
    mEqEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setEqLowGain(float db) {
    mEqLowGainDb.store(std::clamp(db, -12.0f, 12.0f), std::memory_order_relaxed);
}

void AudioEngine::setEqMidFreq(float hz) {
    mEqMidFreqHz.store(std::clamp(hz, 600.0f, 5000.0f), std::memory_order_relaxed);
}

void AudioEngine::setEqMidGain(float db) {
    mEqMidGainDb.store(std::clamp(db, -12.0f, 12.0f), std::memory_order_relaxed);
}

void AudioEngine::setEqHighGain(float db) {
    mEqHighGainDb.store(std::clamp(db, -12.0f, 12.0f), std::memory_order_relaxed);
}

// Studio Vocal Compressor Controls
void AudioEngine::setCompEnabled(bool enabled) {
    mCompEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setCompThreshold(float db) {
    mCompThresholdDb.store(std::clamp(db, -40.0f, 0.0f), std::memory_order_relaxed);
}

void AudioEngine::setCompRatio(float ratio) {
    mCompRatio.store(std::clamp(ratio, 1.0f, 12.0f), std::memory_order_relaxed);
}

void AudioEngine::setCompAttack(float ms) {
    mCompAttackMs.store(std::clamp(ms, 1.0f, 80.0f), std::memory_order_relaxed);
}

void AudioEngine::setCompRelease(float ms) {
    mCompReleaseMs.store(std::clamp(ms, 20.0f, 500.0f), std::memory_order_relaxed);
}

void AudioEngine::setCompMakeup(float db) {
    mCompMakeupDb.store(std::clamp(db, 0.0f, 18.0f), std::memory_order_relaxed);
}

// Delay Engine A Controls (DD-8 1ms to 10,000ms)
void AudioEngine::setDelayAEnabled(bool enabled) {
    mDelayAEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setDelayATimeMs(float ms) {
    mDelayATimeMs.store(std::clamp(ms, 1.0f, 10000.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayAFeedback(float feedback) {
    mDelayAFeedback.store(std::clamp(feedback, 0.0f, 0.96f), std::memory_order_relaxed);
}

void AudioEngine::setDelayAMix(float mix) {
    mDelayAMix.store(std::clamp(mix, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayATone(float tone) {
    mDelayATone.store(std::clamp(tone, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayAPan(float pan) {
    mDelayAPan.store(std::clamp(pan, -1.0f, 1.0f), std::memory_order_relaxed);
}

// Delay Engine B Controls
void AudioEngine::setDelayBEnabled(bool enabled) {
    mDelayBEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setDelayBTimeMs(float ms) {
    mDelayBTimeMs.store(std::clamp(ms, 1.0f, 10000.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayBFeedback(float feedback) {
    mDelayBFeedback.store(std::clamp(feedback, 0.0f, 0.96f), std::memory_order_relaxed);
}

void AudioEngine::setDelayBMix(float mix) {
    mDelayBMix.store(std::clamp(mix, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayBTone(float tone) {
    mDelayBTone.store(std::clamp(tone, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayBPan(float pan) {
    mDelayBPan.store(std::clamp(pan, -1.0f, 1.0f), std::memory_order_relaxed);
}

// BOSS DD-8 Mode, Hold Loop, Ping-Pong & Global Delay Controls
void AudioEngine::setDelayMode(int32_t mode) {
    mDelayMode.store(std::clamp(mode, 0, 10), std::memory_order_relaxed);
}

void AudioEngine::setHoldLoop(bool hold) {
    mHoldLoop.store(hold, std::memory_order_relaxed);
}

void AudioEngine::setDelayBypass(bool bypass) {
    mDelayBypass.store(bypass, std::memory_order_relaxed);
}

void AudioEngine::setPingPong(bool pingPong) {
    mPingPong.store(pingPong, std::memory_order_relaxed);
}

void AudioEngine::setDelayMasterMix(float mix) {
    mDelayMasterMix.store(std::clamp(mix, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayLowCut(float hz) {
    mDelayLowCutHz.store(std::clamp(hz, 20.0f, 800.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayHighCut(float hz) {
    mDelayHighCutHz.store(std::clamp(hz, 1500.0f, 19500.0f), std::memory_order_relaxed);
}

void AudioEngine::setDelayStereoWidth(float width) {
    mDelayStereoWidth.store(std::clamp(width, 0.0f, 1.5f), std::memory_order_relaxed);
}

void AudioEngine::clearDelayBuffers() {
    mClearDelayRequested.store(true, std::memory_order_relaxed);
}

// Stereo Reverb Controls
void AudioEngine::setReverbEnabled(bool enabled) {
    mReverbEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setReverbMode(int32_t mode) {
    mReverbMode.store(std::clamp(mode, 0, 2), std::memory_order_relaxed);
}

void AudioEngine::setReverbRoomSize(float size) {
    mReverbRoomSize.store(std::clamp(size, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setReverbDamping(float damping) {
    mReverbDamping.store(std::clamp(damping, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setReverbPreDelay(float ms) {
    mReverbPreDelayMs.store(std::clamp(ms, 0.0f, 120.0f), std::memory_order_relaxed);
}

void AudioEngine::setReverbLowCut(float hz) {
    mReverbLowCutHz.store(std::clamp(hz, 20.0f, 600.0f), std::memory_order_relaxed);
}

void AudioEngine::setReverbWidth(float width) {
    mReverbWidth.store(std::clamp(width, 0.0f, 1.5f), std::memory_order_relaxed);
}

void AudioEngine::setReverbMix(float mix) {
    mReverbMix.store(std::clamp(mix, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::clearReverbBuffers() {
    mClearReverbRequested.store(true, std::memory_order_relaxed);
}

inline float AudioEngine::softClip(float sample) const {
    if (sample > 0.95f || sample < -0.95f) {
        return std::tanh(sample);
    }
    return sample;
}

oboe::DataCallbackResult AudioEngine::onAudioReady(
    oboe::AudioStream *audioStream,
    void *audioData,
    int32_t numFrames) {

    auto *output = static_cast<float *>(audioData);
    const int32_t framesToProcess = std::min(numFrames, kMaxBufferFrames);

    if (!mInputStream) {
        std::fill(output, output + (numFrames * mOutputChannelCount), 0.0f);
        return oboe::DataCallbackResult::Continue;
    }

    auto readResult = mInputStream->read(mInputScratch.data(), framesToProcess, 0);
    int32_t framesRead = readResult ? readResult.value() : 0;

    if (framesRead < framesToProcess) {
        std::fill(
            mInputScratch.begin() + (framesRead * mInputChannelCount),
            mInputScratch.begin() + (framesToProcess * mInputChannelCount),
            0.0f
        );
    }

    if (mClearDelayRequested.exchange(false, std::memory_order_relaxed)) {
        mDualDelay.clear();
    }
    if (mClearReverbRequested.exchange(false, std::memory_order_relaxed)) {
        mReverb.clear();
    }

    // Read lock-free parameters once per block
    mInputGainSmoother.setTarget(mTargetInputGain.load(std::memory_order_relaxed));
    mOutputGainSmoother.setTarget(mTargetOutputGain.load(std::memory_order_relaxed));

    VocalEqParams eqParams;
    eqParams.enabled = mEqEnabled.load(std::memory_order_relaxed);
    eqParams.lowGainDb = mEqLowGainDb.load(std::memory_order_relaxed);
    eqParams.midFreqHz = mEqMidFreqHz.load(std::memory_order_relaxed);
    eqParams.midGainDb = mEqMidGainDb.load(std::memory_order_relaxed);
    eqParams.highGainDb = mEqHighGainDb.load(std::memory_order_relaxed);
    mVocalChain.setEqParams(eqParams);

    VocalCompParams compParams;
    compParams.enabled = mCompEnabled.load(std::memory_order_relaxed);
    compParams.thresholdDb = mCompThresholdDb.load(std::memory_order_relaxed);
    compParams.ratio = mCompRatio.load(std::memory_order_relaxed);
    compParams.attackMs = mCompAttackMs.load(std::memory_order_relaxed);
    compParams.releaseMs = mCompReleaseMs.load(std::memory_order_relaxed);
    compParams.makeupGainDb = mCompMakeupDb.load(std::memory_order_relaxed);
    mVocalChain.setCompParams(compParams);

    DelayChannelParams paramsA;
    paramsA.enabled = mDelayAEnabled.load(std::memory_order_relaxed);
    paramsA.delayTimeMs = mDelayATimeMs.load(std::memory_order_relaxed);
    paramsA.feedback = mDelayAFeedback.load(std::memory_order_relaxed);
    paramsA.mix = mDelayAMix.load(std::memory_order_relaxed);
    paramsA.tone = mDelayATone.load(std::memory_order_relaxed);
    paramsA.pan = mDelayAPan.load(std::memory_order_relaxed);
    mDualDelay.setDelayAParams(paramsA);

    DelayChannelParams paramsB;
    paramsB.enabled = mDelayBEnabled.load(std::memory_order_relaxed);
    paramsB.delayTimeMs = mDelayBTimeMs.load(std::memory_order_relaxed);
    paramsB.feedback = mDelayBFeedback.load(std::memory_order_relaxed);
    paramsB.mix = mDelayBMix.load(std::memory_order_relaxed);
    paramsB.tone = mDelayBTone.load(std::memory_order_relaxed);
    paramsB.pan = mDelayBPan.load(std::memory_order_relaxed);
    mDualDelay.setDelayBParams(paramsB);

    const int32_t currentDelayMode = mDelayMode.load(std::memory_order_relaxed);
    mDualDelay.setGlobalParams(
        mDelayBypass.load(std::memory_order_relaxed),
        mPingPong.load(std::memory_order_relaxed),
        mHoldLoop.load(std::memory_order_relaxed),
        currentDelayMode,
        mDelayMasterMix.load(std::memory_order_relaxed),
        mDelayLowCutHz.load(std::memory_order_relaxed),
        mDelayHighCutHz.load(std::memory_order_relaxed),
        mDelayStereoWidth.load(std::memory_order_relaxed)
    );

    ReverbParams revParams;
    revParams.enabled = mReverbEnabled.load(std::memory_order_relaxed);
    revParams.mode = mReverbMode.load(std::memory_order_relaxed);
    revParams.roomSize = mReverbRoomSize.load(std::memory_order_relaxed);
    revParams.damping = mReverbDamping.load(std::memory_order_relaxed);
    revParams.preDelayMs = mReverbPreDelayMs.load(std::memory_order_relaxed);
    revParams.lowCutHz = mReverbLowCutHz.load(std::memory_order_relaxed);
    revParams.width = mReverbWidth.load(std::memory_order_relaxed);
    revParams.mix = mReverbMix.load(std::memory_order_relaxed);

    // DD-8 Mode 5 (+RV): Always blend lush stereo reverb with Delay
    if (currentDelayMode == 5) {
        revParams.enabled = true;
        revParams.mix = std::max(revParams.mix, 0.34f);
    }
    mReverb.setParams(revParams);

    const bool bypass = mBypass.load(std::memory_order_relaxed);

    float localInPeak = 0.0f;
    float localOutPeak = 0.0f;
    bool clipped = false;

    for (int32_t i = 0; i < framesToProcess; ++i) {
        const float inGain = mInputGainSmoother.process();
        const float outGain = mOutputGainSmoother.process();

        float inL = mInputScratch[i * mInputChannelCount];
        float inR = (mInputChannelCount > 1) ? mInputScratch[i * mInputChannelCount + 1] : inL;

        inL *= inGain;
        inR *= inGain;

        localInPeak = std::max(localInPeak, std::max(std::fabs(inL), std::fabs(inR)));

        float procL = inL;
        float procR = inR;

        if (!bypass) {
            // Studio Signal Chain: Vocal EQ & Compressor -> BOSS DD-8 Dual Delay -> Stereo Reverb
            mVocalChain.processSample(procL, procR, procL, procR);
            mDualDelay.processSample(procL, procR, procL, procR);
            mReverb.processSample(procL, procR, procL, procR);
        }

        procL *= outGain;
        procR *= outGain;

        if (std::fabs(procL) >= 0.99f || std::fabs(procR) >= 0.99f) {
            clipped = true;
        }

        procL = softClip(procL);
        procR = softClip(procR);

        localOutPeak = std::max(localOutPeak, std::max(std::fabs(procL), std::fabs(procR)));

        output[i * mOutputChannelCount] = procL;
        if (mOutputChannelCount > 1) {
            output[i * mOutputChannelCount + 1] = procR;
        }
    }

    if (numFrames > framesToProcess) {
        std::fill(
            output + (framesToProcess * mOutputChannelCount),
            output + (numFrames * mOutputChannelCount),
            0.0f
        );
    }

    mInputPeak.store(localInPeak, std::memory_order_relaxed);
    mOutputPeak.store(localOutPeak, std::memory_order_relaxed);
    mCompGainReductionDb.store(mVocalChain.getGainReductionDb(), std::memory_order_relaxed);
    mIsClipping.store(clipped, std::memory_order_relaxed);

    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream *audioStream, oboe::Result error) {
    LOGE("Audio stream error: %s", oboe::convertToText(error));
    if (error == oboe::Result::ErrorDisconnected && mShouldRun.load(std::memory_order_relaxed)) {
        std::lock_guard<std::mutex> lock(mEngineMutex);
        if (mShouldRun.load(std::memory_order_relaxed)) {
            closeStreamsLocked();
            openStreamsLocked();
        }
    }
}

} // namespace ddm
