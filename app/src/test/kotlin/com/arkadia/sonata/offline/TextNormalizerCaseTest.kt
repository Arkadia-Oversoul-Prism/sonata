package com.arkadia.sonata.offline

import com.arkadia.sonata.canvas.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Shouted headings.
 *
 * A heading set in capitals is typography, not speech. Engines that treat an
 * all-caps token as an initialism read it letter by letter, so "INTRODUCTION"
 * is heard as "I N T R O D U C T I O N". Sentence-casing the line fixes the
 * reading; the controls below keep the rule from touching prose, acronyms or
 * inline emphasis.
 */
class TextNormalizerCaseTest {

    // ── The defect ────────────────────────────────────────────────────────────

    @Test
    fun `an all-caps heading is spoken as a word`() {
        assertEquals("Introduction", TextNormalizer.clean("INTRODUCTION"))
    }

    @Test
    fun `a shouted heading becomes a sentence`() {
        assertEquals("The end", TextNormalizer.clean("THE END"))
    }

    @Test
    fun `a markdown heading marker does not prevent the rewrite`() {
        // stripMarkdown removes "## " before this rule runs, which is why the
        // rule is stated over the line rather than over the raw source.
        assertEquals("Introduction", TextNormalizer.clean("## INTRODUCTION"))
    }

    // ── Acronyms survive ──────────────────────────────────────────────────────

    @Test
    fun `an acronym inside a shouted heading keeps its case`() {
        assertEquals("The NASA story", TextNormalizer.clean("THE NASA STORY"))
    }

    @Test
    fun `a line of acronyms only is left alone`() {
        // Negative control for the acronym list: a line that is entirely
        // acronyms is intentional typography, not a shouted sentence.
        assertEquals("NASA API", TextNormalizer.clean("NASA API"))
        assertFalse(TextNormalizer.isShoutedHeading("NASA API"))
    }

    @Test
    fun `a dashed acronym keeps its hyphen and case`() {
        assertEquals("N-ATLAS", TextNormalizer.clean("N-ATLAS"))
        assertFalse(TextNormalizer.isShoutedHeading("N-ATLAS"))
    }

    // ── The first-person pronoun ──────────────────────────────────────────────

    @Test
    fun `a shouted line keeps the first-person pronoun capitalised`() {
        // "I" is the one English word that is always capitalised. Sentence-casing
        // a shouted line used to lowercase it: "... and i left".
        assertEquals("They saw me and I left", TextNormalizer.clean("THEY SAW ME AND I LEFT"))
    }

    @Test
    fun `a shouted line keeps a pronoun contraction capitalised`() {
        assertEquals("She said I'd left", TextNormalizer.clean("SHE SAID I'D LEFT"))
        assertEquals("We know I'll come", TextNormalizer.clean("WE KNOW I'LL COME"))
        assertEquals("I'm sure it is", TextNormalizer.clean("I'M SURE IT IS"))
    }

    @Test
    fun `a numeral one at the end of a heading keeps its capital`() {
        // The same rule covers the numeral I in a part or chapter number.
        assertEquals("Part I", TextNormalizer.clean("PART I"))
    }

    @Test
    fun `the pronoun as the first word is unchanged`() {
        // Control: the first word was already capitalised, so the rule must not
        // change it. A fix that only re-capitalised the first word would pass the
        // defect test above and fail here.
        assertEquals("I am here", TextNormalizer.clean("I AM HERE"))
    }

    @Test
    fun `a word that merely starts with I is not the pronoun`() {
        // Negative control for the pronoun set, and it only bites when the word is
        // NOT the first: as a first word it would be capitalised anyway, so the
        // pronoun branch and the ordinary branch would agree. Mid-line, a prefix
        // match ("starts with I") would wrongly capitalise ITEM and INDEX.
        assertEquals("The item is here", TextNormalizer.clean("THE ITEM IS HERE"))
        assertEquals("We read index", TextNormalizer.clean("WE READ INDEX"))
    }

    @Test
    fun `a lowercase pronoun in prose is left alone`() {
        // Control: the rule runs only on a shouted line, so ordinary prose — where
        // the pronoun is already correct — is untouched.
        assertEquals("This is what I mean.", TextNormalizer.clean("This is what I mean."))
    }

    // ── Prose is untouched ────────────────────────────────────────────────────

    @Test
    fun `ordinary prose is left alone`() {
        assertEquals("This is Fine.", TextNormalizer.clean("This is Fine."))
    }

    @Test
    fun `inline capitals inside a sentence are left alone`() {
        // Emphasis mid-sentence is read with its surrounding words, so rewriting
        // it would change copy the author chose without fixing the defect.
        assertEquals("This is IMPORTANT.", TextNormalizer.clean("This is IMPORTANT."))
    }

    @Test
    fun `a single capital letter is not a heading`() {
        assertEquals("A", TextNormalizer.clean("A"))
    }

    @Test
    fun `punctuation alone is not a heading`() {
        assertEquals("!!!", TextNormalizer.clean("!!!"))
    }

    // ── Stability ─────────────────────────────────────────────────────────────

    @Test
    fun `the rewrite is idempotent`() {
        val once = TextNormalizer.clean("THE END\n\nINTRODUCTION\n\nNASA API")
        assertEquals(once, TextNormalizer.clean(once))
    }

    @Test
    fun `only the shouted line changes in a mixed passage`() {
        val out = TextNormalizer.clean("THE END\n\nThis is Fine.\n\nNASA API")
        assertEquals("The end\n\nThis is Fine.\n\nNASA API", out)
    }

    @Test
    fun `the detector agrees with the rewrite`() {
        assertTrue(TextNormalizer.isShoutedHeading("INTRODUCTION"))
        assertTrue(TextNormalizer.isShoutedHeading("THE NASA STORY"))
        assertFalse(TextNormalizer.isShoutedHeading("The end"))
    }
}
