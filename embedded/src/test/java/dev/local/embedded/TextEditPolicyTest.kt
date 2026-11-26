package dev.local.embedded

import org.junit.Assert.*
import org.junit.Test

class TextEditPolicyTest {
    @Test fun chunksKeepAllWordsAndUnicode() {
        val text = ("Привет, Анна. Встречаемся завтра в 10:00. 🙂 " ).repeat(200).trim()
        val chunks = TextEditPolicy.chunks(text)
        assertTrue(chunks.size > 1)
        assertTrue(chunks.all { it.length <= 1400 && !it.last().isHighSurrogate() })
        assertEquals(text.split(Regex("\\s+")), chunks.flatMap { it.split(Regex("\\s+")) })
    }
    @Test fun rejectsChangedNumbersAndMissingLinks() {
        val source = "Анна, 2 документа к 10:00, адрес https://example.org/meet."
        for (bad in listOf(source.replace("2 документа", "3 документа"), source.replace("10:00", "11:00"), source.replace("https://example.org/meet", "другой адрес"))) {
            assertThrows(IllegalArgumentException::class.java) { TextEditPolicy.validate(source, bad) }
        }
        assertEquals(source, TextEditPolicy.validate(source.lowercase(), source))
    }
    @Test fun doesNotAcceptEmptyOrSummaryOrExpansion() {
        val source = "Это подробная расшифровка. ".repeat(20)
        for (bad in listOf("", "Привет", source.repeat(4))) {
            assertThrows(IllegalArgumentException::class.java) { TextEditPolicy.validate(source, bad) }
        }
    }
    @Test fun reorderingFactsWithSameNumbersCanPass() {
        assertEquals("В 10:00 принесу 2 документа.", TextEditPolicy.validate("Принесу 2 документа в 10:00.", "В 10:00 принесу 2 документа."))
    }
    @Test fun summaryMayOmitDetailsButCannotInventNumbers() {
        val source = "Встречаемся в 10:00, я принесу 2 документа. " + "Обсуждаем второстепенные детали. ".repeat(30)
        assertEquals("Встреча в 10:00.", TextEditPolicy.validate(source,"Встреча в 10:00.","summarize"))
        assertThrows(IllegalArgumentException::class.java) { TextEditPolicy.validate(source,"Встреча в 11:00.","summarize") }
        assertThrows(IllegalArgumentException::class.java) { TextEditPolicy.validate(source,source,"summarize") }
    }
}
