package com.turkanyazi.keyboard

/** Key layouts as plain data, so they can be unit-tested without an Android device. */
object KeyboardLayouts {
    /** Splits [s] into one string per Unicode code point. */
    fun glyphs(s: String): List<String> {
        val out = ArrayList<String>()
        var i = 0
        while (i < s.length) {
            val n = Character.charCount(s.codePointAt(i))
            out.add(s.substring(i, i + n))
            i += n
        }
        return out
    }

    private fun fromCodePoints(points: List<Int>): List<String> =
        points.map { String(Character.toChars(it)) }

    val digits: List<String> = glyphs("1234567890")

    /** Persian digits, shown on the Arabic layout (the converter produces these). */
    val arabicDigits: List<String> = glyphs("\u06F1\u06F2\u06F3\u06F4\u06F5\u06F6\u06F7\u06F8\u06F9\u06F0")

    val latinRows: List<List<String>> = listOf(
        "q\u00FCertyuiop\u00F6\u011F",
        "asdfghjkl\u0131\u0259",
        "zxcvbnm\u00E7\u015F"
    ).map { glyphs(it) }

    val arabicRows: List<List<String>> = listOf(
        "\u0636\u0635\u062B\u0642\u0641\u063A\u0639\u0647\u062E\u062D\u062C",
        "\u0634\u0633\u06CC\u0628\u0644\u0627\u062A\u0646\u0645\u06A9\u06AF",
        "\u0638\u0637\u0632\u0631\u0630\u062F\u067E\u0648\u0686\u0698",
        // includes U+0649 (dotless yeh) which the converter uses for the letter "ı"
        "\u06D5\u06C7\u06C6\u06CB\u0624\u0626\u064A\u0649\u0621\u06BE\u0622"
    ).map { glyphs(it) }

    val orkhonCodes: List<Int> = listOf(
        0x10C00, 0x10C03, 0x10C06, 0x10C07, 0x10C09, 0x10C0B, 0x10C0D, 0x10C0F, 0x10C11, 0x10C13,
        0x10C14, 0x10C16, 0x10C18, 0x10C1A, 0x10C1C, 0x10C1E, 0x10C20, 0x10C21, 0x10C22, 0x10C23,
        0x10C24, 0x10C26, 0x10C28, 0x10C2A, 0x10C2D, 0x10C2F, 0x10C30, 0x10C31, 0x10C32, 0x10C34,
        0x10C36, 0x10C38, 0x10C3A, 0x10C3C, 0x10C3D, 0x10C3E, 0x10C3F, 0x10C41, 0x10C43, 0x10C45,
        0x10C47, 0x10C48
    )
    val orkhonRows: List<List<String>> = orkhonCodes.chunked(11).map { fromCodePoints(it) }

    /** Punctuation and symbols shared by every language layer. */
    val symbolRows: List<List<String>> = listOf(
        "@#\$_&-+()/",
        "*\"':;!?%=<>",
        "[]{}\\|~^`\u20AC\u00A3",
        // Arabic comma, semicolon, question mark, guillemets and ellipsis
        "\u060C\u061B\u061F\u00AB\u00BB\u2026"
    ).map { glyphs(it) }

    /** A small, single-code-point emoji set (no variation selectors or ZWJ sequences). */
    val emojiRows: List<List<String>> = listOf(
        listOf(0x1F600, 0x1F603, 0x1F604, 0x1F601, 0x1F606, 0x1F605, 0x1F602, 0x1F642),
        listOf(0x1F609, 0x1F60A, 0x1F60D, 0x1F618, 0x1F60E, 0x1F914, 0x1F622, 0x1F62D),
        listOf(0x1F621, 0x1F631, 0x1F44D, 0x1F44E, 0x1F44F, 0x1F64F, 0x1F4AA, 0x1F91D),
        listOf(0x1F499, 0x1F49A, 0x1F49B, 0x1F9E1, 0x1F525, 0x1F389, 0x1F31F, 0x1F339)
    ).map { fromCodePoints(it) }

    /** Code points given as single numbers or ranges (0x1F600..0x1F637) -> one string per emoji. */
    private fun cps(vararg parts: Any): List<String> {
        val points = ArrayList<Int>()
        for (p in parts) {
            when (p) {
                is IntRange -> points.addAll(p.toList())
                is Int -> points.add(p)
            }
        }
        return points.map { String(Character.toChars(it)) }
    }

    private fun flag(a: Char, b: Char): String =
        String(Character.toChars(0x1F1E6 + (a - 'A'))) + String(Character.toChars(0x1F1E6 + (b - 'A')))

    /**
     * Emoji panel categories (tab icon to emoji). Only widely supported emoji (Unicode 9 and older,
     * plus flags) so that they render on older phones too.
     */
    val emojiCategories: List<Pair<String, List<String>>> = listOf(
        "\uD83D\uDE00" to cps(0x1F600..0x1F637, 0x1F641..0x1F644, 0x1F910..0x1F915, 0x1F917, 0x1F920..0x1F925, 0x1F927),
        "\uD83D\uDC4B" to cps(0x1F44A..0x1F450, 0x1F64C, 0x1F64F, 0x1F4AA, 0x1F918, 0x1F91D, 0x1F91E, 0x1F440..0x1F445),
        "\uD83D\uDC99" to cps(
            0x1F493..0x1F49F, 0x1F4A2, 0x1F4A5, 0x1F4AB, 0x1F4AF, 0x1F525, 0x2728, 0x2B50, 0x1F31F,
            0x1F389, 0x1F38A, 0x1F381, 0x1F3C6, 0x1F451, 0x1F48E
        ),
        "\uD83D\uDC31" to cps(0x1F400..0x1F43E, 0x1F331..0x1F344),
        "\uD83C\uDF54" to cps(0x1F345..0x1F37C),
        "\u26BD" to cps(0x26BD, 0x26BE, 0x1F3A0..0x1F3CA, 0x1F3E0..0x1F3F0, 0x1F680..0x1F6A4),
        "\uD83D\uDCA1" to cps(
            0x1F4A1, 0x1F4B0, 0x1F4B3, 0x1F4BB, 0x1F4BC, 0x1F4C5, 0x1F4CC, 0x1F4CE, 0x1F4D6..0x1F4DA,
            0x1F4DD, 0x1F4E2, 0x1F4F1..0x1F4F7, 0x1F50D, 0x1F511, 0x1F512, 0x1F514, 0x1F527, 0x1F528
        ),
        "\uD83C\uDDE6\uD83C\uDDFF" to listOf(
            flag('A', 'Z'), flag('T', 'R'), flag('I', 'R'), flag('K', 'Z'), flag('U', 'Z'), flag('T', 'M'),
            flag('K', 'G'), flag('G', 'E'), flag('R', 'U'), flag('U', 'S'), flag('G', 'B'), flag('D', 'E'),
            flag('F', 'R'), flag('I', 'T'), flag('E', 'S'), flag('C', 'N'), flag('J', 'P'), flag('I', 'N')
        )
    )
}
