#include <jni.h>
#include <android/log.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "SubForgeLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct LlamaSession {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    const llama_vocab *vocab = nullptr;
    int32_t n_ctx = 4096;
    int32_t n_batch = 512;
    std::atomic<bool> cancel_requested{false};
    std::mutex mutex;
};

std::once_flag g_backend_once;

void android_log_callback(ggml_log_level level, const char *text, void * /*user_data*/) {
    if (level == GGML_LOG_LEVEL_ERROR) {
        LOGE("%s", text);
    } else if (level == GGML_LOG_LEVEL_WARN) {
        LOGW("%s", text);
    }
}

void ensure_backend_initialized() {
    std::call_once(g_backend_once, []() {
        llama_log_set(android_log_callback, nullptr);
        llama_backend_init();
        LOGI("llama.cpp backend initialized");
    });
}

void batch_clear(llama_batch &batch) {
    batch.n_tokens = 0;
}

void batch_add(llama_batch &batch, llama_token id, llama_pos pos, bool logits) {
    batch.token[batch.n_tokens] = id;
    batch.pos[batch.n_tokens] = pos;
    batch.n_seq_id[batch.n_tokens] = 1;
    batch.seq_id[batch.n_tokens][0] = 0;
    batch.logits[batch.n_tokens] = logits ? 1 : 0;
    batch.n_tokens += 1;
}

bool ends_with_any(const std::string &text, const std::vector<std::string> &stops, size_t &match_pos) {
    for (const auto &stop : stops) {
        if (stop.empty() || text.size() < stop.size()) continue;
        size_t pos = text.rfind(stop);
        if (pos != std::string::npos && pos + stop.size() == text.size()) {
            match_pos = pos;
            return true;
        }
    }
    return false;
}

std::string token_to_piece_str(const llama_vocab *vocab, llama_token token) {
    std::vector<char> buf(64);
    int32_t n = llama_token_to_piece(vocab, token, buf.data(), static_cast<int32_t>(buf.size()), 0, false);
    if (n < 0) {
        buf.resize(static_cast<size_t>(-n) + 1);
        n = llama_token_to_piece(vocab, token, buf.data(), static_cast<int32_t>(buf.size()), 0, false);
    }
    if (n <= 0) return "";
    return std::string(buf.data(), static_cast<size_t>(n));
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_subforge_app_engine_translate_LlamaNativeBridge_nativeLoadModel(
    JNIEnv *env,
    jobject /*thiz*/,
    jstring model_path_jstr,
    jint n_ctx,
    jint n_threads
) {
    ensure_backend_initialized();

    const char *model_path = env->GetStringUTFChars(model_path_jstr, nullptr);
    if (!model_path) return 0;

    LOGI("Loading GGUF model: %s (n_ctx=%d, threads=%d)", model_path, n_ctx, n_threads);

    llama_model_params model_params = llama_model_default_params();
    model_params.use_mmap = true;
    model_params.use_mlock = false;
    model_params.n_gpu_layers = 0; // Stable ARM64 NEON/KleidiAI CPU path across Android SoCs

    llama_model *model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(model_path_jstr, model_path);

    if (!model) {
        LOGE("Failed to load GGUF model");
        return 0;
    }

    int32_t safe_ctx = std::max<int32_t>(1024, std::min<int32_t>(n_ctx, 8192));
    int32_t safe_threads = std::max<int32_t>(1, std::min<int32_t>(n_threads, 8));

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(safe_ctx);
    ctx_params.n_batch = 512;
    ctx_params.n_ubatch = 256;
    ctx_params.n_threads = safe_threads;
    ctx_params.n_threads_batch = safe_threads;

    llama_context *ctx = llama_init_from_model(model, ctx_params);
    if (!ctx) {
        LOGE("Failed to initialize llama_context");
        llama_model_free(model);
        return 0;
    }

    auto *session = new LlamaSession();
    session->model = model;
    session->ctx = ctx;
    session->vocab = llama_model_get_vocab(model);
    session->n_ctx = safe_ctx;
    session->n_batch = 512;

    LOGI("GGUF session ready");
    return reinterpret_cast<jlong>(session);
}

JNIEXPORT void JNICALL
Java_com_subforge_app_engine_translate_LlamaNativeBridge_nativeRequestCancel(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    if (handle == 0) return;
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    session->cancel_requested.store(true);
}

JNIEXPORT jstring JNICALL
Java_com_subforge_app_engine_translate_LlamaNativeBridge_nativeComplete(
    JNIEnv *env,
    jobject /*thiz*/,
    jlong handle,
    jstring prompt_jstr,
    jint max_tokens,
    jfloat temperature,
    jobjectArray stop_sequences_jarr
) {
    if (handle == 0 || !prompt_jstr) {
        return env->NewStringUTF("");
    }

    auto *session = reinterpret_cast<LlamaSession *>(handle);
    std::lock_guard<std::mutex> lock(session->mutex);
    session->cancel_requested.store(false);

    const char *prompt_cstr = env->GetStringUTFChars(prompt_jstr, nullptr);
    std::string prompt(prompt_cstr ? prompt_cstr : "");
    if (prompt_cstr) env->ReleaseStringUTFChars(prompt_jstr, prompt_cstr);

    std::vector<std::string> stops = {
        "<|im_end|>",
        "<|endoftext|>",
        "<end_of_turn>",
        "<|eot_id|>",
        "</s>"
    };
    if (stop_sequences_jarr != nullptr) {
        jsize count = env->GetArrayLength(stop_sequences_jarr);
        for (jsize i = 0; i < count; ++i) {
            auto jstr = static_cast<jstring>(env->GetObjectArrayElement(stop_sequences_jarr, i));
            if (jstr) {
                const char *s = env->GetStringUTFChars(jstr, nullptr);
                if (s && s[0] != '\0') stops.emplace_back(s);
                if (s) env->ReleaseStringUTFChars(jstr, s);
                env->DeleteLocalRef(jstr);
            }
        }
    }

    // Clear KV memory cleanly before every batch completion
    llama_memory_clear(llama_get_memory(session->ctx), true);

    // Tokenize prompt (first query required size)
    int32_t n_prompt = -llama_tokenize(
        session->vocab,
        prompt.c_str(),
        static_cast<int32_t>(prompt.size()),
        nullptr,
        0,
        true,
        true
    );
    if (n_prompt <= 0) {
        LOGE("Prompt tokenization failed");
        return env->NewStringUTF("");
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(
            session->vocab,
            prompt.c_str(),
            static_cast<int32_t>(prompt.size()),
            prompt_tokens.data(),
            n_prompt,
            true,
            true
        ) < 0) {
        LOGE("Prompt tokenization second pass failed");
        return env->NewStringUTF("");
    }

    // Ensure prompt leaves headroom for generated tokens
    int32_t max_prompt_tokens = std::max<int32_t>(128, session->n_ctx - 256);
    if (static_cast<int32_t>(prompt_tokens.size()) > max_prompt_tokens) {
        prompt_tokens.resize(static_cast<size_t>(max_prompt_tokens));
    }

    // Prefill prompt in chunks of n_batch
    llama_batch batch = llama_batch_init(session->n_batch, 0, 1);
    int32_t n_cur = 0;
    const int32_t total_prompt = static_cast<int32_t>(prompt_tokens.size());

    while (n_cur < total_prompt) {
        if (session->cancel_requested.load()) {
            llama_batch_free(batch);
            return env->NewStringUTF("");
        }
        batch_clear(batch);
        int32_t chunk_end = std::min<int32_t>(n_cur + session->n_batch, total_prompt);
        for (int32_t i = n_cur; i < chunk_end; ++i) {
            bool need_logits = (i == total_prompt - 1);
            batch_add(batch, prompt_tokens[static_cast<size_t>(i)], i, need_logits);
        }
        if (llama_decode(session->ctx, batch) != 0) {
            LOGE("llama_decode failed during prompt prefill");
            llama_batch_free(batch);
            return env->NewStringUTF("");
        }
        n_cur = chunk_end;
    }

    // Build modern llama.cpp sampler chain
    auto sparams = llama_sampler_chain_default_params();
    llama_sampler *smpl = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(smpl, llama_sampler_init_penalties(64, 1.08f, 0.0f, 0.0f));
    if (temperature <= 0.01f) {
        llama_sampler_chain_add(smpl, llama_sampler_init_greedy());
    } else {
        llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
        llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.92f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_min_p(0.05f, 1));
        llama_sampler_chain_add(smpl, llama_sampler_init_temp(temperature));
        llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));
    }

    std::string output;
    output.reserve(static_cast<size_t>(std::max<int32_t>(64, max_tokens)) * 4);

    int32_t remaining_ctx = session->n_ctx - n_cur - 4;
    int32_t gen_limit = std::max<int32_t>(1, std::min<int32_t>(max_tokens, remaining_ctx));

    for (int32_t step = 0; step < gen_limit; ++step) {
        if (session->cancel_requested.load()) break;

        llama_token new_token = llama_sampler_sample(smpl, session->ctx, -1);
        if (llama_vocab_is_eog(session->vocab, new_token)) {
            break;
        }

        std::string piece = token_to_piece_str(session->vocab, new_token);
        output.append(piece);

        size_t stop_pos = 0;
        if (ends_with_any(output, stops, stop_pos)) {
            output.erase(stop_pos);
            break;
        }

        batch_clear(batch);
        batch_add(batch, new_token, n_cur, true);
        n_cur += 1;
        if (llama_decode(session->ctx, batch) != 0) {
            LOGE("llama_decode failed during token generation at step %d", step);
            break;
        }
    }

    llama_sampler_free(smpl);
    llama_batch_free(batch);

    return env->NewStringUTF(output.c_str());
}

JNIEXPORT void JNICALL
Java_com_subforge_app_engine_translate_LlamaNativeBridge_nativeUnloadModel(
    JNIEnv * /*env*/,
    jobject /*thiz*/,
    jlong handle
) {
    if (handle == 0) return;
    auto *session = reinterpret_cast<LlamaSession *>(handle);
    {
        std::lock_guard<std::mutex> lock(session->mutex);
        session->cancel_requested.store(true);
        if (session->ctx) {
            llama_free(session->ctx);
            session->ctx = nullptr;
        }
        if (session->model) {
            llama_model_free(session->model);
            session->model = nullptr;
        }
    }
    delete session;
    LOGI("GGUF session unloaded and native memory released");
}

} // extern "C"
