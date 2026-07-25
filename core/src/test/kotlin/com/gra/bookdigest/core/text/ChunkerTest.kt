package com.gra.bookdigest.core.text

import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.model.EpubBook
import com.gra.bookdigest.core.model.EpubChapter
import com.gra.bookdigest.core.model.TextBlock
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChunkerTest {

    @Test
    @DisplayName("Фрагменты не пересекают границу главы")
    fun `chunks never cross chapter boundaries`() {
        val book = book(
            chapter("Глава 1", paragraphs(count = 20, chars = 500)),
            chapter("Глава 2", paragraphs(count = 20, chars = 500)),
        )

        val chunks = Chunker.chunk(book, ChunkOptions(pagesPerChunk = 2))

        assertTrue(chunks.size >= 4, "ожидалось несколько фрагментов, получено ${chunks.size}")
        for (chunk in chunks) {
            val chapter = book.chapters[chunk.chapterIndex]
            assertEquals(chapter.title, chunk.chapterTitle)
        }
        // Индексы глав идут неубывающе — порядок чтения сохранён.
        assertEquals(chunks.map { it.chapterIndex }.sorted(), chunks.map { it.chapterIndex })
    }

    @Test
    @DisplayName("Размер фрагмента держится около заданного")
    fun `chunk size stays near the target`() {
        val options = ChunkOptions(pagesPerChunk = 4)
        val book = book(chapter("Глава", paragraphs(count = 60, chars = 400)))

        val chunks = Chunker.chunk(book, options)

        for (chunk in chunks.dropLast(1)) {
            assertTrue(
                chunk.charCount <= options.maxChars,
                "фрагмент ${chunk.index} длиннее максимума: ${chunk.charCount} > ${options.maxChars}",
            )
            assertTrue(
                chunk.charCount >= options.minChars,
                "фрагмент ${chunk.index} короче минимума: ${chunk.charCount} < ${options.minChars}",
            )
        }
    }

    @Test
    @DisplayName("Абзац не разрывается посередине")
    fun `paragraphs are not split`() {
        val paragraph = "Уникальный абзац номер %d, который должен остаться целым."
        val blocks = (1..40).map { TextBlock.paragraph(paragraph.format(it).padEnd(300, '.')) }
        val book = book(chapter("Глава", blocks))

        val chunks = Chunker.chunk(book, ChunkOptions(pagesPerChunk = 1))

        val joined = chunks.joinToString("\n\n") { it.text }
        for (i in 1..40) {
            assertTrue(
                joined.contains(paragraph.format(i)),
                "абзац $i потерян или разорван",
            )
        }
    }

    @Test
    @DisplayName("Гигантский абзац режется по предложениям")
    fun `oversized paragraph is split on sentence boundaries`() {
        val sentence = "Это предложение существует ровно для того, чтобы занять место в тексте. "
        val giant = sentence.repeat(300)
        val book = book(chapter("Глава", listOf(TextBlock.paragraph(giant))))
        val options = ChunkOptions(pagesPerChunk = 2)

        val chunks = Chunker.chunk(book, options)

        assertTrue(chunks.size > 1, "гигантский абзац должен был разрезаться")
        for (chunk in chunks) {
            assertTrue(chunk.charCount <= options.maxChars, "фрагмент длиннее максимума: ${chunk.charCount}")
            assertTrue(chunk.text.trimEnd().endsWith("."), "фрагмент оборван не на границе предложения")
        }
    }

    @Test
    @DisplayName("Короткий хвост главы приклеивается к предыдущему фрагменту")
    fun `short tail is merged into the previous chunk`() {
        val options = ChunkOptions(pagesPerChunk = 2)
        val blocks = paragraphs(count = 10, chars = 700) + TextBlock.paragraph("Короткий хвост.")
        val book = book(chapter("Глава", blocks))

        val chunks = Chunker.chunk(book, options)

        assertTrue(chunks.last().charCount >= options.minChars, "остался слишком короткий хвост")
        assertTrue(chunks.last().text.endsWith("Короткий хвост."), "хвост потерялся")
    }

    @Test
    @DisplayName("Индексы фрагментов идут подряд, начиная с нуля")
    fun `chunk indices are sequential`() {
        val book = book(
            chapter("Глава 1", paragraphs(count = 12, chars = 400)),
            chapter("Глава 2", paragraphs(count = 12, chars = 400)),
        )

        val chunks = Chunker.chunk(book, ChunkOptions(pagesPerChunk = 2))

        assertEquals(chunks.indices.toList(), chunks.map { it.index })
    }

    @Test
    @DisplayName("Оценка объёма в страницах соответствует длине текста")
    fun `page estimate matches text length`() {
        val chunk = Chunk(0, 0, "Глава", "x".repeat(Chunk.CHARS_PER_PAGE * 3))
        assertEquals(3.0, chunk.pages(), 0.001)
    }

    // --- helpers -------------------------------------------------------------

    private fun book(vararg chapters: EpubChapter) =
        EpubBook("Книга", "Автор", "ru", chapters.toList())

    private var chapterCounter = 0

    private fun chapter(title: String, blocks: List<TextBlock>) =
        EpubChapter(chapterCounter++, title, "ch${chapterCounter}.xhtml", listOf(TextBlock.heading(1, title)) + blocks)

    private fun paragraphs(count: Int, chars: Int): List<TextBlock> =
        (1..count).map { TextBlock.paragraph("Абзац $it. " + "слово ".repeat(chars / 6)) }
}
