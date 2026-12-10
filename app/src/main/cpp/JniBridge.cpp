#include <jni.h>
#include "AudioEngine.h"

namespace {
    ddm::AudioEngine gAudioEngine;
}

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_startEngine(
    JNIEnv *, jobject, jint sampleRate, jint inputDeviceId, jint outputDeviceId) {
    return gAudioEngine.start(sampleRate, inputDeviceId, outputDeviceId) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_stopEngine(JNIEnv *, jobject) {
    gAudioEngine.stop();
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

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getInputPeak(JNIEnv *, jobject) {
    return gAudioEngine.getInputPeak();
}

JNIEXPORT jfloat JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getOutputPeak(JNIEnv *, jobject) {
    return gAudioEngine.getOutputPeak();
}

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_isClipping(JNIEnv *, jobject) {
    return gAudioEngine.isClipping() ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
