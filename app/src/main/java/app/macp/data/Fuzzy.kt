package app.macp.data

import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

/**
 * Search that forgives the many Latin spellings of Malayalam, Tamil and Hindi names: "Kozhikode" finds "Kolikode",
 * "Bhoomi" finds "Bumi", "Zindagi" finds "Jindagi", "Meera" finds "Mira". Both sides are folded the same way, then a
 * match is graded [EXACT] > [CONTAINS] > [SIMILAR]. Written from MACP's clean-room spec (section 7); folds are ours.
 */
object Fuzzy {
    const val NONE = 0
    /** Near-miss words (a typo or two, or most of the words). */
    const val SIMILAR = 1
    /** The folded query appears inside a field. */
    const val CONTAINS = 2
    /** A field is the query, after folding. */
    const val EXACT = 3

    // Order matters: "zh" before "z", aspirates before single letters. Applied until nothing changes ("chh" → "c").
    private val folds = listOf(
        "zh" to "l", "ck" to "k", "ee" to "i", "oo" to "u",
        "sh" to "s", "ch" to "c", "th" to "t", "dh" to "d", "bh" to "b", "kh" to "k", "gh" to "g", "ph" to "p",
        "w" to "v", "z" to "j", "q" to "k",
    )
    private val marks = Regex("""\p{Mn}+""")
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val doubled = Regex("""(.)\1+""")
    private val cache = ConcurrentHashMap<String, String>()

    /** Lower case, no accents, spelling variants folded, doubled letters single; words joined by one space. */
    fun fold(s: String): String = cache[s] ?: run {
        val words = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(marks, "").split(nonWord).filter { it.isNotEmpty() }
        val folded = words.joinToString(" ") { w ->
            var x = w
            while (true) {
                val next = folds.fold(x) { acc, (from, to) -> acc.replace(from, to) }
                if (next == x) break
                x = next
            }
            x.replace(doubled, "$1")
        }
        if (cache.size > 20_000) cache.clear() // tails: crude bound; a whole library is a few thousand strings
        cache[s] = folded
        folded
    }

    /** How well [query] matches the best of [fields] (title, artist, album…): [NONE] up to [EXACT]. */
    fun grade(query: String, vararg fields: String?): Int {
        val q = fold(query)
        if (q.isEmpty()) return NONE
        val texts = fields.mapNotNull { it?.let(::fold)?.ifEmpty { null } }
        if (texts.any { it == q }) return EXACT
        if (texts.any { q in it }) return CONTAINS
        val words = texts.flatMap { it.split(' ') }
        val asked = q.split(' ')
        val found = asked.count { w -> words.any { near(w, it) } }
        // Most of the words: "yellow by coldplay" still finds Yellow when "by" is nowhere.
        return if (found > 0 && found * 5 >= asked.size * 3) SIMILAR else NONE
    }

    /** [items] that match [query], best grade first; ties keep their order. A blank query keeps everything. */
    fun <T> filter(query: String, items: List<T>, fields: (T) -> Array<String?>): List<T> {
        if (fold(query).isEmpty()) return items
        return items.map { it to grade(query, *fields(it)) }.filter { it.second > NONE }.sortedByDescending { it.second }.map { it.first }
    }

    /** A typed word against a word in the text: its start, or within a typo or two of it (or of its start). */
    private fun near(w: String, x: String): Boolean {
        if (x.startsWith(w)) return true
        val allowed = when { w.length >= 8 -> 2; w.length >= 4 -> 1; else -> 0 }
        if (allowed == 0) return false
        return distance(w, x) <= allowed || (x.length > w.length && distance(w, x.substring(0, w.length)) <= allowed)
    }

    /** Levenshtein distance (short words only, so the plain table is fine). */
    private fun distance(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
