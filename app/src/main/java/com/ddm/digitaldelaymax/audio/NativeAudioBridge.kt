package com.ddm.digitaldelaymax.audio

object NativeAudioBridge {
    init {
        System.loadLibrary("ddm_audio")
    }

    external fun startEngine(sampleRate: Int, inputDeviceId: Int, outputDeviceId: Int): Boolean
    external fun stopEngine()
    external fun isRunning(): Boolean
    external fun getActualSampleRate(): Int
    external fun getFramesPerBurst(): Int
    external fun setInputGain(gain: Float)
    external fun setOutputGain(gain: Float)
    external fun setBypass(bypass: Boolean)
    external fun getInputPeak(): Float
    external fun getOutputPeak(): Float
    external fun isClipping(): Boolean
}
