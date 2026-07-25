package com.gra.bookdigest.core.summary

import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.text.Language
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Заглушка модели: отвечает предсказуемо и умеет падать по расписанию. */
private class FakeEngine(
    override val id: String = "fake",
    private val ready: Boolean = true,
    private val failOn: Set<Int> = emptySet(),
    private val failuresBeforeSuccess: Int = Int.MAX_VALUE,
) : LlmEngine {

    val calls = AtomicInteger()
    val requests = mutableListOf<LlmRequest>()
    private val attemptsPerChunk = HashMap<Int, Int>()

    override fun isReady(): Boolean = ready

    override suspend fun generate(request: LlmRequest, onToken: ((String) -> Unit)?): String {
        calls.incrementAndGet()
        requests += request
        val marker = Regex("ФРАГМЕНТ №(\\d+)").find(request.user)?.groupValues?.get(1)?.toInt()
        if (marker != null && marker in failOn) {
            val attempts = attemptsPerChunk.merge(marker, 1, Int::plus)!!
            if (attempts <= failuresBeforeSuccess) throw LlmException("сбой на фрагменте $marker")
        }
        return if (marker != null) "Пересказ фрагмента $marker." else "Сводный обзор книги."
    }
}

class BookSummarizerTest {

    private fun chunks(count: Int): List<Chunk> = (0 until count).map { i ->
        Chunk(
            index = i,
            chapterIndex = i / 2,
            chapterTitle = "Глава ${i / 2 + 1}",
            text = "ФРАГМЕНТ №$i. " + "Текст фрагмента, достаточно длинный для пересказа. ".repeat(40),
        )
    }

    @Test
    @DisplayName("Пересказывает все фрагменты и сохраняет каждый сразу")
    fun `summarizes every chunk and saves as it goes`() = runTest {
        val engine = FakeEngine()
        val saved = linkedMapOf<Int, String>()

        val result = BookSummarizer(LlmChunkSummarizer(engine)).run(
            chunks = chunks(6),
            language = Language.RU,
            level = CompressionLevel.MEDIUM,
            bookTitle = "Книга",
            onSummary = { index, summary -> saved[index] = summary },
        )

        assertEquals(6, result.succeeded)
        assertEquals(0, result.failed)
        assertEquals((0..5).toList(), saved.keys.toList())
        assertEquals("Пересказ фрагмента 3.", saved[3])
    }

    @Test
    @DisplayName("Продолжает с места остановки, не переделывая готовое")
    fun `resumes without redoing finished chunks`() = runTest {
        val engine = FakeEngine()

        val result = BookSummarizer(LlmChunkSummarizer(engine)).run(
            chunks = chunks(6),
            language = Language.RU,
            level = CompressionLevel.MEDIUM,
            bookTitle = "Книга",
            alreadyDone = setOf(0, 1, 2, 3),
            buildDigest = false,
            onSummary = { _, _ -> },
        )

        assertEquals(2, result.succeeded)
        assertEquals(2, engine.calls.get())
    }

    @Test
    @DisplayName("Повторяет неудачный фрагмент и идёт дальше, а не падает целиком")
    fun `retries a failed chunk and keeps going`() = runTest {
        val engine = FakeEngine(failOn = setOf(2), failuresBeforeSuccess = 1)
        val saved = linkedMapOf<Int, String>()

        val result = BookSummarizer(LlmChunkSummarizer(engine), maxAttempts = 2).run(
            chunks = chunks(4),
            language = Language.RU,
            level = CompressionLevel.MEDIUM,
            bookTitle = "Книга",
            buildDigest = false,
            onSummary = { index, summary -> saved[index] = summary },
        )

        assertEquals(4, result.succeeded)
        assertEquals(0, result.failed)
        assertTrue(saved.containsKey(2), "фрагмент 2 должен был получиться со второй попытки")
    }

    @Test
    @DisplayName("Безнадёжный фрагмент помечается ошибкой, остальные пересказываются")
    fun `permanently failing chunk is reported but does not stop the run`() = runTest {
        val engine = FakeEngine(failOn = setOf(1))
        val saved = linkedMapOf<Int, String>()
        val failures = mutableListOf<Int>()

        val result = BookSummarizer(LlmChunkSummarizer(engine), maxAttempts = 2).run(
            chunks = chunks(4),
            language = Language.RU,
            level = CompressionLevel.MEDIUM,
            bookTitle = "Книга",
            buildDigest = false,
            onSummary = { index, summary -> saved[index] = summary },
            onProgress = { event -> if (event is SummaryProgress.ChunkFailed) failures += event.chunkIndex },
        )

        assertEquals(3, result.succeeded)
        assertEquals(1, result.failed)
        assertEquals(listOf(1), failures)
        assertEquals(listOf(0, 2, 3), saved.keys.toList())
    }

    @Test
    @DisplayName("События прогресса идут по порядку и заканчиваются Finished")
    fun `progress events are ordered`() = runTest {
        val events = mutableListOf<SummaryProgress>()

        BookSummarizer(LlmChunkSummarizer(FakeEngine())).run(
            chunks = chunks(3),
            language = Language.RU,
            level = CompressionLevel.BRIEF,
            bookTitle = "Книга",
            onSummary = { _, _ -> },
            onProgress = { events += it },
        )

        assertTrue(events.first() is SummaryProgress.Started)
        assertTrue(events.last() is SummaryProgress.Finished)
        val done = events.filterIsInstance<SummaryProgress.ChunkDone>()
        assertEquals(listOf(1, 2, 3), done.map { it.done })
        assertTrue(done.all { it.total == 3 })
    }

    @Test
    @DisplayName("Обзор книги сводит саммари иерархически")
    fun `digest reduces summaries hierarchically`() = runTest {
        val engine = FakeEngine()
        val summarizer = BookSummarizer(LlmChunkSummarizer(engine))
        val parts = (1..40).map { "Часть $it. " + "Событие происходит и меняет ход истории. ".repeat(20) }

        val digest = summarizer.digest(parts, Language.RU, "Книга", targetChars = 1500, batchChars = 4000)

        assertEquals("Сводный обзор книги.", digest)
        // Больше одного вызова означает, что сведение шло в несколько уровней.
        assertTrue(engine.calls.get() > 1, "ожидалось иерархическое сведение, вызовов: ${engine.calls.get()}")
    }

    @Test
    @DisplayName("Без готовой модели обзор строится экстрактивно, а не падает")
    fun `digest falls back to extractive when the model is not ready`() = runTest {
        val summarizer = BookSummarizer(LlmChunkSummarizer(FakeEngine(ready = false)))
        val parts = listOf(
            "Смотритель приехал на маяк и нашёл журнал прежнего хранителя.",
            "Ночью начался шторм, и связь с берегом пропала на четыре дня.",
        )

        val digest = summarizer.digest(parts, Language.RU, "Книга", targetChars = 400)

        assertTrue(digest.isNotBlank(), "обзор не должен быть пустым")
        assertContains(digest, "маяк")
    }

    @Test
    @DisplayName("Промпт получает язык и целевой объём фрагмента")
    fun `prompt carries language and target size`() = runTest {
        val engine = FakeEngine()

        BookSummarizer(LlmChunkSummarizer(engine)).run(
            chunks = chunks(1),
            language = Language.RU,
            level = CompressionLevel.BRIEF,
            bookTitle = "Книга",
            buildDigest = false,
            onSummary = { _, _ -> },
        )

        val request = engine.requests.first()
        assertContains(request.system, "пересказ")
        assertContains(request.user, "Перескажи фрагмент")
        assertTrue(request.maxTokens in 160..2048, "нереалистичный лимит токенов: ${request.maxTokens}")
    }
}

class ExtractiveChunkSummarizerTest {

    @Test
    @DisplayName("Возвращает предложения оригинала в исходном порядке")
    fun `keeps original sentences in order`() = runTest {
        val text = buildString {
            append("Смотритель маяка вёл журнал каждый день. ")
            append("Журнал был единственным документом на острове. ")
            append("Однажды из журнала пропали три страницы. ")
            append("Смотритель заподозрил, что на острове был кто-то ещё. ")
            append("Шторм отрезал маяк от берега на четыре дня. ")
        }
        val chunk = Chunk(0, 0, "Глава", text)

        val summary = ExtractiveChunkSummarizer().summarize(chunk, Language.RU, CompressionLevel.MEDIUM)

        assertTrue(summary.isNotBlank())
        // Каждое предложение саммари должно дословно встречаться в оригинале.
        for (sentence in summary.split(". ").filter { it.length > 10 }) {
            assertContains(text, sentence.removeSuffix("."))
        }
    }

    @Test
    @DisplayName("Укладывается в заданный объём")
    fun `respects the target size`() = runTest {
        val text = "Предложение номер один существует для объёма. ".repeat(80)
        val summary = ExtractiveChunkSummarizer().summarizeText(text, targetChars = 300, language = Language.RU)

        assertTrue(summary.length <= 400, "саммари сильно длиннее цели: ${summary.length}")
        assertTrue(summary.isNotBlank())
    }

    @Test
    @DisplayName("Не падает на пустом и очень коротком тексте")
    fun `handles empty and tiny input`() = runTest {
        val summarizer = ExtractiveChunkSummarizer()

        assertEquals("", summarizer.summarizeText("", 300, Language.RU))
        assertEquals("Коротко.", summarizer.summarizeText("Коротко.", 300, Language.RU))
    }
}
