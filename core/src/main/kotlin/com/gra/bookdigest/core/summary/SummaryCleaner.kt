package com.gra.bookdigest.core.summary

/**
 * Приводит сырой ответ модели к виду, пригодному для чтения.
 *
 * Маленькие модели любят начинать с «Конечно! Вот краткое содержание:»,
 * оборачивать ответ в ```-блок и обрывать последнее предложение на полуслове,
 * когда упираются в лимит токенов.
 */
object SummaryCleaner {

    private val LEAD_INS = listOf(
        Regex("^\\s*(конечно|разумеется|хорошо|отлично)[!,.\\s]*", RegexOption.IGNORE_CASE),
        Regex(
            "^\\s*(вот\\s+)?(краткое\\s+содержание|краткий\\s+пересказ|пересказ|саммари|резюме|итог)" +
                "\\s*(фрагмента|отрывка|главы|текста)?\\s*[:—-]\\s*",
            RegexOption.IGNORE_CASE,
        ),
        Regex("^\\s*(sure|certainly|of\\s+course|here\\s+is|here's)[!,.\\s]*", RegexOption.IGNORE_CASE),
        Regex("^\\s*(the\\s+)?(summary|brief\\s+summary)\\s*(of\\s+the\\s+excerpt)?\\s*[:—-]\\s*", RegexOption.IGNORE_CASE),
    )

    // (?U) включает юникодные классы символов: без него \b не видит границу
    // слова после кириллицы, и хвост вида «…\n\nНадеюсь, это помогло!» остаётся.
    private val TRAILING_META = Regex(
        "(?U)\\n+\\s*(надеюсь|если\\s+нужно|дайте\\s+знать|let\\s+me\\s+know|hope\\s+this)\\b.*$",
        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
    )

    fun clean(raw: String, dropTruncatedTail: Boolean = true): String {
        var text = raw.trim()
        text = stripCodeFence(text)

        var changed = true
        while (changed) {
            changed = false
            for (pattern in LEAD_INS) {
                val replaced = text.replaceFirst(pattern, "")
                if (replaced != text) {
                    text = replaced.trimStart()
                    changed = true
                }
            }
        }

        text = text.replace(TRAILING_META, "")
        text = text.replace(Regex("\\n{3,}"), "\n\n").trim()

        if (dropTruncatedTail) text = dropIncompleteSentence(text)
        return text.trim()
    }

    private fun stripCodeFence(text: String): String {
        if (!text.startsWith("```")) return text
        val body = text.removePrefix("```").substringAfter('\n', "")
        val end = body.lastIndexOf("```")
        return (if (end >= 0) body.substring(0, end) else body).trim()
    }

    /**
     * Обрезает последнее предложение, если оно оборвано. Если целых предложений
     * не осталось, текст возвращается как есть — лучше обрывок, чем пустота.
     */
    private fun dropIncompleteSentence(text: String): String {
        if (text.isEmpty()) return text
        val last = text.last()
        if (last in TERMINATORS || last in CLOSERS) return text
        val cut = text.indexOfLast { it in TERMINATORS }
        if (cut <= 0) return text
        val trimmed = text.substring(0, cut + 1)
        // Не выбрасываем больше четверти ответа — иначе это не «обрыв», а стиль.
        return if (trimmed.length >= text.length * 0.75) trimmed else text
    }

    private val TERMINATORS = charArrayOf('.', '!', '?', '…')
    private val CLOSERS = charArrayOf('»', '"', ')', '”')
}
