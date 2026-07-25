package com.gra.bookdigest.llm

import android.util.Log

/** Ошибка нативной части. Класс ищется из C++ по имени — не переименовывать. */
class NativeLlmException(message: String) : Exception(message)

/**
 * Тонкая обёртка над JNI. Ничего не знает про пересказ — только «загрузить,
 * сгенерировать, выгрузить».
 *
 * Отмена работает через возвращаемое значение [onNativeToken]: нативный цикл
 * спрашивает после каждого токена, продолжать ли. Так долгий запрос
 * прерывается за миллисекунды, а не висит до конца генерации.
 */
class NativeLlm {

    @Volatile
    private var tokenSink: ((String) -> Boolean)? = null

    fun load(modelPath: String, contextSize: Int, threads: Int, gpuLayers: Int): Boolean =
        nativeLoad(modelPath, contextSize, threads, gpuLayers)

    fun generate(
        system: String,
        user: String,
        maxTokens: Int,
        temperature: Float,
        seed: Int,
        onToken: ((String) -> Boolean)? = null,
    ): String {
        tokenSink = onToken
        try {
            return nativeGenerate(system, user, maxTokens, temperature, seed) ?: ""
        } finally {
            tokenSink = null
        }
    }

    fun release() = nativeRelease()

    fun isLoaded(): Boolean = nativeIsLoaded()

    fun describe(): String = nativeDescribe()

    /** Вызывается из C++ на каждый токен. `false` останавливает генерацию. */
    @Suppress("unused")
    private fun onNativeToken(piece: String): Boolean = try {
        tokenSink?.invoke(piece) ?: true
    } catch (e: Throwable) {
        Log.w(TAG, "обработчик токена бросил исключение, останавливаю генерацию", e)
        false
    }

    private external fun nativeLoad(path: String, contextSize: Int, threads: Int, gpuLayers: Int): Boolean
    private external fun nativeGenerate(
        system: String,
        user: String,
        maxTokens: Int,
        temperature: Float,
        seed: Int,
    ): String?

    private external fun nativeRelease()
    private external fun nativeIsLoaded(): Boolean
    private external fun nativeDescribe(): String

    companion object {
        private const val TAG = "bookdigest-llm"

        /**
         * Есть ли вообще нативная библиотека в APK. Если llama.cpp не подтянут
         * перед сборкой, .so не будет — и это не авария, приложение переходит
         * на экстрактивный пересказ.
         */
        val available: Boolean by lazy {
            try {
                System.loadLibrary("bookdigest_llm")
                true
            } catch (e: UnsatisfiedLinkError) {
                Log.w(TAG, "нативная библиотека недоступна: ${e.message}")
                false
            }
        }
    }
}
