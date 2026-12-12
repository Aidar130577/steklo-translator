#include <jni.h>
#include <llama.h>
#include <ggml-backend.h>

#include <memory>
#include <mutex>
#include <string>
#include <vector>

extern "C" JNIEXPORT jlong JNICALL
Java_kz_translator_probe_KazRush_open(JNIEnv *env, jclass, jstring filename) {
    static std::once_flag initialized;
    std::call_once(initialized, [] { llama_backend_init(); ggml_backend_load_all(); });
    const char *path = env->GetStringUTFChars(filename, nullptr);
    if (!path) return 0;
    auto params = llama_model_default_params();
    params.n_gpu_layers = 0;
    auto *model = llama_model_load_from_file(path, params);
    env->ReleaseStringUTFChars(filename, path);
    if (model && !llama_model_has_encoder(model)) {
        llama_model_free(model);
        return 0;
    }
    return reinterpret_cast<jlong>(model);
}

extern "C" JNIEXPORT void JNICALL
Java_kz_translator_probe_KazRush_dispose(JNIEnv *, jclass, jlong handle) {
    llama_model_free(reinterpret_cast<llama_model *>(handle));
}

static bool set_token(llama_batch_ext *batch, llama_token token, llama_pos position) {
    int index = llama_batch_ext_add_token(batch, 0, token);
    if (index < 0) return false;
    llama_batch_ext_set_pos(batch, index, &position);
    llama_batch_ext_set_output_logits(batch, index, true);
    return true;
}

extern "C" JNIEXPORT jbyteArray JNICALL
Java_kz_translator_probe_KazRush_generate(JNIEnv *env, jclass, jlong handle, jbyteArray input) {
    auto *model = reinterpret_cast<llama_model *>(handle);
    const auto *vocab = llama_model_get_vocab(model);
    std::string text(env->GetArrayLength(input), '\0');
    env->GetByteArrayRegion(input, 0, text.size(), reinterpret_cast<jbyte *>(text.data()));
    if (env->ExceptionCheck()) return nullptr;
    std::vector<llama_token> tokens(192);
    const int count = llama_tokenize(vocab, text.data(), text.size(), tokens.data(), tokens.size(), true, false);
    if (count <= 0) return nullptr;

    auto params = llama_context_default_params();
    params.n_ctx = 384;
    params.n_batch = 192;
    params.n_ubatch = 192;
    params.n_threads = 2;
    params.n_threads_batch = 2;
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx(llama_init_from_model(model, params), llama_free);
    if (!ctx) return nullptr;
    std::unique_ptr<llama_batch_ext, decltype(&llama_batch_ext_free)> batch(
            llama_batch_ext_init(ctx.get()), llama_batch_ext_free);
    std::unique_ptr<llama_sampler, decltype(&llama_sampler_free)> sampler(
            llama_sampler_init_greedy(), llama_sampler_free);
    if (!batch || !sampler) return nullptr;
    for (int i = 0; i < count; ++i) {
        if (!set_token(batch.get(), tokens[i], i)) return nullptr;
    }
    if (llama_process(ctx.get(), LLAMA_PROCESS_TYPE_ENCODE, batch.get())) return nullptr;

    llama_token token = llama_model_decoder_start_token(model);
    if (token == LLAMA_TOKEN_NULL) token = llama_vocab_bos(vocab);
    std::string output;
    for (int pos = 0; pos < 120; ++pos) {
        llama_batch_ext_clear(batch.get());
        if (!set_token(batch.get(), token, pos)
                || llama_process(ctx.get(), LLAMA_PROCESS_TYPE_DECODE, batch.get())) return nullptr;
        token = llama_sampler_sample(sampler.get(), ctx.get(), -1);
        if (llama_vocab_is_eog(vocab, token)) {
            jbyteArray result = env->NewByteArray(output.size());
            if (result) env->SetByteArrayRegion(result, 0, output.size(),
                    reinterpret_cast<const jbyte *>(output.data()));
            return result;
        }
        char piece[512];
        int size = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, false);
        if (size < 0) return nullptr;
        output.append(piece, size);
    }
    return nullptr;
}
