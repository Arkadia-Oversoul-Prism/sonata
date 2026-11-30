package com.arkadia.sonata.offline

import com.arkadia.sonata.canvas.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Punctuation normalisation must not corrupt text it was only meant to read.
 *
 * Two defects, both in text a reader meets constantly:
 *
 *  - `and/or` became `and or or`, because the slash rule inserted "or" in front
 *    of a word that was already "or". A doubled conjunction is not a symbol the
 *    engine misreads; it is a word that should not be there.
 *  - `snake_case_var` became `snakecasevar`, because the underscore was consumed
 *    as markdown emphasis and the words ran together. `TextUnderstanding` already
 *    enforces the CommonMark rule that an intraword `_` is not emphasis
 *    (regression R17); the canvas normaliser did not.
 *
 * Each fix carries a control that must keep working, so a rule that stops firing
 * altogether is caught as well as one that fires too widely.
 */
class TextNormalizerPunctuationTest {

    // ── A slash must not double a conjunction ─────────────────────────────────

    @Test
    fun `and slash or is read once`() {
        val out = TextNormalizer.clean("Copy the file and/or the folder.")
        assertFalse("the conjunction was doubled: $out", out.contains("or or"))
        assertTrue("the choice must survive: $out", out.contains("and or"))
    }

    @Test
    fun `either slash or is read once`() {
        val out = TextNormalizer.clean("Pick either/or.")
        assertFalse("the conjunction was doubled: $out", out.contains("or or"))
        assertTrue(out.contains("either or"))
    }

    // ── The slash rule still fires where it should (controls) ─────────────────

    @Test
    fun `a slash between words becomes or`() {
        assertEquals("his or her", TextNormalizer.clean("his/her"))
    }

    @Test
    fun `a slash between numbers becomes per`() {
        assertEquals("24 per 7", TextNormalizer.clean("24/7"))
    }

    @Test
    fun `a three-way slash reads as a list of alternatives`() {
        assertEquals("red or blue or green", TextNormalizer.clean("red/blue/green"))
    }

    // ── An intraword underscore is not emphasis ───────────────────────────────

    @Test
    fun `a snake case identifier keeps its words`() {
        val out = TextNormalizer.clean("Set snake_case_var before the call.")
        assertFalse("the words ran together: $out", out.contains("snakecasevar"))
        assertTrue("each word must be separated: $out", out.contains("snake case var"))
    }

    @Test
    fun `a file name keeps its words`() {
        val out = TextNormalizer.clean("Open my_file_name.txt now.")
        assertTrue("each word must be separated: $out", out.contains("my file name"))
    }

    // ── Emphasis still works (controls) ───────────────────────────────────────

    @Test
    fun `underscore emphasis is removed`() {
        assertEquals("very", TextNormalizer.clean("_very_"))
    }

    @Test
    fun `underscore emphasis with a space inside is removed`() {
        assertEquals("two words", TextNormalizer.clean("_two words_"))
    }

    @Test
    fun `asterisk emphasis is removed`() {
        assertEquals("very", TextNormalizer.clean("*very*"))
    }
}
