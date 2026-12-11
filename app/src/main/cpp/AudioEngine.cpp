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

// 2nd-order Butterworth High-Pass Filter (cascaded twice = 4th-order breath/wind "phad-phad" killer)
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

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitizeSample(y);
    }
};

// Studio Original-Voice Cleanup, Continuous Noise Suppressor & Loud WAV Mastering Maximizer
struct StudioAudioChain {
    // 4th-order 115 Hz High-Pass removes wind/breath "phad-phad" & vocal heaviness (100% original voice!)
    CleanBiquad hpf1L, hpf1R;
    CleanBiquad hpf2L, hpf2R;

    // Complementary 1-pole crossover at 4.8 kHz (low + high == exact original signal, zero coloration)
    float splitLpL = 0.0f, splitLpR = 0.0f;
    float splitCoeff = 0.45f;

    // Continuous 2-band adaptive noise cleaner (silent when speaking AND silent when paused)
    float hissEnv = 0.0f;
    float hissFloor = 0.0020f;
    float hissGain = 1.0f;

    float wideEnv = 0.0f;
    float wideFloor = 0.0030f;
    float expGain = 1.0f;
    int32_t expHoldCounter = 0;

    // Smooth input underrun protection (eliminates digital micro-dropout "phad-phad")
    float lastValidInL = 0.0f;
    float lastValidInR = 0.0f;

    // Dedicated Broadcast WAV Recording Maximizer (loud studio-level WAV with zero clipping)
    float recRmsSq = 0.0f;
    float recAgcGain = 1.80f;
    float recLimEnv = 0.0f;

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);

        hpf1L.reset(); hpf1R.reset();
        hpf2L.reset(); hpf2R.reset();
        hpf1L.setHighPass(sr, 115.0f, 0.5412f);
        hpf1R.setHighPass(sr, 115.0f, 0.5412f);
        hpf2L.setHighPass(sr, 115.0f, 1.3065f);
        hpf2R.setHighPass(sr, 115.0f, 1.3065f);

        splitLpL = splitLpR = 0.0f;
        splitCoeff = 1.0f - std::exp(-kTwoPi * 4800.0f / sr);

        hissEnv = 0.0f;
        hissFloor = 0.0020f;
        hissGain = 1.0f;

        wideEnv = 0.0f;
        wideFloor = 0.0030f;
        expGain = 1.0f;
        expHoldCounter = 0;

        lastValidInL = 0.0f;
        lastValidInR = 0.0f;

        recRmsSq = 0.0f;
        recAgcGain = 1.80f;
        recLimEnv = 0.0f;
    }
};

StudioAudioChain gStudio;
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
    mGateGain = 1.0f;
    mLevelerEnv = 0.0f;
    mLevelerGain = 1.0f;
    mDeEsserEnv = 0.0f;
    mLimiterEnv = 0.0f;
    mLastShineAmount = -1.0f;

    gStudio.prepare(sampleRate);

    // Extra legacy filters kept completely bypassed for 100% original voice & zero whistling
    mDeEsserDetectL.reset();
    mDeEsserDetectR.reset();
    mShineFilterL.reset();
    mShineFilterR.reset();
    mAntiSeetiNotch1L.reset();
    mAntiSeetiNotch1R.reset();
    mAntiSeetiNotch2L.reset();
    mAntiSeetiNotch2R.reset();
    mAntiSeetiNotch3L.reset();
    mAntiSeetiNotch3R.reset();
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

    // Ultra-stable low-latency buffer (prevents micro-underrun "phad-phad" on all devices)
    if (burstFrames > 0) {
        const int32_t targetBuffer = std::max(burstFrames * 2, 384);
        mOutputStream->setBufferSizeInFrames(targetBuffer);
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

    // Clean Natural Mic Preset: Generic / Unprocessed (zero phone-call AGC distortion on loud singing)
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

    mDrainInputPending.store(false, std::memory_order_relaxed);
    mIsRunning.store(true, std::memory_order_release);

    // Pre-start input 10ms ahead of output so input FIFO has a clean cushion (eliminates "phad-phad")
    oboe::Result startIn = mInputStream->requestStart();
    if (startIn == oboe::Result::OK) {
        std::this_thread::sleep_for(std::chrono::milliseconds(10));
    }
    oboe::Result startOut = mOutputStream->requestStart();

    if (startIn != oboe::Result::OK || startOut != oboe::Result::OK) {
        LOGE("Failed to start streams. In=%s Out=%s",
             oboe::convertToText(startIn), oboe::convertToText(startOut));
        closeStreamsLocked();
        return false;
    }

    LOGI("DDM Clean Studio Engine Started | Rate=%d Hz | Burst=%d | InCh=%d | OutCh=%d",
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
// Studio 48kHz Loud Mastered Stereo WAV Recording (Zero-Glitch Lock-Free)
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
    const float out = 0.90f + 0.068f * std::tanh(excess * 10.5f);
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

    auto readResult = mInputStream->read(mInputScratch.data(), framesToProcess, 0);
    int32_t framesRead = (readResult && readResult.value() > 0) ? std::min(readResult.value(), framesToProcess) : 0;

    // Smooth decay-fill on rare micro-underruns instead of sharp 0.0 drop (eliminates "phad-phad" clicks)
    if (framesRead > 0) {
        gStudio.lastValidInL = sanitizeSample(mInputScratch[(framesRead - 1) * inCh]);
        gStudio.lastValidInR = (inCh > 1)
            ? sanitizeSample(mInputScratch[(framesRead - 1) * inCh + 1])
            : gStudio.lastValidInL;
    }
    if (framesRead < framesToProcess) {
        float holdL = gStudio.lastValidInL;
        float holdR = gStudio.lastValidInR;
        for (int32_t i = framesRead; i < framesToProcess; ++i) {
            holdL *= 0.965f;
            holdR *= 0.965f;
            mInputScratch[i * inCh] = holdL;
            if (inCh > 1) {
                mInputScratch[i * inCh + 1] = holdR;
            }
        }
        gStudio.lastValidInL = holdL;
        gStudio.lastValidInR = holdR;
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

    const float softBoost = mSoftVoiceBoost.load(std::memory_order_relaxed);
    const bool noiseCleanOn = mNoiseGateEnabled.load(std::memory_order_relaxed);
    const float gateThreshLin = std::pow(10.0f, mNoiseGateThreshDb.load(std::memory_order_relaxed) / 20.0f);
    const int32_t expHoldFrames = static_cast<int32_t>(0.220f * sr);

    // Flat & natural Vocal EQ + gentle Compressor (default low boost zeroed out so dry voice stays 100% original)
    VocalEqParams eqParams;
    eqParams.enabled = mEqEnabled.load(std::memory_order_relaxed);
    eqParams.lowGainDb = std::clamp(mEqLowGainDb.load(std::memory_order_relaxed) - 1.2f, -12.0f, 10.0f);
    eqParams.midFreqHz = mEqMidFreqHz.load(std::memory_order_relaxed);
    eqParams.midGainDb = std::clamp(mEqMidGainDb.load(std::memory_order_relaxed) * 0.60f, -10.0f, 10.0f);
    eqParams.highGainDb = std::clamp(mEqHighGainDb.load(std::memory_order_relaxed) * 0.60f, -10.0f, 10.0f);
    mVocalChain.setEqParams(eqParams);

    VocalCompParams compParams;
    compParams.enabled = mCompEnabled.load(std::memory_order_relaxed);
    compParams.thresholdDb = mCompThresholdDb.load(std::memory_order_relaxed);
    compParams.ratio = std::clamp(mCompRatio.load(std::memory_order_relaxed), 1.0f, 5.0f);
    compParams.attackMs = mCompAttackMs.load(std::memory_order_relaxed);
    compParams.releaseMs = mCompReleaseMs.load(std::memory_order_relaxed);
    compParams.makeupGainDb = std::clamp(mCompMakeupDb.load(std::memory_order_relaxed) * 0.55f, 0.0f, 8.0f);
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
    const float envMedRel = 1.0f - std::exp(-1.0f / (0.120f * sr));
    const float floorDown = 1.0f - std::exp(-1.0f / (0.150f * sr));
    const float floorUp = 1.0f - std::exp(-1.0f / (3.500f * sr));

    const float expAtk = 1.0f - std::exp(-1.0f / (0.004f * sr));
    const float expRel = 1.0f - std::exp(-1.0f / (0.280f * sr));

    const float hissGainAtk = 1.0f - std::exp(-1.0f / (0.006f * sr));
    const float hissGainRel = 1.0f - std::exp(-1.0f / (0.085f * sr));

    const float lvlAtk = 1.0f - std::exp(-1.0f / (0.035f * sr));
    const float lvlRel = 1.0f - std::exp(-1.0f / (0.350f * sr));

    const float limAtk = 1.0f - std::exp(-1.0f / (0.0012f * sr));
    const float limRel = 1.0f - std::exp(-1.0f / (0.085f * sr));

    const float recRmsCoeff = 1.0f - std::exp(-1.0f / (0.085f * sr));
    const float recAgcAtk = 1.0f - std::exp(-1.0f / (0.035f * sr));
    const float recAgcRel = 1.0f - std::exp(-1.0f / (0.480f * sr));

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

        // 1. 4th-Order 115 Hz Breath/Wind Filter: Kills "phad-phad" & heavy mud, preserves full original voice
        inL = gStudio.hpf2L.process(gStudio.hpf1L.process(inL));
        inR = gStudio.hpf2R.process(gStudio.hpf1R.process(inR));

        const float rawAbs = std::max(std::fabs(inL), std::fabs(inR));
        localInPeak = std::max(localInPeak, rawAbs);

        // 2. Continuous 2-Band Adaptive Noise Cleaner (Clean BOTH while speaking AND while silent!)
        if (noiseCleanOn) {
            gStudio.splitLpL += gStudio.splitCoeff * (inL - gStudio.splitLpL);
            gStudio.splitLpR += gStudio.splitCoeff * (inR - gStudio.splitLpR);
            const float lowL = gStudio.splitLpL;
            const float lowR = gStudio.splitLpR;
            const float highL = inL - lowL;
            const float highR = inR - lowR;

            const float highAbs = std::max(std::fabs(highL), std::fabs(highR));
            gStudio.hissEnv += ((highAbs > gStudio.hissEnv) ? envFastAtk : envMedRel) * (highAbs - gStudio.hissEnv);
            if (gStudio.hissEnv < gStudio.hissFloor) {
                gStudio.hissFloor += floorDown * (gStudio.hissEnv - gStudio.hissFloor);
            } else {
                gStudio.hissFloor += floorUp * (gStudio.hissEnv - gStudio.hissFloor);
            }
            gStudio.hissFloor = std::clamp(gStudio.hissFloor, 0.0005f, 0.025f);

            const float hissThresh = std::max(gStudio.hissFloor * 2.4f, gateThreshLin * 0.45f);
            float targetHissGain = 1.0f;
            if (gStudio.hissEnv < hissThresh) {
                const float ratio = gStudio.hissEnv / std::max(hissThresh, 0.0001f);
                targetHissGain = std::clamp(0.14f + 0.86f * (ratio * ratio), 0.14f, 1.0f);
            }
            gStudio.hissGain += ((targetHissGain > gStudio.hissGain) ? hissGainAtk : hissGainRel) * (targetHissGain - gStudio.hissGain);

            inL = lowL + highL * gStudio.hissGain;
            inR = lowR + highR * gStudio.hissGain;

            const float cleanAbs = std::max(std::fabs(inL), std::fabs(inR));
            gStudio.wideEnv += ((cleanAbs > gStudio.wideEnv) ? envFastAtk : envMedRel) * (cleanAbs - gStudio.wideEnv);
            if (gStudio.wideEnv < gStudio.wideFloor) {
                gStudio.wideFloor += floorDown * (gStudio.wideEnv - gStudio.wideFloor);
            } else {
                gStudio.wideFloor += floorUp * (gStudio.wideEnv - gStudio.wideFloor);
            }
            gStudio.wideFloor = std::clamp(gStudio.wideFloor, 0.0008f, 0.030f);

            const float openThresh = std::max(gateThreshLin, gStudio.wideFloor * 2.1f);
            float targetExpGain = 1.0f;
            if (gStudio.wideEnv >= openThresh) {
                gStudio.expHoldCounter = expHoldFrames;
                targetExpGain = 1.0f;
            } else if (gStudio.expHoldCounter > 0) {
                gStudio.expHoldCounter--;
                targetExpGain = 1.0f;
            } else {
                const float ratio = std::clamp(gStudio.wideEnv / std::max(openThresh, 0.0001f), 0.0f, 1.0f);
                targetExpGain = std::clamp(0.015f + 0.985f * (ratio * ratio), 0.015f, 1.0f);
            }
            gStudio.expGain += ((targetExpGain > gStudio.expGain) ? expAtk : expRel) * (targetExpGain - gStudio.expGain);
            inL *= gStudio.expGain;
            inR *= gStudio.expGain;
        } else {
            gStudio.expGain = 1.0f;
        }

        // 3. Noise-Safe Gentle Optical Voice Leveler (lifts quiet singing, NEVER pumps background noise)
        if (softBoost > 0.01f) {
            const float gatedAbs = std::max(std::fabs(inL), std::fabs(inR));
            if (gatedAbs > mLevelerEnv) {
                mLevelerEnv += lvlAtk * (gatedAbs - mLevelerEnv);
            } else {
                mLevelerEnv += lvlRel * (gatedAbs - mLevelerEnv);
            }

            float targetLvlGain = 1.0f;
            if (gStudio.expGain > 0.75f && mLevelerEnv > std::max(gateThreshLin * 2.2f, gStudio.wideFloor * 3.5f)) {
                const float targetLevel = 0.28f + softBoost * 0.10f;
                const float maxLift = 1.0f + softBoost * 0.95f;
                targetLvlGain = std::clamp(targetLevel / std::max(mLevelerEnv, 0.030f), 0.55f, maxLift);
            }
            mLevelerGain += ((targetLvlGain < mLevelerGain) ? lvlAtk : lvlRel) * (targetLvlGain - mLevelerGain);
            inL *= mLevelerGain;
            inR *= mLevelerGain;
        }

        float procL = inL;
        float procR = inR;

        // 4. Transparent Vocal EQ & Compressor (NO De-Esser, NO Shine, NO Anti-Seeti -> 100% Original Voice!)
        if (!globalBypass) {
            mVocalChain.processSample(procL, procR, procL, procR);
        }

        // 5. Real Natural BOSS DD Echo + Revolving Left <-> Right (Zero extra bass coloration)
        mDualDelay.processSample(procL, procR, procL, procR);

        // 6. Stereo Hall / Plate / Room Reverb
        mReverb.processSample(procL, procR, procL, procR);

        // 7. Live Speaker / Earphone Output Stage (Loud, Clear & Zero Clipping on Loud Recitation)
        const float liveDrive = outGain * 1.52f;
        float liveL = sanitizeSample(procL * liveDrive);
        float liveR = sanitizeSample(procR * liveDrive);

        const float livePeak = std::max(std::fabs(liveL), std::fabs(liveR));
        if (livePeak > mLimiterEnv) {
            mLimiterEnv += limAtk * (livePeak - mLimiterEnv);
        } else {
            mLimiterEnv += limRel * (livePeak - mLimiterEnv);
        }

        float liveLimGain = 1.0f;
        if (mLimiterEnv > 0.74f) {
            const float target = 0.74f + (mLimiterEnv - 0.74f) * 0.18f;
            liveLimGain = std::min(1.0f, target / std::max(mLimiterEnv, 0.0001f));
        }

        liveL = brickwallLimit(liveL * liveLimGain);
        liveR = brickwallLimit(liveR * liveLimGain);

        if (std::fabs(liveL) >= 0.94f || std::fabs(liveR) >= 0.94f) {
            clipped = true;
        }

        localOutPeak = std::max(localOutPeak, std::max(std::fabs(liveL), std::fabs(liveR)));

        output[i * outCh] = liveL;
        if (outCh > 1) {
            output[i * outCh + 1] = liveR;
        }

        // 8. Dedicated Studio Broadcast WAV Recording Maximizer
        // Boosts quiet/normal voice + echo cleanly to full loud Naat Khwan level with ZERO clipping & ZERO silence noise
        if (recordingNow) {
            const float monoSq = 0.5f * (liveL * liveL + liveR * liveR);
            gStudio.recRmsSq += recRmsCoeff * (monoSq - gStudio.recRmsSq);
            const float recRms = std::sqrt(std::max(gStudio.recRmsSq, 0.0f));

            float desiredRecGain = 1.0f;
            if (recRms > 0.015f) {
                desiredRecGain = std::clamp(0.32f / recRms, 1.45f, 3.60f);
            }
            gStudio.recAgcGain += ((desiredRecGain < gStudio.recAgcGain) ? recAgcAtk : recAgcRel) * (desiredRecGain - gStudio.recAgcGain);

            float recL = sanitizeSample(liveL * gStudio.recAgcGain);
            float recR = sanitizeSample(liveR * gStudio.recAgcGain);

            const float recPeak = std::max(std::fabs(recL), std::fabs(recR));
            if (recPeak > gStudio.recLimEnv) {
                gStudio.recLimEnv += limAtk * (recPeak - gStudio.recLimEnv);
            } else {
                gStudio.recLimEnv += limRel * (recPeak - gStudio.recLimEnv);
            }

            float recLimGain = 1.0f;
            if (gStudio.recLimEnv > 0.80f) {
                const float target = 0.80f + (gStudio.recLimEnv - 0.80f) * 0.14f;
                recLimGain = std::min(1.0f, target / std::max(gStudio.recLimEnv, 0.0001f));
            }

            recL = brickwallLimit(recL * recLimGain);
            recR = brickwallLimit(recR * recLimGain);

            const size_t next1 = (recWrite + 1) & kRecRingMask;
            const size_t next2 = (recWrite + 2) & kRecRingMask;
            if (next1 != recRead && next2 != recRead) {
                mRecRingBuffer[recWrite] = recL;
                mRecRingBuffer[next1] = recR;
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
