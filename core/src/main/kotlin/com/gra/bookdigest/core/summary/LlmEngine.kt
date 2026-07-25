package com.gra.bookdigest.core.summary

/**
 * Языковая модель, работающая на устройстве.
 *
 * Реализация в модуле :app — обёртка над llama.cpp через JNI. В :core
 * интерфейс нужен, чтобы логику пересказа можно было тестировать на заглушке.
 */
interface LlmEngine {

    /** Идентификатор для логов и UI, например `llama.cpp / qwen2.5-3b-instruct-q4_k_m`. */
    val id: String

    /** Модель загружена и готова считать. */
    fun isReady(): Boolean

    /**
     * Генерирует ответ. [onToken] вызывается по мере генерации — это позволяет
     * показывать текст в реальном времени и отменять долгий запрос.
     */
    suspend fun generate(request: LlmRequest, onToken: ((String) -> Unit)? = null): String
}

/** Ошибка на стороне модели: не загрузилась, не хватило памяти, повреждён файл. */
class LlmException(message: String, cause: Throwable? = null) : Exception(message, cause)
