#include <jni.h>
#include <string>
#include "AudioEngine.h"

namespace {
ddm::AudioEngine& getEngine() {
    static ddm::AudioEngine engine;
    return engine;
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
    getEngine().setBypass(bypass == JNI_TRUE);
}

// ==================== SMART VOCAL POLISH ====================
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setSoftVoiceBoost(JNIEnv*, jobject, jfloat amount) {
    getEngine().setSoftVoiceBoost(amount);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setNoiseGateEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setNoiseGateEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setNoiseGateThreshold(JNIEnv*, jobject, jfloat db) {
    getEngine().setNoiseGateThreshold(db);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDeEsserAmount(JNIEnv*, jobject, jfloat amount) {
    getEngine().setDeEsserAmount(amount);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setAntiFeedbackEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setAntiFeedbackEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setVocalShine(JNIEnv*, jobject, jfloat amount) {
    getEngine().setVocalShine(amount);
}

// ==================== 3-BAND VOCAL EQ ====================
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setEqEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setEqEnabled(enabled == JNI_TRUE);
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
    getEngine().setCompEnabled(enabled == JNI_TRUE);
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

// ==================== DELAY ENGINE A (ECHO 1) ====================
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setDelayAEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayAMode(JNIEnv*, jobject, jint mode) {
    getEngine().setDelayAMode(mode);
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

// ==================== DELAY ENGINE B (ECHO 2) ====================
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setDelayBEnabled(enabled == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBMode(JNIEnv*, jobject, jint mode) {
    getEngine().setDelayBMode(mode);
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

// ==================== GLOBAL DELAY, PING-PONG, ORBIT & HOLD ====================
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayMode(JNIEnv*, jobject, jint mode) {
    getEngine().setDelayMode(mode);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setHoldLoop(JNIEnv*, jobject, jboolean hold) {
    getEngine().setHoldLoop(hold == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setDelayBypass(JNIEnv*, jobject, jboolean bypass) {
    getEngine().setDelayBypass(bypass == JNI_TRUE);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setPingPong(JNIEnv*, jobject, jboolean pingPong) {
    getEngine().setPingPong(pingPong == JNI_TRUE);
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
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setOrbitDepth(JNIEnv*, jobject, jfloat depth) {
    getEngine().setOrbitDepth(depth);
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_clearDelayBuffers(JNIEnv*, jobject) {
    getEngine().clearDelayBuffers();
}

// ==================== STEREO REVERB ====================
JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_setReverbEnabled(JNIEnv*, jobject, jboolean enabled) {
    getEngine().setReverbEnabled(enabled == JNI_TRUE);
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

// ==================== STUDIO 48kHz STEREO WAV RECORDING ====================
JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_startRecording(JNIEnv* env, jobject, jstring filePath) {
    if (filePath == nullptr) {
        return JNI_FALSE;
    }
    const char* chars = env->GetStringUTFChars(filePath, nullptr);
    if (chars == nullptr) {
        return JNI_FALSE;
    }
    std::string path(chars);
    env->ReleaseStringUTFChars(filePath, chars);
    return getEngine().startRecording(path) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_stopRecording(JNIEnv*, jobject) {
    getEngine().stopRecording();
}

JNIEXPORT jboolean JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_isRecording(JNIEnv*, jobject) {
    return getEngine().isRecording() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jlong JNICALL
Java_com_ddm_digitaldelaymax_audio_NativeAudioBridge_getRecordingDurationMs(JNIEnv*, jobject) {
    return static_cast<jlong>(getEngine().getRecordingDurationMs());
}

// ==================== REAL-TIME METERS ====================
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
