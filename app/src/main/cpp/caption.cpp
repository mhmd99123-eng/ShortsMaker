#include <jni.h>
#include <whisper.h>
#include <cctype>
#include <memory>
#include <sstream>
#include <string>

namespace {
struct Callback {
    JNIEnv *env;
    jobject target;
    jmethodID cancelled;
    jmethodID progress;
};

bool abortDecode(void *data) {
    auto *callback = static_cast<Callback *>(data);
    if (callback->env->ExceptionCheck()) return true;
    bool cancelled = callback->env->CallBooleanMethod(callback->target, callback->cancelled);
    return callback->env->ExceptionCheck() || cancelled;
}

void report(whisper_context *, whisper_state *, int value, void *data) {
    auto *callback = static_cast<Callback *>(data);
    if (!callback->env->ExceptionCheck()) {
        callback->env->CallVoidMethod(callback->target, callback->progress, value);
    }
}

void quote(std::ostream &out, const std::string &text) {
    static const char hex[] = "0123456789abcdef";
    out << '"';
    for (unsigned char c : text) {
        if (c == '"' || c == '\\') out << '\\' << c;
        else if (c < 32) out << "\\u00" << hex[c >> 4] << hex[c & 15];
        else out << c;
    }
    out << '"';
}

std::string segments(whisper_context *context) {
    std::ostringstream out;
    out << '[';
    for (int seg = 0; seg < whisper_full_n_segments(context); ++seg) {
        if (seg) out << ',';
        out << '[' << whisper_full_get_segment_t0(context, seg) * 10
            << ',' << whisper_full_get_segment_t1(context, seg) * 10 << ',';
        quote(out, whisper_full_get_segment_text(context, seg));
        out << ",[";
        std::string word;
        int64_t wordStart = -1, wordEnd = -1;
        bool first = true;
        auto flush = [&]() {
            if (word.empty()) return;
            if (!first) out << ',';
            out << '[' << wordStart << ',' << wordEnd << ',';
            quote(out, first ? word : " " + word);
            out << ']';
            word.clear();
            first = false;
        };
        for (int token = 0; token < whisper_full_n_tokens(context, seg); ++token) {
            whisper_token_data timing = whisper_full_get_token_data(context, seg, token);
            if (timing.id >= whisper_token_eot(context)) continue;
            const char *text = whisper_full_get_token_text(context, seg, token);
            for (const unsigned char *p = reinterpret_cast<const unsigned char *>(text); *p; ++p) {
                if (std::isspace(*p)) {
                    flush();
                } else {
                    if (word.empty()) wordStart = timing.t0 * 10;
                    wordEnd = timing.t1 * 10;
                    word.push_back(static_cast<char>(*p));
                }
            }
        }
        flush();
        out << "]]";
    }
    out << ']';
    return out.str();
}
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_mohammed_shorts_LocalCaptioner_transcribe(JNIEnv *env, jclass, jstring path,
                                                   jfloatArray samples, jint threads, jobject listener) {
    try {
        jclass cls = env->GetObjectClass(listener);
        if (!cls) return nullptr;
        jmethodID cancelled = env->GetMethodID(cls, "cancelled", "()Z");
        if (!cancelled) return nullptr;
        jmethodID progress = env->GetMethodID(cls, "progress", "(I)V");
        if (!progress) return nullptr;
        Callback callback{env, listener, cancelled, progress};
        if (abortDecode(&callback)) return nullptr;
        auto contextParams = whisper_context_default_params();
        contextParams.use_gpu = false;
        const char *filename = env->GetStringUTFChars(path, nullptr);
        if (!filename) return nullptr;
        auto *raw = whisper_init_from_file_with_params(filename, contextParams);
        env->ReleaseStringUTFChars(path, filename);
        std::unique_ptr<whisper_context, decltype(&whisper_free)> context(raw, whisper_free);
        if (!context || abortDecode(&callback)) return nullptr;

        auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
        params.language = "ar";
        params.n_threads = threads;
        params.no_context = true;
        params.print_realtime = false;
        params.print_progress = false;
        params.print_timestamps = false;
        params.print_special = false;
        params.token_timestamps = true;
        params.max_len = 64;
        params.split_on_word = true;
        params.abort_callback = abortDecode;
        params.abort_callback_user_data = &callback;
        params.progress_callback = report;
        params.progress_callback_user_data = &callback;
        int count = env->GetArrayLength(samples);
        jfloat *pcm = env->GetFloatArrayElements(samples, nullptr);
        if (!pcm) return nullptr;
        int result = whisper_full(context.get(), params, pcm, count);
        env->ReleaseFloatArrayElements(samples, pcm, JNI_ABORT);
        if (result != 0 || abortDecode(&callback)) return nullptr;
        std::string json = segments(context.get());
        jbyteArray bytes = env->NewByteArray(static_cast<jsize>(json.size()));
        if (bytes) env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(json.size()),
                                         reinterpret_cast<const jbyte *>(json.data()));
        return bytes;
    } catch (const std::exception &) {
        return nullptr;
    }
}
