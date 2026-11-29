package com.turkanyazi.keyboard

import java.text.Normalizer

/**
 * Latin <-> Arabic-script converter for Azerbaijani Turkic.
 *
 * Project transliteration profile v0.3. The mapping tables live in [ScriptTables], which is
 * generated from tools/gen_script_tables.py (the single source shared with the web version).
 *
 * Latin -> Arabic script:
 *  - one Latin letter -> one Arabic-script character (reversible for the Azerbaijani alphabet);
 *    i -> U+06CC and dotless ı -> U+0649 so the two letters never collapse;
 *  - input is normalised first (Unicode NFC, so "s" + combining cedilla becomes "ş"; look-alikes
 *    such as ș, ǝ and ä are folded to ş and ə); Turkic dotted/dotless I is lower-cased
 *    independently of the device locale;
 *  - digits become Persian digits (optional); , ; ? % become ، ؛ ؟ ٪, and a comma between two
 *    digits becomes the Arabic decimal separator ٫.
 *
 * Arabic script -> Latin:
 *  - all letters of the profile plus common variants and Arabic/Persian loan letters;
 *  - Arabic-Indic and Persian digits become ASCII digits; Arabic punctuation becomes Latin;
 *  - harakat, tatweel, Quranic marks and ZWNJ/ZWJ are removed; presentation forms (PDF copy-paste)
 *    are folded with NFKC first.
 *
 * Loan letters (ع ء ئ ة ث ح ذ ص ض ط ظ) and w are one-way. Spelling conventions of South
 * Azerbaijani vary; have native writers review the profile before public release.
 */
object ScriptConverter {
    private const val PERSIAN_ZERO = '\u06F0'

    fun latinToArabic(text: String, digits: Boolean = true): String {
        val s = Normalizer.normalize(text, Normalizer.Form.NFC)
        val sb = StringBuilder(s.length)
        for (i in s.indices) {
            val c = s[i]
            val folded = ScriptTables.latinFold[c] ?: c
            val lower = when (folded) {
                '\u0049' -> '\u0131' // I -> ı
                '\u0130' -> '\u0069' // İ -> i
                else -> folded.lowercaseChar()
            }
            val letter = ScriptTables.latinToArabic[lower]
            when {
                letter != null -> sb.append(letter)
                digits && c in '0'..'9' -> sb.append(PERSIAN_ZERO + (c - '0'))
                c == ',' -> sb.append(if (betweenDigits(s, i)) '\u066B' else '\u060C')
                else -> sb.append(ScriptTables.punctToArabic[c] ?: c.toString())
            }
        }
        return sb.toString()
    }

    private fun betweenDigits(s: String, i: Int): Boolean =
        i > 0 && i < s.length - 1 && s[i - 1] in '0'..'9' && s[i + 1] in '0'..'9'

    fun arabicToLatin(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) appendLatin(ch, sb)
        return sb.toString()
    }

    private fun appendLatin(ch: Char, sb: StringBuilder) {
        val mapped = ScriptTables.arabicToLatin[ch]
        when {
            mapped != null -> sb.append(mapped)
            ScriptTables.dropRanges.any { ch in it } -> Unit
            ch in '\u0660'..'\u0669' -> sb.append('0' + (ch - '\u0660'))
            ch in PERSIAN_ZERO..'\u06F9' -> sb.append('0' + (ch - PERSIAN_ZERO))
            ch in '\uFB50'..'\uFDFF' || ch in '\uFE70'..'\uFEFF' -> {
                // Presentation forms (e.g. from PDFs): fold to base letters, then convert those.
                val base = Normalizer.normalize(ch.toString(), Normalizer.Form.NFKC)
                if (base == ch.toString()) sb.append(ch) else for (b in base) appendLatin(b, sb)
            }
            else -> sb.append(ch)
        }
    }

    /** True for a character that is a *letter* of the Arabic script (digits and punctuation do not count). */
    fun isArabicScript(c: Char): Boolean =
        c.isLetter() && Character.UnicodeScript.of(c.code) == Character.UnicodeScript.ARABIC

    fun containsArabic(s: String): Boolean = s.any { isArabicScript(it) }

    /** Picks the direction from the text itself: Arabic-script text -> Latin, anything else -> Arabic. */
    fun convertSmart(text: String, lexicon: ArabicLexicon? = null): String =
        if (containsArabic(text)) arabicToLatinSmart(text, lexicon) else latinToArabic(text)

    // ---------- reading conventionally spelled Arabic-script Turkic ----------

    /** Letters that only the project profile (the keyboard's own output) uses: ە ى ۇ ۆ ۋ. */
    private const val PROFILE_ONLY = "\u06D5\u0649\u06C7\u06C6\u06CB"
    private const val BACK_LETTERS = "\u0642\u063A\u0627\u0622\u06C7"
    private const val FRONT_LETTERS = "\u06D5\u06A9\u06AF\u06C6\u0624\u0626"
    private const val CARRIER_NEXT = "\u0626\u06CC\u0648\u0624\u06C6\u06C7\u06D5\u0647"
    private const val VOWEL_LETTERS = "\u0627\u0622\u0647\u06D5\u0626\u0639\u0624\u06C6\u06C7\u06CC\u0648"

    /**
     * Arabic script -> Latin that also understands everyday spelling (vowels often unwritten,
     * ه for ə, و for o/u/ö/ü, ی for i/ı). Text that contains a profile-only letter is the keyboard's
     * own output and is converted letter by letter (exactly reversible); otherwise each word is
     * matched against [lexicon] (also stem + suffix) and falls back to vowel-harmony rules.
     */
    fun arabicToLatinSmart(text: String, lexicon: ArabicLexicon? = null): String {
        if (text.any { PROFILE_ONLY.indexOf(it) >= 0 }) return arabicToLatin(text)
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (isLetterChar(c)) {
                var j = i
                while (j < text.length && (isLetterChar(text[j]) || isIgnorable(text[j]))) j++
                sb.append(smartToken(text.substring(i, j), lexicon))
                i = j
            } else {
                appendLatin(c, sb)
                i++
            }
        }
        return sb.toString()
    }

    private fun isLetterChar(c: Char): Boolean = c.isLetter() && c.code in 0x0600..0x06FF

    private fun isIgnorable(c: Char): Boolean = c == '\u200C' || c == '\u200D' || ScriptTables.dropRanges.any { c in it }

    private fun normalizeToken(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c in raw) {
            if (isIgnorable(c)) continue
            sb.append(
                when (c) {
                    '\u0643', '\u06AA' -> '\u06A9'
                    '\u064A', '\u06D0', '\u06CE', '\u0649' -> '\u06CC'
                    '\u0623', '\u0625', '\u0671' -> '\u0627'
                    '\u06C0', '\u06C1', '\u06BE', '\u0629' -> '\u0647'
                    else -> c
                }
            )
        }
        return sb.toString()
    }

    private fun isBackWord(word: String): Boolean {
        val w = word.lowercase()
        return w.any { "a\u0131ouq".indexOf(it) >= 0 } && w.none { "e\u0259i\u00F6\u00FC".indexOf(it) >= 0 }
    }

    private fun smartToken(raw: String, lexicon: ArabicLexicon?): String {
        val token = normalizeToken(raw)
        if (token.isEmpty()) return ""
        if (lexicon != null) {
            val whole = lexicon.best(token)
            var bestScore = whole?.score ?: Double.MAX_VALUE
            var bestText: String? = whole?.word
            // A dictionary stem followed by an ordinary suffix (evdə, kitablar, gəlmək, ...).
            var k = token.length - 1
            while (k > 1) {
                val stem = lexicon.best(token.substring(0, k))
                if (stem != null) {
                    val candidate = stem.score + 4.0
                    if (candidate < bestScore) {
                        bestScore = candidate
                        bestText = stem.word + ruleToken(token.substring(k), isBackWord(stem.word))
                    }
                    break
                }
                k--
            }
            if (bestText != null) return bestText
        }
        return ruleToken(token, null)
    }

    private fun isVowelLetter(c: Char): Boolean = VOWEL_LETTERS.indexOf(c) >= 0

    /** Dictionary-free reading of one word with vowel harmony. [forceBack] overrides the detected harmony. */
    private fun ruleToken(t: String, forceBack: Boolean?): String {
        val n = t.length
        val carrier = n > 1 && t[0] == '\u0627' && CARRIER_NEXT.indexOf(t[1]) >= 0
        var back = 0
        var front = 0
        for (i in 0 until n) {
            if (BACK_LETTERS.indexOf(t[i]) >= 0 && !(i == 0 && t[i] == '\u0627' && n > 1)) back++
            if (FRONT_LETTERS.indexOf(t[i]) >= 0) front++
        }
        if (n > 1 && t[n - 1] == '\u0647') front++
        val isBack = forceBack ?: (back > front)

        val out = StringBuilder()
        var firstVowel = true
        var anyVowelLetter = false
        var letters = 0
        for (i in 0 until n) {
            val c = t[i]
            val next = if (i + 1 < n) t[i + 1] else '\u0000'
            val prev = if (i > 0) t[i - 1] else '\u0000'
            if (isVowelLetter(c)) anyVowelLetter = true
            if (isLetterChar(c)) letters++
            when (c) {
                // ا: before another vowel letter it only carries that vowel (ائ = e, ای = i, او = o/u);
                // a word-initial ا in front of a consonant is ə (ال = əl); elsewhere it is a. آ is always a.
                '\u0627' -> if (i == 0 && next != '\u0000' && CARRIER_NEXT.indexOf(next) >= 0) {
                    // carrier: nothing to write
                } else if (i == 0 && n > 1) {
                    out.append('\u0259')
                    firstVowel = false
                } else {
                    out.append('a')
                    firstVowel = false
                }
                '\u0622' -> { out.append('a'); firstVowel = false }
                '\u06CC' -> if ((i == 0 || isVowelLetter(prev)) && next != '\u0000' && isVowelLetter(next) && next != '\u06CC') {
                    out.append('y')
                } else {
                    out.append(if (isBack) '\u0131' else 'i')
                    firstVowel = false
                }
                '\u0648' -> if ((i == 0 && (next == '\u0627' || next == '\u06D5')) ||
                    (i > 0 && next == '\u0627' && !isVowelLetter(prev))) {
                    out.append('v')
                } else {
                    out.append(
                        if (firstVowel) (if (isBack) 'o' else '\u00F6') else (if (isBack) 'u' else '\u00FC')
                    )
                    firstVowel = false
                }
                '\u0647' -> out.append(if (i == n - 1 && i > 0) '\u0259' else 'h')
                '\u0626' -> { out.append('e'); firstVowel = false }
                '\u0639' -> { out.append('\u0259'); firstVowel = false }
                '\u0621' -> Unit
                '\u0624' -> { out.append('\u00F6'); firstVowel = false }
                '\u06C6' -> { out.append('\u00FC'); firstVowel = false }
                '\u06C7' -> { out.append('u'); firstVowel = false }
                '\u06D5' -> { out.append('\u0259'); firstVowel = false }
                else -> out.append(ScriptTables.arabicToLatin[c] ?: c.toString())
            }
        }
        var s = out.toString()
        // Endings that are always suffixes and are written without their vowel: -mək, -lər, -dən, -maq.
        if (n > 2 && !isBack) {
            if (t.endsWith("\u0645\u06A9") && s.endsWith("mk")) s = s.dropLast(2) + "m\u0259k"
            else if (t.endsWith("\u0644\u0631") && s.endsWith("lr")) s = s.dropLast(2) + "l\u0259r"
            else if (t.endsWith("\u062F\u0646") && s.endsWith("dn")) s = s.dropLast(2) + "d\u0259n"
        }
        if (n > 2 && isBack && t.endsWith("\u0645\u0642") && s.endsWith("mq")) s = s.dropLast(2) + "maq"
        // No vowel letter at all (سن، من): put one vowel after the first consonant.
        if (s.isNotEmpty() && !anyVowelLetter && letters >= 2) {
            s = s.substring(0, 1) + (if (isBack) "\u0131" else "\u0259") + s.substring(1)
        }
        return s
    }
}
