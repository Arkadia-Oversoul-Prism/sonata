package com.arkadia.sonata.offline

import com.arkadia.sonata.canvas.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Abbreviation expansion, and the one abbreviation that has two readings.
 *
 * `St.` is a street suffix or a saint's title. The table used to map it to
 * "Saint" unconditionally, so every address was narrated as a cathedral
 * ("Main Saint"). The rule is now decided per occurrence by the word that
 * follows: a capitalised word names a saint, anything else is a street.
 */
class TextNormalizerAbbreviationTest {

    // ── The defect: a street is not a saint ───────────────────────────────────

    @Test
    fun `a trailing street abbreviation is spoken as Street`() {
        assertEquals("Main Street", TextNormalizer.clean("Main St."))
    }

    @Test
    fun `a street abbreviation mid-sentence is spoken as Street`() {
        assertEquals(
            "Turn left on Main Street and continue",
            TextNormalizer.clean("Turn left on Main St. and continue"),
        )
    }

    @Test
    fun `a lower-case street abbreviation is still a street`() {
        assertEquals("Meet me on Main Street", TextNormalizer.clean("Meet me on Main st."))
    }

    // ── The behaviour that was already right, kept right ──────────────────────

    @Test
    fun `a capitalised name after the abbreviation is a saint`() {
        assertEquals("Saint Louis", TextNormalizer.clean("St. Louis"))
    }

    @Test
    fun `a saint before a possessive name keeps its reading`() {
        assertEquals("Saint Mary's Hospital", TextNormalizer.clean("St. Mary's Hospital"))
    }

    @Test
    fun `both readings resolve in one sentence`() {
        assertEquals(
            "Saint Louis is on Main Street",
            TextNormalizer.clean("St. Louis is on Main St."),
        )
    }

    // ── Controls: the rest of the table still works ───────────────────────────

    @Test
    fun `the ordinary table entries are unaffected`() {
        assertEquals("for example this", TextNormalizer.clean("e.g. this"))
        assertEquals("Doctor Smith", TextNormalizer.clean("Dr. Smith"))
    }

    @Test
    fun `a word that merely contains st is untouched`() {
        // The rule is anchored on a word boundary and a period, so these must
        // not be rewritten. A prefix match would corrupt both.
        assertEquals("Stone Street", TextNormalizer.clean("Stone Street"))
    }
}
