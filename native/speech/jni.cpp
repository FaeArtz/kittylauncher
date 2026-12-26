// Brücke zu art.faeartz.kittylauncher.voice.WhisperLib. Text geht als UTF-8-Bytes, weil NewStringUTF
// kein echtes UTF-8 nimmt (Zeichen außerhalb der BMP brächten die App zum Absturz).
#include "speech.h"
#include <jni.h>

static Speech *of(jlong h) { return reinterpret_cast<Speech *>(h); }

static std::string str(JNIEnv *env, jstring s) {
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jlong JNICALL
Java_art_faeartz_kittylauncher_voice_WhisperLib_load(JNIEnv *env, jobject, jstring path) {
    return reinterpret_cast<jlong>(Speech::load(str(env, path).c_str()));
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_art_faeartz_kittylauncher_voice_WhisperLib_transcribe(JNIEnv *env, jobject, jlong h, jfloatArray pcm, jstring lang, jint threads) {
    std::vector<float> audio(env->GetArrayLength(pcm));
    env->GetFloatArrayRegion(pcm, 0, jsize(audio.size()), audio.data());
    std::string text;
    if (!of(h)->transcribe(audio, str(env, lang), threads, text)) return nullptr;
    jbyteArray out = env->NewByteArray(jsize(text.size()));
    if (out) env->SetByteArrayRegion(out, 0, jsize(text.size()), reinterpret_cast<const jbyte *>(text.data()));
    return out;
}

extern "C" JNIEXPORT void JNICALL
Java_art_faeartz_kittylauncher_voice_WhisperLib_cancel(JNIEnv *, jobject, jlong h) { of(h)->cancel(); }

extern "C" JNIEXPORT void JNICALL
Java_art_faeartz_kittylauncher_voice_WhisperLib_free(JNIEnv *, jobject, jlong h) { delete of(h); }
