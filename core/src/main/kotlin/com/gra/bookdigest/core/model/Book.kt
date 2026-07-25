package com.gra.bookdigest.core.model

/** Тип текстового блока, полученного из XHTML-главы. */
enum class BlockKind { HEADING, PARAGRAPH }

/**
 * Один абзац или заголовок книги.
 *
 * @param level уровень заголовка (1..6); для абзацев — 0.
 */
data class TextBlock(
    val kind: BlockKind,
    val level: Int,
    val text: String,
) {
    companion object {
        fun paragraph(text: String): TextBlock = TextBlock(BlockKind.PARAGRAPH, 0, text)
        fun heading(level: Int, text: String): TextBlock = TextBlock(BlockKind.HEADING, level, text)
    }
}

/** Глава книги — один документ из spine, разобранный на блоки. */
data class EpubChapter(
    val index: Int,
    val title: String,
    val href: String,
    val blocks: List<TextBlock>,
) {
    val charCount: Int get() = blocks.sumOf { it.text.length }
}

/** Разобранная книга. */
data class EpubBook(
    val title: String,
    val author: String,
    val language: String,
    val chapters: List<EpubChapter>,
) {
    val charCount: Int get() = chapters.sumOf { it.charCount }
}

/**
 * Фрагмент для пересказа: несколько подряд идущих блоков одной главы.
 * Границы глав никогда не пересекаются — так саммари остаётся связным.
 */
data class Chunk(
    val index: Int,
    val chapterIndex: Int,
    val chapterTitle: String,
    val text: String,
) {
    val charCount: Int get() = text.length

    /** Примерный объём в «страницах» бумажной книги. */
    fun pages(charsPerPage: Int = CHARS_PER_PAGE): Double = charCount.toDouble() / charsPerPage

    companion object {
        /** Средняя страница печатной книги — примерно столько символов. */
        const val CHARS_PER_PAGE: Int = 1800
    }
}
