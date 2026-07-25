package com.gra.bookdigest.core.summary

import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.text.Language

/**
 * Насколько сильно сжимать текст.
 *
 * [ratio] — во сколько раз саммари короче оригинала. Например, при DETAILED
 * восемь страниц оригинала превращаются примерно в полторы.
 */
enum class CompressionLevel(val ratio: Int) {
    /** Только скелет: что произошло и почему это важно. */
    BRIEF(20),

    /** Сюжет и ключевые аргументы без второстепенных деталей. */
    MEDIUM(10),

    /** Близко к тексту: сохраняются детали, но убирается «вода». */
    DETAILED(5);

    fun targetChars(sourceChars: Int): Int =
        (sourceChars / ratio).coerceIn(MIN_SUMMARY_CHARS, MAX_SUMMARY_CHARS)

    private companion object {
        const val MIN_SUMMARY_CHARS = 350
        const val MAX_SUMMARY_CHARS = 4000
    }
}

/** Запрос к модели: системная инструкция, текст задачи и потолок по токенам. */
data class LlmRequest(
    val system: String,
    val user: String,
    val maxTokens: Int,
    val temperature: Float = 0.3f,
)

object Prompts {

    /**
     * Оценка «символов на токен». Для кириллицы токенизаторы обычно дают
     * 2–3 символа на токен, для латиницы — около 4. Берём осторожно.
     */
    private fun charsPerToken(language: Language): Double = if (language == Language.RU) 2.2 else 3.6

    private fun tokenBudget(targetChars: Int, language: Language): Int =
        ((targetChars / charsPerToken(language)) * 1.6).toInt().coerceIn(160, 2048)

    /** Промпт для пересказа одного фрагмента. */
    fun chunkSummary(chunk: Chunk, language: Language, level: CompressionLevel): LlmRequest {
        val target = level.targetChars(chunk.charCount)
        val system = when (language) {
            Language.RU -> SYSTEM_RU
            Language.EN -> SYSTEM_EN
        }
        val user = when (language) {
            Language.RU -> buildString {
                append("Книга: «${chunk.chapterTitle}».\n")
                append("Перескажи фрагмент примерно в $target символов (${detailHint(level, Language.RU)}).\n")
                append("Пиши сплошным связным текстом от третьего лица, без списков и заголовков.\n")
                append("Сохрани имена, даты, числа и причинно-следственные связи.\n\n")
                append("--- ФРАГМЕНТ ---\n")
                append(chunk.text)
                append("\n--- КОНЕЦ ФРАГМЕНТА ---")
            }

            Language.EN -> buildString {
                append("Book section: \"${chunk.chapterTitle}\".\n")
                append("Summarize the excerpt in about $target characters (${detailHint(level, Language.EN)}).\n")
                append("Write flowing prose in the third person, no bullet points, no headings.\n")
                append("Keep names, dates, numbers and cause-effect links.\n\n")
                append("--- EXCERPT ---\n")
                append(chunk.text)
                append("\n--- END OF EXCERPT ---")
            }
        }
        return LlmRequest(system = system, user = user, maxTokens = tokenBudget(target, language))
    }

    /** Промпт для сведения нескольких саммари в одно — используется для обзора книги. */
    fun reduce(parts: List<String>, language: Language, bookTitle: String, targetChars: Int): LlmRequest {
        val joined = parts.joinToString("\n\n") { it.trim() }
        val system = when (language) {
            Language.RU -> SYSTEM_RU
            Language.EN -> SYSTEM_EN
        }
        val user = when (language) {
            Language.RU -> buildString {
                append("Ниже — последовательные пересказы частей книги «$bookTitle».\n")
                append("Сведи их в один связный текст примерно на $targetChars символов.\n")
                append("Не повторяйся, сохрани хронологию и главные выводы.\n\n")
                append(joined)
            }

            Language.EN -> buildString {
                append("Below are consecutive summaries of parts of the book \"$bookTitle\".\n")
                append("Merge them into one coherent text of about $targetChars characters.\n")
                append("Avoid repetition, keep the chronology and the main takeaways.\n\n")
                append(joined)
            }
        }
        return LlmRequest(system = system, user = user, maxTokens = tokenBudget(targetChars, language))
    }

    private fun detailHint(level: CompressionLevel, language: Language): String = when (language) {
        Language.RU -> when (level) {
            CompressionLevel.BRIEF -> "только самое главное"
            CompressionLevel.MEDIUM -> "основные события и мысли"
            CompressionLevel.DETAILED -> "подробно, близко к тексту"
        }

        Language.EN -> when (level) {
            CompressionLevel.BRIEF -> "essentials only"
            CompressionLevel.MEDIUM -> "main events and ideas"
            CompressionLevel.DETAILED -> "detailed, close to the source"
        }
    }

    private const val SYSTEM_RU =
        "Ты — редактор, который делает точные пересказы книг. " +
            "Ты пишешь только по содержанию присланного фрагмента и ничего не додумываешь. " +
            "Ответ содержит сам пересказ и ничего больше: без вступлений, без пояснений о том, что ты сделал."

    private const val SYSTEM_EN =
        "You are an editor who writes accurate book summaries. " +
            "You rely strictly on the excerpt provided and never invent facts. " +
            "Reply with the summary itself and nothing else: no preamble, no meta-commentary."
}
