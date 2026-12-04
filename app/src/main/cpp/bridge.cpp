#include <jni.h>
#include <atomic>
#include <string>
#include <vector>
#include <memory>
#include "whisper.h"

struct Engine {
    whisper_context* context = nullptr;
    std::atomic<bool> cancelled{false};
    ~Engine() { if (context) whisper_free(context); }
};

static void fail(JNIEnv* env, const char* msg) {
    env->ThrowNew(env->FindClass("java/lang/IllegalStateException"), msg);
}
static std::string str(JNIEnv* env, jstring input) {
    if (!input) return {};
    const char* p = env->GetStringUTFChars(input, nullptr);
    if (!p) return {};
    std::string result(p);
    env->ReleaseStringUTFChars(input, p);
    return result;
}
extern "C" JNIEXPORT jlong JNICALL
Java_uz_localnote_NativeWhisper_open(JNIEnv* env, jclass, jstring path) {
    auto engine = std::make_unique<Engine>();
    auto params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = false;
    engine->context = whisper_init_from_file_with_params(str(env,path).c_str(), params);
    if (!engine->context) { fail(env, "Cannot load model"); return 0; }
    if (!whisper_is_multilingual(engine->context)) {
        fail(env, "Multilingual model required"); return 0;
    }
    return reinterpret_cast<jlong>(engine.release());
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_uz_localnote_NativeWhisper_decode(JNIEnv* env, jclass, jlong ptr, jfloatArray samples,
                                      jstring lang, jint threads) {
    auto* engine = reinterpret_cast<Engine*>(ptr);
    if (!engine || engine->cancelled.load()) { fail(env,"Cancelled"); return nullptr; }
    auto n=env->GetArrayLength(samples);
    if (n<1 || n>25*WHISPER_SAMPLE_RATE) { fail(env,"Invalid audio chunk"); return nullptr; }
    std::vector<float> pcm(static_cast<size_t>(n));
    env->GetFloatArrayRegion(samples, 0, n, pcm.data());
    if (env->ExceptionCheck()) return nullptr;
    auto language = str(env,lang);
    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads=threads;
    params.language=language.c_str();
    params.translate=false;
    params.no_context=true;
    params.no_timestamps=true;
    params.print_progress=false;
    params.print_realtime=false;
    params.print_timestamps=false;
    params.print_special=false;
    params.suppress_blank=true;
    params.suppress_nst=true;
    params.abort_callback=[](void* p)->bool { return static_cast<Engine*>(p)->cancelled.load(); };
    params.abort_callback_user_data=engine;
    int result=whisper_full(engine->context, params, pcm.data(), n);
    if (result!=0 || engine->cancelled.load()) {
        fail(env, engine->cancelled.load() ? "Cancelled" : "Recognition failed");
        return nullptr;
    }
    std::string transcript;
    for (int i=0;i<whisper_full_n_segments(engine->context);++i) {
        const char* p=whisper_full_get_segment_text(engine->context,i);
        if(p) { if (!transcript.empty()) transcript.push_back(' '); transcript+=p; }
    }
    auto bytes=env->NewByteArray(static_cast<jsize>(transcript.size()));
    if (bytes) env->SetByteArrayRegion(bytes,0,static_cast<jsize>(transcript.size()),
                                      reinterpret_cast<const jbyte*>(transcript.data()));
    return bytes;
}
extern "C" JNIEXPORT void JNICALL
Java_uz_localnote_NativeWhisper_abort(JNIEnv*,jclass,jlong ptr) {
    auto* engine=reinterpret_cast<Engine*>(ptr);
    if(engine) engine->cancelled.store(true);
}
extern "C" JNIEXPORT void JNICALL
Java_uz_localnote_NativeWhisper_destroy(JNIEnv*,jclass,jlong ptr) {
    delete reinterpret_cast<Engine*>(ptr);
}
