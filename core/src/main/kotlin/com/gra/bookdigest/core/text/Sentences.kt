package com.gra.bookdigest.core.text

/** Разбиение текста на предложения — достаточно грубое, но без внешних зависимостей. */
object Sentences {

    /**
     * Сокращения, после которых точка не заканчивает предложение.
     * Список намеренно короткий: важнее не разорвать «т. е.» и инициалы,
     * чем поймать все случаи.
     */
    private val ABBREVIATIONS = setOf(
        "т", "е", "д", "п", "г", "гг", "в", "вв", "см", "стр", "рис", "тыс", "млн", "млрд",
        "им", "ул", "др", "проф", "акад", "н", "э", "руб", "коп",
        "mr", "mrs", "ms", "dr", "prof", "st", "vs", "etc", "fig", "eg", "ie", "vol", "no", "pp",
    )

    private val TERMINATORS = charArrayOf('.', '!', '?', '…')

    fun split(text: String): List<String> {
        val out = mutableListOf<String>()
        val buffer = StringBuilder()
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            buffer.append(ch)
            if (ch in TERMINATORS) {
                // Съедаем подряд идущие «?!», «...» и закрывающие кавычки/скобки.
                var j = i + 1
                while (j < text.length && (text[j] in TERMINATORS || text[j] in CLOSERS)) {
                    buffer.append(text[j])
                    j++
                }
                if (isBoundary(text, buffer, j)) {
                    out += buffer.toString().trim()
                    buffer.setLength(0)
                }
                i = j
                continue
            }
            i++
        }
        val tail = buffer.toString().trim()
        if (tail.isNotEmpty()) out += tail
        return out.filter { it.isNotEmpty() }
    }

    private fun isBoundary(text: String, buffer: StringBuilder, next: Int): Boolean {
        if (next >= text.length) return true
        if (!text[next].isWhitespace()) return false

        // Одиночная заглавная буква перед точкой — почти наверняка инициал.
        val word = lastWord(buffer)
        if (word.length == 1 && word[0].isUpperCase()) return false
        if (word.lowercase() in ABBREVIATIONS) return false

        // Следующее непробельное должно выглядеть как начало предложения.
        var k = next
        while (k < text.length && text[k].isWhitespace()) k++
        if (k >= text.length) return true
        val start = text[k]
        return start.isUpperCase() || start.isDigit() || start in OPENERS
    }

    private fun lastWord(buffer: StringBuilder): String {
        var end = buffer.length
        while (end > 0 && (buffer[end - 1] in TERMINATORS || buffer[end - 1] in CLOSERS)) end--
        var start = end
        while (start > 0 && buffer[start - 1].isLetter()) start--
        return buffer.substring(start, end)
    }

    private val CLOSERS = charArrayOf('"', '»', ')', ']', '\'', '”', '’')
    private val OPENERS = charArrayOf('«', '"', '(', '“', '—', '–', '-')
}
