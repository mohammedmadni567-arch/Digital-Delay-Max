#ifndef DDM_REVERB_ENGINE_H
#define DDM_REVERB_ENGINE_H

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

namespace ddm {

struct ReverbParams {
    bool enabled = true;
    int32_t mode = 0; // 0 = Hall, 1 = Plate, 2 = Room
    float roomSize = 0.72f;
    float damping = 0.38f;
    float preDelayMs = 28.0f;
    float lowCutHz = 130.0f;
    float width = 1.10f;
    float mix = 0.22f;
};

class ReverbEngine {
public:
    static constexpr int kNumCombs = 8;
    static constexpr int kNumAllpasses = 4;

    void prepare(float sampleRate);
    void clear();
    void setParams(const ReverbParams& params);
    void processSample(float inL, float inR, float& outL, float& outR);

private:
    struct CombFilter {
        std::vector<float> buffer;
        int index = 0;
        float filterStore = 0.0f;

        void resize(int size) {
            buffer.assign(std::max(1, size), 0.0f);
            index = 0;
            filterStore = 0.0f;
        }

        void clear() {
            std::fill(buffer.begin(), buffer.end(), 0.0f);
            filterStore = 0.0f;
        }

        inline float process(float input, float feedback, float damp1, float damp2) {
            if (buffer.empty()) return 0.0f;
            const float output = buffer[index];
            filterStore = (output * damp2) + (filterStore * damp1);
            if (!std::isfinite(filterStore) || std::fabs(filterStore) < 1e-20f) {
                filterStore = 0.0f;
            }
            const float nextVal = input + (filterStore * feedback);
            buffer[index] = std::isfinite(nextVal) ? std::clamp(nextVal, -2.0f, 2.0f) : 0.0f;
            if (++index >= static_cast<int>(buffer.size())) {
                index = 0;
            }
            return output;
        }
    };

    struct AllpassFilter {
        std::vector<float> buffer;
        int index = 0;

        void resize(int size) {
            buffer.assign(std::max(1, size), 0.0f);
            index = 0;
        }

        void clear() {
            std::fill(buffer.begin(), buffer.end(), 0.0f);
        }

        inline float process(float input) {
            if (buffer.empty()) return input;
            const float bufOut = buffer[index];
            const float output = -input + bufOut;
            const float nextVal = input + (bufOut * 0.5f);
            buffer[index] = std::isfinite(nextVal) ? std::clamp(nextVal, -2.0f, 2.0f) : 0.0f;
            if (++index >= static_cast<int>(buffer.size())) {
                index = 0;
            }
            return output;
        }
    };

    float mSampleRate = 48000.0f;
    ReverbParams mParams;

    // Pre-delay line (up to 120ms)
    std::vector<float> mPreDelayBuf;
    int mPreDelayWriteIdx = 0;
    float mCurrentPreDelaySamples = 0.0f;
    float mTargetPreDelaySamples = 0.0f;

    // Smooth wet mix and input low-cut state
    float mCurrentMix = 0.0f;
    float mTargetMix = 0.0f;
    float mSmoothCoeff = 0.002f;

    float mLowCutState = 0.0f;
    float mLowCutCoeff = 0.017f;

    // Stereo Schroeder/Freeverb tank (8 combs + 4 allpasses per channel)
    CombFilter mCombL[kNumCombs];
    CombFilter mCombR[kNumCombs];
    AllpassFilter mAllpassL[kNumAllpasses];
    AllpassFilter mAllpassR[kNumAllpasses];
};

} // namespace ddm

#endif // DDM_REVERB_ENGINE_H
