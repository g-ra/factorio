package com.gra.bookdigest.core.text

import com.gra.bookdigest.core.model.BlockKind
import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.model.EpubBook
import com.gra.bookdigest.core.model.EpubChapter
import com.gra.bookdigest.core.model.TextBlock

/**
 * Настройки нарезки книги на фрагменты.
 *
 * @param pagesPerChunk сколько «страниц» оригинала попадает в один фрагмент.
 */
data class ChunkOptions(
    val pagesPerChunk: Int = 8,
) {
    val targetChars: Int get() = pagesPerChunk * Chunk.CHARS_PER_PAGE
    val maxChars: Int get() = (targetChars * 1.5).toInt()
    val minChars: Int get() = (targetChars * 0.25).toInt().coerceAtLeast(600)

    init {
        require(pagesPerChunk in 1..60) { "pagesPerChunk вне допустимого диапазона: $pagesPerChunk" }
    }
}

/**
 * Режет книгу на фрагменты для пересказа.
 *
 * Правила: абзац никогда не разрывается (кроме гигантских абзацев без разметки),
 * фрагмент не пересекает границу главы, слишком короткий «хвост» главы
 * приклеивается к предыдущему фрагменту той же главы.
 */
object Chunker {

    fun chunk(book: EpubBook, options: ChunkOptions = ChunkOptions()): List<Chunk> {
        val result = mutableListOf<Chunk>()
        for (chapter in book.chapters) {
            for (text in chunkChapter(chapter, options)) {
                result += Chunk(
                    index = result.size,
                    chapterIndex = chapter.index,
                    chapterTitle = chapter.title,
                    text = text,
                )
            }
        }
        return result
    }

    private fun chunkChapter(chapter: EpubChapter, options: ChunkOptions): List<String> {
        // Запас нужен, чтобы заголовок, приклеенный к куску максимального размера,
        // не выталкивал фрагмент за жёсткий потолок.
        val pieceLimit = (options.maxChars - HEADING_HEADROOM).coerceAtLeast(options.maxChars / 2)
        val pieces = chapter.blocks.flatMap { splitOversized(it, pieceLimit) }
        val chunks = mutableListOf<String>()
        val current = StringBuilder()
        // Заголовок без текста под ним — не фрагмент: он должен открывать следующий.
        var currentHasBody = false

        fun flush(force: Boolean = false) {
            if (!currentHasBody && !force) return
            val text = current.toString().trim()
            if (text.isNotEmpty()) chunks += text
            current.setLength(0)
            currentHasBody = false
        }

        for (piece in pieces) {
            val rendered = render(piece)
            val isHeading = piece.kind == BlockKind.HEADING
            fun projected(): Int = current.length + rendered.length + SEPARATOR.length
            if (current.isNotEmpty() && currentHasBody) {
                val startsNewSection = isHeading && current.length >= options.minChars
                if (startsNewSection || projected() > options.targetChars) flush()
            }
            // Жёсткий потолок: длина фрагмента напрямую определяет размер промпта,
            // а контекст модели на телефоне небольшой.
            if (current.isNotEmpty() && projected() > options.maxChars) flush(force = true)
            if (current.isNotEmpty()) current.append(SEPARATOR)
            current.append(rendered)
            if (!isHeading) currentHasBody = true
        }
        flush(force = true)

        // Короткий хвост приклеиваем к предыдущему фрагменту главы.
        if (chunks.size >= 2) {
            val last = chunks.last()
            val prev = chunks[chunks.size - 2]
            if (last.length < options.minChars && prev.length + last.length <= options.maxChars) {
                chunks[chunks.size - 2] = prev + SEPARATOR + last
                chunks.removeAt(chunks.size - 1)
            }
        }
        return chunks
    }

    private fun render(block: TextBlock): String =
        if (block.kind == BlockKind.HEADING) "## ${block.text}" else block.text

    /** Абзац длиннее [maxChars] режется по границам предложений. */
    private fun splitOversized(block: TextBlock, maxChars: Int): List<TextBlock> {
        if (block.text.length <= maxChars) return listOf(block)
        val sentences = Sentences.split(block.text)
        val parts = mutableListOf<TextBlock>()
        val buffer = StringBuilder()
        for (sentence in sentences) {
            if (buffer.isNotEmpty() && buffer.length + sentence.length + 1 > maxChars) {
                parts += TextBlock.paragraph(buffer.toString().trim())
                buffer.setLength(0)
            }
            if (buffer.isNotEmpty()) buffer.append(' ')
            buffer.append(sentence)
        }
        if (buffer.isNotEmpty()) parts += TextBlock.paragraph(buffer.toString().trim())
        return if (parts.isEmpty()) listOf(block) else parts
    }

    private const val SEPARATOR = "\n\n"
    private const val HEADING_HEADROOM = 256
}
