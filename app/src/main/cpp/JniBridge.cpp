#include <jni.h>
#include "AudioEngine.h"

namespace {
    ddm::AudioEngine gAudioEngine;
}

extern "C" {

// Engine Lifecycle
JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_startEngine(
    JNIEnv *, jobject, jint sampleRate, jint inputDeviceId, jint outputDeviceId) {
    return gAudioEngine.start(sampleRate, inputDeviceId, outputDeviceId) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_stopEngine(JNIEnv *, jobject) {
    gAudioEngine.stop();
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_resetEngine(JNIEnv *, jobject) {
    gAudioEngine.reset();
}

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_isRunning(JNIEnv *, jobject) {
    return gAudioEngine.isRunning() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getActualSampleRate(JNIEnv *, jobject) {
    return gAudioEngine.getActualSampleRate();
}

JNIEXPORT jint JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getFramesPerBurst(JNIEnv *, jobject) {
    return gAudioEngine.getFramesPerBurst();
}

// Master Input / Output & Bypass
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setInputGain(JNIEnv *, jobject, jfloat gain) {
    gAudioEngine.setInputGain(gain);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setOutputGain(JNIEnv *, jobject, jfloat gain) {
    gAudioEngine.setOutputGain(gain);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setBypass(JNIEnv *, jobject, jboolean bypass) {
    gAudioEngine.setBypass(bypass == JNI_TRUE);
}

// 3-Band Vocal EQ Controls
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqEnabled(JNIEnv *, jobject, jboolean enabled) {
    gAudioEngine.setEqEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqLowGain(JNIEnv *, jobject, jfloat db) {
    gAudioEngine.setEqLowGain(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqMidFreq(JNIEnv *, jobject, jfloat hz) {
    gAudioEngine.setEqMidFreq(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqMidGain(JNIEnv *, jobject, jfloat db) {
    gAudioEngine.setEqMidGain(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqHighGain(JNIEnv *, jobject, jfloat db) {
    gAudioEngine.setEqHighGain(db);
}

// Studio Vocal Compressor Controls
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompEnabled(JNIEnv *, jobject, jboolean enabled) {
    gAudioEngine.setCompEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompThreshold(JNIEnv *, jobject, jfloat db) {
    gAudioEngine.setCompThreshold(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompRatio(JNIEnv *, jobject, jfloat ratio) {
    gAudioEngine.setCompRatio(ratio);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompAttack(JNIEnv *, jobject, jfloat ms) {
    gAudioEngine.setCompAttack(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompRelease(JNIEnv *, jobject, jfloat ms) {
    gAudioEngine.setCompRelease(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setCompMakeup(JNIEnv *, jobject, jfloat db) {
    gAudioEngine.setCompMakeup(db);
}

// Delay Engine A Controls
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAEnabled(JNIEnv *, jobject, jboolean enabled) {
    gAudioEngine.setDelayAEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayATimeMs(JNIEnv *, jobject, jfloat ms) {
    gAudioEngine.setDelayATimeMs(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAFeedback(JNIEnv *, jobject, jfloat feedback) {
    gAudioEngine.setDelayAFeedback(feedback);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAMix(JNIEnv *, jobject, jfloat mix) {
    gAudioEngine.setDelayAMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayATone(JNIEnv *, jobject, jfloat tone) {
    gAudioEngine.setDelayATone(tone);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAPan(JNIEnv *, jobject, jfloat pan) {
    gAudioEngine.setDelayAPan(pan);
}

// Delay Engine B Controls
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBEnabled(JNIEnv *, jobject, jboolean enabled) {
    gAudioEngine.setDelayBEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBTimeMs(JNIEnv *, jobject, jfloat ms) {
    gAudioEngine.setDelayBTimeMs(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBFeedback(JNIEnv *, jobject, jfloat feedback) {
    gAudioEngine.setDelayBFeedback(feedback);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBMix(JNIEnv *, jobject, jfloat mix) {
    gAudioEngine.setDelayBMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBTone(JNIEnv *, jobject, jfloat tone) {
    gAudioEngine.setDelayBTone(tone);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBPan(JNIEnv *, jobject, jfloat pan) {
    gAudioEngine.setDelayBPan(pan);
}

// Global Delay & Ping-Pong Controls
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBypass(JNIEnv *, jobject, jboolean bypass) {
    gAudioEngine.setDelayBypass(bypass == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setPingPong(JNIEnv *, jobject, jboolean pingPong) {
    gAudioEngine.setPingPong(pingPong == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayMasterMix(JNIEnv *, jobject, jfloat mix) {
    gAudioEngine.setDelayMasterMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayLowCut(JNIEnv *, jobject, jfloat hz) {
    gAudioEngine.setDelayLowCut(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayHighCut(JNIEnv *, jobject, jfloat hz) {
    gAudioEngine.setDelayHighCut(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayStereoWidth(JNIEnv *, jobject, jfloat width) {
    gAudioEngine.setDelayStereoWidth(width);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_clearDelayBuffers(JNIEnv *, jobject) {
    gAudioEngine.clearDelayBuffers();
}

// Stereo Reverb Controls (Hall / Plate / Room)
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbEnabled(JNIEnv *, jobject, jboolean enabled) {
    gAudioEngine.setReverbEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbMode(JNIEnv *, jobject, jint mode) {
    gAudioEngine.setReverbMode(mode);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbRoomSize(JNIEnv *, jobject, jfloat size) {
    gAudioEngine.setReverbRoomSize(size);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbDamping(JNIEnv *, jobject, jfloat damping) {
    gAudioEngine.setReverbDamping(damping);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbPreDelay(JNIEnv *, jobject, jfloat ms) {
    gAudioEngine.setReverbPreDelay(ms);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbLowCut(JNIEnv *, jobject, jfloat hz) {
    gAudioEngine.setReverbLowCut(hz);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbWidth(JNIEnv *, jobject, jfloat width) {
    gAudioEngine.setReverbWidth(width);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbMix(JNIEnv *, jobject, jfloat mix) {
    gAudioEngine.setReverbMix(mix);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_clearReverbBuffers(JNIEnv *, jobject) {
    gAudioEngine.clearReverbBuffers();
}

// Real-time Meters
JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getInputPeak(JNIEnv *, jobject) {
    return gAudioEngine.getInputPeak();
}

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getOutputPeak(JNIEnv *, jobject) {
    return gAudioEngine.getOutputPeak();
}

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getCompGainReductionDb(JNIEnv *, jobject) {
    return gAudioEngine.getCompGainReductionDb();
}

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_isClipping(JNIEnv *, jobject) {
    return gAudioEngine.isClipping() ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
