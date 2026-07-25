package com.gra.bookdigest.core.summary

import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SummaryCleanerTest {

    @Test
    @DisplayName("Срезает вступление модели")
    fun `strips model preamble`() {
        val raw = "Конечно! Вот краткое содержание фрагмента: Смотритель приехал на маяк и нашёл журнал."
        assertEquals("Смотритель приехал на маяк и нашёл журнал.", SummaryCleaner.clean(raw))
    }

    @Test
    @DisplayName("Срезает английское вступление")
    fun `strips english preamble`() {
        val raw = "Sure! Here is the summary: The keeper arrived at the lighthouse."
        assertEquals("The keeper arrived at the lighthouse.", SummaryCleaner.clean(raw))
    }

    @Test
    @DisplayName("Разворачивает ответ, обёрнутый в блок кода")
    fun `unwraps code fence`() {
        val raw = "```\nСмотритель приехал на маяк.\n```"
        assertEquals("Смотритель приехал на маяк.", SummaryCleaner.clean(raw))
    }

    @Test
    @DisplayName("Убирает служебный хвост после текста")
    fun `drops trailing meta commentary`() {
        val raw = "Смотритель приехал на маяк.\n\nНадеюсь, это помогло! Дайте знать, если нужно короче."
        assertEquals("Смотритель приехал на маяк.", SummaryCleaner.clean(raw))
    }

    @Test
    @DisplayName("Обрезает оборванное на полуслове последнее предложение")
    fun `drops truncated tail sentence`() {
        val raw = "Смотритель приехал на маяк. Он нашёл журнал прежнего хранителя. Ночью начался шт"
        val cleaned = SummaryCleaner.clean(raw)

        assertTrue(cleaned.endsWith("хранителя."), "оборванный хвост не убран: $cleaned")
    }

    @Test
    @DisplayName("Не выбрасывает текст, если целых предложений почти нет")
    fun `keeps text when almost nothing would remain`() {
        val raw = "Смотритель приехал на маяк и обнаружил, что журнал прежнего хранителя исчез без следа"
        assertEquals(raw, SummaryCleaner.clean(raw))
    }

    @Test
    @DisplayName("Не трогает нормальный текст")
    fun `leaves clean text untouched`() {
        val raw = "Смотритель приехал на маяк. Он нашёл журнал."
        assertEquals(raw, SummaryCleaner.clean(raw))
    }

    @Test
    @DisplayName("Схлопывает лишние пустые строки")
    fun `collapses blank lines`() {
        val raw = "Первый абзац.\n\n\n\nВторой абзац."
        assertEquals("Первый абзац.\n\nВторой абзац.", SummaryCleaner.clean(raw))
    }
}
