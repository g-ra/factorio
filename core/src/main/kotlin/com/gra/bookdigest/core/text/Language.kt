package com.gra.bookdigest.core.text

/** Язык, на котором формулируются промпты и пишется саммари. */
enum class Language(val code: String) {
    RU("ru"),
    EN("en");

    companion object {
        fun fromCode(code: String?): Language? = when (code?.lowercase()?.take(2)) {
            "ru", "uk", "be", "bg", "sr", "mk", "kk" -> RU
            "en" -> EN
            else -> null
        }

        /**
         * Определяет язык по тексту. Порог низкий намеренно: в русских книгах
         * хватает латиницы (имена, цитаты), а обратное встречается реже.
         */
        fun detect(text: String, hint: String? = null): Language {
            fromCode(hint)?.let { return it }
            val sample = text.take(20_000)
            var cyrillic = 0
            var latin = 0
            for (ch in sample) {
                when (ch) {
                    in 'а'..'я', in 'А'..'Я', 'ё', 'Ё' -> cyrillic++
                    in 'a'..'z', in 'A'..'Z' -> latin++
                }
            }
            val total = cyrillic + latin
            if (total == 0) return EN
            return if (cyrillic.toDouble() / total > 0.15) RU else EN
        }
    }
}
