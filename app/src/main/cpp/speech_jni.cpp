#include "speech.h"

#include <jni.h>
#include <sched.h>
#include <unistd.h>

#include <atomic>
#include <cstdio>

namespace {
std::atomic<bool> cancelled{false};

/** The fast cores: the engine's threads wait for the slowest one, so slow cores only hurt. */
int fastCores() {
    cpu_set_t mask;
    CPU_ZERO(&mask);
    if (sched_getaffinity(0, sizeof(mask), &mask) != 0) return 4;
    std::vector<long> speeds;
    for (int cpu = 0; cpu < 64; ++cpu) {
        if (!CPU_ISSET(cpu, &mask)) continue;
        char path[96];
        std::snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%d/cpufreq/cpuinfo_max_freq", cpu);
        long speed = 0;
        if (FILE *file = std::fopen(path, "r")) {
            if (std::fscanf(file, "%ld", &speed) != 1) speed = 0;
            std::fclose(file);
        }
        speeds.push_back(speed);
    }
    if (speeds.empty()) return 4;
    const long top = *std::max_element(speeds.begin(), speeds.end());
    if (top <= 0) return 4;
    return std::clamp(static_cast<int>(std::count_if(speeds.begin(), speeds.end(), [top](long s) { return s * 10 >= top * 7; })), 2, 6);
}

std::string toString(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string out = chars ? chars : "";
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return out;
}
}  // namespace

extern "C" JNIEXPORT void JNICALL Java_com_mohammed_shorts_Speech_nativeCancel(JNIEnv *, jclass, jboolean value) {
    cancelled = value;
}

extern "C" JNIEXPORT void JNICALL Java_com_mohammed_shorts_Speech_nativeTranscribe(
    JNIEnv *env, jclass, jstring model, jfloatArray audio, jint count, jstring language, jobject sink) {
    const jclass type = env->GetObjectClass(sink);
    const jmethodID onWord = env->GetMethodID(type, "word", "(JJ[BZ)V");
    const jmethodID onProgress = env->GetMethodID(type, "progress", "(I)V");
    if (!onWord || !onProgress) return;
    try {
        std::vector<float> pcm(static_cast<size_t>(count));
        env->GetFloatArrayRegion(audio, 0, count, pcm.data());
        if (env->ExceptionCheck()) return;
        speech::Callbacks callbacks{
            [&](const speech::Word &w) {
                if (env->ExceptionCheck()) return;
                // Bytes, not NewStringUTF: that one expects Java's own UTF-8 variant.
                const jbyteArray bytes = env->NewByteArray(static_cast<jsize>(w.text.size()));
                if (!bytes) return;
                env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(w.text.size()), reinterpret_cast<const jbyte *>(w.text.data()));
                env->CallVoidMethod(sink, onWord, static_cast<jlong>(w.start), static_cast<jlong>(w.end), bytes, static_cast<jboolean>(w.opens));
                env->DeleteLocalRef(bytes);
            },
            [&](int percent) {
                if (!env->ExceptionCheck()) env->CallVoidMethod(sink, onProgress, static_cast<jint>(percent));
            },
            [] { return cancelled.load(); }};
        speech::transcribe(toString(env, model), pcm.data(), pcm.size(), toString(env, language), fastCores(), callbacks);
    } catch (const std::exception &e) {
        if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), e.what());
    }
}
