#include "AudioEngine.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstring>
#include <fstream>
#include <android/log.h>

#define LOG_TAG "DDM_AudioEngine"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace ddm {

namespace {
constexpr float kTwoPi = 6.28318530718f;

void writeLe16(std::ofstream& out, uint16_t v) {
    char b[2] = {
        static_cast<char>(v & 0xFF),
        static_cast<char>((v >> 8) & 0xFF)
    };
    out.write(b, 2);
}

void writeLe32(std::ofstream& out, uint32_t v) {
    char b[4] = {
        static_cast<char>(v & 0xFF),
        static_cast<char>((v >> 8) & 0xFF),
        static_cast<char>((v >> 16) & 0xFF),
        static_cast<char>((v >> 24) & 0xFF)
    };
    out.write(b, 4);
}

void writeWavHeader(std::ofstream& out, uint32_t sampleRate, uint16_t channels, uint32_t dataBytes) {
    const uint16_t bitsPerSample = 16;
    const uint16_t blockAlign = channels * (bitsPerSample / 8);
    const uint32_t byteRate = sampleRate * blockAlign;
    const uint32_t riffSize = 36u + dataBytes;

    out.seekp(0, std::ios::beg);
    out.write("RIFF", 4);
    writeLe32(out, riffSize);
    out.write("WAVE", 4);
    out.write("fmt ", 4);
    writeLe32(out, 16u);
    writeLe16(out, 1u); // PCM
    writeLe16(out, channels);
    writeLe32(out, sampleRate);
    writeLe32(out, byteRate);
    writeLe16(out, blockAlign);
    writeLe16(out, bitsPerSample);
    out.write("data", 4);
    writeLe32(out, dataBytes);
}

inline float sanitizeSample(float x) {
    if (!std::isfinite(x) || std::fabs(x) < 1e-20f) {
        return 0.0f;
    }
    return x;
}

// 2nd-order Butterworth filter for clean mic rumble & hiss cleanup
struct CleanBiquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void reset() {
        z1 = 0.0f;
        z2 = 0.0f;
    }

    void setHighPass(float sampleRate, float freqHz, float q = 0.7071f) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 30.0f, sr * 0.42f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * q);
        const float a0 = 1.0f + alpha;

        b0 = ((1.0f + cosW) * 0.5f) / a0;
        b1 = (-(1.0f + cosW)) / a0;
        b2 = ((1.0f + cosW) * 0.5f) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void setLowPass(float sampleRate, float freqHz, float q = 0.7071f) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 500.0f, sr * 0.44f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * q);
        const float a0 = 1.0f + alpha;

        b0 = ((1.0f - cosW) * 0.5f) / a0;
        b1 = (1.0f - cosW) / a0;
        b2 = ((1.0f - cosW) * 0.5f) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitizeSample(y);
    }
};

// Audio-thread studio vocal conditioning state
struct StudioVocalState {
    CleanBiquad hpfL, hpfR;         // 90 Hz fan/breath-pop filter
    CleanBiquad hissLpfL, hissLpfR; // 11.5 kHz phone-mic hiss filter

    int32_t gateHoldCounter = 0;
    bool gateIsOpen = false;

    float deEssLpL = 0.0f;
    float deEssLpR = 0.0f;
    float deEssLpCoeff = 0.35f;

    void prepare(float sampleRate) {
        hpfL.reset();
        hpfR.reset();
        hpfL.setHighPass(sampleRate, 90.0f, 0.7071f);
        hpfR.setHighPass(sampleRate, 90.0f, 0.7071f);

        hissLpfL.reset();
        hissLpfR.reset();
        hissLpfL.setLowPass(sampleRate, 11500.0f, 0.7071f);
        hissLpfR.setLowPass(sampleRate, 11500.0f, 0.7071f);

        gateHoldCounter = 0;
        gateIsOpen = false;

        deEssLpL = 0.0f;
        deEssLpR = 0.0f;
        deEssLpCoeff = 1.0f - std::exp(-kTwoPi * 3800.0f / std::max(sampleRate, 8000.0f));
    }
};

StudioVocalState gStudioDsp;
} // namespace

AudioEngine::AudioEngine() {
    mInputScratch.resize(kMaxBufferFrames * 4, 0.0f);
    mRecRingBuffer.resize(kRecRingFloats, 0.0f);
}

AudioEngine::~AudioEngine() {
    stopRecording();
    stop();
}

void AudioEngine::prepareSmartVocalDsp(float sampleRate) {
    mGateEnv = 0.0f;
    mGateGain = 0.04f;
    mLevelerEnv = 0.0f;
    mLevelerGain = 1.0f;
    mDeEsserEnv = 0.0f;
    mLimiterEnv = 0.0f;
    mLastShineAmount = -1.0f;

    gStudioDsp.prepare(sampleRate);

    // De-esser sidechain detector around 6.8 kHz
    mDeEsserDetectL.reset();
    mDeEsserDetectR.reset();
    mDeEsserDetectL.setBandPass(sampleRate, 6800.0f, 2.0f);
    mDeEsserDetectR.setBandPass(sampleRate, 6800.0f, 2.0f);

    // Clean Vocal Shine shelf at 4.2 kHz (capped at +3.0 dB so mic hiss stays silent)
    mShineFilterL.reset();
    mShineFilterR.reset();
    const float shine = mVocalShine.load(std::memory_order_relaxed);
    mShineFilterL.setHighShelf(sampleRate, 4200.0f, shine * 3.0f);
    mShineFilterR.setHighShelf(sampleRate, 4200.0f, shine * 3.0f);
    mLastShineAmount = shine;

    // Anti-Seeti (Anti-Feedback) surgical notches for live speaker PA
    mAntiSeetiNotch1L.reset();
    mAntiSeetiNotch1R.reset();
    mAntiSeetiNotch1L.setNotch(sampleRate, 2650.0f, 8.0f);
    mAntiSeetiNotch1R.setNotch(sampleRate, 2650.0f, 8.0f);

    mAntiSeetiNotch2L.reset();
    mAntiSeetiNotch2R.reset();
    mAntiSeetiNotch2L.setNotch(sampleRate, 4150.0f, 8.5f);
    mAntiSeetiNotch2R.setNotch(sampleRate, 4150.0f, 8.5f);

    mAntiSeetiNotch3L.reset();
    mAntiSeetiNotch3R.reset();
    mAntiSeetiNotch3L.setNotch(sampleRate, 6300.0f, 9.0f);
    mAntiSeetiNotch3R.setNotch(sampleRate, 6300.0f, 9.0f);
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
    auto tryOpenOutput = [&](oboe::PerformanceMode perfMode, int32_t deviceId) -> oboe::Result {
        oboe::AudioStreamBuilder outBuilder;
        outBuilder.setDirection(oboe::Direction::Output)
            ->setPerformanceMode(perfMode)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Stereo)
            ->setUsage(oboe::Usage::Media)
            ->setContentType(oboe::ContentType::Music)
            ->setDataCallback(this)
            ->setErrorCallback(this);

        if (mRequestedSampleRate == 44100 || mRequestedSampleRate == 48000) {
            outBuilder.setSampleRate(mRequestedSampleRate);
        }
        if (deviceId != oboe::kUnspecified) {
            outBuilder.setDeviceId(deviceId);
        }
        return outBuilder.openStream(mOutputStream);
    };

    oboe::Result outResult = tryOpenOutput(oboe::PerformanceMode::LowLatency, mOutputDeviceId);
    if (outResult != oboe::Result::OK && mOutputDeviceId != oboe::kUnspecified) {
        outResult = tryOpenOutput(oboe::PerformanceMode::LowLatency, oboe::kUnspecified);
    }
    if (outResult != oboe::Result::OK) {
        outResult = tryOpenOutput(oboe::PerformanceMode::None, oboe::kUnspecified);
    }
    if (outResult != oboe::Result::OK || !mOutputStream) {
        LOGE("Output stream open failed: %s", oboe::convertToText(outResult));
        return false;
    }

    int32_t actualRate = mOutputStream->getSampleRate();
    int32_t burstFrames = mOutputStream->getFramesPerBurst();
    mOutputChannelCount = std::max(1, mOutputStream->getChannelCount());

    if (burstFrames > 0) {
        mOutputStream->setBufferSizeInFrames(burstFrames * 2);
    }

    mSampleRate.store(actualRate, std::memory_order_relaxed);
    mFramesPerBurst.store(burstFrames, std::memory_order_relaxed);

    const float sampleRateFloat = static_cast<float>(actualRate);
    mInputGainSmoother.prepare(sampleRateFloat, 15.0f);
    mInputGainSmoother.reset(mTargetInputGain.load(std::memory_order_relaxed));

    mOutputGainSmoother.prepare(sampleRateFloat, 15.0f);
    mOutputGainSmoother.reset(mTargetOutputGain.load(std::memory_order_relaxed));

    prepareSmartVocalDsp(sampleRateFloat);
    mVocalChain.prepare(sampleRateFloat);
    mDualDelay.prepare(sampleRateFloat);
    mReverb.prepare(sampleRateFloat);

    // Clean Studio Mic Preset Order: Generic first (zero phone-call AGC crackling on loud Naat singing)
    auto tryOpenInput = [&](oboe::PerformanceMode perfMode, oboe::InputPreset preset, int32_t deviceId) -> oboe::Result {
        oboe::AudioStreamBuilder inBuilder;
        inBuilder.setDirection(oboe::Direction::Input)
            ->setPerformanceMode(perfMode)
            ->setSharingMode(oboe::SharingMode::Shared)
            ->setFormat(oboe::AudioFormat::Float)
            ->setChannelCount(oboe::ChannelCount::Mono)
            ->setSampleRate(actualRate)
            ->setSampleRateConversionQuality(oboe::SampleRateConversionQuality::Medium)
            ->setInputPreset(preset);

        if (deviceId != oboe::kUnspecified) {
            inBuilder.setDeviceId(deviceId);
        }
        return inBuilder.openStream(mInputStream);
    };

    oboe::Result inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Generic, mInputDeviceId);
    if (inResult != oboe::Result::OK) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Unprocessed, mInputDeviceId);
    }
    if (inResult != oboe::Result::OK) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::VoiceRecognition, mInputDeviceId);
    }
    if (inResult != oboe::Result::OK && mInputDeviceId != oboe::kUnspecified) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Generic, oboe::kUnspecified);
    }
    if (inResult != oboe::Result::OK) {
        inResult = tryOpenInput(oboe::PerformanceMode::None, oboe::InputPreset::Generic, oboe::kUnspecified);
    }

    if (inResult != oboe::Result::OK || !mInputStream) {
        LOGE("Input stream open failed: %s", oboe::convertToText(inResult));
        closeStreamsLocked();
        return false;
    }

    mInputChannelCount = std::max(1, mInputStream->getChannelCount());
    mInputScratch.assign(kMaxBufferFrames * std::max(2, mInputChannelCount), 0.0f);

    mDrainInputPending.store(true, std::memory_order_relaxed);
    mIsRunning.store(true, std::memory_order_release);

    oboe::Result startIn = mInputStream->requestStart();
    oboe::Result startOut = mOutputStream->requestStart();

    if (startIn != oboe::Result::OK || startOut != oboe::Result::OK) {
        LOGE("Failed to start streams. In=%s Out=%s",
             oboe::convertToText(startIn), oboe::convertToText(startOut));
        closeStreamsLocked();
        return false;
    }

    LOGI("DDM Studio Engine Started | Rate=%d Hz | Burst=%d | InCh=%d | OutCh=%d",
         actualRate, burstFrames, mInputChannelCount, mOutputChannelCount);
    return true;
}

void AudioEngine::closeStreamsLocked() {
    mIsRunning.store(false, std::memory_order_release);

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
    stopRecording();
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

// Smart Vocal Polish Controls
void AudioEngine::setSoftVoiceBoost(float amount) {
    mSoftVoiceBoost.store(std::clamp(amount, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setNoiseGateEnabled(bool enabled) {
    mNoiseGateEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setNoiseGateThreshold(float db) {
    mNoiseGateThreshDb.store(std::clamp(db, -60.0f, -15.0f), std::memory_order_relaxed);
}

void AudioEngine::setDeEsserAmount(float amount) {
    mDeEsserAmount.store(std::clamp(amount, 0.0f, 1.0f), std::memory_order_relaxed);
}

void AudioEngine::setAntiFeedbackEnabled(bool enabled) {
    mAntiFeedbackEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setVocalShine(float amount) {
    mVocalShine.store(std::clamp(amount, 0.0f, 1.0f), std::memory_order_relaxed);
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

// Delay Engine A (Echo 1) Controls
void AudioEngine::setDelayAEnabled(bool enabled) {
    mDelayAEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setDelayAMode(int32_t mode) {
    mDelayAMode.store(std::clamp(mode, 0, 8), std::memory_order_relaxed);
}

void AudioEngine::setDelayATimeMs(float ms) {
    mDelayATimeMs.store(std::clamp(ms, 1.0f, 3200.0f), std::memory_order_relaxed);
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

// Delay Engine B (Echo 2) Controls
void AudioEngine::setDelayBEnabled(bool enabled) {
    mDelayBEnabled.store(enabled, std::memory_order_relaxed);
}

void AudioEngine::setDelayBMode(int32_t mode) {
    mDelayBMode.store(std::clamp(mode, 0, 8), std::memory_order_relaxed);
}

void AudioEngine::setDelayBTimeMs(float ms) {
    mDelayBTimeMs.store(std::clamp(ms, 1.0f, 3200.0f), std::memory_order_relaxed);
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

// Global Delay, Ping-Pong, Stereo Spread & Hold Loop
void AudioEngine::setDelayMode(int32_t mode) {
    setDelayAMode(mode);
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

void AudioEngine::setOrbitDepth(float depth) {
    mOrbitDepth.store(std::clamp(depth, 0.0f, 1.0f), std::memory_order_relaxed);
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

// =========================================================================
// Studio 48kHz Stereo WAV Recording (Zero-Glitch Lock-Free Ring Buffer)
// =========================================================================
bool AudioEngine::startRecording(const std::string& filePath) {
    stopRecording();
    std::lock_guard<std::mutex> lock(mRecMutex);

    if (filePath.empty()) return false;

    {
        std::ofstream testOut(filePath, std::ios::binary | std::ios::trunc);
        if (!testOut.is_open()) {
            LOGE("Cannot open recording file: %s", filePath.c_str());
            return false;
        }
    }

    mRecWritePos.store(0, std::memory_order_relaxed);
    mRecReadPos.store(0, std::memory_order_relaxed);
    mRecordedFrames.store(0, std::memory_order_relaxed);

    const int32_t currentRate = std::max(8000, mSampleRate.load(std::memory_order_relaxed));
    mRecThreadRunning.store(true, std::memory_order_release);
    mIsRecording.store(true, std::memory_order_release);

    mRecWriterThread = std::thread(&AudioEngine::recorderThreadLoop, this, filePath, currentRate);
    LOGI("WAV Studio Recording Started: %s (%d Hz Stereo)", filePath.c_str(), currentRate);
    return true;
}

void AudioEngine::stopRecording() {
    std::lock_guard<std::mutex> lock(mRecMutex);
    mIsRecording.store(false, std::memory_order_release);
    mRecThreadRunning.store(false, std::memory_order_release);
    if (mRecWriterThread.joinable()) {
        mRecWriterThread.join();
    }
}

int64_t AudioEngine::getRecordingDurationMs() const {
    const int32_t sr = std::max(8000, mSampleRate.load(std::memory_order_relaxed));
    const uint64_t frames = mRecordedFrames.load(std::memory_order_relaxed);
    return static_cast<int64_t>((frames * 1000ULL) / static_cast<uint64_t>(sr));
}

void AudioEngine::recorderThreadLoop(std::string filePath, int32_t sampleRate) {
    std::ofstream wavFile(filePath, std::ios::binary | std::ios::trunc);
    if (!wavFile.is_open()) {
        mIsRecording.store(false, std::memory_order_release);
        mRecThreadRunning.store(false, std::memory_order_release);
        return;
    }

    writeWavHeader(wavFile, static_cast<uint32_t>(sampleRate), 2u, 0u);

    std::vector<int16_t> pcmChunk;
    pcmChunk.reserve(4096);
    uint64_t totalFramesWritten = 0;

    while (mRecThreadRunning.load(std::memory_order_acquire) ||
           mRecReadPos.load(std::memory_order_relaxed) != mRecWritePos.load(std::memory_order_acquire)) {

        size_t readPos = mRecReadPos.load(std::memory_order_relaxed);
        const size_t writePos = mRecWritePos.load(std::memory_order_acquire);

        if (readPos == writePos) {
            std::this_thread::sleep_for(std::chrono::milliseconds(10));
            continue;
        }

        pcmChunk.clear();
        while (readPos != writePos && pcmChunk.size() < 4096) {
            const float sample = std::clamp(sanitizeSample(mRecRingBuffer[readPos]), -1.0f, 1.0f);
            const int16_t pcm = static_cast<int16_t>(std::lrintf(sample * 32767.0f));
            pcmChunk.push_back(pcm);
            readPos = (readPos + 1) & kRecRingMask;
        }

        mRecReadPos.store(readPos, std::memory_order_release);

        if (!pcmChunk.empty()) {
            wavFile.write(reinterpret_cast<const char*>(pcmChunk.data()),
                          static_cast<std::streamsize>(pcmChunk.size() * sizeof(int16_t)));
            totalFramesWritten += static_cast<uint64_t>(pcmChunk.size() / 2);
            mRecordedFrames.store(totalFramesWritten, std::memory_order_relaxed);
        }
    }

    const uint32_t dataBytes = static_cast<uint32_t>(totalFramesWritten * 2u * sizeof(int16_t));
    writeWavHeader(wavFile, static_cast<uint32_t>(sampleRate), 2u, dataBytes);
    wavFile.flush();
    wavFile.close();
    LOGI("WAV Studio Recording Saved: %llu frames (%u bytes)",
         static_cast<unsigned long long>(totalFramesWritten), dataBytes);
}

inline float AudioEngine::brickwallLimit(float sample) {
    sample = sanitizeSample(sample);
    const float ax = std::fabs(sample);
    if (ax <= 0.90f) return sample;
    const float excess = ax - 0.90f;
    const float out = 0.90f + 0.075f * std::tanh(excess * 9.0f);
    return (sample >= 0.0f) ? out : -out;
}

oboe::DataCallbackResult AudioEngine::onAudioReady(
    oboe::AudioStream* audioStream,
    void* audioData,
    int32_t numFrames) {

    auto* output = static_cast<float*>(audioData);
    if (output == nullptr || numFrames <= 0) {
        return oboe::DataCallbackResult::Continue;
    }

    const int32_t outCh = std::max(1, mOutputChannelCount);
    const int32_t inCh = std::max(1, mInputChannelCount);

    if (!mIsRunning.load(std::memory_order_acquire) || !mInputStream) {
        std::fill(output, output + (numFrames * outCh), 0.0f);
        return oboe::DataCallbackResult::Continue;
    }

    const int32_t maxScratchFrames = static_cast<int32_t>(mInputScratch.size()) / inCh;
    const int32_t framesToProcess = std::min({numFrames, kMaxBufferFrames, maxScratchFrames});
    if (framesToProcess <= 0) {
        std::fill(output, output + (numFrames * outCh), 0.0f);
        return oboe::DataCallbackResult::Continue;
    }

    if (mDrainInputPending.exchange(false, std::memory_order_relaxed)) {
        for (int flushTry = 0; flushTry < 12; ++flushTry) {
            auto flushed = mInputStream->read(mInputScratch.data(), framesToProcess, 0);
            if (!flushed || flushed.value() <= 0) break;
        }
    }

    auto readResult = mInputStream->read(mInputScratch.data(), framesToProcess, 0);
    int32_t framesRead = (readResult && readResult.value() > 0) ? std::min(readResult.value(), framesToProcess) : 0;

    if (framesRead < framesToProcess) {
        std::fill(
            mInputScratch.begin() + (framesRead * inCh),
            mInputScratch.begin() + (framesToProcess * inCh),
            0.0f
        );
    }

    if (mClearDelayRequested.exchange(false, std::memory_order_relaxed)) {
        mDualDelay.clear();
    }
    if (mClearReverbRequested.exchange(false, std::memory_order_relaxed)) {
        mReverb.clear();
    }

    const float sr = static_cast<float>(std::max(8000, mSampleRate.load(std::memory_order_relaxed)));

    mInputGainSmoother.setTarget(mTargetInputGain.load(std::memory_order_relaxed));
    mOutputGainSmoother.setTarget(mTargetOutputGain.load(std::memory_order_relaxed));

    // Smart Vocal Polish parameters
    const float softBoost = mSoftVoiceBoost.load(std::memory_order_relaxed);
    const bool gateEnabled = mNoiseGateEnabled.load(std::memory_order_relaxed);
    const float gateOpenThresh = std::pow(10.0f, mNoiseGateThreshDb.load(std::memory_order_relaxed) / 20.0f);
    const float gateCloseThresh = gateOpenThresh * 0.58f;
    // 240ms generous hold time so whistles, vibrato, and word endings NEVER chop!
    const int32_t gateHoldFrames = static_cast<int32_t>(0.240f * sr);
    const float deEsserAmt = mDeEsserAmount.load(std::memory_order_relaxed);
    const bool antiFeedbackOn = mAntiFeedbackEnabled.load(std::memory_order_relaxed);
    const float shineAmt = mVocalShine.load(std::memory_order_relaxed);

    if (std::fabs(shineAmt - mLastShineAmount) > 0.005f) {
        mShineFilterL.setHighShelf(sr, 4200.0f, shineAmt * 3.0f);
        mShineFilterR.setHighShelf(sr, 4200.0f, shineAmt * 3.0f);
        mLastShineAmount = shineAmt;
    }

    // Vocal Chain (3-Band EQ + Studio Compressor)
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

    // Delay Engine A (Echo 1) & B (Echo 2)
    DelayChannelParams paramsA;
    paramsA.enabled = mDelayAEnabled.load(std::memory_order_relaxed);
    paramsA.mode = mDelayAMode.load(std::memory_order_relaxed);
    paramsA.delayTimeMs = mDelayATimeMs.load(std::memory_order_relaxed);
    paramsA.feedback = mDelayAFeedback.load(std::memory_order_relaxed);
    paramsA.mix = mDelayAMix.load(std::memory_order_relaxed);
    paramsA.tone = mDelayATone.load(std::memory_order_relaxed);
    paramsA.pan = mDelayAPan.load(std::memory_order_relaxed);
    mDualDelay.setDelayAParams(paramsA);

    DelayChannelParams paramsB;
    paramsB.enabled = mDelayBEnabled.load(std::memory_order_relaxed);
    paramsB.mode = mDelayBMode.load(std::memory_order_relaxed);
    paramsB.delayTimeMs = mDelayBTimeMs.load(std::memory_order_relaxed);
    paramsB.feedback = mDelayBFeedback.load(std::memory_order_relaxed);
    paramsB.mix = mDelayBMix.load(std::memory_order_relaxed);
    paramsB.tone = mDelayBTone.load(std::memory_order_relaxed);
    paramsB.pan = mDelayBPan.load(std::memory_order_relaxed);
    mDualDelay.setDelayBParams(paramsB);

    const bool globalBypass = mBypass.load(std::memory_order_relaxed);
    const bool effectiveDelayBypass = globalBypass || mDelayBypass.load(std::memory_order_relaxed);

    mDualDelay.setGlobalParams(
        effectiveDelayBypass,
        mPingPong.load(std::memory_order_relaxed),
        mHoldLoop.load(std::memory_order_relaxed),
        mDelayMasterMix.load(std::memory_order_relaxed),
        mDelayLowCutHz.load(std::memory_order_relaxed),
        mDelayHighCutHz.load(std::memory_order_relaxed),
        mDelayStereoWidth.load(std::memory_order_relaxed),
        mOrbitDepth.load(std::memory_order_relaxed)
    );

    ReverbParams revParams;
    revParams.enabled = !globalBypass && mReverbEnabled.load(std::memory_order_relaxed);
    revParams.mode = mReverbMode.load(std::memory_order_relaxed);
    revParams.roomSize = mReverbRoomSize.load(std::memory_order_relaxed);
    revParams.damping = mReverbDamping.load(std::memory_order_relaxed);
    revParams.preDelayMs = mReverbPreDelayMs.load(std::memory_order_relaxed);
    revParams.lowCutHz = mReverbLowCutHz.load(std::memory_order_relaxed);
    revParams.width = mReverbWidth.load(std::memory_order_relaxed);
    revParams.mix = mReverbMix.load(std::memory_order_relaxed);
    mReverb.setParams(revParams);

    const float envFastAtk = 1.0f - std::exp(-1.0f / (0.003f * sr));
    const float envGateRel = 1.0f - std::exp(-1.0f / (0.150f * sr));
    const float gateGainAtk = 1.0f - std::exp(-1.0f / (0.003f * sr));
    const float gateGainRel = 1.0f - std::exp(-1.0f / (0.220f * sr));

    const float lvlAtk = 1.0f - std::exp(-1.0f / (0.028f * sr));
    const float lvlRel = 1.0f - std::exp(-1.0f / (0.320f * sr));

    const float deEssAtk = 1.0f - std::exp(-1.0f / (0.003f * sr));
    const float deEssRel = 1.0f - std::exp(-1.0f / (0.045f * sr));

    const float limAtk = 1.0f - std::exp(-1.0f / (0.0012f * sr));
    const float limRel = 1.0f - std::exp(-1.0f / (0.085f * sr));

    const bool recordingNow = mIsRecording.load(std::memory_order_acquire);
    size_t recWrite = mRecWritePos.load(std::memory_order_relaxed);
    const size_t recRead = mRecReadPos.load(std::memory_order_acquire);

    float localInPeak = 0.0f;
    float localOutPeak = 0.0f;
    bool clipped = false;

    for (int32_t i = 0; i < framesToProcess; ++i) {
        const float inGain = mInputGainSmoother.process();
        const float outGain = mOutputGainSmoother.process();

        float inL = sanitizeSample(mInputScratch[i * inCh]) * inGain;
        float inR = sanitizeSample((inCh > 1) ? mInputScratch[i * inCh + 1] : mInputScratch[i * inCh]) * inGain;

        // 1. Clean Input Conditioning: Remove 90 Hz fan/breath pop & 11.5 kHz phone-mic hiss
        inL = gStudioDsp.hissLpfL.process(gStudioDsp.hpfL.process(inL));
        inR = gStudioDsp.hissLpfR.process(gStudioDsp.hpfR.process(inR));

        const float rawAbs = std::max(std::fabs(inL), std::fabs(inR));
        localInPeak = std::max(localInPeak, rawAbs);

        // 2. Broadband Smooth Noise Gate (responds equally to deep vocals & high whistles, zero chopping!)
        if (gateEnabled) {
            if (rawAbs > mGateEnv) {
                mGateEnv += envFastAtk * (rawAbs - mGateEnv);
            } else {
                mGateEnv += envGateRel * (rawAbs - mGateEnv);
            }

            if (mGateEnv >= gateOpenThresh) {
                gStudioDsp.gateIsOpen = true;
                gStudioDsp.gateHoldCounter = gateHoldFrames;
            } else if (gStudioDsp.gateIsOpen) {
                if (mGateEnv >= gateCloseThresh) {
                    gStudioDsp.gateHoldCounter = gateHoldFrames;
                } else if (gStudioDsp.gateHoldCounter > 0) {
                    gStudioDsp.gateHoldCounter--;
                } else {
                    gStudioDsp.gateIsOpen = false;
                }
            }

            const float targetGate = gStudioDsp.gateIsOpen ? 1.0f : 0.03f; // -30 dB silent background
            mGateGain += ((targetGate > mGateGain) ? gateGainAtk : gateGainRel) * (targetGate - mGateGain);
            inL *= mGateGain;
            inR *= mGateGain;
        } else {
            mGateGain = 1.0f;
        }

        // 3. Smooth Optical Vocal Leveler (lifts quiet voice, tames loud aalaap cleanly without hiss pumping)
        if (softBoost > 0.01f) {
            const float gatedAbs = std::max(std::fabs(inL), std::fabs(inR));
            if (gatedAbs > mLevelerEnv) {
                mLevelerEnv += lvlAtk * (gatedAbs - mLevelerEnv);
            } else {
                mLevelerEnv += lvlRel * (gatedAbs - mLevelerEnv);
            }

            float targetLvlGain = 1.0f;
            if (mGateGain > 0.45f && mLevelerEnv > (gateOpenThresh * 1.4f)) {
                const float targetLevel = 0.28f + softBoost * 0.11f;
                const float maxLift = 1.0f + softBoost * 1.15f;
                targetLvlGain = std::clamp(targetLevel / std::max(mLevelerEnv, 0.025f), 0.50f, maxLift);
            }
            mLevelerGain += ((targetLvlGain < mLevelerGain) ? lvlAtk : lvlRel) * (targetLvlGain - mLevelerGain);
            inL *= mLevelerGain;
            inR *= mLevelerGain;
        }

        float procL = inL;
        float procR = inR;

        // 4. Anti-Seeti (only active if user explicitly turns it ON for PA speakers)
        if (antiFeedbackOn) {
            procL = mAntiSeetiNotch3L.process(mAntiSeetiNotch2L.process(mAntiSeetiNotch1L.process(procL)));
            procR = mAntiSeetiNotch3R.process(mAntiSeetiNotch2R.process(mAntiSeetiNotch1R.process(procR)));
        }

        // 5. Studio Vocal EQ + Compressor
        if (!globalBypass) {
            mVocalChain.processSample(procL, procR, procL, procR);
        }

        // 6. Vocal Shine & Phase-Clean Smooth De-Esser (Zero crackling on loud singing)
        if (!globalBypass) {
            if (shineAmt > 0.01f) {
                procL = mShineFilterL.process(procL);
                procR = mShineFilterR.process(procR);
            }

            gStudioDsp.deEssLpL += gStudioDsp.deEssLpCoeff * (procL - gStudioDsp.deEssLpL);
            gStudioDsp.deEssLpR += gStudioDsp.deEssLpCoeff * (procR - gStudioDsp.deEssLpR);

            if (deEsserAmt > 0.01f) {
                const float sibL = mDeEsserDetectL.process(procL);
                const float sibR = mDeEsserDetectR.process(procR);
                const float sibMag = std::max(std::fabs(sibL), std::fabs(sibR));
                mDeEsserEnv += ((sibMag > mDeEsserEnv) ? deEssAtk : deEssRel) * (sibMag - mDeEsserEnv);

                const float sibThresh = 0.060f;
                if (mDeEsserEnv > sibThresh) {
                    const float blend = std::clamp((mDeEsserEnv - sibThresh) * 4.5f * deEsserAmt, 0.0f, 0.50f);
                    procL = procL * (1.0f - blend) + gStudioDsp.deEssLpL * blend;
                    procR = procR * (1.0f - blend) + gStudioDsp.deEssLpR * blend;
                }
            }
        }

        // 7. Authentic BOSS DD-6 Dual Delay & Crisp Ping-Pong
        mDualDelay.processSample(procL, procR, procL, procR);

        // 8. Stereo Hall / Plate / Room Reverb
        mReverb.processSample(procL, procR, procL, procR);

        // 9. Broadcast Naat Mastering Maximizer & Stereo-Linked True-Peak Limiter
        // Gives full professional Naat Khwan loudness on BOTH headphones and WAV recordings without clipping
        const float masterDrive = outGain * 1.78f;
        procL = sanitizeSample(procL * masterDrive);
        procR = sanitizeSample(procR * masterDrive);

        const float stereoPeak = std::max(std::fabs(procL), std::fabs(procR));
        if (stereoPeak > mLimiterEnv) {
            mLimiterEnv += limAtk * (stereoPeak - mLimiterEnv);
        } else {
            mLimiterEnv += limRel * (stereoPeak - mLimiterEnv);
        }

        float masterGain = 1.0f;
        if (mLimiterEnv > 0.72f) {
            const float target = 0.72f + (mLimiterEnv - 0.72f) * 0.20f;
            masterGain = std::min(1.0f, target / std::max(mLimiterEnv, 0.0001f));
        }

        procL *= masterGain;
        procR *= masterGain;

        if (std::fabs(procL) >= 0.94f || std::fabs(procR) >= 0.94f) {
            clipped = true;
        }

        procL = brickwallLimit(procL);
        procR = brickwallLimit(procR);

        localOutPeak = std::max(localOutPeak, std::max(std::fabs(procL), std::fabs(procR)));

        output[i * outCh] = procL;
        if (outCh > 1) {
            output[i * outCh + 1] = procR;
        }

        // 10. Lock-Free 48kHz Stereo Mastered WAV Capture
        if (recordingNow) {
            const size_t next1 = (recWrite + 1) & kRecRingMask;
            const size_t next2 = (recWrite + 2) & kRecRingMask;
            if (next1 != recRead && next2 != recRead) {
                mRecRingBuffer[recWrite] = procL;
                mRecRingBuffer[next1] = procR;
                recWrite = next2;
            }
        }
    }

    if (recordingNow) {
        mRecWritePos.store(recWrite, std::memory_order_release);
    }

    if (numFrames > framesToProcess) {
        std::fill(
            output + (framesToProcess * outCh),
            output + (numFrames * outCh),
            0.0f
        );
    }

    mInputPeak.store(localInPeak, std::memory_order_relaxed);
    mOutputPeak.store(localOutPeak, std::memory_order_relaxed);
    mCompGainReductionDb.store(mVocalChain.getGainReductionDb(), std::memory_order_relaxed);
    mIsClipping.store(clipped, std::memory_order_relaxed);

    return oboe::DataCallbackResult::Continue;
}

void AudioEngine::onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) {
    LOGE("Audio stream disconnected: %s — scheduling safe async reconnect", oboe::convertToText(error));
    if (!mShouldRun.load(std::memory_order_relaxed)) {
        return;
    }

    static std::atomic<bool> sReconnectInFlight{false};
    if (sReconnectInFlight.exchange(true, std::memory_order_acq_rel)) {
        return;
    }

    std::thread([this]() {
        std::this_thread::sleep_for(std::chrono::milliseconds(160));
        {
            std::lock_guard<std::mutex> lock(mEngineMutex);
            if (mShouldRun.load(std::memory_order_relaxed)) {
                closeStreamsLocked();
                openStreamsLocked();
            }
        }
        sReconnectInFlight.store(false, std::memory_order_release);
    }).detach();
}

} // namespace ddm
