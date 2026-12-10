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

    // 3-Band Vocal EQ Controls
    external fun setEqEnabled(enabled: Boolean)
    external fun setEqLowGain(db: Float)
    external fun setEqMidFreq(hz: Float)
    external fun setEqMidGain(db: Float)
    external fun setEqHighGain(db: Float)

    // Studio Vocal Compressor Controls
    external fun setCompEnabled(enabled: Boolean)
    external fun setCompThreshold(db: Float)
    external fun setCompRatio(ratio: Float)
    external fun setCompAttack(ms: Float)
    external fun setCompRelease(ms: Float)
    external fun setCompMakeup(db: Float)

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

    // BOSS DD-8 Modes, Hold Loop, Ping-Pong & Global Delay Controls
    external fun setDelayMode(mode: Int)
    external fun setHoldLoop(hold: Boolean)
    external fun setDelayBypass(bypass: Boolean)
    external fun setPingPong(pingPong: Boolean)
    external fun setDelayMasterMix(mix: Float)
    external fun setDelayLowCut(hz: Float)
    external fun setDelayHighCut(hz: Float)
    external fun setDelayStereoWidth(width: Float)
    external fun clearDelayBuffers()

    // Stereo Reverb Controls (Hall / Plate / Room)
    external fun setReverbEnabled(enabled: Boolean)
    external fun setReverbMode(mode: Int)
    external fun setReverbRoomSize(size: Float)
    external fun setReverbDamping(damping: Float)
    external fun setReverbPreDelay(ms: Float)
    external fun setReverbLowCut(hz: Float)
    external fun setReverbWidth(width: Float)
    external fun setReverbMix(mix: Float)
    external fun clearReverbBuffers()

    // Real-time Meters
    external fun getInputPeak(): Float
    external fun getOutputPeak(): Float
    external fun getCompGainReductionDb(): Float
    external fun isClipping(): Boolean
}
