#include <jni.h>
#include "AudioEngine.h"

namespace {
ddm::AudioEngine& getEngine() {
    static ddm::AudioEngine instance;
    return instance;
}
} // namespace

extern "C" {

// ==================== ENGINE LIFECYCLE ====================

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_startEngine(
    JNIEnv*, jobject, jint sampleRate, jint inputDeviceId, jint outputDeviceId) {
    return getEngine().start(sampleRate, inputDeviceId, outputDeviceId) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_stopEngine(JNIEnv*, jobject) {
    getEngine().stop();
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_resetEngine(JNIEnv*, jobject) {
    getEngine().reset();
}

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_isRunning(JNIEnv*, jobject) {
    return getEngine().isRunning() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getActualSampleRate(JNIEnv*, jobject) {
    return getEngine().getActualSampleRate();
}

JNIEXPORT jint JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getFramesPerBurst(JNIEnv*, jobject) {
    return getEngine().getFramesPerBurst();
}

// ==================== MASTER INPUT / OUTPUT & BYPASS ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setInputGain(JNIEnv*, jobject, jfloat gain) {
    getEngine().setInputGain(gain);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setOutputGain(JNIEnv*, jobject, jfloat gain) {
    getEngine().setOutputGain(gain);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setBypass(JNIEnv*, jobject, jboolean bypass) {
    getEngine().setBypass(bypass != JNI_FALSE);
}

// ==================== 3-BAND VOCAL EQ ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setEqEnabled(enabled != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqLowGain(JNIEnv*, jobject, jfloat db) {
    getEngine().setEqLowGain(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqMidFreq(JNIEnv*, jobject, jfloat hz) {
    getEngine().setEqMidFreq(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqMidGain(JNIEnv*, jobject, jfloat db) {
    getEngine().setEqMidGain(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqHighGain(JNIEnv*, jobject, jfloat db) {
    getEngine().setEqHighGain(db);
}

// ==================== STUDIO VOCAL COMPRESSOR ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setCompEnabled(enabled != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompThreshold(JNIEnv*, jobject, jfloat db) {
    getEngine().setCompThreshold(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompRatio(JNIEnv*, jobject, jfloat ratio) {
    getEngine().setCompRatio(ratio);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompAttack(JNIEnv*, jobject, jfloat ms) {
    getEngine().setCompAttack(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompRelease(JNIEnv*, jobject, jfloat ms) {
    getEngine().setCompRelease(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompMakeup(JNIEnv*, jobject, jfloat db) {
    getEngine().setCompMakeup(db);
}

// ==================== DELAY ENGINE A ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setDelayAEnabled(enabled != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayATimeMs(JNIEnv*, jobject, jfloat ms) {
    getEngine().setDelayATimeMs(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAFeedback(JNIEnv*, jobject, jfloat feedback) {
    getEngine().setDelayAFeedback(feedback);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAMix(JNIEnv*, jobject, jfloat mix) {
    getEngine().setDelayAMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayATone(JNIEnv*, jobject, jfloat tone) {
    getEngine().setDelayATone(tone);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAPan(JNIEnv*, jobject, jfloat pan) {
    getEngine().setDelayAPan(pan);
}

// ==================== DELAY ENGINE B ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setDelayBEnabled(enabled != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBTimeMs(JNIEnv*, jobject, jfloat ms) {
    getEngine().setDelayBTimeMs(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBFeedback(JNIEnv*, jobject, jfloat feedback) {
    getEngine().setDelayBFeedback(feedback);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBMix(JNIEnv*, jobject, jfloat mix) {
    getEngine().setDelayBMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBTone(JNIEnv*, jobject, jfloat tone) {
    getEngine().setDelayBTone(tone);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBPan(JNIEnv*, jobject, jfloat pan) {
    getEngine().setDelayBPan(pan);
}

// ==================== BOSS DD-8 MODES & GLOBAL DELAY ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayMode(JNIEnv*, jobject, jint mode) {
    getEngine().setDelayMode(mode);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setHoldLoop(JNIEnv*, jobject, jboolean hold) {
    getEngine().setHoldLoop(hold != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBypass(JNIEnv*, jobject, jboolean bypass) {
    getEngine().setDelayBypass(bypass != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setPingPong(JNIEnv*, jobject, jboolean pingPong) {
    getEngine().setPingPong(pingPong != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayMasterMix(JNIEnv*, jobject, jfloat mix) {
    getEngine().setDelayMasterMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayLowCut(JNIEnv*, jobject, jfloat hz) {
    getEngine().setDelayLowCut(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayHighCut(JNIEnv*, jobject, jfloat hz) {
    getEngine().setDelayHighCut(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayStereoWidth(JNIEnv*, jobject, jfloat width) {
    getEngine().setDelayStereoWidth(width);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_clearDelayBuffers(JNIEnv*, jobject) {
    getEngine().clearDelayBuffers();
}

// ==================== STEREO REVERB ====================

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setReverbEnabled(enabled != JNI_FALSE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbMode(JNIEnv*, jobject, jint mode) {
    getEngine().setReverbMode(mode);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbRoomSize(JNIEnv*, jobject, jfloat size) {
    getEngine().setReverbRoomSize(size);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbDamping(JNIEnv*, jobject, jfloat damping) {
    getEngine().setReverbDamping(damping);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbPreDelay(JNIEnv*, jobject, jfloat ms) {
    getEngine().setReverbPreDelay(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbLowCut(JNIEnv*, jobject, jfloat hz) {
    getEngine().setReverbLowCut(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbWidth(JNIEnv*, jobject, jfloat width) {
    getEngine().setReverbWidth(width);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbMix(JNIEnv*, jobject, jfloat mix) {
    getEngine().setReverbMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_clearReverbBuffers(JNIEnv*, jobject) {
    getEngine().clearReverbBuffers();
}

// ==================== LIVE METERS ====================

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getInputPeak(JNIEnv*, jobject) {
    return getEngine().getInputPeak();
}

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getOutputPeak(JNIEnv*, jobject) {
    return getEngine().getOutputPeak();
}

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getCompGainReductionDb(JNIEnv*, jobject) {
    return getEngine().getCompGainReductionDb();
}

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_isClipping(JNIEnv*, jobject) {
    return getEngine().isClipping() ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
