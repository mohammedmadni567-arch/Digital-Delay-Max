#ifndef DDM_AUDIO_ENGINE_H
#define DDM_AUDIO_ENGINE_H

#include <oboe/Oboe.h>
#include <atomic>
#include <cstdint>
#include <cmath>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

#include "dsp/Smoother.h"
#include "dsp/VocalChain.h"
#include "dsp/DelayEngine.h"
#include "dsp/ReverbEngine.h"

namespace ddm {

// Lightweight self-contained biquad for Vocal Shine, Anti-Seeti notches, and De-Esser sidechain
struct ProBiquad {
    float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
    float a1 = 0.0f, a2 = 0.0f;
    float z1 = 0.0f, z2 = 0.0f;

    void reset() {
        z1 = 0.0f;
        z2 = 0.0f;
    }

    void setHighShelf(float sampleRate, float freqHz, float gainDb) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float A = std::pow(10.0f, gainDb / 40.0f);
        const float w0 = 6.28318530718f * std::clamp(freqHz, 1000.0f, sr * 0.45f) / sr;
        const float cosW = std::cos(w0);
        const float sinW = std::sin(w0);
        const float alpha = sinW * 0.5f * std::sqrt((A + 1.0f / A) * (1.0f / 0.85f - 1.0f) + 2.0f);
        const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;

        const float a0 = (A + 1.0f) - (A - 1.0f) * cosW + twoSqrtAAlpha;
        b0 = (A * ((A + 1.0f) + (A - 1.0f) * cosW + twoSqrtAAlpha)) / a0;
        b1 = (-2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosW)) / a0;
        b2 = (A * ((A + 1.0f) + (A - 1.0f) * cosW - twoSqrtAAlpha)) / a0;
        a1 = (2.0f * ((A - 1.0f) - (A + 1.0f) * cosW)) / a0;
        a2 = ((A + 1.0f) - (A - 1.0f) * cosW - twoSqrtAAlpha) / a0;
    }

    void setNotch(float sampleRate, float freqHz, float q) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float w0 = 6.28318530718f * std::clamp(freqHz, 200.0f, sr * 0.45f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(q, 0.5f));
        const float a0 = 1.0f + alpha;

        b0 = 1.0f / a0;
        b1 = (-2.0f * cosW) / a0;
        b2 = 1.0f / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    void setBandPass(float sampleRate, float freqHz, float q) {
        const float sr = std::max(sampleRate, 8000.0f);
        const float w0 = 6.28318530718f * std::clamp(freqHz, 500.0f, sr * 0.45f) / sr;
        const float cosW = std::cos(w0);
        const float alpha = std::sin(w0) / (2.0f * std::max(q, 0.5f));
        const float a0 = 1.0f + alpha;

        b0 = alpha / a0;
        b1 = 0.0f;
        b2 = -alpha / a0;
        a1 = (-2.0f * cosW) / a0;
        a2 = (1.0f - alpha) / a0;
    }

    inline float process(float x) {
        const float y = b0 * x + z1;
        z1 = b1 * x - a1 * y + z2;
        z2 = b2 * x - a2 * y;
        return y;
    }
};

class AudioEngine : public oboe::AudioStreamDataCallback,
                    public oboe::AudioStreamErrorCallback {
public:
    static constexpr int32_t kMaxBufferFrames = 4096;
    // Lock-free stereo float ring buffer (~1.36s @ 48kHz) for zero-glitch WAV recording
    static constexpr size_t kRecRingFloats = 131072;
    static constexpr size_t kRecRingMask = kRecRingFloats - 1;

    AudioEngine();
    ~AudioEngine() override;

    // Engine Lifecycle
    bool start(int32_t requestedSampleRate, int32_t inputDeviceId, int32_t outputDeviceId);
    void stop();
    void reset();

    bool isRunning() const { return mIsRunning.load(std::memory_order_relaxed); }
    int32_t getActualSampleRate() const { return mSampleRate.load(std::memory_order_relaxed); }
    int32_t getFramesPerBurst() const { return mFramesPerBurst.load(std::memory_order_relaxed); }

    // Master Input / Output & Smooth Bypass
    void setInputGain(float gain);
    void setOutputGain(float gain);
    void setBypass(bool bypass);

    // Smart Vocal Polish (Soft-Voice Auto-Leveler, Noise Gate, De-Esser, Anti-Seeti, Vocal Shine)
    void setSoftVoiceBoost(float amount);     // 0.0 to 1.0 (lifts quiet voice cleanly without noise/clip)
    void setNoiseGateEnabled(bool enabled);
    void setNoiseGateThreshold(float db);     // -60.0 to -15.0 dB
    void setDeEsserAmount(float amount);      // 0.0 to 1.0 (tames harsh s/sh)
    void setAntiFeedbackEnabled(bool enabled);// Anti-Seeti live speaker protection
    void setVocalShine(float amount);         // 0.0 to 1.0 (studio vocal khanak)

    // 3-Band Vocal EQ Controls
    void setEqEnabled(bool enabled);
    void setEqLowGain(float db);
    void setEqMidFreq(float hz);
    void setEqMidGain(float db);
    void setEqHighGain(float db);

    // Studio Vocal Compressor Controls
    void setCompEnabled(bool enabled);
    void setCompThreshold(float db);
    void setCompRatio(float ratio);
    void setCompAttack(float ms);
    void setCompRelease(float ms);
    void setCompMakeup(float db);

    // Delay Engine A (Echo 1) Controls
    void setDelayAEnabled(bool enabled);
    void setDelayAMode(int32_t mode); // 0..8 (50, 200, 800, 3.2s, ANLG, TAPE, MOD, WARM, DUCK)
    void setDelayATimeMs(float ms);
    void setDelayAFeedback(float feedback);
    void setDelayAMix(float mix);
    void setDelayATone(float tone);
    void setDelayAPan(float pan);

    // Delay Engine B (Echo 2) Controls
    void setDelayBEnabled(bool enabled);
    void setDelayBMode(int32_t mode); // 0..8
    void setDelayBTimeMs(float ms);
    void setDelayBFeedback(float feedback);
    void setDelayBMix(float mix);
    void setDelayBTone(float tone);
    void setDelayBPan(float pan);

    // Global Delay, Ping-Pong, Owais Circular Orbit & Hold Loop
    void setDelayMode(int32_t mode); // Alias for Delay A mode
    void setHoldLoop(bool hold);
    void setDelayBypass(bool bypass);
    void setPingPong(bool pingPong);
    void setDelayMasterMix(float mix);
    void setDelayLowCut(float hz);
    void setDelayHighCut(float hz);
    void setDelayStereoWidth(float width);
    void setOrbitDepth(float depth); // 0.0 to 1.0
    void clearDelayBuffers();

    // Stereo Reverb Controls (Hall / Plate / Room)
    void setReverbEnabled(bool enabled);
    void setReverbMode(int32_t mode);
    void setReverbRoomSize(float size);
    void setReverbDamping(float damping);
    void setReverbPreDelay(float ms);
    void setReverbLowCut(float hz);
    void setReverbWidth(float width);
    void setReverbMix(float mix);
    void clearReverbBuffers();

    // Studio 48kHz Stereo WAV Recording (captures live processed vocal + stereo echo)
    bool startRecording(const std::string& filePath);
    void stopRecording();
    bool isRecording() const { return mIsRecording.load(std::memory_order_relaxed); }
    int64_t getRecordingDurationMs() const;

    // Real-time Meters & Smart Sound-Check
    float getInputPeak() const { return mInputPeak.load(std::memory_order_relaxed); }
    float getOutputPeak() const { return mOutputPeak.load(std::memory_order_relaxed); }
    float getCompGainReductionDb() const { return mCompGainReductionDb.load(std::memory_order_relaxed); }
    bool isClipping() const { return mIsClipping.load(std::memory_order_relaxed); }

    // Oboe Callbacks
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream* audioStream,
        void* audioData,
        int32_t numFrames) override;

    void onErrorAfterClose(oboe::AudioStream* audioStream, oboe::Result error) override;

private:
    bool openStreamsLocked();
    void closeStreamsLocked();
    void prepareSmartVocalDsp(float sampleRate);
    void recorderThreadLoop(std::string filePath, int32_t sampleRate);
    inline float brickwallLimit(float sample);

    std::mutex mEngineMutex;
    std::shared_ptr<oboe::AudioStream> mInputStream;
    std::shared_ptr<oboe::AudioStream> mOutputStream;

    int32_t mRequestedSampleRate = 0;
    int32_t mInputDeviceId = oboe::kUnspecified;
    int32_t mOutputDeviceId = oboe::kUnspecified;
    int32_t mInputChannelCount = 1;
    int32_t mOutputChannelCount = 2;

    std::atomic<bool> mShouldRun{false};
    std::atomic<bool> mIsRunning{false};
    std::atomic<bool> mDrainInputPending{false};
    std::atomic<int32_t> mSampleRate{48000};
    std::atomic<int32_t> mFramesPerBurst{192};

    // Audio Thread Scratch Buffer
    std::vector<float> mInputScratch;

    // Master Parameter Atomics
    std::atomic<float> mTargetInputGain{1.25f};
    std::atomic<float> mTargetOutputGain{1.05f};
    std::atomic<bool> mBypass{false};

    // Smart Vocal Polish Atomics
    std::atomic<float> mSoftVoiceBoost{0.55f};
    std::atomic<bool> mNoiseGateEnabled{true};
    std::atomic<float> mNoiseGateThreshDb{-46.0f};
    std::atomic<float> mDeEsserAmount{0.35f};
    std::atomic<bool> mAntiFeedbackEnabled{false};
    std::atomic<float> mVocalShine{0.35f};

    // EQ Atomics
    std::atomic<bool> mEqEnabled{true};
    std::atomic<float> mEqLowGainDb{1.2f};
    std::atomic<float> mEqMidFreqHz{2500.0f};
    std::atomic<float> mEqMidGainDb{2.2f};
    std::atomic<float> mEqHighGainDb{1.8f};

    // Compressor Atomics
    std::atomic<bool> mCompEnabled{true};
    std::atomic<float> mCompThresholdDb{-19.0f};
    std::atomic<float> mCompRatio{3.0f};
    std::atomic<float> mCompAttackMs{10.0f};
    std::atomic<float> mCompReleaseMs{130.0f};
    std::atomic<float> mCompMakeupDb{2.2f};

    // Delay A (Echo 1) Atomics
    std::atomic<bool> mDelayAEnabled{true};
    std::atomic<int32_t> mDelayAMode{2}; // 800ms classic sweet spot
    std::atomic<float> mDelayATimeMs{390.0f};
    std::atomic<float> mDelayAFeedback{0.56f};
    std::atomic<float> mDelayAMix{0.82f};
    std::atomic<float> mDelayATone{0.90f};
    std::atomic<float> mDelayAPan{0.0f};

    // Delay B (Echo 2) Atomics
    std::atomic<bool> mDelayBEnabled{false};
    std::atomic<int32_t> mDelayBMode{6}; // MOD lush layer for Dual Echo
    std::atomic<float> mDelayBTimeMs{585.0f};
    std::atomic<float> mDelayBFeedback{0.44f};
    std::atomic<float> mDelayBMix{0.58f};
    std::atomic<float> mDelayBTone{0.88f};
    std::atomic<float> mDelayBPan{0.18f};

    // Global Delay Atomics
    std::atomic<bool> mHoldLoop{false};
    std::atomic<bool> mDelayBypass{false};
    std::atomic<bool> mPingPong{true};
    std::atomic<float> mDelayMasterMix{0.72f};
    std::atomic<float> mDelayLowCutHz{20.0f};
    std::atomic<float> mDelayHighCutHz{19500.0f};
    std::atomic<float> mDelayStereoWidth{1.22f};
    std::atomic<float> mOrbitDepth{0.78f};
    std::atomic<bool> mClearDelayRequested{false};

    // Reverb Atomics
    std::atomic<bool> mReverbEnabled{true};
    std::atomic<int32_t> mReverbMode{0};
    std::atomic<float> mReverbRoomSize{0.76f};
    std::atomic<float> mReverbDamping{0.38f};
    std::atomic<float> mReverbPreDelayMs{32.0f};
    std::atomic<float> mReverbLowCutHz{120.0f};
    std::atomic<float> mReverbWidth{1.15f};
    std::atomic<float> mReverbMix{0.26f};
    std::atomic<bool> mClearReverbRequested{false};

    // Real-time DSP Modules
    OnePoleSmoother mInputGainSmoother;
    OnePoleSmoother mOutputGainSmoother;
    VocalChain mVocalChain;
    DualDelayEngine mDualDelay;
    StereoReverbEngine mReverb;

    // Smart Vocal Polish DSP State (Audio Thread Only)
    float mGateEnv = 0.0f;
    float mGateGain = 1.0f;
    float mLevelerEnv = 0.0f;
    float mLevelerGain = 1.0f;
    float mDeEsserEnv = 0.0f;
    float mLimiterEnv = 0.0f;
    float mLastShineAmount = -1.0f;

    ProBiquad mDeEsserDetectL;
    ProBiquad mDeEsserDetectR;
    ProBiquad mShineFilterL;
    ProBiquad mShineFilterR;
    ProBiquad mAntiSeetiNotch1L;
    ProBiquad mAntiSeetiNotch1R;
    ProBiquad mAntiSeetiNotch2L;
    ProBiquad mAntiSeetiNotch2R;
    ProBiquad mAntiSeetiNotch3L;
    ProBiquad mAntiSeetiNotch3R;

    // Lock-Free WAV Recorder Members
    std::mutex mRecMutex;
    std::vector<float> mRecRingBuffer;
    std::atomic<size_t> mRecWritePos{0};
    std::atomic<size_t> mRecReadPos{0};
    std::atomic<bool> mIsRecording{false};
    std::atomic<bool> mRecThreadRunning{false};
    std::atomic<uint64_t> mRecordedFrames{0};
    std::thread mRecWriterThread;

    // Live Meter Atomics
    std::atomic<float> mInputPeak{0.0f};
    std::atomic<float> mOutputPeak{0.0f};
    std::atomic<float> mCompGainReductionDb{0.0f};
    std::atomic<bool> mIsClipping{false};
};

} // namespace ddm

#endif // DDM_AUDIO_ENGINE_H
