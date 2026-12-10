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

    // Prepare click-free smoothers at actual hardware sample rate
    mInputGainSmoother.prepare(static_cast<float>(actualRate), 15.0f);
    mInputGainSmoother.reset(mTargetInputGain.load(std::memory_order_relaxed));

    mOutputGainSmoother.prepare(static_cast<float>(actualRate), 15.0f);
    mOutputGainSmoother.reset(mTargetOutputGain.load(std::memory_order_relaxed));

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

    // Start input stream first so audio is ready for output callback
    oboe::Result startIn = mInputStream->requestStart();
    oboe::Result startOut = mOutputStream->requestStart();

    if (startIn != oboe::Result::OK || startOut != oboe::Result::OK) {
        LOGE("Failed to start streams. In=%s Out=%s",
             oboe::convertToText(startIn), oboe::convertToText(startOut));
        closeStreamsLocked();
        return false;
    }

    mIsRunning.store(true, std::memory_order_relaxed);
    LOGI("DDM Engine Started | Rate=%d Hz | Burst=%d | InCh=%d | OutCh=%d",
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
}

void AudioEngine::setInputGain(float gain) {
    mTargetInputGain.store(std::clamp(gain, 0.0f, 4.0f), std::memory_order_relaxed);
}

void AudioEngine::setOutputGain(float gain) {
    mTargetOutputGain.store(std::clamp(gain, 0.0f, 2.0f), std::memory_order_relaxed);
}

void AudioEngine::setBypass(bool bypass) {
    mBypass.store(bypass, std::memory_order_relaxed);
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

    // Zero output if input stream is not ready
    if (!mInputStream) {
        std::fill(output, output + (numFrames * mOutputChannelCount), 0.0f);
        return oboe::DataCallbackResult::Continue;
    }

    // Non-blocking read from input stream (timeout = 0)
    auto readResult = mInputStream->read(mInputScratch.data(), framesToProcess, 0);
    int32_t framesRead = readResult ? readResult.value() : 0;

    if (framesRead < framesToProcess) {
        std::fill(
            mInputScratch.begin() + (framesRead * mInputChannelCount),
            mInputScratch.begin() + (framesToProcess * mInputChannelCount),
            0.0f
        );
    }

    mInputGainSmoother.setTarget(mTargetInputGain.load(std::memory_order_relaxed));
    mOutputGainSmoother.setTarget(mTargetOutputGain.load(std::memory_order_relaxed));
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
            // Phase 2 & 3 DSP Chain (EQ -> Compressor -> Dual Delay -> Reverb) plugs in right here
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

    // Zero any extra frames beyond kMaxBufferFrames
    if (numFrames > framesToProcess) {
        std::fill(
            output + (framesToProcess * mOutputChannelCount),
            output + (numFrames * mOutputChannelCount),
            0.0f
        );
    }

    mInputPeak.store(localInPeak, std::memory_order_relaxed);
    mOutputPeak.store(localOutPeak, std::memory_order_relaxed);
    mIsClipping.store(clipped, std::memory_order_relaxed);

    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream *audioStream, oboe::Result error) {
    LOGE("Audio stream error: %s", oboe::convertToText(error));
    if (error == oboe::Result::ErrorDisconnected && mShouldRun.load(std::memory_order_relaxed)) {
        // Safe recovery when headphones or USB OTG audio device is plugged/unplugged
        std::lock_guard<std::mutex> lock(mEngineMutex);
        if (mShouldRun.load(std::memory_order_relaxed)) {
            closeStreamsLocked();
            openStreamsLocked();
        }
    }
}

} // namespace ddm
