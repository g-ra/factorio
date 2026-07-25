package com.gra.bookdigest.core.summary

import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.text.Language
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Событие хода пересказа — на его основе рисуется прогресс в UI и уведомлении. */
sealed interface SummaryProgress {
    data class Started(val total: Int, val alreadyDone: Int, val engineId: String) : SummaryProgress
    data class ChunkDone(val chunkIndex: Int, val done: Int, val total: Int, val summary: String) : SummaryProgress
    data class ChunkFailed(val chunkIndex: Int, val done: Int, val total: Int, val error: String) : SummaryProgress
    data class DigestDone(val digest: String) : SummaryProgress
    data class Finished(val done: Int, val failed: Int, val total: Int) : SummaryProgress
}

/** Итог одного прохода по книге. */
data class SummaryRunResult(
    val succeeded: Int,
    val failed: Int,
    val digest: String?,
)

/**
 * Прогоняет книгу через [ChunkSummarizer] по одному фрагменту, сохраняя результат
 * сразу же — так пересказ переживает выключение экрана, нехватку памяти и
 * перезапуск приложения: следующий запуск продолжит с того места, где встал.
 */
class BookSummarizer(
    private val summarizer: ChunkSummarizer,
    private val maxAttempts: Int = 2,
) {

    /**
     * @param chunks все фрагменты книги.
     * @param alreadyDone индексы фрагментов, для которых саммари уже есть.
     * @param onSummary вызывается сразу после успешного пересказа — здесь пишем в базу.
     * @param onProgress события для UI.
     */
    suspend fun run(
        chunks: List<Chunk>,
        language: Language,
        level: CompressionLevel,
        bookTitle: String,
        alreadyDone: Set<Int> = emptySet(),
        buildDigest: Boolean = true,
        existingSummaries: Map<Int, String> = emptyMap(),
        onSummary: suspend (chunkIndex: Int, summary: String) -> Unit,
        onProgress: suspend (SummaryProgress) -> Unit = {},
    ): SummaryRunResult {
        val pending = chunks.filter { it.index !in alreadyDone }
        onProgress(SummaryProgress.Started(chunks.size, alreadyDone.size, summarizer.id))

        val summaries = LinkedHashMap<Int, String>(existingSummaries)
        var succeeded = 0
        var failed = 0

        for (chunk in pending) {
            currentCoroutineContext().ensureActive()
            val summary = attempt(chunk, language, level)
            if (summary != null) {
                summaries[chunk.index] = summary
                onSummary(chunk.index, summary)
                succeeded++
                onProgress(
                    SummaryProgress.ChunkDone(
                        chunkIndex = chunk.index,
                        done = alreadyDone.size + succeeded,
                        total = chunks.size,
                        summary = summary,
                    )
                )
            } else {
                failed++
                onProgress(
                    SummaryProgress.ChunkFailed(
                        chunkIndex = chunk.index,
                        done = alreadyDone.size + succeeded,
                        total = chunks.size,
                        error = "Не удалось пересказать фрагмент ${chunk.index + 1}",
                    )
                )
            }
        }

        var digest: String? = null
        if (buildDigest && summaries.size >= 2) {
            digest = runCatching {
                digest(summaries.entries.sortedBy { it.key }.map { it.value }, language, bookTitle)
            }.getOrNull()
            digest?.let { onProgress(SummaryProgress.DigestDone(it)) }
        }

        onProgress(SummaryProgress.Finished(succeeded, failed, chunks.size))
        return SummaryRunResult(succeeded, failed, digest)
    }

    private suspend fun attempt(chunk: Chunk, language: Language, level: CompressionLevel): String? {
        repeat(maxAttempts) { attempt ->
            try {
                return summarizer.summarize(chunk, language, level)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (attempt == maxAttempts - 1) return null
            }
        }
        return null
    }

    /**
     * Обзор всей книги. Саммари фрагментов сводятся иерархически: пока их суммарный
     * объём не помещается в контекст, они схлопываются группами. Так обзор можно
     * получить и для книги на восемьсот страниц, не имея огромного контекстного окна.
     */
    suspend fun digest(
        summaries: List<String>,
        language: Language,
        bookTitle: String,
        targetChars: Int = DIGEST_TARGET_CHARS,
        batchChars: Int = REDUCE_BATCH_CHARS,
    ): String {
        if (summaries.isEmpty()) return ""
        if (summaries.size == 1) return summaries.first()

        var level = summaries
        var guard = 0
        while (level.sumOf { it.length } > batchChars && guard < MAX_REDUCE_ROUNDS) {
            guard++
            val batches = batch(level, batchChars)
            if (batches.size == level.size) break
            level = batches.map { group ->
                if (group.size == 1) {
                    group.first()
                } else {
                    reduce(group, language, bookTitle, targetChars = batchChars / batches.size.coerceAtLeast(1))
                }
            }
        }
        return reduce(level, language, bookTitle, targetChars)
    }

    private suspend fun reduce(
        parts: List<String>,
        language: Language,
        bookTitle: String,
        targetChars: Int,
    ): String {
        val request = Prompts.reduce(parts, language, bookTitle, targetChars.coerceIn(400, 6000))
        val engine = (summarizer as? LlmChunkSummarizer)?.engine
        if (engine == null || !engine.isReady()) {
            // Без модели сводим экстрактивно — по тем же саммари.
            return ExtractiveChunkSummarizer()
                .summarizeText(parts.joinToString("\n\n"), targetChars, language)
        }
        return SummaryCleaner.clean(engine.generate(request))
    }

    private fun batch(parts: List<String>, batchChars: Int): List<List<String>> {
        val out = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        var size = 0
        for (part in parts) {
            if (current.isNotEmpty() && size + part.length > batchChars) {
                out += current
                current = mutableListOf()
                size = 0
            }
            current += part
            size += part.length
        }
        if (current.isNotEmpty()) out += current
        return out
    }

    private companion object {
        const val DIGEST_TARGET_CHARS = 2500
        const val REDUCE_BATCH_CHARS = 9000
        const val MAX_REDUCE_ROUNDS = 4
    }
}
