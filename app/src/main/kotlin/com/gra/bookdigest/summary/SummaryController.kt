package com.gra.bookdigest.summary

import android.content.Context
import android.util.Log
import com.gra.bookdigest.core.summary.BookSummarizer
import com.gra.bookdigest.core.summary.ChunkSummarizer
import com.gra.bookdigest.core.summary.CompressionLevel
import com.gra.bookdigest.core.summary.ExtractiveChunkSummarizer
import com.gra.bookdigest.core.summary.LlmChunkSummarizer
import com.gra.bookdigest.core.summary.SummaryProgress
import com.gra.bookdigest.core.text.Language
import com.gra.bookdigest.data.BookStatus
import com.gra.bookdigest.data.LibraryRepository
import com.gra.bookdigest.data.SettingsStore
import com.gra.bookdigest.data.toChunk
import com.gra.bookdigest.llm.EngineConfig
import com.gra.bookdigest.llm.LlamaEngine
import com.gra.bookdigest.llm.NativeLlm
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/** Что показывать в интерфейсе, пока идёт пересказ. */
data class SummaryState(
    val bookId: Long = 0,
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val failed: Int = 0,
    val engineId: String = "",
    val usingFallback: Boolean = false,
    val error: String? = null,
)

/**
 * Связывает базу, движок и логику пересказа из :core.
 *
 * Здесь же принимается решение, чем считать: языковой моделью, если она выбрана
 * и загрузилась, иначе — экстрактивным запасным вариантом. Пересказ никогда не
 * останавливается целиком из-за отсутствия модели; книга остаётся читаемой.
 */
class SummaryController(
    private val context: Context,
    private val repository: LibraryRepository,
    private val settingsStore: SettingsStore,
) {

    private val _state = MutableStateFlow(SummaryState())
    val state: StateFlow<SummaryState> = _state.asStateFlow()

    private var engine: LlamaEngine? = null

    suspend fun summarize(bookId: Long) {
        val book = repository.getBook(bookId) ?: return
        val settings = settingsStore.current()
        val chunkEntities = repository.getChunks(bookId)
        if (chunkEntities.isEmpty()) return

        val chunks = chunkEntities.map { it.toChunk() }
        val alreadyDone = chunkEntities.filter { it.summary != null }.map { it.idx }.toSet()
        val existing = chunkEntities.mapNotNull { entity ->
            entity.summary?.let { entity.idx to it }
        }.toMap()

        val language = Language.detect(chunks.firstOrNull()?.text.orEmpty(), book.language)
        val level = runCatching { CompressionLevel.valueOf(book.compression) }
            .getOrDefault(CompressionLevel.MEDIUM)

        val summarizer = buildSummarizer(settings.modelPath, settings.contextSize)
        val usingFallback = summarizer is ExtractiveChunkSummarizer

        repository.updateStatus(bookId, BookStatus.SUMMARIZING)
        _state.value = SummaryState(
            bookId = bookId,
            running = true,
            done = alreadyDone.size,
            total = chunks.size,
            engineId = summarizer.id,
            usingFallback = usingFallback,
        )

        try {
            val result = BookSummarizer(summarizer).run(
                chunks = chunks,
                language = language,
                level = level,
                bookTitle = book.title,
                alreadyDone = alreadyDone,
                existingSummaries = existing,
                onSummary = { index, summary -> repository.saveSummary(bookId, index, summary) },
                onProgress = { event -> onProgress(bookId, event) },
            )
            result.digest?.let { repository.updateDigest(bookId, it) }
            repository.updateStatus(
                bookId,
                if (result.failed == 0) BookStatus.READY else BookStatus.PARTIAL,
            )
        } catch (e: Exception) {
            Log.w(TAG, "пересказ книги $bookId прерван", e)
            repository.updateStatus(bookId, BookStatus.PARTIAL)
            _state.value = _state.value.copy(error = e.message)
            throw e
        } finally {
            engine?.release()
            _state.value = _state.value.copy(running = false)
        }
    }

    private suspend fun onProgress(bookId: Long, event: SummaryProgress) {
        when (event) {
            is SummaryProgress.Started ->
                _state.value = _state.value.copy(
                    bookId = bookId,
                    total = event.total,
                    done = event.alreadyDone,
                    engineId = event.engineId,
                )

            is SummaryProgress.ChunkDone ->
                _state.value = _state.value.copy(done = event.done, total = event.total)

            is SummaryProgress.ChunkFailed ->
                _state.value = _state.value.copy(
                    done = event.done,
                    total = event.total,
                    failed = _state.value.failed + 1,
                )

            is SummaryProgress.DigestDone -> Unit

            is SummaryProgress.Finished ->
                _state.value = _state.value.copy(running = false, failed = event.failed)
        }
    }

    /**
     * Пытается поднять модель. Любая проблема — нет файла, не собрана нативная
     * часть, не хватает памяти — переводит на экстрактивный пересказ, а не
     * заваливает всю операцию.
     */
    private suspend fun buildSummarizer(modelPath: String, contextSize: Int): ChunkSummarizer {
        if (modelPath.isBlank() || !NativeLlm.available) return ExtractiveChunkSummarizer()
        val file = File(modelPath)
        if (!file.isFile) {
            Log.w(TAG, "файл модели пропал: $modelPath")
            return ExtractiveChunkSummarizer()
        }
        if (!LlamaEngine.looksLikeEnoughMemory(context, file, contextSize)) {
            Log.w(TAG, "мало свободной памяти под модель ${file.name}")
            return ExtractiveChunkSummarizer()
        }
        val llama = LlamaEngine(EngineConfig(modelPath = modelPath, contextSize = contextSize))
        return try {
            llama.ensureLoaded()
            engine = llama
            LlmChunkSummarizer(llama)
        } catch (e: Exception) {
            Log.w(TAG, "модель не загрузилась, перехожу на экстрактивный пересказ", e)
            _state.value = _state.value.copy(error = e.message)
            ExtractiveChunkSummarizer()
        }
    }

    private companion object {
        const val TAG = "bookdigest"
    }
}
