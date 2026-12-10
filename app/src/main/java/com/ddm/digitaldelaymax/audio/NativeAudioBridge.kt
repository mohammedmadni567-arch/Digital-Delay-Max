package com.ddm.digitaldelaymax.audio

object NativeAudioBridge {
    init {
        System.loadLibrary("ddm_audio")
    }

    // Engine Lifecycle
    external fun startEngine(sampleRate: Int, inputDeviceId: Int, outputDeviceId: Int): Boolean
    external fun stopEngine()
    external fun resetEngine()
    external fun isRunning(): Boolean
    external fun getActualSampleRate(): Int
    external fun getFramesPerBurst(): Int

    // Master Input / Output & Global Bypass
    external fun setInputGain(gain: Float)
    external fun setOutputGain(gain: Float)
    external fun setBypass(bypass: Boolean)

    // Delay Engine A Controls
    external fun setDelayAEnabled(enabled: Boolean)
    external fun setDelayATimeMs(ms: Float)
    external fun setDelayAFeedback(feedback: Float)
    external fun setDelayAMix(mix: Float)
    external fun setDelayATone(tone: Float)
    external fun setDelayAPan(pan: Float)

    // Delay Engine B Controls
    external fun setDelayBEnabled(enabled: Boolean)
    external fun setDelayBTimeMs(ms: Float)
    external fun setDelayBFeedback(feedback: Float)
    external fun setDelayBMix(mix: Float)
    external fun setDelayBTone(tone: Float)
    external fun setDelayBPan(pan: Float)

    // Global Delay & Ping-Pong Controls
    external fun setDelayBypass(bypass: Boolean)
    external fun setPingPong(pingPong: Boolean)
    external fun setDelayMasterMix(mix: Float)
    external fun setDelayLowCut(hz: Float)
    external fun setDelayHighCut(hz: Float)
    external fun setDelayStereoWidth(width: Float)
    external fun clearDelayBuffers()

    // Real-time Meters
    external fun getInputPeak(): Float
    external fun getOutputPeak(): Float
    external fun isClipping(): Boolean
}
