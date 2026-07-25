// JNI-мост к llama.cpp.
//
// Наружу торчит минимум: загрузить модель, сгенерировать ответ на один запрос,
// выгрузить. Всё состояние живёт здесь, в Kotlin оно не протекает.
//
// Вызовы приходят из корутины на Dispatchers.Default, поэтому потокобезопасность
// обеспечивается одним мьютексом на весь мост: одновременная генерация двух
// ответов на телефоне всё равно бессмысленна.
//
// Используемый C API llama.cpp (актуальный на момент написания). Апстрим его
// периодически переименовывает — если сборка упадёт на неизвестном символе,
// смотреть нужно именно сюда:
//   llama_backend_init, llama_log_set
//   llama_model_default_params, llama_model_load_from_file, llama_model_free
//   llama_context_default_params, llama_init_from_model, llama_free
//   llama_model_get_vocab, llama_model_chat_template, llama_chat_apply_template
//   llama_tokenize, llama_token_to_piece, llama_vocab_is_eog
//   llama_get_memory, llama_memory_clear      (раньше: llama_kv_self_clear)
//   llama_sampler_chain_init/add/free, llama_sampler_init_{top_k,top_p,temp,dist}
//   llama_batch_get_one, llama_decode, llama_sampler_sample
//   llama_model_desc

#include <jni.h>
#include <android/log.h>

#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

#define LOG_TAG "bookdigest-llm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

struct Bridge {
    llama_model *model = nullptr;
    llama_context *ctx = nullptr;
    int n_ctx = 0;
    std::string model_path;
    std::mutex mutex;
    bool backend_ready = false;
};

Bridge g_bridge;

std::string to_string(JNIEnv *env, jstring value) {
    if (value == nullptr) return {};
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars ? chars : "");
    if (chars) env->ReleaseStringUTFChars(value, chars);
    return result;
}

void throw_llm_error(JNIEnv *env, const std::string &message) {
    jclass clazz = env->FindClass("com/gra/bookdigest/llm/NativeLlmException");
    if (clazz != nullptr) {
        env->ThrowNew(clazz, message.c_str());
    } else {
        env->ExceptionClear();
        jclass fallback = env->FindClass("java/lang/RuntimeException");
        if (fallback != nullptr) env->ThrowNew(fallback, message.c_str());
    }
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text, bool add_special) {
    const int32_t needed = -llama_tokenize(
        vocab, text.data(), static_cast<int32_t>(text.size()),
        nullptr, 0, add_special, /* parse_special */ true);
    if (needed <= 0) return {};

    std::vector<llama_token> tokens(needed);
    const int32_t written = llama_tokenize(
        vocab, text.data(), static_cast<int32_t>(text.size()),
        tokens.data(), needed, add_special, /* parse_special */ true);
    if (written < 0) return {};
    tokens.resize(written);
    return tokens;
}

std::string piece_of(const llama_vocab *vocab, llama_token token) {
    char buffer[256];
    const int32_t length = llama_token_to_piece(vocab, token, buffer, sizeof(buffer), 0, /* special */ false);
    if (length <= 0) return {};
    return std::string(buffer, length);
}

/**
 * Собирает промпт по chat-шаблону из GGUF. Если шаблона нет (базовая модель),
 * склеиваем system и user вручную — так модель хотя бы не уходит в продолжение
 * текста вместо ответа.
 */
std::string build_prompt(llama_model *model, const std::string &system, const std::string &user) {
    const char *tmpl = llama_model_chat_template(model, /* name */ nullptr);
    if (tmpl == nullptr) {
        return system + "\n\n" + user + "\n\n";
    }

    std::vector<llama_chat_message> messages;
    messages.push_back({"system", system.c_str()});
    messages.push_back({"user", user.c_str()});

    std::vector<char> buffer(system.size() + user.size() + 2048);
    int32_t length = llama_chat_apply_template(
        tmpl, messages.data(), messages.size(),
        /* add_assistant */ true, buffer.data(), static_cast<int32_t>(buffer.size()));
    if (length > static_cast<int32_t>(buffer.size())) {
        buffer.resize(length);
        length = llama_chat_apply_template(
            tmpl, messages.data(), messages.size(),
            true, buffer.data(), static_cast<int32_t>(buffer.size()));
    }
    if (length <= 0) {
        return system + "\n\n" + user + "\n\n";
    }
    return std::string(buffer.data(), length);
}

void release_locked() {
    if (g_bridge.ctx != nullptr) {
        llama_free(g_bridge.ctx);
        g_bridge.ctx = nullptr;
    }
    if (g_bridge.model != nullptr) {
        llama_model_free(g_bridge.model);
        g_bridge.model = nullptr;
    }
    g_bridge.model_path.clear();
    g_bridge.n_ctx = 0;
}

} // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_gra_bookdigest_llm_NativeLlm_nativeLoad(
        JNIEnv *env, jobject /* self */,
        jstring path, jint contextSize, jint threads, jint gpuLayers) {

    const std::string model_path = to_string(env, path);
    std::lock_guard<std::mutex> lock(g_bridge.mutex);

    if (!g_bridge.backend_ready) {
        llama_backend_init();
        llama_log_set([](ggml_log_level level, const char *text, void * /* user */) {
            if (level >= GGML_LOG_LEVEL_ERROR) LOGE("%s", text);
        }, nullptr);
        g_bridge.backend_ready = true;
    }

    if (g_bridge.model != nullptr && g_bridge.model_path == model_path && g_bridge.n_ctx == contextSize) {
        return JNI_TRUE;
    }
    release_locked();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = gpuLayers;
    model_params.use_mmap = true;

    g_bridge.model = llama_model_load_from_file(model_path.c_str(), model_params);
    if (g_bridge.model == nullptr) {
        throw_llm_error(env, "Не удалось загрузить модель: " + model_path);
        return JNI_FALSE;
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = static_cast<uint32_t>(contextSize);
    ctx_params.n_batch = static_cast<uint32_t>(contextSize < 512 ? contextSize : 512);
    ctx_params.n_threads = threads;
    ctx_params.n_threads_batch = threads;

    g_bridge.ctx = llama_init_from_model(g_bridge.model, ctx_params);
    if (g_bridge.ctx == nullptr) {
        release_locked();
        throw_llm_error(env, "Не хватило памяти под контекст модели");
        return JNI_FALSE;
    }

    g_bridge.model_path = model_path;
    g_bridge.n_ctx = contextSize;
    LOGI("модель загружена: %s, контекст %d", model_path.c_str(), contextSize);
    return JNI_TRUE;
}

JNIEXPORT jstring JNICALL
Java_com_gra_bookdigest_llm_NativeLlm_nativeGenerate(
        JNIEnv *env, jobject self,
        jstring systemPrompt, jstring userPrompt,
        jint maxTokens, jfloat temperature, jint seed) {

    const std::string system = to_string(env, systemPrompt);
    const std::string user = to_string(env, userPrompt);

    std::lock_guard<std::mutex> lock(g_bridge.mutex);
    if (g_bridge.model == nullptr || g_bridge.ctx == nullptr) {
        throw_llm_error(env, "Модель не загружена");
        return nullptr;
    }

    const llama_vocab *vocab = llama_model_get_vocab(g_bridge.model);
    const std::string prompt = build_prompt(g_bridge.model, system, user);

    std::vector<llama_token> tokens = tokenize(vocab, prompt, /* add_special */ true);
    if (tokens.empty()) {
        throw_llm_error(env, "Не удалось токенизировать запрос");
        return nullptr;
    }

    // Промпт должен оставить место под ответ. Если не помещается — режем
    // середину: начало задаёт задачу, конец содержит инструкцию про объём.
    const int32_t room = g_bridge.n_ctx - maxTokens - 8;
    if (room <= 0) {
        throw_llm_error(env, "Контекст модели меньше запрошенной длины ответа");
        return nullptr;
    }
    if (static_cast<int32_t>(tokens.size()) > room) {
        const int32_t head = room / 3;
        const int32_t tail = room - head;
        std::vector<llama_token> trimmed;
        trimmed.reserve(room);
        trimmed.insert(trimmed.end(), tokens.begin(), tokens.begin() + head);
        trimmed.insert(trimmed.end(), tokens.end() - tail, tokens.end());
        tokens.swap(trimmed);
        LOGI("промпт обрезан до %d токенов", room);
    }

    llama_memory_clear(llama_get_memory(g_bridge.ctx), /* data */ true);

    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    sampler_params.no_perf = true;
    llama_sampler *sampler = llama_sampler_chain_init(sampler_params);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(temperature));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(static_cast<uint32_t>(seed)));

    // Обратный вызов в Kotlin: и стрим текста, и проверка отмены.
    jclass self_class = env->GetObjectClass(self);
    jmethodID on_token = env->GetMethodID(self_class, "onNativeToken", "(Ljava/lang/String;)Z");

    std::string answer;
    llama_batch batch = llama_batch_get_one(tokens.data(), static_cast<int32_t>(tokens.size()));
    bool cancelled = false;

    for (int32_t generated = 0; generated < maxTokens; generated++) {
        if (llama_decode(g_bridge.ctx, batch) != 0) {
            llama_sampler_free(sampler);
            throw_llm_error(env, "Ошибка вычисления: возможно, не хватило памяти");
            return nullptr;
        }

        llama_token token = llama_sampler_sample(sampler, g_bridge.ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) break;

        const std::string piece = piece_of(vocab, token);
        answer += piece;

        if (on_token != nullptr && !piece.empty()) {
            jstring j_piece = env->NewStringUTF(piece.c_str());
            const jboolean keep_going = env->CallBooleanMethod(self, on_token, j_piece);
            env->DeleteLocalRef(j_piece);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
            } else if (keep_going == JNI_FALSE) {
                cancelled = true;
                break;
            }
        }

        batch = llama_batch_get_one(&token, 1);
    }

    llama_sampler_free(sampler);
    if (cancelled) LOGI("генерация отменена, отдано %zu байт", answer.size());
    return env->NewStringUTF(answer.c_str());
}

JNIEXPORT void JNICALL
Java_com_gra_bookdigest_llm_NativeLlm_nativeRelease(JNIEnv * /* env */, jobject /* self */) {
    std::lock_guard<std::mutex> lock(g_bridge.mutex);
    release_locked();
}

JNIEXPORT jboolean JNICALL
Java_com_gra_bookdigest_llm_NativeLlm_nativeIsLoaded(JNIEnv * /* env */, jobject /* self */) {
    std::lock_guard<std::mutex> lock(g_bridge.mutex);
    return g_bridge.model != nullptr && g_bridge.ctx != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_com_gra_bookdigest_llm_NativeLlm_nativeDescribe(JNIEnv *env, jobject /* self */) {
    std::lock_guard<std::mutex> lock(g_bridge.mutex);
    if (g_bridge.model == nullptr) return env->NewStringUTF("");
    char description[256];
    llama_model_desc(g_bridge.model, description, sizeof(description));
    return env->NewStringUTF(description);
}

} // extern "C"
