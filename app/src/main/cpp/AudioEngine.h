#ifndef DDM_AUDIO_ENGINE_H
#define DDM_AUDIO_ENGINE_H

#include <oboe/Oboe.h>
#include <atomic>
#include <mutex>
#include <vector>
#include "dsp/Smoother.h"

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

    // Thread-safe parameter setters (called from Kotlin UI thread)
    void setInputGain(float gain);
    void setOutputGain(float gain);
    void setBypass(bool bypass);

    // Real-time metering getters
    float getInputPeak() const { return mInputPeak.load(std::memory_order_relaxed); }
    float getOutputPeak() const { return mOutputPeak.load(std::memory_order_relaxed); }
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

    std::atomic<float> mTargetInputGain{1.0f};
    std::atomic<float> mTargetOutputGain{1.0f};
    std::atomic<bool> mBypass{false};

    std::atomic<float> mInputPeak{0.0f};
    std::atomic<float> mOutputPeak{0.0f};
    std::atomic<bool> mIsClipping{false};

    OnePoleSmoother mInputGainSmoother;
    OnePoleSmoother mOutputGainSmoother;
};

} // namespace ddm

#endif // DDM_AUDIO_ENGINE_H
