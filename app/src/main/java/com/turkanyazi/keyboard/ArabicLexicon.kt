package com.turkanyazi.keyboard

import kotlin.math.ln

/**
 * Bundled Latin words indexed in the project's Arabic-script profile, used to read
 * conventionally spelled Arabic-script words (where vowels are often not written) back into
 * Latin: the token's letters must match a dictionary word's letters in order, and every
 * dictionary letter the token leaves out must be a vowel.
 *
 * Scoring: fewer skipped vowels first, then dictionary (frequency) order; a token "h" that
 * lines up with a real h is preferred (e.g. شهر -> şəhər rather than şeir).
 */
class ArabicLexicon(words: List<String>) {

    class Match(val word: String, val score: Double)

    private class Entry(val word: String, val profile: String, val rank: Int)

    private val entries = ArrayList<Entry>()
    private val longest: Int
    private val cache = HashMap<String, Match?>()

    init {
        val seen = HashSet<String>()
        var rank = 0
        var maxLen = 0
        for (raw in words) {
            val w = raw.trim()
            if (w.isEmpty() || w.startsWith("#")) continue
            val lower = w.replace('\u0130', 'i').replace('I', '\u0131').lowercase()
            if (!seen.add(lower)) continue
            val sb = StringBuilder()
            for (ch in lower) {
                val a = ScriptTables.latinToArabic[ch]
                if (a != null) sb.append(a)
            }
            if (sb.isEmpty()) continue
            entries.add(Entry(w, sb.toString(), rank))
            if (sb.length > maxLen) maxLen = sb.length
            rank++
        }
        longest = maxLen
    }

    val size: Int get() = entries.size

    /** Best dictionary word for a normalised conventional token, or null. */
    @Synchronized
    fun best(token: String): Match? {
        if (cache.containsKey(token)) return cache[token]
        val result = compute(stripCarrier(token))
        if (cache.size > 4000) cache.clear()
        cache[token] = result
        return result
    }

    private fun compute(token: String): Match? = collect(token, 1).firstOrNull()

    /** The [n] best distinct dictionary words for a normalised token, best first. */
    @Synchronized
    fun top(token: String, n: Int): List<Match> = collect(stripCarrier(token), n)

    private fun collect(token: String, n: Int): List<Match> {
        val len = token.length
        if (len == 0 || len > MAX_TOKEN) return emptyList()
        val scratch = IntArray((len + 1) * (longest + 1))
        val found = ArrayList<Match>()
        for (e in entries) {
            val m = e.profile.length
            if (m < len) continue
            val cost = align(token, e.profile, scratch)
            if (cost >= INF) continue
            val skipped = if (cost > 0) (cost + 99) / 100 else 0
            val hMatches = 100 * skipped - cost
            found.add(Match(e.word, skipped * 3.0 + 0.25 * ln(e.rank + 1.0) - 4.0 * hMatches))
        }
        found.sortBy { it.score }
        val seen = HashSet<String>()
        val result = ArrayList<Match>()
        for (f in found) {
            if (seen.add(f.word)) result.add(f)
            if (result.size >= n) break
        }
        return result
    }

    /** Minimum cost of lining [token] up with [prof]: 100 per skipped vowel, minus 1 per real-h match. */
    private fun align(token: String, prof: String, f: IntArray): Int {
        val n = token.length
        val m = prof.length
        val w = m + 1
        for (i in 0..n) f[i * w + m] = if (i == n) 0 else INF
        for (j in m - 1 downTo 0) {
            val pc = prof[j]
            val skippable = isSkippable(pc)
            for (i in n downTo 0) {
                var best = INF
                if (i < n && (matches(token[i], pc) || (i == 0 && token[0] == '\u0627' && pc == '\u06D5'))) {
                    val r = f[(i + 1) * w + (j + 1)]
                    if (r < INF) best = r - (if (token[i] == '\u0647' && pc == '\u06BE') 1 else 0)
                }
                if (skippable) {
                    val r = f[i * w + (j + 1)]
                    if (r < INF && r + 100 < best) best = r + 100
                }
                f[i * w + j] = best
            }
        }
        return f[0]
    }

    private fun isSkippable(c: Char): Boolean =
        c == '\u0627' || c == '\u06D5' || c == '\u0647' || c == '\u0649' || c == '\u06CC' ||
            c == '\u0648' || c == '\u0624' || c == '\u06C7' || c == '\u06C6'

    /** May the written letter [written] stand for the profile letter [pc]? */
    private fun matches(written: Char, pc: Char): Boolean {
        val tc = when (written) {
            '\u0630', '\u0638', '\u0636' -> '\u0632' // ذ ظ ض -> z
            '\u062B', '\u0635' -> '\u0633'           // ث ص -> s
            '\u0637' -> '\u062A'                     // ط -> t
            '\u062D' -> '\u0647'                     // ح -> h
            else -> written
        }
        if (tc == pc) return true
        return when (tc) {
            '\u0647' -> pc == '\u06D5' || pc == '\u06BE'
            '\u06CC' -> pc == '\u0649' || pc == '\u064A'
            '\u0648' -> pc == '\u0624' || pc == '\u06C7' || pc == '\u06C6' || pc == '\u06CB'
            '\u0626' -> pc == '\u0647' || pc == '\u06D5' || pc == '\u06CC' || pc == '\u0649'
            '\u0639' -> pc == '\u0627' || pc == '\u06D5' || pc == '\u0647'
            '\u0622' -> pc == '\u0627'
            '\u064E' -> pc == '\u0627' || pc == '\u06D5'                    // fatha ~ a, ə
            '\u0650' -> pc == '\u0647' || pc == '\u06CC' || pc == '\u0649'  // kasra ~ e, i, ı
            '\u064F' -> pc == '\u0648' || pc == '\u0624' || pc == '\u06C7' || pc == '\u06C6' // damma ~ o, ö, u, ü
            '\u0624', '\u06C6', '\u06C7' -> pc == '\u0648'
            else -> false
        }
    }

    companion object {
        private const val INF = 1_000_000
        private const val MAX_TOKEN = 40
        private const val CARRIER_NEXT = "\u0626\u06CC\u0648\u0624\u06C6\u06C7\u06D5\u0647"

        /** A word-initial alef in front of another vowel letter (ائ، ای، او) only carries that vowel. */
        internal fun stripCarrier(t: String): String =
            if (t.length > 1 && t[0] == '\u0627' && CARRIER_NEXT.indexOf(t[1]) >= 0) t.substring(1) else t
    }
}
