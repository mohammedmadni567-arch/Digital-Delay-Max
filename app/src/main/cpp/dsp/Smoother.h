#ifndef DDM_SMOOTHER_H
#define DDM_SMOOTHER_H

#include <cmath>

namespace ddm {

class OnePoleSmoother {
public:
    void prepare(float sampleRate, float smoothTimeMs = 15.0f) {
        if (sampleRate <= 0.0f) sampleRate = 48000.0f;
        float timeSec = smoothTimeMs * 0.001f;
        mCoeff = (timeSec <= 0.0001f) ? 1.0f : (1.0f - std::exp(-1.0f / (timeSec * sampleRate)));
    }

    void reset(float value) {
        mCurrent = value;
        mTarget = value;
    }

    void setTarget(float target) {
        mTarget = target;
    }

    inline float process() {
        mCurrent += mCoeff * (mTarget - mCurrent);
        return mCurrent;
    }

    float getCurrent() const { return mCurrent; }

private:
    float mCoeff = 0.001f;
    float mCurrent = 0.0f;
    float mTarget = 0.0f;
};

} // namespace ddm

#endif // DDM_SMOOTHER_H
