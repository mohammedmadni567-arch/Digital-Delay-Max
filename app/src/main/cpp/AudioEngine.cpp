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
constexpr size_t kInputFifoFrames = 4096; // Power of 2 stereo ring buffer
constexpr size_t kInputFifoMask = kInputFifoFrames - 1;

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

inline float softKneeClip(float x, float thresh, float ceiling) {
    x = sanitizeSample(x);
    const float ax = std::fabs(x);
    if (ax <= thresh) return x;
    const float headroom = std::max(0.01f, ceiling - thresh);
    const float excess = (ax - thresh) / headroom;
    const float out = thresh + headroom * std::tanh(excess);
    return (x >= 0.0f) ? out : -out;
}

// Clean 2nd-order Biquad Filter (HPF, LPF, Peaking EQ, High Shelf)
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
        const float w0 = kTwoPi * std::clamp(freqHz, 25.0f, sr * 0.42f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(0.2f, q));
        const float a0 = 1.0f + alpha;

        b0 = ((1.0f + cosW) * 0.5f) / a0;
        b1 = (-(1.0f + cosW)) / a0;
        b2 = ((1.0f + cosW) * 0.5f) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void setLowPass(float sampleRate, float freqHz, float q = 0.7071f) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 35.0f, sr * 0.44f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(0.2f, q));
        const float a0 = 1.0f + alpha;

        b0 = ((1.0f - cosW) * 0.5f) / a0;
        b1 = (1.0f - cosW) / a0;
        b2 = ((1.0f - cosW) * 0.5f) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void setPeakingEq(float sampleRate, float freqHz, float q, float gainDb) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 40.0f, sr * 0.42f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(0.2f, q));

        const float a0 = 1.0f + alpha / A;
        b0 = (1.0f + alpha * A) / a0;
        b1 = (-2.0f * cosW) / a0;
        b2 = (1.0f - alpha * A) / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha / A) / a0;
    }

    void setHighShelf(float sampleRate, float freqHz, float gainDb) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = kTwoPi * std::clamp(freqHz, 1200.0f, sr * 0.42f) / sr;
        const float cosW = std::cos(w0);
        const float sinW = std::sin(w0);
        const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * (sinW * 0.70710678f);

        const float a0 = (A + 1.0f) - (A - 1.0f) * cosW + twoSqrtAAlpha;
        b0 = (A * ((A + 1.0f) + (A - 1.0f) * cosW + twoSqrtAAlpha)) / a0;
        b1 = (-2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosW)) / a0;
        b2 = (A * ((A + 1.0f) + (A - 1.0f) * cosW - twoSqrtAAlpha)) / a0;
        a1 = (2.0f * ((A - 1.0f) - (A + 1.0f) * cosW)) / a0;
        a2 = ((A + 1.0f) - (A - 1.0f) * cosW - twoSqrtAAlpha) / a0;
    }

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitizeSample(y);
    }
};

// Tight Low-Latency Input Ring Buffer: Smooth playback with minimal ear delay
struct InputRingBuffer {
    float bufL[kInputFifoFrames];
    float bufR[kInputFifoFrames];
    size_t writePos = 0;
    size_t readPos = 0;
    float lastOutL = 0.0f;
    float lastOutR = 0.0f;

    void reset() {
        std::memset(bufL, 0, sizeof(bufL));
        std::memset(bufR, 0, sizeof(bufR));
        writePos = 0;
        readPos = 0;
        lastOutL = 0.0f;
        lastOutR = 0.0f;
    }

    inline size_t available() const {
        return (writePos - readPos) & kInputFifoMask;
    }

    inline void push(float l, float r) {
        const size_t next = (writePos + 1) & kInputFifoMask;
        if (next == readPos) {
            readPos = (readPos + 1) & kInputFifoMask;
        }
        bufL[writePos] = l;
        bufR[writePos] = r;
        writePos = next;
    }

    inline bool pop(float& l, float& r) {
        if (readPos == writePos) {
            lastOutL *= 0.96f;
            lastOutR *= 0.96f;
            l = lastOutL;
            r = lastOutR;
            return false;
        }
        l = bufL[readPos];
        r = bufR[readPos];
        readPos = (readPos + 1) & kInputFifoMask;
        lastOutL = l;
        lastOutR = r;
        return true;
    }

    inline void trimToMax(size_t maxFrames) {
        const size_t avail = available();
        if (avail > maxFrames) {
            const size_t drop = avail - maxFrames;
            readPos = (readPos + drop) & kInputFifoMask;
        }
    }
};

// Stage PA Subwoofer "Bhum-Bhum" Transient Generator:
// - ZERO bass on normal/soft voice (preserves sweet natural clarity)
// - Triggers warm 46-92 Hz PA cabinet thump ONLY on sudden loud "jhatka" words
struct StageBhumGenerator {
    CleanBiquad fundLp;
    CleanBiquad subLp;
    CleanBiquad subHp;

    float fastEnv = 0.0f;
    float slowEnv = 0.0f;
    float fundEnv = 0.0f;
    float bhumEnv = 0.0f;

    bool wasPositive = false;
    float subSign = 1.0f;

    float fastAtk = 0.1f, fastRel = 0.01f;
    float slowAtk = 0.01f, slowRel = 0.005f;
    float bhumAtk = 0.05f, bhumRel = 0.002f;

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);
        fundLp.reset();
        fundLp.setLowPass(sr, 215.0f, 0.7071f);

        subLp.reset();
        subLp.setLowPass(sr, 92.0f, 1.45f);

        subHp.reset();
        subHp.setHighPass(sr, 46.0f, 0.7071f);

        fastAtk = 1.0f - std::exp(-1.0f / (0.003f * sr));
        fastRel = 1.0f - std::exp(-1.0f / (0.032f * sr));
        slowAtk = 1.0f - std::exp(-1.0f / (0.068f * sr));
        slowRel = 1.0f - std::exp(-1.0f / (0.190f * sr));
        bhumAtk = 1.0f - std::exp(-1.0f / (0.012f * sr));
        bhumRel = 1.0f - std::exp(-1.0f / (0.215f * sr));

        reset();
    }

    void reset() {
        fundLp.reset();
        subLp.reset();
        subHp.reset();
        fastEnv = 0.0f;
        slowEnv = 0.0f;
        fundEnv = 0.0f;
        bhumEnv = 0.0f;
        wasPositive = false;
        subSign = 1.0f;
    }

    inline float process(float dryMono, float amount) {
        if (amount <= 0.005f) {
            return 0.0f;
        }

        const float absIn = std::fabs(dryMono);
        fastEnv += ((absIn > fastEnv) ? fastAtk : fastRel) * (absIn - fastEnv);
        slowEnv += ((absIn > slowEnv) ? slowAtk : slowRel) * (absIn - slowEnv);

        float jhatkaTarget = 0.0f;
        if (fastEnv > 0.095f && fastEnv > (slowEnv * 1.30f)) {
            const float jump = (fastEnv - slowEnv * 1.30f) * 4.8f;
            jhatkaTarget = std::clamp(jump, 0.0f, 1.0f);
        }
        bhumEnv += ((jhatkaTarget > bhumEnv) ? bhumAtk : bhumRel) * (jhatkaTarget - bhumEnv);

        const float fund = fundLp.process(dryMono);
        const float absFund = std::fabs(fund);
        fundEnv += ((absFund > fundEnv) ? fastAtk : fastRel) * (absFund - fundEnv);

        if (!wasPositive && fund > 0.0025f) {
            wasPositive = true;
            subSign = -subSign;
        } else if (wasPositive && fund < -0.0025f) {
            wasPositive = false;
        }

        const float rawSub = subSign * std::clamp(fundEnv * 2.2f, 0.0f, 0.80f);
        const float shapedSub = subHp.process(subLp.process(rawSub));

        if (bhumEnv <= 0.001f) {
            return 0.0f;
        }

        const float shapedEnv = bhumEnv * (0.45f + 0.55f * bhumEnv);
        const float subOut = shapedSub * shapedEnv * amount * 1.05f;
        return softKneeClip(subOut, 0.26f, 0.40f);
    }
};

// Sweet, Warm, Velvety Studio Naat Audio Chain (Zero hollowness, zero ear harshness!)
struct StudioAudioChain {
    InputRingBuffer inputFifo;

    // 1. Clean 70 Hz sub-rumble filter (preserves full chest warmth & sweetness)
    CleanBiquad dcHpfL, dcHpfR;

    // 2. Sweet Studio Warmth (+1.8 dB @ 220 Hz) — cures hollowness / "khaalipan"
    CleanBiquad warmthL, warmthR;

    // 3. Ear-Comfort Dip (-2.0 dB @ 2.8 kHz) — removes harsh nasal bite in ears
    CleanBiquad harshDipL, harshDipR;

    // 4. Silky Open Air (+1.2 dB shelf @ 6.5 kHz) + gentle ultrasonic-only 14.5 kHz LPF
    CleanBiquad silkAirL, silkAirR;
    CleanBiquad topLpfL, topLpfR;

    StageBhumGenerator stageBhum;

    bool lastTk600Mode = true;
    float preampGainSmooth = 1.95f;
    float sampleRate = 48000.0f;

    float recLimEnv = 0.0f;

    void configureMicMode(bool isTk600) {
        const float sr = std::max(sampleRate, 8000.0f);
        dcHpfL.setHighPass(sr, 70.0f, 0.7071f);
        dcHpfR.setHighPass(sr, 70.0f, 0.7071f);

        // Rich, warm, full-bodied vocal sweetness ("mithaas")
        warmthL.setPeakingEq(sr, 220.0f, 0.75f, isTk600 ? 1.8f : 1.2f);
        warmthR.setPeakingEq(sr, 220.0f, 0.75f, isTk600 ? 1.8f : 1.2f);

        // Smooths harsh 2.8 kHz mic/speaker glare so sound feels velvety in ears
        harshDipL.setPeakingEq(sr, 2800.0f, 1.25f, isTk600 ? -2.0f : -1.2f);
        harshDipR.setPeakingEq(sr, 2800.0f, 1.25f, isTk600 ? -2.0f : -1.2f);

        // Natural open vocal sweetness without emphasizing ultrasonic white hiss
        silkAirL.setHighShelf(sr, 6500.0f, isTk600 ? 1.2f : 0.8f);
        silkAirR.setHighShelf(sr, 6500.0f, isTk600 ? 1.2f : 0.8f);

        topLpfL.setLowPass(sr, 14500.0f, 0.7071f);
        topLpfR.setLowPass(sr, 14500.0f, 0.7071f);

        lastTk600Mode = isTk600;
    }

    void prepare(float sr, bool initialTk600) {
        sampleRate = std::max(sr, 8000.0f);
        inputFifo.reset();
        dcHpfL.reset(); dcHpfR.reset();
        warmthL.reset(); warmthR.reset();
        harshDipL.reset(); harshDipR.reset();
        silkAirL.reset(); silkAirR.reset();
        topLpfL.reset(); topLpfR.reset();

        configureMicMode(initialTk600);
        stageBhum.prepare(sampleRate);

        preampGainSmooth = initialTk600 ? 1.95f : 1.0f;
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

    const bool isTk600 = mNoiseGateEnabled.load(std::memory_order_relaxed);
    gStudio.prepare(sampleRate, isTk600);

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

    if (burstFrames > 0) {
        const int32_t targetBuffer = std::max(burstFrames * 2, 256);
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

    // Generic FIRST: Full-bandwidth clean mic audio without Android VoicePerformance hollowness/AEC!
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
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Camcorder, mInputDeviceId);
    }
    if (inResult != oboe::Result::OK) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Unprocessed, mInputDeviceId);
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

    // Ultra-tight 6ms pre-roll keeps ear monitoring immediate & phase-natural
    oboe::Result startIn = mInputStream->requestStart();
    if (startIn == oboe::Result::OK) {
        std::this_thread::sleep_for(std::chrono::milliseconds(6));
    }
    oboe::Result startOut = mOutputStream->requestStart();

    if (startIn != oboe::Result::OK || startOut != oboe::Result::OK) {
        LOGE("Failed to start streams. In=%s Out=%s",
             oboe::convertToText(startIn), oboe::convertToText(startOut));
        closeStreamsLocked();
        return false;
    }

    LOGI("DDM Sweet Studio Naat Engine Started | Rate=%d Hz | Burst=%d | InCh=%d | OutCh=%d",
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

// Smart Controls (mNoiseGateEnabled = JTS TK-600 Mode; mVocalShine = Stage Bass Punch "Bhum-Bhum")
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
    return softKneeClip(sample, 0.89f, 0.965f);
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

    // 1. Drain available input frames into tight Ring Buffer (zero clicks, ultra-low latency)
    for (int readTry = 0; readTry < 4; ++readTry) {
        auto readResult = mInputStream->read(mInputScratch.data(), framesToProcess, 0);
        if (!readResult || readResult.value() <= 0) break;
        const int32_t got = std::min(readResult.value(), framesToProcess);
        for (int32_t i = 0; i < got; ++i) {
            const float l = sanitizeSample(mInputScratch[i * inCh]);
            const float r = (inCh > 1) ? sanitizeSample(mInputScratch[i * inCh + 1]) : l;
            gStudio.inputFifo.push(l, r);
        }
        if (got < framesToProcess) break;
    }

    // Tight 2-burst max cushion (~8ms) eliminates phasey ear delay while keeping audio smooth
    gStudio.inputFifo.trimToMax(static_cast<size_t>(std::max(framesToProcess * 2, 384)));

    if (mClearDelayRequested.exchange(false, std::memory_order_relaxed)) {
        mDualDelay.clear();
    }
    if (mClearReverbRequested.exchange(false, std::memory_order_relaxed)) {
        mReverb.clear();
    }

    const float sr = static_cast<float>(std::max(8000, mSampleRate.load(std::memory_order_relaxed)));

    // Mic Mode Switch (true = JTS TK-600 Dynamic Mic via iRig, false = Mobile Mic)
    const bool isTk600Mode = mNoiseGateEnabled.load(std::memory_order_relaxed);
    if (isTk600Mode != gStudio.lastTk600Mode) {
        gStudio.configureMicMode(isTk600Mode);
    }

    // Stage PA Subwoofer "Bhum-Bhum" Punch Amount
    const float bhumAmount = mVocalShine.load(std::memory_order_relaxed);

    mInputGainSmoother.setTarget(mTargetInputGain.load(std::memory_order_relaxed));
    mOutputGainSmoother.setTarget(mTargetOutputGain.load(std::memory_order_relaxed));

    // Steady linear gain from Soft-Voice slider (zero noise pumping)
    const float softBoost = mSoftVoiceBoost.load(std::memory_order_relaxed);
    const float steadyBoostGain = 1.0f + softBoost * 0.45f;

    // Natural User EQ (full warm low-end preserved, clean mid/high response)
    VocalEqParams eqParams;
    eqParams.enabled = mEqEnabled.load(std::memory_order_relaxed);
    eqParams.lowGainDb = std::clamp(mEqLowGainDb.load(std::memory_order_relaxed), -12.0f, 10.0f);
    eqParams.midFreqHz = mEqMidFreqHz.load(std::memory_order_relaxed);
    eqParams.midGainDb = std::clamp(mEqMidGainDb.load(std::memory_order_relaxed) * 0.70f, -10.0f, 8.0f);
    eqParams.highGainDb = std::clamp(mEqHighGainDb.load(std::memory_order_relaxed) * 0.65f, -10.0f, 8.0f);
    mVocalChain.setEqParams(eqParams);

    // Gentle studio compressor (keeps vocal sweet & silky, never squashed)
    VocalCompParams compParams;
    compParams.enabled = mCompEnabled.load(std::memory_order_relaxed);
    compParams.thresholdDb = mCompThresholdDb.load(std::memory_order_relaxed);
    compParams.ratio = std::clamp(mCompRatio.load(std::memory_order_relaxed), 1.0f, 3.0f);
    compParams.attackMs = mCompAttackMs.load(std::memory_order_relaxed);
    compParams.releaseMs = mCompReleaseMs.load(std::memory_order_relaxed);
    compParams.makeupGainDb = std::clamp(mCompMakeupDb.load(std::memory_order_relaxed) * 0.25f, 0.0f, 3.0f);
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

    const float preampSmoothCoeff = 1.0f - std::exp(-1.0f / (0.025f * sr));
    // Calibrated clean headroom with Generic PGA: picks up soft voice easily without clipping loud notes
    const float targetPreamp = isTk600Mode ? 1.95f : 1.0f;

    const float limAtk = 1.0f - std::exp(-1.0f / (0.0012f * sr));
    const float limRel = 1.0f - std::exp(-1.0f / (0.095f * sr));

    const bool recordingNow = mIsRecording.load(std::memory_order_acquire);
    size_t recWrite = mRecWritePos.load(std::memory_order_relaxed);
    const size_t recRead = mRecReadPos.load(std::memory_order_acquire);

    if (!recordingNow) {
        gStudio.recLimEnv = 0.0f;
    }

    float localInPeak = 0.0f;
    float localOutPeak = 0.0f;
    bool clipped = false;

    for (int32_t i = 0; i < framesToProcess; ++i) {
        float inL = 0.0f;
        float inR = 0.0f;
        gStudio.inputFifo.pop(inL, inR);

        gStudio.preampGainSmooth += preampSmoothCoeff * (targetPreamp - gStudio.preampGainSmooth);
        const float inGain = mInputGainSmoother.process() * gStudio.preampGainSmooth * steadyBoostGain;
        const float outGain = mOutputGainSmoother.process();

        // 2. Clean open preamp with generous headroom (no squashing/harsh clipping!)
        inL = softKneeClip(inL * inGain, 0.88f, 0.97f);
        inR = softKneeClip(inR * inGain, 0.88f, 0.97f);

        // 3. Sweet Studio Vocal Tone: 70 Hz clean bottom -> 220 Hz warmth -> 2.8 kHz ear-comfort -> silky air
        inL = gStudio.dcHpfL.process(inL);
        inR = gStudio.dcHpfR.process(inR);

        inL = gStudio.warmthL.process(inL);
        inR = gStudio.warmthR.process(inR);

        inL = gStudio.harshDipL.process(inL);
        inR = gStudio.harshDipR.process(inR);

        inL = gStudio.topLpfL.process(gStudio.silkAirL.process(inL));
        inR = gStudio.topLpfR.process(gStudio.silkAirR.process(inR));

        const float rawAbs = std::max(std::fabs(inL), std::fabs(inR));
        localInPeak = std::max(localInPeak, rawAbs);

        const float cleanDryMono = 0.5f * (inL + inR);

        float dryL = inL;
        float dryR = inR;

        // 4. User Vocal EQ + Gentle Compressor
        if (!globalBypass) {
            mVocalChain.processSample(dryL, dryR, dryL, dryR);
        }

        // 5. Lush Cohesive Studio Routing (Dry + Crisp Echo + Sweetly Glued Hall Reverb)
        float delayedL = dryL;
        float delayedR = dryR;
        mDualDelay.processSample(dryL, dryR, delayedL, delayedR);
        const float delayWetL = sanitizeSample(delayedL - dryL);
        const float delayWetR = sanitizeSample(delayedR - dryR);

        // Blend dry + 45% of delay into silky Hall Reverb so vocal and echo melt together sweetly
        const float revInL = dryL + delayWetL * 0.45f;
        const float revInR = dryR + delayWetR * 0.45f;
        float reverbedL = revInL;
        float reverbedR = revInR;
        mReverb.processSample(revInL, revInR, reverbedL, reverbedR);
        const float revWetL = sanitizeSample(reverbedL - revInL);
        const float revWetR = sanitizeSample(reverbedR - revInR);

        float procL = dryL + delayWetL + revWetL;
        float procR = dryR + delayWetR + revWetR;

        // 6. Stage PA Subwoofer "Bhum-Bhum" Punch (ONLY on sudden loud jhatka words)
        if (!globalBypass && bhumAmount > 0.005f) {
            const float subPunch = gStudio.stageBhum.process(cleanDryMono, bhumAmount);
            procL += subPunch;
            procR += subPunch;
        }

        // 7. Smooth Clean Output Stage (Open, sweet, zero ear fatigue)
        const float liveDrive = outGain * 1.25f;
        float liveL = sanitizeSample(procL * liveDrive);
        float liveR = sanitizeSample(procR * liveDrive);

        const float livePeak = std::max(std::fabs(liveL), std::fabs(liveR));
        if (livePeak > mLimiterEnv) {
            mLimiterEnv += limAtk * (livePeak - mLimiterEnv);
        } else {
            mLimiterEnv += limRel * (livePeak - mLimiterEnv);
        }

        float liveLimGain = 1.0f;
        if (mLimiterEnv > 0.78f) {
            const float target = 0.78f + (mLimiterEnv - 0.78f) * 0.16f;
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

        // 8. Steady Loud & Sweet Studio WAV Recording
        if (recordingNow) {
            float recL = sanitizeSample(liveL * 1.45f);
            float recR = sanitizeSample(liveR * 1.45f);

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
