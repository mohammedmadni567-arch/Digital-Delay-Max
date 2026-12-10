#ifndef DDM_BIQUAD_FILTER_H
#define DDM_BIQUAD_FILTER_H

#include <cmath>
#include <algorithm>

namespace ddm {

class BiquadFilter {
public:
    enum class Type {
        LowPass,
        HighPass,
        Peaking,
        LowShelf,
        HighShelf
    };

    void reset() {
        mZ1 = 0.0f;
        mZ2 = 0.0f;
    }

    void setParameters(Type type, float sampleRate, float freqHz, float q = 0.707f, float gainDb = 0.0f) {
        if (sampleRate <= 0.0f) sampleRate = 48000.0f;
        const float maxFreq = sampleRate * 0.45f;
        const float clampedFreq = std::clamp(freqHz, 20.0f, maxFreq);
        const float clampedQ = std::clamp(q, 0.1f, 12.0f);

        constexpr float kPi = 3.14159265358979323846f;
        const float w0 = 2.0f * kPi * clampedFreq / sampleRate;
        const float cosW0 = std::cos(w0);
        const float sinW0 = std::sin(w0);
        const float alpha = sinW0 / (2.0f * clampedQ);
        const float A = std::pow(10.0f, gainDb / 40.0f);

        float b0 = 1.0f, b1 = 0.0f, b2 = 0.0f;
        float a0 = 1.0f, a1 = 0.0f, a2 = 0.0f;

        switch (type) {
            case Type::LowPass:
                b0 = (1.0f - cosW0) * 0.5f;
                b1 = 1.0f - cosW0;
                b2 = (1.0f - cosW0) * 0.5f;
                a0 = 1.0f + alpha;
                a1 = -2.0f * cosW0;
                a2 = 1.0f - alpha;
                break;

            case Type::HighPass:
                b0 = (1.0f + cosW0) * 0.5f;
                b1 = -(1.0f + cosW0);
                b2 = (1.0f + cosW0) * 0.5f;
                a0 = 1.0f + alpha;
                a1 = -2.0f * cosW0;
                a2 = 1.0f - alpha;
                break;

            case Type::Peaking:
                b0 = 1.0f + alpha * A;
                b1 = -2.0f * cosW0;
                b2 = 1.0f - alpha * A;
                a0 = 1.0f + alpha / A;
                a1 = -2.0f * cosW0;
                a2 = 1.0f - alpha / A;
                break;

            case Type::LowShelf: {
                const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0f) - (A - 1.0f) * cosW0 + twoSqrtAAlpha);
                b1 = 2.0f * A * ((A - 1.0f) - (A + 1.0f) * cosW0);
                b2 = A * ((A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha);
                a0 = (A + 1.0f) + (A - 1.0f) * cosW0 + twoSqrtAAlpha;
                a1 = -2.0f * ((A - 1.0f) + (A + 1.0f) * cosW0);
                a2 = (A + 1.0f) + (A - 1.0f) * cosW0 - twoSqrtAAlpha;
                break;
            }

            case Type::HighShelf: {
                const float twoSqrtAAlpha = 2.0f * std::sqrt(A) * alpha;
                b0 = A * ((A + 1.0f) + (A - 1.0f) * cosW0 + twoSqrtAAlpha);
                b1 = -2.0f * A * ((A - 1.0f) + (A + 1.0f) * cosW0);
                b2 = A * ((A + 1.0f) + (A - 1.0f) * cosW0 - twoSqrtAAlpha);
                a0 = (A + 1.0f) - (A - 1.0f) * cosW0 + twoSqrtAAlpha;
                a1 = 2.0f * ((A - 1.0f) - (A + 1.0f) * cosW0);
                a2 = (A + 1.0f) - (A - 1.0f) * cosW0 - twoSqrtAAlpha;
                break;
            }
        }

        const float invA0 = 1.0f / a0;
        mB0 = b0 * invA0;
        mB1 = b1 * invA0;
        mB2 = b2 * invA0;
        mA1 = a1 * invA0;
        mA2 = a2 * invA0;
    }

    // Direct Form II Transposed for click-free real-time coefficient updates
    inline float process(float input) {
        const float out = mB0 * input + mZ1;
        mZ1 = mB1 * input - mA1 * out + mZ2;
        mZ2 = mB2 * input - mA2 * out;
        return out;
    }

private:
    float mB0 = 1.0f, mB1 = 0.0f, mB2 = 0.0f;
    float mA1 = 0.0f, mA2 = 0.0f;
    float mZ1 = 0.0f, mZ2 = 0.0f;
};

} // namespace ddm

#endif // DDM_BIQUAD_FILTER_H
