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
constexpr size_t kInputFifoFrames = 4096; // Power of 2 (~85ms stereo ring buffer)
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

// Clean 2nd-order Biquad Filter (HPF, LPF, Peaking EQ)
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

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return sanitizeSample(y);
    }
};

// Dedicated Input Ring Buffer: Stops sample drops & "phad-phad" jitter between mic and output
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

// Phase-Coherent 3-Band Non-Pumping Spectral Denoiser
// Suppresses internal circuit hiss smoothly BOTH while speaking AND while silent (zero gate pumping!)
struct ThreeBandDenoiser {
    // Complementary 1-pole splits at 650 Hz and 3400 Hz (band1 + band2 + band3 == exact original signal)
    float lp1L = 0.0f, lp1R = 0.0f;
    float lp2L = 0.0f, lp2R = 0.0f;
    float c1 = 0.08f;
    float c2 = 0.35f;

    float env[3] = {0.0f, 0.0f, 0.0f};
    float floorEst[3] = {0.002f, 0.002f, 0.0025f};
    float gain[3] = {1.0f, 1.0f, 1.0f};

    float envAtk = 0.1f, envRel = 0.01f;
    float floorDown = 0.005f, floorUp = 0.0001f;
    float gainAtk = 0.05f, gainRel = 0.005f;

    void prepare(float sampleRate) {
        const float sr = std::max(sampleRate, 8000.0f);
        c1 = 1.0f - std::exp(-kTwoPi * 650.0f / sr);
        c2 = 1.0f - std::exp(-kTwoPi * 3400.0f / sr);

        envAtk = 1.0f - std::exp(-1.0f / (0.004f * sr));
        envRel = 1.0f - std::exp(-1.0f / (0.080f * sr));
        floorDown = 1.0f - std::exp(-1.0f / (0.160f * sr));
        floorUp = 1.0f - std::exp(-1.0f / (5.500f * sr)); // Very slow rise so voice never raises noise floor
        gainAtk = 1.0f - std::exp(-1.0f / (0.005f * sr));
        gainRel = 1.0f - std::exp(-1.0f / (0.075f * sr));

        reset();
    }

    void reset() {
        lp1L = lp1R = 0.0f;
        lp2L = lp2R = 0.0f;
        for (int b = 0; b < 3; ++b) {
            env[b] = 0.0f;
            floorEst[b] = 0.0018f;
            gain[b] = 1.0f;
        }
    }

    inline void process(float& l, float& r, bool isTk600Mode) {
        lp1L += c1 * (l - lp1L);
        lp1R += c1 * (r - lp1R);
        lp2L += c2 * (l - lp2L);
        lp2R += c2 * (r - lp2R);

        const float bL[3] = { lp1L, lp2L - lp1L, l - lp2L };
        const float bR[3] = { lp1R, lp2R - lp1R, r - lp2R };

        // Stronger hiss cleanup in JTS TK-600 mode (higher preamp gain), gentler in Mobile Mic mode
        const float overSub[3] = {
            isTk600Mode ? 1.85f : 1.35f,
            isTk600Mode ? 2.05f : 1.45f,
            isTk600Mode ? 2.85f : 1.85f
        };
        const float minGain[3] = {
            isTk600Mode ? 0.025f : 0.05f,
            isTk600Mode ? 0.020f : 0.04f,
            isTk600Mode ? 0.015f : 0.03f
        };
        const float minFloor[3] = {
            isTk600Mode ? 0.0012f : 0.0007f,
            isTk600Mode ? 0.0012f : 0.0007f,
            isTk600Mode ? 0.0018f : 0.0009f
        };
        const float maxFloor[3] = {
            isTk600Mode ? 0.035f : 0.018f,
            isTk600Mode ? 0.030f : 0.016f,
            isTk600Mode ? 0.045f : 0.022f
        };

        float outL = 0.0f;
        float outR = 0.0f;

        for (int b = 0; b < 3; ++b) {
            const float mag = std::max(std::fabs(bL[b]), std::fabs(bR[b]));
            env[b] += ((mag > env[b]) ? envAtk : envRel) * (mag - env[b]);

            if (env[b] < floorEst[b]) {
                floorEst[b] += floorDown * (env[b] - floorEst[b]);
            } else {
                floorEst[b] += floorUp * (env[b] - floorEst[b]);
            }
            floorEst[b] = std::clamp(floorEst[b], minFloor[b], maxFloor[b]);

            // Smooth Wiener spectral subtraction per band (no harsh gate switching)
            const float sigSq = env[b] * env[b];
            const float noiseSq = (floorEst[b] * overSub[b]) * (floorEst[b] * overSub[b]);
            float targetGain = (sigSq > noiseSq)
                ? ((sigSq - noiseSq) / (sigSq + 1e-10f))
                : 0.0f;
            targetGain = std::clamp(minGain[b] + (1.0f - minGain[b]) * targetGain, minGain[b], 1.0f);

            gain[b] += ((targetGain > gain[b]) ? gainAtk : gainRel) * (targetGain - gain[b]);
            outL += bL[b] * gain[b];
            outR += bR[b] * gain[b];
        }

        l = sanitizeSample(outL);
        r = sanitizeSample(outR);
    }
};

// Stage PA Subwoofer "Bhum-Bhum" Transient Generator:
// - ZERO bass on normal/soft voice (100% light original vocal)
// - Triggers deep warm 46-94 Hz PA cabinet "bhum..." ONLY when reciter hits a sudden loud "jhatka" word
struct StageBhumGenerator {
    CleanBiquad fundLp;     // Isolates vocal fundamental (~215 Hz) for pitch-tracked sub-octave
    CleanBiquad subLp;      // Shapes warm 94 Hz PA subwoofer cabinet resonance
    CleanBiquad subHp;      // Removes sub-46 Hz rumble so earphones/speakers stay clean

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
        subLp.setLowPass(sr, 94.0f, 1.55f); // Warm PA subwoofer cabinet resonance around 75-94 Hz

        subHp.reset();
        subHp.setHighPass(sr, 46.0f, 0.7071f);

        fastAtk = 1.0f - std::exp(-1.0f / (0.003f * sr));
        fastRel = 1.0f - std::exp(-1.0f / (0.032f * sr));
        slowAtk = 1.0f - std::exp(-1.0f / (0.068f * sr));
        slowRel = 1.0f - std::exp(-1.0f / (0.190f * sr));
        bhumAtk = 1.0f - std::exp(-1.0f / (0.012f * sr));
        bhumRel = 1.0f - std::exp(-1.0f / (0.215f * sr)); // Natural big-speaker "bhum..." bloom decay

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

        // Jhatka (sudden punch) detector: ONLY fires when fast vocal attack spikes sharply above steady voice!
        float jhatkaTarget = 0.0f;
        if (fastEnv > 0.075f && fastEnv > (slowEnv * 1.24f)) {
            const float jump = (fastEnv - slowEnv * 1.24f) * 5.2f;
            jhatkaTarget = std::clamp(jump, 0.0f, 1.0f);
        }
        bhumEnv += ((jhatkaTarget > bhumEnv) ? bhumAtk : bhumRel) * (jhatkaTarget - bhumEnv);

        // Pitch-tracked sub-octave divider driven by reciter's own vocal fundamental
        const float fund = fundLp.process(dryMono);
        const float absFund = std::fabs(fund);
        fundEnv += ((absFund > fundEnv) ? fastAtk : fastRel) * (absFund - fundEnv);

        if (!wasPositive && fund > 0.0025f) {
            wasPositive = true;
            subSign = -subSign;
        } else if (wasPositive && fund < -0.0025f) {
            wasPositive = false;
        }

        // Pure warm subwoofer cabinet wave (46-94 Hz), gated strictly by the jhatka envelope
        const float rawSub = subSign * std::clamp(fundEnv * 2.4f, 0.0f, 0.85f);
        const float shapedSub = subHp.process(subLp.process(rawSub));

        if (bhumEnv <= 0.001f) {
            return 0.0f;
        }

        const float shapedEnv = bhumEnv * (0.45f + 0.55f * bhumEnv);
        const float subOut = shapedSub * shapedEnv * amount * 1.15f;
        return softKneeClip(subOut, 0.28f, 0.44f);
    }
};

// Complete Studio Audio State (Zero header changes required)
struct StudioAudioChain {
    InputRingBuffer inputFifo;

    // 4th-order High-Pass (135 Hz in JTS TK-600 mode, 105 Hz in Mobile Mic mode)
    CleanBiquad hpf1L, hpf1R;
    CleanBiquad hpf2L, hpf2R;

    // Subtle proximity mud dip at 260 Hz ONLY active in JTS TK-600 mode (gives open, light vocal feel)
    CleanBiquad tkMudDipL, tkMudDipR;

    ThreeBandDenoiser denoiser;
    StageBhumGenerator stageBhum;

    bool lastTk600Mode = true;
    float preampGainSmooth = 3.25f;
    float sampleRate = 48000.0f;

    // Dedicated Loud WAV Recording Mastering Maximizer
    float recRmsSq = 0.0f;
    float recAgcGain = 1.0f;
    float recLimEnv = 0.0f;

    void configureMicMode(bool isTk600) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float hpFreq = isTk600 ? 135.0f : 105.0f;
        hpf1L.setHighPass(sr, hpFreq, 0.5412f);
        hpf1R.setHighPass(sr, hpFreq, 0.5412f);
        hpf2L.setHighPass(sr, hpFreq, 1.3065f);
        hpf2R.setHighPass(sr, hpFreq, 1.3065f);

        // Gently lightens TK-600 close-mic boxiness without thinning the voice
        tkMudDipL.setPeakingEq(sr, 260.0f, 1.1f, isTk600 ? -2.2f : 0.0f);
        tkMudDipR.setPeakingEq(sr, 260.0f, 1.1f, isTk600 ? -2.2f : 0.0f);

        lastTk600Mode = isTk600;
    }

    void prepare(float sr, bool initialTk600) {
        sampleRate = std::max(sr, 8000.0f);
        inputFifo.reset();
        hpf1L.reset(); hpf1R.reset();
        hpf2L.reset(); hpf2R.reset();
        tkMudDipL.reset(); tkMudDipR.reset();

        configureMicMode(initialTk600);
        denoiser.prepare(sampleRate);
        stageBhum.prepare(sampleRate);

        preampGainSmooth = initialTk600 ? 3.25f : 1.0f;
        recRmsSq = 0.0f;
        recAgcGain = 1.0f;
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

    // mNoiseGateEnabled carries Mic Mode cleanly (true = JTS TK-600 Dynamic Mic, false = Mobile Mic)
    const bool isTk600 = mNoiseGateEnabled.load(std::memory_order_relaxed);
    gStudio.prepare(sampleRate, isTk600);

    // Legacy filters kept bypassed for 100% clean original voice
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

    // Prefer Unprocessed first for dynamic mic / clean audio (no phone-call AGC pumping!)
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

    oboe::Result inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Unprocessed, mInputDeviceId);
    if (inResult != oboe::Result::OK) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Generic, mInputDeviceId);
    }
    if (inResult != oboe::Result::OK) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::VoiceRecognition, mInputDeviceId);
    }
    if (inResult != oboe::Result::OK && mInputDeviceId != oboe::kUnspecified) {
        inResult = tryOpenInput(oboe::PerformanceMode::LowLatency, oboe::InputPreset::Unprocessed, oboe::kUnspecified);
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

    // Pre-start input 14ms before output so dedicated ring buffer starts with a clean cushion
    oboe::Result startIn = mInputStream->requestStart();
    if (startIn == oboe::Result::OK) {
        std::this_thread::sleep_for(std::chrono::milliseconds(14));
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

    // 1. Drain ALL available input frames into dedicated Ring Buffer (eliminates sample drops & "phad-phad"!)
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

    // Keep ring buffer cushion ultra-low-latency (max ~4 bursts)
    gStudio.inputFifo.trimToMax(static_cast<size_t>(std::max(framesToProcess * 4, 768)));

    if (mClearDelayRequested.exchange(false, std::memory_order_relaxed)) {
        mDualDelay.clear();
    }
    if (mClearReverbRequested.exchange(false, std::memory_order_relaxed)) {
        mReverb.clear();
    }

    const float sr = static_cast<float>(std::max(8000, mSampleRate.load(std::memory_order_relaxed)));

    // Mic Mode Switch (true = JTS TK-600 Dynamic Mic High-Gain Mode, false = Mobile Mic Mode)
    const bool isTk600Mode = mNoiseGateEnabled.load(std::memory_order_relaxed);
    if (isTk600Mode != gStudio.lastTk600Mode) {
        gStudio.configureMicMode(isTk600Mode);
    }

    // Stage PA Subwoofer "Bhum-Bhum" Punch Amount (0.0 = OFF, up to 1.0 = Deep Stage Punch)
    const float bhumAmount = mVocalShine.load(std::memory_order_relaxed);

    mInputGainSmoother.setTarget(mTargetInputGain.load(std::memory_order_relaxed));
    mOutputGainSmoother.setTarget(mTargetOutputGain.load(std::memory_order_relaxed));

    const float softBoost = mSoftVoiceBoost.load(std::memory_order_relaxed);

    // Light & Transparent Vocal EQ + Gentle Compressor (Zero heavy mud or gain stacking)
    VocalEqParams eqParams;
    eqParams.enabled = mEqEnabled.load(std::memory_order_relaxed);
    eqParams.lowGainDb = std::clamp(mEqLowGainDb.load(std::memory_order_relaxed) - 1.2f, -12.0f, 8.0f);
    eqParams.midFreqHz = mEqMidFreqHz.load(std::memory_order_relaxed);
    eqParams.midGainDb = std::clamp(mEqMidGainDb.load(std::memory_order_relaxed) * 0.65f, -10.0f, 10.0f);
    eqParams.highGainDb = std::clamp(mEqHighGainDb.load(std::memory_order_relaxed) * 0.60f, -10.0f, 10.0f);
    mVocalChain.setEqParams(eqParams);

    VocalCompParams compParams;
    compParams.enabled = mCompEnabled.load(std::memory_order_relaxed);
    compParams.thresholdDb = mCompThresholdDb.load(std::memory_order_relaxed);
    compParams.ratio = std::clamp(mCompRatio.load(std::memory_order_relaxed), 1.0f, 4.5f);
    compParams.attackMs = mCompAttackMs.load(std::memory_order_relaxed);
    compParams.releaseMs = mCompReleaseMs.load(std::memory_order_relaxed);
    compParams.makeupGainDb = std::clamp(mCompMakeupDb.load(std::memory_order_relaxed) * 0.45f, 0.0f, 6.0f);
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
    const float targetPreamp = isTk600Mode ? 3.25f : 1.0f;

    const float lvlAtk = 1.0f - std::exp(-1.0f / (0.040f * sr));
    const float lvlRel = 1.0f - std::exp(-1.0f / (0.380f * sr));

    const float limAtk = 1.0f - std::exp(-1.0f / (0.0012f * sr));
    const float limRel = 1.0f - std::exp(-1.0f / (0.090f * sr));

    const float recRmsCoeff = 1.0f - std::exp(-1.0f / (0.090f * sr));
    const float recAgcAtk = 1.0f - std::exp(-1.0f / (0.035f * sr));
    const float recAgcRel = 1.0f - std::exp(-1.0f / (0.520f * sr));

    const bool recordingNow = mIsRecording.load(std::memory_order_acquire);
    size_t recWrite = mRecWritePos.load(std::memory_order_relaxed);
    const size_t recRead = mRecReadPos.load(std::memory_order_acquire);

    if (!recordingNow) {
        gStudio.recRmsSq = 0.0f;
        gStudio.recAgcGain = 1.0f;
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
        const float inGain = mInputGainSmoother.process() * gStudio.preampGainSmooth;
        const float outGain = mOutputGainSmoother.process();

        // Single clean preamp stage with smooth overload guard (no digital harshness on loud words)
        inL = softKneeClip(inL * inGain, 0.82f, 0.96f);
        inR = softKneeClip(inR * inGain, 0.82f, 0.96f);

        // 2. Breath/Wind High-Pass + TK-600 Lightness (135 Hz + gentle 260 Hz dip in TK-600 mode)
        inL = gStudio.hpf2L.process(gStudio.hpf1L.process(inL));
        inR = gStudio.hpf2R.process(gStudio.hpf1R.process(inR));
        if (isTk600Mode) {
            inL = gStudio.tkMudDipL.process(inL);
            inR = gStudio.tkMudDipR.process(inR);
        }

        const float rawAbs = std::max(std::fabs(inL), std::fabs(inR));
        localInPeak = std::max(localInPeak, rawAbs);

        // 3. 3-Band Continuous Non-Pumping Denoiser (clean BOTH while speaking & silent!)
        gStudio.denoiser.process(inL, inR, isTk600Mode);

        // 4. Noise-Safe Gentle Voice Leveler (lifts quiet vocals cleanly without ever pumping hiss)
        if (softBoost > 0.01f) {
            const float cleanAbs = std::max(std::fabs(inL), std::fabs(inR));
            if (cleanAbs > mLevelerEnv) {
                mLevelerEnv += lvlAtk * (cleanAbs - mLevelerEnv);
            } else {
                mLevelerEnv += lvlRel * (cleanAbs - mLevelerEnv);
            }

            float targetLvlGain = 1.0f;
            if (mLevelerEnv > 0.025f) {
                const float targetLevel = 0.28f + softBoost * 0.09f;
                const float maxLift = 1.0f + softBoost * 0.68f;
                targetLvlGain = std::clamp(targetLevel / mLevelerEnv, 0.62f, maxLift);
            }
            mLevelerGain += ((targetLvlGain < mLevelerGain) ? lvlAtk : lvlRel) * (targetLvlGain - mLevelerGain);
            inL *= mLevelerGain;
            inR *= mLevelerGain;
        }

        // Save clean dry mono BEFORE delay/reverb to drive the Jhatka "Bhum-Bhum" sub-punch cleanly
        const float cleanDryMono = 0.5f * (inL + inR);

        float procL = inL;
        float procR = inR;

        // 5. Light & Natural Vocal EQ + Compressor
        if (!globalBypass) {
            mVocalChain.processSample(procL, procR, procL, procR);
        }

        // 6. Clean BOSS DD Echo (180 Hz light repeats) + Same Smooth Ping-Pong
        mDualDelay.processSample(procL, procR, procL, procR);

        // 7. Stereo Hall / Plate / Room Reverb
        mReverb.processSample(procL, procR, procL, procR);

        // 8. Stage PA Subwoofer "Bhum-Bhum" Punch (ONLY on sudden loud jhatka words; zero bass on normal voice!)
        if (!globalBypass && bhumAmount > 0.005f) {
            const float subPunch = gStudio.stageBhum.process(cleanDryMono, bhumAmount);
            procL += subPunch;
            procR += subPunch;
        }

        // 9. Clean Speaker / Earphone Output Stage (Loud, Punchy & Zero Distortion on Loud Recitation)
        const float liveDrive = outGain * 1.48f;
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

        // 10. Dedicated Loud & Clean Studio WAV Recording Maximizer
        if (recordingNow) {
            const float monoSq = 0.5f * (liveL * liveL + liveR * liveR);
            gStudio.recRmsSq += recRmsCoeff * (monoSq - gStudio.recRmsSq);
            const float recRms = std::sqrt(std::max(gStudio.recRmsSq, 0.0f));

            // Boosts active clean vocals/echo to full loud level; stays 1.0x in silence so noise never rises
            float desiredRecGain = 1.0f;
            if (recRms > 0.018f) {
                desiredRecGain = std::clamp(0.32f / recRms, 1.35f, 3.20f);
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
