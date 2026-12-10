#ifndef DDM_REVERB_ENGINE_H
#define DDM_REVERB_ENGINE_H

#include <vector>
#include <array>
#include <cmath>
#include <algorithm>
#include "Smoother.h"
#include "BiquadFilter.h"

namespace ddm {

struct ReverbParams {
    bool enabled = true;
    int mode = 0;            // 0 = Hall (Grand Mehfil), 1 = Plate (Studio Vocal), 2 = Room (Acoustic)
    float roomSize = 0.72f;  // 0.0 to 1.0
    float damping = 0.45f;   // 0.0 to 1.0
    float preDelayMs = 28.0f;// 0.0 to 120.0 ms
    float lowCutHz = 140.0f; // 20.0 to 600.0 Hz
    float width = 1.0f;      // 0.0 to 1.5
    float mix = 0.32f;       // 0.0 to 1.0
};

class ReverbEngine {
public:
    void prepare(float sampleRate);
    void clear();

    void setParams(const ReverbParams& params);
    void processSample(float inL, float inR, float& outL, float& outR);

private:
    struct CombFilter {
        std::vector<float> buffer;
        int index = 0;
        float filterStore = 0.0f;

        void init(int size) {
            buffer.assign(std::max(size, 4), 0.0f);
            index = 0;
            filterStore = 0.0f;
        }

        void clear() {
            std::fill(buffer.begin(), buffer.end(), 0.0f);
            index = 0;
            filterStore = 0.0f;
        }

        inline float process(float input, float feedback, float damp1, float damp2) {
            const float output = buffer[index];
            filterStore = (output * damp2) + (filterStore * damp1);
            buffer[index] = input + (filterStore * feedback);
            if (++index >= static_cast<int>(buffer.size())) {
                index = 0;
            }
            return output;
        }
    };

    struct AllpassFilter {
        std::vector<float> buffer;
        int index = 0;

        void init(int size) {
            buffer.assign(std::max(size, 4), 0.0f);
            index = 0;
        }

        void clear() {
            std::fill(buffer.begin(), buffer.end(), 0.0f);
            index = 0;
        }

        inline float process(float input) {
            const float bufOut = buffer[index];
            const float output = -input + bufOut;
            buffer[index] = input + (bufOut * 0.5f);
            if (++index >= static_cast<int>(buffer.size())) {
                index = 0;
            }
            return output;
        }
    };

    static constexpr int kNumCombs = 8;
    static constexpr int kNumAllpasses = 4;

    float mSampleRate = 48000.0f;
    ReverbParams mParams;

    // Pre-delay circular buffer (up to 150ms)
    std::vector<float> mPreDelayBuf;
    int mPreDelayWriteIdx = 0;

    // 8 Parallel Combs + 4 Series Allpasses per channel for lush stereo tail
    std::array<CombFilter, kNumCombs> mCombsL;
    std::array<CombFilter, kNumCombs> mCombsR;
    std::array<AllpassFilter, kNumAllpasses> mAllpassesL;
    std::array<AllpassFilter, kNumAllpasses> mAllpassesR;

    BiquadFilter mLowCutL;
    BiquadFilter mLowCutR;
    float mLastLowCutHz = -1.0f;

    OnePoleSmoother mPreDelaySmoother;
    OnePoleSmoother mMixSmoother;
    OnePoleSmoother mWidthSmoother;

    float mFeedback = 0.84f;
    float mDamp1 = 0.45f;
    float mDamp2 = 0.55f;
    float mModeGain = 0.018f;
};

} // namespace ddm

#endif // DDM_REVERB_ENGINE_H
