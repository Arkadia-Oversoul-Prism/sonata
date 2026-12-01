package com.arkadia.sonata.offline

import com.arkadia.sonata.canvas.TextNormalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Number and currency normalisation.
 *
 * Each rule here fixes something the engine gets audibly wrong. The dollar sign
 * was the worst of them: the euro, pound and yen were all handled while the
 * dollar was not, so "$1,250" reached the engine as a bare symbol and the amount
 * vanished from the narration entirely.
 */
class TextNormalizerNumbersTest {

    // ── Currency ──────────────────────────────────────────────────────────────

    @Test
    fun `a dollar amount is spoken rather than dropped`() {
        // The defect: '$' was absent from the currency list, so the symbol was
        // read as nothing and the listener heard "It costs 1250.50 today" with
        // no unit at all.
        val out = TextNormalizer.clean("It costs \$1,250.50 today.")
        assertEquals("It costs 1250.50 dollars today.", out)
        assertFalse("the symbol must be gone", out.contains("\$"))
    }

    @Test
    fun `the unit is spoken after the amount, not before it`() {
        // A symbol is written before its amount and spoken after it. Substituting
        // the unit in place gave "dollars 1250", which an engine reads as
        // "dollars one thousand two hundred fifty" — a word order no person says.
        assertEquals("It costs 1250 dollars.", TextNormalizer.clean("It costs \$1,250."))
        assertEquals("A fee of 5 dollars applies.", TextNormalizer.clean("A fee of \$5 applies."))
    }

    @Test
    fun `every currency speaks its unit after the amount`() {
        // The rule is one rule, so it holds for all four symbols rather than for
        // the dollar alone.
        assertEquals("It costs 1250 euros.", TextNormalizer.clean("It costs \u20AC1,250."))
        assertEquals("It costs 5 pounds.", TextNormalizer.clean("It costs \u00A35."))
        assertEquals("It costs 5 yen.", TextNormalizer.clean("It costs \u00A55."))
    }

    @Test
    fun `a currency symbol with no amount after it keeps its unit`() {
        // Control: the reordering must not drop the unit when there is no number
        // to move it behind. A symbol read as nothing is the original defect.
        assertEquals("Costs dollars alone.", TextNormalizer.clean("Costs \$ alone."))
    }

    @Test
    fun `an amount written after its symbol in a suffix form is not reordered`() {
        // Control: "5$" already reads in spoken order, so it is left in place.
        assertEquals("It costs 5 dollars.", TextNormalizer.clean("It costs 5\$."))
    }

    @Test
    fun `the other currencies still work`() {
        assertTrue(TextNormalizer.clean("It costs \u20AC5.").contains("euros"))
        assertTrue(TextNormalizer.clean("It costs \u00A35.").contains("pounds"))
        assertTrue(TextNormalizer.clean("It costs \u00A55.").contains("yen"))
    }

    @Test
    fun `a currency range is spoken as a range, not as a hyphen`() {
        // The defect: "$5-$10" reached the engine as "5 dollars-10 dollars", and
        // the hyphen between the two units is read as nothing or as "dash". A
        // range is spoken as "to", with the unit once.
        assertEquals(
            "It costs 5 to 10 dollars today.",
            TextNormalizer.clean("It costs \$5-\$10 today.")
        )
        assertEquals(
            "It costs 1250.50 to 2500 dollars.",
            TextNormalizer.clean("It costs \$1,250.50-\$2,500.")
        )
        assertFalse("the hyphen must be gone", TextNormalizer.clean("\$5-\$10").contains("-"))
    }

    @Test
    fun `a currency prefix is spoken with its unit, not glued to the number`() {
        // The defect: "US$5" reached the engine as "US5 dollars"; the prefix glued
        // to the number is read as the word "us". The prefix belongs to the unit.
        assertEquals("It costs 5 US dollars.", TextNormalizer.clean("It costs US\$5."))
        assertEquals("It costs 1250 US dollars.", TextNormalizer.clean("It costs US\$1,250."))
    }

    @Test
    fun `a word before a price is not mistaken for a currency prefix`() {
        // Control: the prefix rule needs an adjacent 1-3 letter capital prefix, so
        // ordinary prose before a price is left alone and the amount still reads.
        assertEquals("The price 5 dollars.", TextNormalizer.clean("The price \$5."))
        assertEquals("A fee of 5 dollars applies.", TextNormalizer.clean("A fee of \$5 applies."))
    }

    // ── Thousands separators ──────────────────────────────────────────────────

    @Test
    fun `a thousands separator is removed so the number is read as one`() {
        // "1,250" is read "one comma two five zero" by engines that treat the
        // comma as punctuation.
        assertEquals("1250", TextNormalizer.normaliseNumbers("1,250"))
        assertEquals("1250000", TextNormalizer.normaliseNumbers("1,250,000"))
    }

    @Test
    fun `a comma in a list is not treated as a separator`() {
        // Only a comma followed by exactly three digits is a separator. "3, 4"
        // is a list and must survive.
        assertEquals("3, 4 and 5", TextNormalizer.normaliseNumbers("3, 4 and 5"))
    }

    // ── Ordinals ──────────────────────────────────────────────────────────────

    @Test
    fun `small ordinals are spelled out`() {
        assertEquals("the first item", TextNormalizer.normaliseNumbers("the 1st item"))
        assertEquals("the second item", TextNormalizer.normaliseNumbers("the 2nd item"))
        assertEquals("the third item", TextNormalizer.normaliseNumbers("the 3rd item"))
        assertEquals("the tenth item", TextNormalizer.normaliseNumbers("the 10th item"))
    }

    @Test
    fun `an ordinal is not matched inside a larger number`() {
        // "21st" must not become "2first": the lookbehind rejects a preceding
        // digit, so the whole token is left for the engine to read.
        assertEquals("21st", TextNormalizer.normaliseNumbers("21st"))
    }

    // ── Years ─────────────────────────────────────────────────────────────────

    @Test
    fun `a year is split into two pairs`() {
        // "2026" is read "two thousand and twenty six" by some engines; a person
        // says "twenty twenty six".
        assertEquals("In 20 26 we shipped.", TextNormalizer.normaliseNumbers("In 2026 we shipped."))
        assertEquals("19 99", TextNormalizer.normaliseNumbers("1999"))
    }

    @Test
    fun `a year ending in double zero is said the way a person says it`() {
        // "nineteen hundred" is how 1900 is said. 2000 is not "twenty hundred" --
        // that is not English -- it is "two thousand". The earlier form of this
        // assertion pinned "20 hundred", which froze the defect instead of
        // describing correct speech, so it was corrected rather than extended.
        assertEquals("19 hundred", TextNormalizer.normaliseNumbers("1900"))
        assertEquals("two thousand", TextNormalizer.normaliseNumbers("2000"))
    }

    @Test
    fun `a bare quantity ending in double zero is spoken as thousands`() {
        // The observation #16 recorded and left unrepaired: "2000 people" was
        // spoken "twenty hundred people". It is decidable without any context,
        // because "twenty hundred" is not how 2000 is said as a year either.
        assertEquals("two thousand people", TextNormalizer.normaliseNumbers("2000 people"))
        assertEquals("In two thousand we shipped.", TextNormalizer.clean("In 2000 we shipped."))
        // The 19xx hundred form is unaffected.
        assertEquals("19 hundred people", TextNormalizer.normaliseNumbers("1900 people"))
    }

    @Test
    fun `a decimal is not mistaken for a year`() {
        // "3.2026" is a version or a measurement, not a year.
        assertEquals("3.2026", TextNormalizer.normaliseNumbers("3.2026"))
    }

    @Test
    fun `a five digit number is not mistaken for a year`() {
        assertEquals("12026", TextNormalizer.normaliseNumbers("12026"))
    }

    // ── A quantity is not a year ───────────────────────────────────────────────

    @Test
    fun `a separator-marked quantity is not read as a year`() {
        // The defect: the year rule ran *after* the thousands separators were
        // stripped, so "2,000" reached it as "2000" and was spoken "twenty
        // hundred". A year is never written with a thousands separator, so the
        // separator is the signal that this is a quantity.
        assertEquals("1950 units shipped.", TextNormalizer.normaliseNumbers("1,950 units shipped."))
        assertEquals("2099 members.", TextNormalizer.normaliseNumbers("2,099 members."))
    }

    @Test
    fun `a currency amount is not read as a year`() {
        // "$2,000" was spoken "twenty hundred dollars": the unit was right and
        // the number was not. This is the observation the currency work recorded
        // and left unrepaired.
        assertEquals("It costs 2000 dollars.", TextNormalizer.clean("It costs \$2,000."))
        // The same amount written without a separator has no separator to warn
        // the rule, so the unit word is the signal instead. A currency amount is
        // never a year.
        assertEquals("It costs 2000 dollars.", TextNormalizer.clean("It costs \$2000."))
        assertEquals("1250.50 dollars", TextNormalizer.normaliseNumbers("1,250.50 dollars"))
    }

    @Test
    fun `a bare year is still split, with or without a unit nearby`() {
        // The guard must not swallow a real year: this is the control that keeps
        // the repair from being "stop splitting years".
        assertEquals("In 20 26 we shipped.", TextNormalizer.normaliseNumbers("In 2026 we shipped."))
        assertEquals("two thousand", TextNormalizer.normaliseNumbers("2000"))
        assertEquals("19 hundred", TextNormalizer.normaliseNumbers("1900"))
        assertEquals("19 99", TextNormalizer.normaliseNumbers("1999"))
    }

    // ── The pipeline ──────────────────────────────────────────────────────────

    @Test
    fun `the full pipeline handles a realistic sentence`() {
        val out = TextNormalizer.clean("In 2026 the 1st release cost \$1,250.")
        assertTrue("year split", out.contains("20 26"))
        assertTrue("ordinal spelled", out.contains("first"))
        assertTrue("currency spoken", out.contains("dollars"))
        assertTrue("separator removed", out.contains("1250"))
        assertFalse("no stray symbol", out.contains("\$"))
    }

    @Test
    fun `normalisation is idempotent on already-clean text`() {
        // Running the cleaner twice must not keep changing the text, or a
        // re-clean on load would drift.
        val once = TextNormalizer.clean("In 2026 the 1st release cost \$1,250.")
        val twice = TextNormalizer.clean(once)
        assertEquals(once, twice)
    }
}
