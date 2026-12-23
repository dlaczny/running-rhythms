package com.dlaczny.runningrhythms.domain

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class GuideTest {
    @Test
    fun `sections have unique ids and content`() {
        for (lang in Lang.entries) {
            val s = Guide.sections(lang)
            assertEquals(s.size, s.map { it.id }.toSet().size)
            assertTrue(s.all { it.title.isNotBlank() && it.summary.isNotBlank() && it.body.isNotEmpty() })
        }
    }

    @Test
    fun `default guide is English`() {
        assertEquals(Guide.sections(Lang.EN), Guide.sections())
        assertEquals(Guide.sections(Lang.EN), Guide.sections)
    }

    @Test
    fun `English and Polish guides have the same sections`() {
        val en = Guide.sections(Lang.EN)
        val pl = Guide.sections(Lang.PL)
        assertEquals(pl.map { it.id }, en.map { it.id })
        assertEquals(pl.map { it.body.size }, en.map { it.body.size })
    }

    @Test
    fun `English guide has no Polish letters`() {
        val polish = Regex("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]")
        for (s in Guide.sections(Lang.EN)) {
            assertFalse(polish.containsMatchIn(s.title + s.summary + s.body.joinToString(" ")), s.id)
        }
    }

    @Test
    fun `plan length in the guide matches the generator`() {
        assertTrue(Guide.sections(Lang.EN).first { it.id == "races" }.body.any { "${Generator.MAX_WEEKS} weeks" in it })
        assertTrue(Guide.sections(Lang.PL).first { it.id == "races" }.body.any { "${Generator.MAX_WEEKS} tygodnie" in it })
    }
}
