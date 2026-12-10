#ifndef DDM_AUDIO_ENGINE_H
#define DDM_AUDIO_ENGINE_H

#include <oboe/Oboe.h>
#include <atomic>
#include <mutex>
#include <vector>
#include "dsp/Smoother.h"
#include "dsp/DelayEngine.h"
#include "dsp/VocalChain.h"
#include "dsp/ReverbEngine.h"

namespace ddm {

class AudioEngine : public oboe::AudioStreamCallback {
public:
    AudioEngine();
    ~AudioEngine() override;

    bool start(int32_t requestedSampleRate, int32_t inputDeviceId, int32_t outputDeviceId);
    void stop();
    void reset();

    bool isRunning() const { return mIsRunning.load(std::memory_order_relaxed); }
    int32_t getActualSampleRate() const { return mSampleRate.load(std::memory_order_relaxed); }
    int32_t getFramesPerBurst() const { return mFramesPerBurst.load(std::memory_order_relaxed); }

    // Master Input / Output & Global Bypass
    void setInputGain(float gain);
    void setOutputGain(float gain);
    void setBypass(bool bypass);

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

    // Delay Engine A Controls (Thread-Safe Atomics)
    void setDelayAEnabled(bool enabled);
    void setDelayATimeMs(float ms);
    void setDelayAFeedback(float feedback);
    void setDelayAMix(float mix);
    void setDelayATone(float tone);
    void setDelayAPan(float pan);

    // Delay Engine B Controls (Thread-Safe Atomics)
    void setDelayBEnabled(bool enabled);
    void setDelayBTimeMs(float ms);
    void setDelayBFeedback(float feedback);
    void setDelayBMix(float mix);
    void setDelayBTone(float tone);
    void setDelayBPan(float pan);

    // Global Delay & Ping-Pong Controls
    void setDelayBypass(bool bypass);
    void setPingPong(bool pingPong);
    void setDelayMasterMix(float mix);
    void setDelayLowCut(float hz);
    void setDelayHighCut(float hz);
    void setDelayStereoWidth(float width);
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

    // Real-time metering getters
    float getInputPeak() const { return mInputPeak.load(std::memory_order_relaxed); }
    float getOutputPeak() const { return mOutputPeak.load(std::memory_order_relaxed); }
    float getCompGainReductionDb() const { return mCompGainReductionDb.load(std::memory_order_relaxed); }
    bool isClipping() const { return mIsClipping.load(std::memory_order_relaxed); }

    // Oboe real-time callbacks
    oboe::DataCallbackResult onAudioReady(
        oboe::AudioStream *audioStream,
        void *audioData,
        int32_t numFrames) override;

    void onErrorAfterClose(
        oboe::AudioStream *audioStream,
        oboe::Result error) override;

private:
    bool openStreamsLocked();
    void closeStreamsLocked();
    inline float softClip(float sample) const;

    static constexpr int32_t kMaxBufferFrames = 4096;

    std::mutex mEngineMutex;
    std::shared_ptr<oboe::AudioStream> mInputStream;
    std::shared_ptr<oboe::AudioStream> mOutputStream;

    std::vector<float> mInputScratch;

    int32_t mRequestedSampleRate = 0;
    int32_t mInputDeviceId = oboe::kUnspecified;
    int32_t mOutputDeviceId = oboe::kUnspecified;
    int32_t mInputChannelCount = 1;
    int32_t mOutputChannelCount = 2;

    std::atomic<bool> mShouldRun{false};
    std::atomic<bool> mIsRunning{false};
    std::atomic<int32_t> mSampleRate{48000};
    std::atomic<int32_t> mFramesPerBurst{192};

    // Master controls
    std::atomic<float> mTargetInputGain{1.0f};
    std::atomic<float> mTargetOutputGain{1.0f};
    std::atomic<bool> mBypass{false};

    // Vocal EQ atomic parameters
    std::atomic<bool> mEqEnabled{true};
    std::atomic<float> mEqLowGainDb{0.0f};
    std::atomic<float> mEqMidFreqHz{2400.0f};
    std::atomic<float> mEqMidGainDb{1.5f};
    std::atomic<float> mEqHighGainDb{1.0f};

    // Vocal Compressor atomic parameters
    std::atomic<bool> mCompEnabled{true};
    std::atomic<float> mCompThresholdDb{-18.0f};
    std::atomic<float> mCompRatio{3.0f};
    std::atomic<float> mCompAttackMs{12.0f};
    std::atomic<float> mCompReleaseMs{120.0f};
    std::atomic<float> mCompMakeupDb{2.0f};

    // Delay A atomic parameters
    std::atomic<bool> mDelayAEnabled{true};
    std::atomic<float> mDelayATimeMs{380.0f};
    std::atomic<float> mDelayAFeedback{0.35f};
    std::atomic<float> mDelayAMix{0.45f};
    std::atomic<float> mDelayATone{0.45f};
    std::atomic<float> mDelayAPan{-0.15f};

    // Delay B atomic parameters
    std::atomic<bool> mDelayBEnabled{false};
    std::atomic<float> mDelayBTimeMs{570.0f};
    std::atomic<float> mDelayBFeedback{0.30f};
    std::atomic<float> mDelayBMix{0.35f};
    std::atomic<float> mDelayBTone{0.40f};
    std::atomic<float> mDelayBPan{0.15f};

    // Global Delay atomic parameters
    std::atomic<bool> mDelayBypass{false};
    std::atomic<bool> mPingPong{false};
    std::atomic<float> mDelayMasterMix{0.50f};
    std::atomic<float> mDelayLowCutHz{110.0f};
    std::atomic<float> mDelayHighCutHz{7200.0f};
    std::atomic<float> mDelayStereoWidth{1.0f};
    std::atomic<bool> mClearDelayRequested{false};

    // Reverb atomic parameters
    std::atomic<bool> mReverbEnabled{true};
    std::atomic<int32_t> mReverbMode{0};
    std::atomic<float> mReverbRoomSize{0.72f};
    std::atomic<float> mReverbDamping{0.45f};
    std::atomic<float> mReverbPreDelayMs{28.0f};
    std::atomic<float> mReverbLowCutHz{140.0f};
    std::atomic<float> mReverbWidth{1.0f};
    std::atomic<float> mReverbMix{0.32f};
    std::atomic<bool> mClearReverbRequested{false};

    // Meters
    std::atomic<float> mInputPeak{0.0f};
    std::atomic<float> mOutputPeak{0.0f};
    std::atomic<float> mCompGainReductionDb{0.0f};
    std::atomic<bool> mIsClipping{false};

    OnePoleSmoother mInputGainSmoother;
    OnePoleSmoother mOutputGainSmoother;
    VocalChain mVocalChain;
    DualDelayEngine mDualDelay;
    ReverbEngine mReverb;
};

} // namespace ddm

#endif // DDM_AUDIO_ENGINE_H
