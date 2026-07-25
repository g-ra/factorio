package com.gra.bookdigest.core.epub

import com.gra.bookdigest.core.model.BlockKind
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EpubParserTest {

    private val parser = EpubParser()

    @Test
    @DisplayName("Читает метаданные и главы из EPUB 3")
    fun `reads metadata and chapters from EPUB 3`() {
        val book = parser.parse(InMemoryEpubSource(EpubFixture.files(epub3 = true)))

        assertEquals("Тайна старого маяка", book.title)
        assertEquals("Анна Петрова", book.author)
        assertEquals("ru", book.language)
        assertEquals(2, book.chapters.size)
        assertEquals("Глава первая. Приезд", book.chapters[0].title)
        assertEquals("Глава вторая. Журнал", book.chapters[1].title)
    }

    @Test
    @DisplayName("Берёт заголовки глав из NCX в EPUB 2")
    fun `reads chapter titles from NCX in EPUB 2`() {
        val book = parser.parse(InMemoryEpubSource(EpubFixture.files(epub3 = false)))

        assertEquals(2, book.chapters.size)
        assertEquals("Глава первая. Приезд", book.chapters[0].title)
        assertEquals("Глава вторая. Журнал", book.chapters[1].title)
    }

    @Test
    @DisplayName("Порядок глав берётся из spine, а не из имён файлов")
    fun `chapter order follows the spine`() {
        val files = EpubFixture.files().toMutableMap()
        val opf = files.getValue("OEBPS/content.opf")
            .replace("""<itemref idref="ch1"/><itemref idref="ch2"/>""", """<itemref idref="ch2"/><itemref idref="ch1"/>""")
        files["OEBPS/content.opf"] = opf

        val book = parser.parse(InMemoryEpubSource(files))

        assertEquals("Глава вторая. Журнал", book.chapters[0].title)
        assertEquals("Глава первая. Приезд", book.chapters[1].title)
    }

    @Test
    @DisplayName("Первым блоком главы идёт заголовок, дальше абзацы")
    fun `chapter starts with a heading block`() {
        val book = parser.parse(InMemoryEpubSource(EpubFixture.files()))
        val blocks = book.chapters[0].blocks

        assertEquals(BlockKind.HEADING, blocks.first().kind)
        assertEquals("Глава первая. Приезд", blocks.first().text)
        assertEquals(3, blocks.count { it.kind == BlockKind.PARAGRAPH })
        assertTrue(blocks.none { it.text.isBlank() })
    }

    @Test
    @DisplayName("HTML-сущности раскрываются, разметка не попадает в текст")
    fun `entities are decoded and markup is stripped`() {
        val book = parser.parse(InMemoryEpubSource(EpubFixture.files()))
        val text = book.chapters[0].blocks.joinToString(" ") { it.text }

        assertContains(text, "—")
        assertTrue("&mdash;" !in text, "HTML-сущность осталась неразобранной: $text")
        assertTrue("<p>" !in text, "В текст попала разметка: $text")
        assertTrue("margin" !in text, "В текст попал CSS: $text")
    }

    @Test
    @DisplayName("Вложенные блоки не дублируют текст")
    fun `nested blocks do not duplicate text`() {
        val xhtml = """
            <html><body>
              <div class="section">
                <p>Первый абзац.</p>
                <div><p>Второй абзац.</p></div>
              </div>
            </body></html>
        """.trimIndent()

        val blocks = parser.extractBlocks(xhtml)

        assertEquals(2, blocks.size)
        assertEquals("Первый абзац.", blocks[0].text)
        assertEquals("Второй абзац.", blocks[1].text)
    }

    @Test
    @DisplayName("Читает настоящий zip и разрешает относительные пути")
    fun `reads a real zip and resolves relative paths`(@TempDir dir: File) {
        val file = EpubFixture.write(File(dir, "book.epub"))

        ZipEpubSource(file).use { source ->
            val book = parser.parse(source)
            assertEquals("Тайна старого маяка", book.title)
            assertEquals(2, book.chapters.size)
            assertEquals("OEBPS/text/chapter1.xhtml", book.chapters[0].href)
        }
    }

    @Test
    @DisplayName("Внятно сообщает, что файл не EPUB")
    fun `reports a clear error for a non-EPUB file`() {
        val source = InMemoryEpubSource(mapOf("readme.txt" to "просто текст"))

        val error = assertThrows<EpubFormatException> { parser.parse(source) }
        assertContains(error.message.orEmpty(), "EPUB")
    }

    @Test
    @DisplayName("Находит OPF, даже если container.xml отсутствует")
    fun `finds the OPF without container xml`() {
        val files = EpubFixture.files().toMutableMap()
        files.remove("META-INF/container.xml")

        val book = parser.parse(InMemoryEpubSource(files))

        assertEquals(2, book.chapters.size)
    }
}

class EpubPathsTest {

    @Test
    @DisplayName("Разрешает относительные ссылки")
    fun `resolves relative links`() {
        assertEquals("OEBPS/text/ch1.xhtml", EpubPaths.resolve("OEBPS/content.opf", "text/ch1.xhtml"))
        assertEquals("OEBPS/ch1.xhtml", EpubPaths.resolve("OEBPS/text/nav.xhtml", "../ch1.xhtml"))
        assertEquals("ch1.xhtml", EpubPaths.resolve("OEBPS/nav.xhtml", "../ch1.xhtml"))
        assertEquals("a/b.xhtml", EpubPaths.resolve("a/nav.xhtml", "./b.xhtml"))
    }

    @Test
    @DisplayName("Срезает якорь и ведущий слеш")
    fun `strips fragment and leading slash`() {
        assertEquals("OEBPS/ch1.xhtml", EpubPaths.normalize("/OEBPS/ch1.xhtml#part2"))
        assertEquals("OEBPS/ch1.xhtml", EpubPaths.resolve("OEBPS/nav.xhtml", "ch1.xhtml#top"))
    }
}
