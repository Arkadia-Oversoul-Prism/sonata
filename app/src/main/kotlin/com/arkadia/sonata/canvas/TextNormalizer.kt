package com.arkadia.sonata.canvas

/**
 * The text cleaning contract.
 *
 * The specification's requirement is precise: extracted text is converted to a
 * natural, readable format **without emojis or symbols**, because a TTS engine
 * pronounces them oddly — it reads "😀" as nothing, "—" as "dash", and "e.g." as
 * "e g". The cleaning is therefore not cosmetic: it is what makes the narration
 * sound like a person reading rather than a machine decoding.
 *
 * Every rule is pure and total, so the contract is testable exhaustively without a
 * device. The rules are ordered, and the order matters: markup is removed before
 * symbols are normalised, because a markdown `**` is not a symbol to normalise but
 * markup to remove.
 *
 * The original text is **never** touched. This produces the cleaned representation
 * that Phase 1 stores in `Document.cleanedText`; the original stays in
 * `Document.originalText` so the canvas can show the user their own text while the
 * engine speaks the normalised one.
 */
object TextNormalizer {

    /**
     * Clean [raw] for narration.
     *
     * The pipeline is: strip markup → strip emoji → normalise symbols → expand
     * abbreviations → normalise whitespace. Each stage is a separate function so a
     * failure can be attributed to one rule rather than to "the cleaner".
     */
    fun clean(raw: String): String {
        var text = raw
        text = stripHtml(text)
        text = stripMarkdown(text)
        text = flattenTables(text)
        text = normaliseCase(text)
        text = stripEmoji(text)
        text = normaliseSymbols(text)
        text = expandAbbreviations(text)
        text = normaliseNumbers(text)
        text = normaliseWhitespace(text)
        return text.trim()
    }

    // ── Markup ───────────────────────────────────────────────────────────────

    /** Remove HTML tags and decode the entities that would otherwise be spoken. */
    fun stripHtml(text: String): String {
        val withoutTags = text.replace(Regex("<[^>]+>"), " ")
        return withoutTags
            .replace("&nbsp;", " ")
            .replace("&amp;", " and ")
            .replace("&lt;", " less than ")
            .replace("&gt;", " greater than ")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&mdash;", "\u2014")
            .replace("&ndash;", "\u2013")
    }

    /**
     * Remove markdown syntax, keeping the words.
     *
     * Order matters: fenced code blocks are removed first, because their contents
     * may contain characters that look like other markdown.
     */
    fun stripMarkdown(text: String): String {
        var t = text
        t = t.replace(Regex("```[\\s\\S]*?```"), " ")          // fenced code
        t = t.replace(Regex("`([^`]*)`"), "$1")                 // inline code
        t = t.replace(Regex("!\\[([^\\]]*)\\]\\([^)]*\\)"), "$1") // images
        t = t.replace(Regex("\\[([^\\]]*)\\]\\([^)]*\\)"), "$1")  // links
        t = t.replace(Regex("^\\s{0,3}#{1,6}\\s*", RegexOption.MULTILINE), "") // headings
        t = t.replace(Regex("^\\s{0,3}>\\s?", RegexOption.MULTILINE), "")      // blockquote
        t = t.replace(Regex("^\\s{0,3}[-*+]\\s+", RegexOption.MULTILINE), "")  // bullets
        t = t.replace(Regex("^\\s{0,3}\\d+\\.\\s+", RegexOption.MULTILINE), "") // ordered
        t = t.replace(Regex("^\\s{0,3}([-*_])\\s*\\1\\s*\\1\\s*$", RegexOption.MULTILINE), " ") // hr
        t = t.replace(Regex("(\\*\\*|__)(.*?)\\1"), "$2")       // bold
        t = t.replace(Regex("(\\*)(.*?)\\1"), "$2")             // italic *
        // Italic with `_` requires a word boundary on both sides, the same rule
        // CommonMark applies and the one `TextUnderstanding.extractEmphasis`
        // already enforces (regression R17). Without it "snake_case_var" matched
        // `_case_` as emphasis, the underscores were consumed, and the words ran
        // together as "snakecasevar" — one word instead of three.
        t = t.replace(Regex("(?<!\\w)_([^_]+)_(?!\\w)"), "$1")  // italic _
        t = t.replace(Regex("~~(.*?)~~"), "$1")                 // strikethrough
        return t
    }

    /**
     * Flatten a markdown table into spoken sentences.
     *
     * A table read cell-by-cell is unintelligible. Each row becomes one sentence of
     * the form "Header: value, header: value." so the relationship between a value
     * and its column survives being spoken.
     */
    fun flattenTables(text: String): String {
        val lines = text.lines()
        val out = StringBuilder()
        var header: List<String>? = null
        for (line in lines) {
            val trimmed = line.trim()
            val isRow = trimmed.startsWith("|") && trimmed.endsWith("|")
            if (!isRow) {
                header = null
                out.append(line).append('\n')
                continue
            }
            val cells = trimmed.trim('|').split('|').map { it.trim() }
            // The separator row (|---|---|) carries no content.
            if (cells.all { it.matches(Regex(":?-{2,}:?")) }) continue
            if (header == null) {
                header = cells
                continue
            }
            val pairs = cells.mapIndexedNotNull { i, cell ->
                if (cell.isBlank()) null
                else "${header.getOrElse(i) { "Column ${i + 1}" }}: $cell"
            }
            if (pairs.isNotEmpty()) out.append(pairs.joinToString(", ")).append(".\n")
        }
        return out.toString()
    }

    // ── Case ─────────────────────────────────────────────────────────────────

    /**
     * Speak an all-caps heading as words instead of spelling it out.
     *
     * A heading set in capitals ("INTRODUCTION", "THE END") is typography, not
     * speech. Engines that treat an all-caps token as an initialism read it letter
     * by letter, so the listener hears "I N T R O D U C T I O N". Sentence-casing
     * such a line is what makes it sound read aloud.
     *
     * The rule is deliberately narrow, because a wrong rewrite is worse than a
     * shouted word:
     *
     *  - Only a **whole line** is considered. Inline capitals are emphasis inside a
     *    sentence, and the sentence around them supplies the reading context, so
     *    they are left alone.
     *  - A line carrying any lowercase letter is prose, and is left alone.
     *  - A line made only of known acronyms ("NASA API") is left alone: those are
     *    either spoken correctly as words or meant to be spelled.
     *  - An acronym inside a shouted line keeps its case ("THE NASA STORY" ->
     *    "The NASA story"), so the rewrite never destroys a name.
     */
    fun normaliseCase(text: String): String =
        text.lines().joinToString("\n") { line ->
            if (isShoutedHeading(line)) sentenceCase(line) else line
        }

    /** Whether [line] is a line that is entirely capitals and not all acronyms. */
    fun isShoutedHeading(line: String): Boolean {
        val trimmed = line.trim()
        if (trimmed.count { it.isLetter() } < 2) return false
        if (trimmed.any { it.isLetter() && it.isLowerCase() }) return false
        val words = trimmed.split(Regex("\\s+"))
            .map { it.dropWhile { c -> !c.isLetter() }.dropLastWhile { c -> !c.isLetter() } }
            .filter { it.isNotEmpty() }
        // A slash-joined initialism ("TCP/IP") is not a shouted word: its parts
        // are initialisms and the line must keep its case.
        return words.isNotEmpty() &&
            words.any { it.uppercase() !in ACRONYMS && initialismRun(it) == null }
    }

    /** Lowercase [line], capitalise its first word, and keep known acronyms. */
    fun sentenceCase(line: String): String {
        val out = StringBuilder(line.length)
        var firstWord = true
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (!c.isLetter()) {
                out.append(c)
                i++
                continue
            }
            val start = i
            // The slash is part of the word so a slash-joined initialism
            // ("TCP/IP") is judged as a whole and keeps its case.
            while (i < line.length && (line[i].isLetter() || line[i].isDigit() ||
                    line[i] == '-' || line[i] == '\'' || line[i] == '/')) i++
            val word = line.substring(start, i)
            val kept = word.uppercase() in ACRONYMS || initialismRun(word) != null
            when {
                kept -> out.append(word)
                // The first-person pronoun keeps its capital wherever it falls
                // in a sentence, so it takes the first word's treatment rather
                // than the ordinary word's. This is also the right form for the
                // numeral I in "PART I".
                isFirstPersonPronoun(word) ->
                    out.append(word.lowercase().replaceFirstChar { it.uppercaseChar() })
                firstWord -> out.append(word.lowercase().replaceFirstChar { it.uppercaseChar() })
                else -> out.append(word.lowercase())
            }
            firstWord = false
        }
        return out.toString()
    }

    /**
     * The parts of a slash-joined initialism run, or null when [word] is not one.
     *
     * "TCP/IP" -> ["TCP", "IP"]. A run is one to five upper-case letters or digits
     * per part, with at least one letter per part, so a ratio ("24/7") is not a run.
     * Unlike [ACRONYMS] this is structural, not a vocabulary: it never *changes*
     * case, it only prevents an initialism from being flattened to lower case.
     */
    private fun initialismRun(word: String): List<String>? {
        val parts = word.split('/')
        if (parts.size < 2) return null
        val isRun = parts.all { part ->
            part.length in 1..5 &&
                part.all { it.isUpperCase() || it.isDigit() } &&
                part.any { it.isLetter() }
        }
        return if (isRun) parts else null
    }

    /**
     * Whether a slash-joined run names one thing rather than two alternatives.
     *
     * "TCP/IP" is one name and is spoken "TCP IP". "A/B" and "Y/N" are choices and
     * keep the "or" the generic slash rule inserts, so they are not compounds.
     */
    private fun isInitialismCompound(word: String): Boolean =
        initialismRun(word)?.all { it.length >= 2 } == true

    /**
     * The acronyms a rewrite must not flatten.
     *
     * Kept explicit rather than inferred: a heuristic that guesses "this looks like
     * an acronym" turns "US" into "us" and changes what a sentence means.
     */
    private val ACRONYMS = setOf(
        "AI", "API", "ARKANA", "CPU", "DOCX", "EU", "FAQ", "GPU", "HTML", "HTTP",
        "HTTPS", "ID", "JNI", "JSON", "M4A", "MIE", "MP3", "N-ATLAS", "NASA", "OK",
        "OS", "PCM", "PDF", "RAM", "SDK", "STT", "TBD", "TTS", "UK", "URL", "US",
        "WAV",
    )

    /**
     * Whether [word] is the first-person pronoun or one of its contractions.
     *
     * "I" is the one English word that is always capitalised, wherever it falls in
     * a sentence. Sentence-casing a shouted line used to lowercase it, so "THEY
     * SAW ME AND I LEFT" was spoken from "... and i left" and "SHE SAID I'D LEFT"
     * from "... i'd left". The rule only ever runs on a line that is already all
     * capitals, so the comparison is case-insensitive.
     *
     * Kept as an explicit set rather than "a word that starts with I", which would
     * also catch ITEM, INDEX and ITALY — ordinary words in a shouted line.
     */
    private val FIRST_PERSON = setOf("I", "I'M", "I'D", "I'LL", "I'VE")

    private fun isFirstPersonPronoun(word: String): Boolean = word.uppercase() in FIRST_PERSON

    // ── Emoji ────────────────────────────────────────────────────────────────

    /**
     * Remove emoji, including astral-plane ones.
     *
     * Walks **code points**, not chars. The previous implementation iterated
     * `Char`s, so an astral-plane emoji (which is a surrogate pair) was seen as two
     * unpaired surrogates and neither matched — the emoji survived and was spoken
     * as a replacement character. Walking code points is what fixes it.
     */
    fun stripEmoji(text: String): String {
        val out = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val count = Character.charCount(cp)
            if (!isEmoji(cp)) out.appendCodePoint(cp)
            i += count
        }
        return out.toString()
    }

    /** Whether [codePoint] is an emoji or a pictographic symbol. */
    private fun isEmoji(codePoint: Int): Boolean = when (codePoint) {
        in 0x1F300..0x1FAFF -> true   // pictographs, emoticons, symbols, extended-A
        in 0x1F000..0x1F2FF -> true   // mahjong, dominoes, enclosed
        in 0x2600..0x27BF -> true     // misc symbols, dingbats
        in 0x2B00..0x2BFF -> true     // arrows, geometric shapes
        in 0xFE00..0xFE0F -> true     // variation selectors
        in 0x1F1E6..0x1F1FF -> true   // regional indicators (flags)
        0x200D -> true                // zero-width joiner
        0x20E3 -> true                // combining enclosing keycap
        0x2122, 0x2139, 0x2194, 0x2195, 0x2196, 0x2197, 0x2198, 0x2199 -> true
        else -> false
    }

    // ── Symbols ──────────────────────────────────────────────────────────────

    /**
     * Replace symbols a TTS engine mispronounces with words or with nothing.
     *
     * Each replacement is chosen for how it *sounds*, not for how it looks: an em
     * dash becomes a comma (a pause), not the word "dash"; a bullet becomes nothing
     * (the list structure is already gone); a percent sign becomes "percent" because
     * "50%" is read as "fifty" otherwise.
     */
    fun normaliseSymbols(text: String): String {
        var t = text
        // Dashes: a pause, not a word.
        t = t.replace(Regex("\\s*[\u2014\u2013]\\s*"), ", ")
        // Bullets and list markers: nothing.
        t = t.replace(Regex("[\u2022\u25CF\u25AA\u25AB\u2023\u2043]"), " ")
        // Quotes: keep the words, drop the marks (they are not spoken).
        t = t.replace(Regex("[\u201C\u201D\u2018\u2019\u00AB\u00BB]"), "")
        // Ellipsis: a pause.
        t = t.replace("\u2026", ", ")
        // Percent, ampersand, plus, equals: spoken as words.
        t = t.replace("%", " percent")
        t = t.replace(Regex("\\s*&\\s*"), " and ")
        t = t.replace(Regex("\\s*\\+\\s*"), " plus ")
        t = t.replace(Regex("\\s*=\\s*"), " equals ")
        // Slash between numbers is "per" ("24/7" -> "24 per 7"); between words it
        // is "or" ("his/her" -> "his or her").
        t = t.replace(Regex("(?<=\\d)\\s*/\\s*(?=\\d)"), " per ")
        // A slash already followed by a conjunction must not add a second one:
        // "and/or" became "and or or", which the engine reads as a doubled word.
        t = t.replace(Regex("\\s*/\\s*(?=(?:or|and)\\b)", RegexOption.IGNORE_CASE), " ")
        // Two initialisms joined by a slash name one thing, so the slash is a pause
        // and not the word "or": "TCP/IP" is "TCP IP", not "TCP or IP". Single
        // letters ("A/B", "Y/N") stay alternatives and fall through to the rule
        // below, which speaks them "or".
        t = t.replace(Regex("\\b[A-Z]{1,5}(?:/[A-Z]{1,5})+\\b")) { m ->
            if (isInitialismCompound(m.value)) m.value.replace("/", " ") else m.value
        }
        t = t.replace(Regex("\\s*/\\s*"), " or ")
        // Currency and units that are read as symbols.
        //
        // A symbol is written before its amount and spoken after it, so the amount
        // is captured and the unit appended rather than substituted in place.
        // Substituting in place gave "dollars 1250", which an engine says as
        // "dollars one thousand two hundred fifty" — the unit before the number,
        // which no person says. The capture keeps the thousands separators so
        // [normaliseNumbers] still sees a single number.
        //
        // A symbol with no amount after it has no number to move behind, so it
        // keeps its unit in place and is still spoken: dropping the unit is the
        // original defect ("$1,250" read as nothing). The unit is inserted without
        // a trailing space when punctuation follows, because "5$." must not become
        // "5 dollars ." — a space before the full stop is spoken as a pause.
        for ((symbol, unit) in CURRENCIES) {
            val escaped = Regex.escape(symbol)
            val amount = "(\\d[\\d,]*(?:\\.\\d+)?)"
            // A range repeats the symbol: "$5-$10" was spoken as "5 dollars-10
            // dollars", with the hyphen read as nothing or as "dash". A range is
            // "to", so it is spoken "5 to 10 dollars". Matched first, while both
            // symbols are still present.
            t = t.replace(
                Regex(escaped + "\\s*" + amount + "\\s*-\\s*" + escaped + "\\s*" + amount)
            ) { m -> "${m.groupValues[1]} to ${m.groupValues[2]} $unit" }
            // A currency prefix belongs to the unit, not to the number: "US$5"
            // was spoken as "US5 dollars", and the prefix glued to the number is
            // read as the word "us". Spoken after the amount with its unit:
            // "5 US dollars". Requires an adjacent 1-3 letter capital prefix, so
            // an ordinary word before a price is left alone.
            t = t.replace(
                Regex("(?<![A-Za-z])([A-Z]{1,3})" + escaped + "\\s*" + amount)
            ) { m -> "${m.groupValues[2]} ${m.groupValues[1]} $unit" }
            t = t.replace(Regex(escaped + "\\s*" + amount)) { m ->
                "${m.groupValues[1]} $unit"
            }
            t = t.replace(Regex(escaped + "(?=[\\s.,;:!?]|$)")) { " $unit" }
            t = t.replace(symbol, " $unit ")
        }
        t = t.replace("\u00B0", " degrees ")
        // Arrows and math that would be read as nothing.
        t = t.replace(Regex("[\u2192\u21D2]"), " to ")
        t = t.replace(Regex("[\u00D7]"), " times ")
        t = t.replace(Regex("[\u00F7]"), " divided by ")
        // A stray underscore or pipe left by markup removal.
        t = t.replace(Regex("[_|]"), " ")
        return t
    }

    /**
     * The currency symbols, and the unit each one is spoken as.
     *
     * One list rather than four inline replacements, because the rule is one rule:
     * every currency is written before its amount and spoken after it. A symbol
     * added here inherits both halves of that rule.
     */
    private val CURRENCIES = listOf(
        "\u0024" to "dollars",
        "\u20AC" to "euros",
        "\u00A3" to "pounds",
        "\u00A5" to "yen",
    )

    // ── Abbreviations ────────────────────────────────────────────────────────

    /**
     * `St.` is a street suffix or a saint's title, and the two are spoken
     * differently. A following capitalised word names a saint (`St. Louis`);
     * anything else — end of text, punctuation, a lower-case word — makes it a
     * street (`Main St.`, `Main St. and Oak Ave.`).
     *
     * It cannot live in [ABBREVIATIONS]: that table maps one spelling to one
     * expansion, and this abbreviation has two expansions selected by context.
     */
    private val SAINT_OR_STREET = Regex("(?i)\\bst\\.")

    private fun expandSaintOrStreet(text: String): String =
        SAINT_OR_STREET.replace(text) { match ->
            val following = text.substring(match.range.last + 1).trimStart().firstOrNull()
            if (following != null && following.isUpperCase()) "Saint" else "Street"
        }

    /**
     * Expand the abbreviations a TTS engine reads letter-by-letter.
     *
     * "e.g." is read "e g", "Dr." is read "doctor" only by some engines, and "etc."
     * is read "e t c". Expanding them is what makes the narration sound natural.
     * The map is deliberately small and explicit: a large automatic expander
     * guesses, and a wrong guess is worse than the abbreviation.
     */
    fun expandAbbreviations(text: String): String {
        var t = expandSaintOrStreet(text)
        for ((from, to) in ABBREVIATIONS) {
            // A leading word boundary only. A trailing `\b` would never match after
            // a final period, because a period and a space are both non-word
            // characters and so have no boundary between them — which is exactly
            // why the first version of this rule silently did nothing.
            t = t.replace(Regex("(?i)\\b" + Regex.escape(from)), to)
        }
        return t
    }

    private val ABBREVIATIONS = listOf(
        "e.g." to "for example",
        "i.e." to "that is",
        "etc." to "and so on",
        "vs." to "versus",
        "Mr." to "Mister",
        "Mrs." to "Missus",
        "Ms." to "Miss",
        "Dr." to "Doctor",
        "Prof." to "Professor",
        "approx." to "approximately",
        "dept." to "department",
        "govt." to "government",
    )

    // ── Numbers ───────────────────────────────────────────────────────────────

    /**
     * Make numbers read the way a person says them.
     *
     * Three rules, each fixing something the engine gets audibly wrong:
     *
     *  - **Thousands separators.** "1,250" is read as "one comma two five zero"
     *    by engines that treat the comma as punctuation. The comma is removed so
     *    the digits are read as one number.
     *  - **Ordinals.** "1st", "2nd", "3rd" are read as "one s t" by engines that
     *    do not recognise the suffix. The small ones are spelled out.
     *  - **Years.** "2026" is read "two thousand and twenty six" by some engines.
     *    Splitting it into two pairs gives "twenty twenty six", which is what a
     *    person says.
     *
     * Deliberately conservative: it does not attempt to spell out arbitrary
     * numbers as words. That is a large, locale-dependent problem, and a wrong
     * expansion is worse than a number the engine reads correctly on its own.
     */
    fun normaliseNumbers(text: String): String {
        var t = text

        // Years: 2026 -> "20 26", which engines read as "twenty twenty six".
        //
        // This runs *before* the thousands separators are stripped, and the
        // order is load-bearing. A year is never written with a thousands
        // separator, so "2,000" is a quantity and "2000" alone is a year. When
        // the separators were removed first, that distinction was gone by the
        // time the rule ran: a price reached it as "2000" and was spoken
        // "twenty hundred dollars", and "1,950 units" was spoken "19 50 units".
        //
        // Bounded to 1900-2099, not 1000-2099. A bare four-digit number in the
        // wider range is far more often a quantity than a year — "1,250" is a
        // price, and splitting it produced "12 50", which is not a number at
        // all. The narrower window still covers every year a reader is likely to
        // meet, and the cost of the restriction is that a year like 1066 is read
        // as digits, which is correct rather than wrong.
        //
        // Not adjacent to other digits or a decimal point, so "3.2026" and
        // "12026" are left alone.
        //
        // A currency amount is never a year either, and [normaliseSymbols] runs
        // before this function, so an amount already carries its unit word:
        // "$2000" has no separator to give it away and would otherwise be
        // spoken "twenty hundred dollars" too.
        t = t.replace(
            Regex(
                "(?<![\\d.])(19[0-9]{2}|20[0-9]{2})(?![\\d.])" +
                    "(?!\\s+(?:dollars|euros|pounds|yen)\\b)"
            )
        ) { m ->
            val year = m.value
            val hi = year.substring(0, 2)
            val lo = year.substring(2)
            // A year ending in 00 is said "nineteen hundred", not "nineteen zero
            // zero", so the trailing pair is only split when it is not "00".
            //
            // The hundred form is only how 19xx is said. Nobody says "twenty
            // hundred" for 2000 -- it is "two thousand" -- and because the rule
            // is bounded to 1900-2099 those are the only two double-zero years
            // it can meet. A bare quantity written 2000 ("2000 people") takes
            // this same branch and is also "two thousand", so the 2000 case
            // needs no surrounding-word context to decide.
            if (lo == "00") {
                if (hi == "20") "two thousand" else "$hi hundred"
            } else {
                "$hi $lo"
            }
        }

        // Thousands separators: 1,250,000 -> 1250000. Only between digits, so a
        // genuine comma in a list ("3, 4 and 5") is untouched.
        //
        // The lookahead is `\d{3}` with no trailing guard, and the replacement
        // runs repeatedly. A single pass with `(?!\d)` after the group only
        // matched the *last* group of a multi-group number, so "1,250,000"
        // became "1,250000" and then "1250000" only by luck of ordering — while
        // "1,250" became "12 50", because the comma was consumed and the space
        // that followed the earlier `\s*` rule was left behind. Removing one
        // separator per pass, repeatedly, is what makes every group behave the
        // same way.
        while (Regex("(?<=\\d),(?=\\d{3})").containsMatchIn(t)) {
            t = t.replace(Regex("(?<=\\d),(?=\\d{3})"), "")
        }

        // Ordinals. Only the small ones: "21st" would need a full
        // number-to-words implementation, and the engine reads "21" correctly.
        for ((digits, word) in ORDINALS) {
            t = t.replace(Regex("(?<![\\d.])" + digits + "(?![\\d])"), word)
        }

        return t
    }

    /**
     * The ordinals worth spelling out.
     *
     * Only the irregular ones and the small regular ones. "21st" is left as
     * digits because "twenty first" would need a full number-to-words
     * implementation, and the engine reads "21" correctly on its own.
     */
    private val ORDINALS = listOf(
        "1st" to "first",
        "2nd" to "second",
        "3rd" to "third",
        "4th" to "fourth",
        "5th" to "fifth",
        "6th" to "sixth",
        "7th" to "seventh",
        "8th" to "eighth",
        "9th" to "ninth",
        "10th" to "tenth",
    )

    // ── Whitespace ───────────────────────────────────────────────────────────

    /**
     * Normalise whitespace and line spacing.
     *
     * The specification asks for **proper line spacing**, which for narration means
     * paragraph breaks are preserved (they are the pauses) while runs of spaces and
     * more than one blank line are collapsed. A paragraph break is a real prosodic
     * signal and is kept; three blank lines are not.
     */
    fun normaliseWhitespace(text: String): String {
        var t = text.replace("\r\n", "\n").replace('\r', '\n')
        t = t.replace(Regex("[ \\t]+"), " ")
        t = t.replace(Regex(" *\\n *"), "\n")
        t = t.replace(Regex("\\n{3,}"), "\n\n")
        return t
    }

    /**
     * Split [cleaned] into paragraphs.
     *
     * The unit the canvas renders and the unit the prosody planner treats as a
     * paragraph break.
     */
    fun paragraphs(cleaned: String): List<String> =
        cleaned.split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
