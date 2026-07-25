package com.gra.bookdigest.core.summary

import com.gra.bookdigest.core.model.Chunk
import com.gra.bookdigest.core.text.Language
import com.gra.bookdigest.core.text.Sentences
import kotlin.math.sqrt

/** Пересказывает один фрагмент. */
interface ChunkSummarizer {
    val id: String
    suspend fun summarize(chunk: Chunk, language: Language, level: CompressionLevel): String
}

/** Пересказ языковой моделью. */
class LlmChunkSummarizer(
    val engine: LlmEngine,
) : ChunkSummarizer {

    override val id: String get() = engine.id

    override suspend fun summarize(chunk: Chunk, language: Language, level: CompressionLevel): String {
        val request = Prompts.chunkSummary(chunk, language, level)
        val raw = engine.generate(request)
        val cleaned = SummaryCleaner.clean(raw)
        if (cleaned.isBlank()) throw LlmException("Модель вернула пустой ответ для фрагмента ${chunk.index}")
        return cleaned
    }
}

/**
 * Запасной пересказ без модели: выбирает самые «нагруженные» предложения
 * оригинала. Работает мгновенно и никогда не выдумывает фактов, но читается
 * заметно суше, чем текст модели. Нужен, чтобы книгой можно было пользоваться
 * до того, как загружена GGUF-модель, и если модель не влезла в память.
 */
class ExtractiveChunkSummarizer : ChunkSummarizer {

    override val id: String get() = "extractive"

    override suspend fun summarize(chunk: Chunk, language: Language, level: CompressionLevel): String =
        summarizeText(chunk.text, level.targetChars(chunk.charCount), language)

    fun summarizeText(text: String, targetChars: Int, language: Language): String {
        val sentences = Sentences.split(text.replace(HEADING_MARK, ""))
            .filter { it.length >= MIN_SENTENCE_CHARS }
        if (sentences.isEmpty()) return text.take(targetChars).trim()

        val stopWords = if (language == Language.RU) STOP_RU else STOP_EN
        val frequencies = HashMap<String, Int>()
        val tokenized = sentences.map { sentence ->
            val words = tokenize(sentence).filter { it !in stopWords }
            for (word in words) frequencies[word] = (frequencies[word] ?: 0) + 1
            words
        }

        val ranked = sentences.indices
            .map { i ->
                val words = tokenized[i]
                val score = if (words.isEmpty()) 0.0 else {
                    words.sumOf { (frequencies[it] ?: 0).toDouble() } / sqrt(words.size.toDouble())
                }
                // Небольшой бонус первым предложениям: там обычно задаётся контекст.
                i to score * (1.0 + POSITION_BONUS / (i + 1.0))
            }
            .sortedByDescending { it.second }

        val picked = sortedSetOf<Int>()
        var length = 0
        for ((index, _) in ranked) {
            if (length >= targetChars) break
            picked += index
            length += sentences[index].length + 1
        }
        if (picked.isEmpty()) picked += 0

        return picked.joinToString(" ") { sentences[it] }.trim()
    }

    private fun tokenize(text: String): List<String> =
        WORD.findAll(text.lowercase()).map { it.value }.filter { it.length > 2 }.toList()

    private companion object {
        const val MIN_SENTENCE_CHARS = 25
        const val POSITION_BONUS = 0.35
        val HEADING_MARK = Regex("^##\\s*", RegexOption.MULTILINE)
        val WORD = Regex("[\\p{L}\\p{Nd}]+")

        val STOP_RU = setOf(
            "и", "в", "во", "не", "что", "он", "на", "я", "с", "со", "как", "а", "то", "все", "она",
            "так", "его", "но", "да", "ты", "к", "у", "же", "вы", "за", "бы", "по", "только", "ее",
            "мне", "было", "вот", "от", "меня", "еще", "нет", "о", "из", "ему", "теперь", "когда",
            "даже", "ну", "вдруг", "ли", "если", "уже", "или", "ни", "быть", "был", "него", "до",
            "вас", "нибудь", "опять", "уж", "вам", "ведь", "там", "потом", "себя", "ничего", "ей",
            "может", "они", "тут", "где", "есть", "надо", "ней", "для", "мы", "тебя", "их", "чем",
            "была", "сам", "чтоб", "без", "будто", "чего", "раз", "тоже", "себе", "под", "будет",
            "ж", "тогда", "кто", "этот", "того", "потому", "этого", "какой", "совсем", "ним",
            "здесь", "этом", "один", "почти", "мой", "тем", "чтобы", "нее", "были", "куда", "зачем",
            "всех", "никогда", "можно", "при", "наконец", "два", "об", "другой", "хоть", "после",
            "над", "больше", "тот", "через", "эти", "нас", "про", "всего", "них", "какая", "много",
            "разве", "три", "эту", "моя", "впрочем", "хорошо", "свою", "этой", "перед", "иногда",
            "лучше", "чуть", "том", "нельзя", "такой", "им", "более", "всегда", "конечно", "всю",
            "между",
        )

        val STOP_EN = setOf(
            "the", "and", "for", "are", "but", "not", "you", "all", "any", "can", "her", "was",
            "one", "our", "out", "day", "get", "has", "him", "his", "how", "its", "may", "new",
            "now", "old", "see", "two", "way", "who", "boy", "did", "she", "use", "with", "that",
            "this", "from", "they", "have", "been", "were", "their", "would", "there", "what",
            "when", "which", "will", "about", "into", "than", "them", "then", "some", "such",
            "only", "other", "could", "these", "those", "your", "said", "each", "more", "very",
            "just", "over", "also", "after", "before", "because", "while", "where", "being",
            "under", "again", "through", "between",
        )
    }
}
