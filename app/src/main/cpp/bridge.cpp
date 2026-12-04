#include <jni.h>
#include <atomic>
#include <algorithm>
#include <chrono>
#ifdef __ANDROID__
#include <sys/auxv.h>
#include <asm/hwcap.h>
#endif
#include <string>
#include <vector>
#include <memory>
#include "whisper.h"

struct Engine {
    whisper_context* context = nullptr;
    std::atomic<bool> cancelled{false};
    std::atomic<bool> timed_out{false};
    std::atomic<int> stage{0};
    std::atomic<int> tokens{0};
    std::chrono::steady_clock::time_point deadline;
    bool should_abort() {
        if (cancelled.load(std::memory_order_relaxed)) return true;
        if (std::chrono::steady_clock::now() >= deadline) {
            timed_out.store(true,std::memory_order_relaxed);
            return true;
        }
        return false;
    }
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
#if defined(__ANDROID__) && defined(__aarch64__) && defined(HWCAP_ASIMDDP)
    if (!(getauxval(AT_HWCAP) & HWCAP_ASIMDDP)) {
        fail(env,"This build requires ARM64 dot-product support"); return 0;
    }
#endif
    auto engine = std::make_unique<Engine>();
    auto params = whisper_context_default_params();
    params.use_gpu = false;
    params.flash_attn = true;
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
    engine->stage.store(1);
    engine->tokens.store(0);
    engine->timed_out.store(false);
    engine->deadline=std::chrono::steady_clock::now()+std::chrono::seconds(180);
    params.n_threads=std::max(1,std::min(threads,6));
    // Greedy decoding with one decoder and no repeated temperature attempts.
    params.greedy.best_of=1;
    params.temperature=0.0f;
    params.temperature_inc=0.0f;
    params.max_tokens=224;
    // A short recording need not encode 30 seconds of zero padding.
    // Audio context counts 20 ms frames; leave a full second of margin.
    // Explicit languages avoid the extra full encoder used for auto detection.
    if(language!="auto") {
        int frames=(n+319)/320+64;
        params.audio_ctx=std::min(whisper_model_n_audio_ctx(engine->context),std::max(256,((frames+63)/64)*64));
    } else {
        params.audio_ctx=0;
    }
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
    params.encoder_begin_callback=[](whisper_context*,whisper_state*,void* p)->bool {
        auto *e=static_cast<Engine*>(p); e->stage.store(2); return !e->should_abort();
    };
    params.encoder_begin_callback_user_data=engine;
    params.logits_filter_callback=[](whisper_context*,whisper_state*,const whisper_token_data*,int n_tokens,float*,void* p) {
        auto *e=static_cast<Engine*>(p); e->stage.store(3); e->tokens.store(n_tokens);
    };
    params.logits_filter_callback_user_data=engine;
    params.abort_callback=[](void* p)->bool { return static_cast<Engine*>(p)->should_abort(); };
    params.abort_callback_user_data=engine;
    int result=whisper_full(engine->context, params, pcm.data(), n);
    if (result!=0 || engine->cancelled.load() || engine->timed_out.load()) {
        engine->stage.store(0);
        fail(env, engine->cancelled.load() ? "Cancelled" : engine->timed_out.load() ? "Recognition timeout (180 s)" : "Recognition failed");
        return nullptr;
    }
    std::string transcript;
    for (int i=0;i<whisper_full_n_segments(engine->context);++i) {
        const char* p=whisper_full_get_segment_text(engine->context,i);
        if(p) { if (!transcript.empty()) transcript.push_back(' '); transcript+=p; }
    }
    engine->stage.store(0);
    auto bytes=env->NewByteArray(static_cast<jsize>(transcript.size()));
    if (bytes) env->SetByteArrayRegion(bytes,0,static_cast<jsize>(transcript.size()),
                                      reinterpret_cast<const jbyte*>(transcript.data()));
    return bytes;
}
extern "C" JNIEXPORT jint JNICALL
Java_uz_localnote_NativeWhisper_snapshot(JNIEnv*,jclass,jlong ptr) {
    auto* e=reinterpret_cast<Engine*>(ptr);
    if(!e) return 0;
    return (e->stage.load()<<24) | (e->tokens.load() & 0x00ffffff);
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
