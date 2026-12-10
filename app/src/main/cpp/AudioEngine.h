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

    // BOSS DD-8 Mode, Hold Loop, Ping-Pong & Global Delay Controls
    void setDelayMode(int32_t mode);
    void setHoldLoop(bool hold);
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
    std::atomic<float> mTargetInputGain{1.15f};
    std::atomic<float> mTargetOutputGain{1.05f};
    std::atomic<bool> mBypass{false};

    // Vocal EQ atomic parameters
    std::atomic<bool> mEqEnabled{true};
    std::atomic<float> mEqLowGainDb{1.0f};
    std::atomic<float> mEqMidFreqHz{2500.0f};
    std::atomic<float> mEqMidGainDb{2.0f};
    std::atomic<float> mEqHighGainDb{1.5f};

    // Vocal Compressor atomic parameters
    std::atomic<bool> mCompEnabled{true};
    std::atomic<float> mCompThresholdDb{-19.0f};
    std::atomic<float> mCompRatio{3.0f};
    std::atomic<float> mCompAttackMs{10.0f};
    std::atomic<float> mCompReleaseMs{130.0f};
    std::atomic<float> mCompMakeupDb{2.0f};

    // Delay A atomic parameters (up to 10,000ms for DD-8)
    std::atomic<bool> mDelayAEnabled{true};
    std::atomic<float> mDelayATimeMs{390.0f};
    std::atomic<float> mDelayAFeedback{0.42f};
    std::atomic<float> mDelayAMix{0.68f};
    std::atomic<float> mDelayATone{0.85f};
    std::atomic<float> mDelayAPan{0.0f};

    // Delay B atomic parameters
    std::atomic<bool> mDelayBEnabled{false};
    std::atomic<float> mDelayBTimeMs{585.0f};
    std::atomic<float> mDelayBFeedback{0.32f};
    std::atomic<float> mDelayBMix{0.40f};
    std::atomic<float> mDelayBTone{0.80f};
    std::atomic<float> mDelayBPan{0.15f};

    // BOSS DD-8 Mode & Global Delay atomic parameters (filters wide open = no echo cut)
    std::atomic<int32_t> mDelayMode{0};
    std::atomic<bool> mHoldLoop{false};
    std::atomic<bool> mDelayBypass{false};
    std::atomic<bool> mPingPong{false};
    std::atomic<float> mDelayMasterMix{0.70f};
    std::atomic<float> mDelayLowCutHz{20.0f};
    std::atomic<float> mDelayHighCutHz{19500.0f};
    std::atomic<float> mDelayStereoWidth{1.15f};
    std::atomic<bool> mClearDelayRequested{false};

    // Reverb atomic parameters
    std::atomic<bool> mReverbEnabled{true};
    std::atomic<int32_t> mReverbMode{0};
    std::atomic<float> mReverbRoomSize{0.76f};
    std::atomic<float> mReverbDamping{0.40f};
    std::atomic<float> mReverbPreDelayMs{30.0f};
    std::atomic<float> mReverbLowCutHz{130.0f};
    std::atomic<float> mReverbWidth{1.15f};
    std::atomic<float> mReverbMix{0.28f};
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
