package com.gra.bookdigest.llm

import android.app.ActivityManager
import android.content.Context
import android.util.Log
import com.gra.bookdigest.core.summary.LlmEngine
import com.gra.bookdigest.core.summary.LlmException
import com.gra.bookdigest.core.summary.LlmRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Как загружать модель. Значения по умолчанию рассчитаны на телефон с 12+ ГБ RAM. */
data class EngineConfig(
    val modelPath: String,
    val contextSize: Int = 4096,
    val threads: Int = 0,
    val gpuLayers: Int = 0,
)

/**
 * [LlmEngine] поверх llama.cpp.
 *
 * Модель загружается лениво при первом запросе и остаётся в памяти до
 * [release] — перезагружать её на каждый фрагмент недопустимо дорого
 * (единицы секунд против десятков миллисекунд).
 */
class LlamaEngine(
    private val config: EngineConfig,
) : LlmEngine {

    private val native = NativeLlm()
    private val loadLock = Mutex()

    @Volatile
    private var loaded = false

    @Volatile
    private var description: String = ""

    override val id: String
        get() = buildString {
            append("llama.cpp / ")
            append(File(config.modelPath).name)
            if (description.isNotEmpty()) append(" ($description)")
        }

    override fun isReady(): Boolean = loaded && native.isLoaded()

    suspend fun ensureLoaded() {
        if (isReady()) return
        loadLock.withLock {
            if (isReady()) return
            if (!NativeLlm.available) {
                throw LlmException("Нативная библиотека не собрана — см. scripts/fetch_llama.sh")
            }
            val file = File(config.modelPath)
            if (!file.isFile) throw LlmException("Файл модели не найден: ${config.modelPath}")

            withContext(Dispatchers.Default) {
                val threads = if (config.threads > 0) config.threads else defaultThreads()
                try {
                    native.load(config.modelPath, config.contextSize, threads, config.gpuLayers)
                } catch (e: NativeLlmException) {
                    throw LlmException(e.message ?: "Модель не загрузилась", e)
                } catch (e: UnsatisfiedLinkError) {
                    throw LlmException("Нативная библиотека повреждена", e)
                }
            }
            description = runCatching { native.describe() }.getOrDefault("")
            loaded = native.isLoaded()
            if (!loaded) throw LlmException("Модель не загрузилась: ${file.name}")
            Log.i(TAG, "модель готова: $id")
        }
    }

    override suspend fun generate(request: LlmRequest, onToken: ((String) -> Unit)?): String {
        ensureLoaded()
        return withContext(Dispatchers.Default) {
            val scope: CoroutineScope = this
            try {
                native.generate(
                    system = request.system,
                    user = request.user,
                    maxTokens = request.maxTokens,
                    temperature = request.temperature,
                    seed = SEED,
                ) { piece ->
                    onToken?.invoke(piece)
                    // Отмена корутины останавливает нативный цикл на следующем токене.
                    scope.isActive
                }
            } catch (e: NativeLlmException) {
                throw LlmException(e.message ?: "Ошибка генерации", e)
            }
        }
    }

    /** Выгружает модель из памяти. Вызывать, когда пересказ закончен. */
    suspend fun release() {
        loadLock.withLock {
            if (loaded) {
                withContext(Dispatchers.Default) { native.release() }
                loaded = false
                Log.i(TAG, "модель выгружена")
            }
        }
    }

    /**
     * Оставляем один поток системе: если занять все ядра, интерфейс начинает
     * заметно подтормаживать во время пересказа.
     */
    private fun defaultThreads(): Int =
        (Runtime.getRuntime().availableProcessors() - 1).coerceIn(2, 6)

    companion object {
        private const val TAG = "bookdigest-llm"

        /** Одинаковый seed делает пересказ воспроизводимым — удобно при отладке. */
        private const val SEED = 1234

        /**
         * Грубая проверка, влезет ли модель. Файл mmap-ится, но во время
         * генерации всё равно нужен запас под контекст и активации.
         */
        fun looksLikeEnoughMemory(context: Context, modelFile: File, contextSize: Int): Boolean {
            val info = ActivityManager.MemoryInfo()
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                ?: return true
            manager.getMemoryInfo(info)
            val needed = modelFile.length() + contextSize.toLong() * KV_BYTES_PER_TOKEN
            return info.availMem > needed * 1.15
        }

        /** Оценка сверху: у моделей 1–4B с GQA на токен уходит заметно меньше. */
        private const val KV_BYTES_PER_TOKEN = 96L * 1024
    }
}
