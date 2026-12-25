#include <jni.h>
#include <algorithm>
#include <array>
#include <memory>
#include <stdexcept>
#include "runtime.h"
#include "diar_pipeline.h"

namespace {
ggml_runtime::Params params(int threads) {
    ggml_runtime::Params value;
    value.use_gpu = false;
    value.n_threads = std::clamp(threads, 1, 4);
    return value;
}
struct Job {
    ggml_runtime::BackendManager backend;
    nemo_speech::asr::DiarModel model;
    nemo_speech::asr::DiarStream stream;
    // One heap buffer per stream. Java serializes push, finish and close on its owner.
    std::array<jfloat, 16000> pcm;
    bool finished = false;
    Job(const char* path, int threads)
        : backend(params(threads)), model(backend, path),
          stream(model, nemo_speech::asr::DiarGeometry::v3_offline()) {
        if (model.cfg().num_speakers != 8 || !model.cfg().is_v3())
            throw std::runtime_error("Expected Nemotron 3 eight-speaker model");
    }
};
struct Wipe {
    jfloat* data;
    jsize count;
    ~Wipe() {
        volatile jfloat* out = data;
        for (jsize i = 0; i < count; ++i) out[i] = 0.f;
    }
};
void error(JNIEnv* env, const char* message) {
    if (env->ExceptionCheck()) return;
    jclass type = env->FindClass("java/io/IOException");
    if (type) env->ThrowNew(type, message);
}
Job& job(jlong handle) {
    if (!handle) throw std::runtime_error("Diarizer closed");
    return *reinterpret_cast<Job*>(handle);
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_dev_pocketllama_voice_NemotronDiarizer_open(JNIEnv* env, jclass, jstring path, jint threads) {
    if (!path) { error(env, "Missing model path"); return 0; }
    const char* text = env->GetStringUTFChars(path, nullptr);
    if (!text) return 0;
    try {
        auto result = std::make_unique<Job>(text, threads);
        env->ReleaseStringUTFChars(path, text);
        return reinterpret_cast<jlong>(result.release());
    } catch (const std::exception& e) {
        env->ReleaseStringUTFChars(path, text); error(env, e.what());
    } catch (...) {
        env->ReleaseStringUTFChars(path, text); error(env, "Nemotron initialization failed");
    }
    return 0;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_pocketllama_voice_NemotronDiarizer_push(JNIEnv* env, jclass, jlong handle, jfloatArray audio) {
    try {
        auto& value = job(handle);
        if (value.finished || !audio) throw std::runtime_error("Invalid diarization stream");
        jsize count = env->GetArrayLength(audio);
        if (count < 1 || count > 16000) throw std::runtime_error("Invalid diarization block");
        Wipe cleanup{value.pcm.data(), count};
        env->GetFloatArrayRegion(audio, 0, count, value.pcm.data());
        if (env->ExceptionCheck()) return;
        value.stream.feed_audio(value.pcm.data(), static_cast<size_t>(count));
    } catch (const std::exception& e) { error(env, e.what()); }
      catch (...) { error(env, "Nemotron inference failed"); }
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_dev_pocketllama_voice_NemotronDiarizer_finish(JNIEnv* env, jclass, jlong handle) {
    try {
        auto& value = job(handle);
        if (!value.finished) { value.stream.finish(); value.finished = true; }
        const auto& segments = value.stream.segments();
        if (segments.size() > 1000000) throw std::runtime_error("Too many speaker segments");
        const auto length = static_cast<jsize>(segments.size() * 3);
        jdoubleArray out = env->NewDoubleArray(length);
        if (!out) return nullptr;
        // Avoid a second complete timeline when returning a long recording to ART.
        std::array<jdouble, 256 * 3> chunk;
        jsize offset = 0, used = 0;
        for (const auto& s : segments) {
            chunk[used++] = s.t0;
            chunk[used++] = s.t1;
            chunk[used++] = s.speaker; // Zero-based. Java adds one exactly once.
            if (used == static_cast<jsize>(chunk.size())) {
                env->SetDoubleArrayRegion(out, offset, used, chunk.data());
                if (env->ExceptionCheck()) return nullptr;
                offset += used;
                used = 0;
            }
        }
        if (used) env->SetDoubleArrayRegion(out, offset, used, chunk.data());
        return env->ExceptionCheck() ? nullptr : out;
    } catch (const std::exception& e) { error(env, e.what()); }
      catch (...) { error(env, "Nemotron finalization failed"); }
    return nullptr;
}

extern "C" JNIEXPORT void JNICALL
Java_dev_pocketllama_voice_NemotronDiarizer_destroy(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<Job*>(handle);
}
