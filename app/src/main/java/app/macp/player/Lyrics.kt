package app.macp.player

import android.content.Context
import androidx.media3.common.Metadata
import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import app.macp.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max

/**
 * A song's lyrics, from the first source that has them: the file's own tags, an `.lrc` file beside it, then LRCLIB
 * (lrclib.net, a free lyrics database, no key; asked only when the listener opens the lyrics, never for Locker items
 * or radio). Written from MACP's clean-room spec (section 3) and LRCLIB's public API docs (lrclib.net/docs.md).
 * Lyrics are the publishers' text: shown, never saved anywhere but this cache, never exported.
 */
object Lyrics {
    /** One line; [timeMs] is set when the lyrics are synced (LRC). */
    data class Line(val timeMs: Long?, val text: String)

    /** Lyrics ready to show. [source] names where they came from ([LRCLIB] needs crediting). */
    class Result(val lines: List<Line>, val source: String) {
        val synced: Boolean get() = lines.firstOrNull()?.timeMs != null
    }

    /** What [find] knows about the playing song. [online] = LRCLIB may be asked. */
    class Track(
        val id: String,
        val title: String,
        val artist: String?,
        val album: String?,
        val durationMs: Long,
        val path: String?,
        val tags: List<Metadata.Entry>,
        val online: Boolean,
    )

    const val LRCLIB = "LRCLIB"
    /** "Nothing on LRCLIB" is remembered this long, then asked again (the database keeps growing). */
    private const val MISS_DAYS = 14L

    /**
     * The lyrics for [t], or null when no source has any. Throws [java.io.IOException] when only LRCLIB could answer
     * and it can't be reached (not cached, so the next open tries again).
     */
    suspend fun find(context: Context, t: Track): Result? = withContext(Dispatchers.IO) {
        fromTags(t.tags)?.let { return@withContext Result(parse(it), "the file's tags") }
        t.path?.let(::sidecar)?.let { (name, text) -> return@withContext Result(parse(text), name) }
        if (!t.online) return@withContext null
        val cache = File(context.cacheDir, "lyrics/${sha1(t.id)}")
        val missExpired = System.currentTimeMillis() - cache.lastModified() > MISS_DAYS * 86_400_000L
        if (cache.isFile && (cache.length() > 0 || !missExpired)) {
            return@withContext cache.readText().ifEmpty { null }?.let { Result(parse(it), LRCLIB) }
        }
        val text = lrclib(t)
        cache.parentFile?.mkdirs()
        cache.writeText(text.orEmpty()) // empty = asked, nothing there
        text?.let { Result(parse(it), LRCLIB) }
    }

    // ─── Local sources ───────────────────────────────────────────────────────

    private val LYRIC_KEYS = setOf("LYRICS", "UNSYNCEDLYRICS", "USLT")

    /** Lyrics written into the file: ID3 USLT (MP3), the MP4 lyrics atom, or a LYRICS Vorbis comment (FLAC/Ogg/Opus). */
    internal fun fromTags(entries: List<Metadata.Entry>): String? = entries.firstNotNullOfOrNull { e ->
        when (e) {
            is BinaryFrame -> if (e.id == "USLT") usltText(e.data) else null
            is TextInformationFrame -> when {
                e.id == "USLT" -> e.values.joinToString("\n") // MP4 ©lyr, as Media3 reads it
                e.id == "TXXX" && e.description?.uppercase()?.replace(" ", "") in LYRIC_KEYS -> e.values.joinToString("\n")
                else -> null
            }
            is VorbisComment -> if (e.key.uppercase().replace(" ", "") in LYRIC_KEYS) e.value else null
            else -> null
        }?.takeIf { it.isNotBlank() }
    }

    /** An ID3 USLT frame's text: encoding byte, 3-letter language, a terminated description, then the lyrics. */
    internal fun usltText(data: ByteArray): String? {
        if (data.size < 5) return null
        val encoding = data[0].toInt()
        val charset = when (encoding) { 1 -> Charsets.UTF_16; 2 -> Charsets.UTF_16BE; 3 -> Charsets.UTF_8; else -> Charsets.ISO_8859_1 }
        var i = 4
        if (encoding == 1 || encoding == 2) {
            while (i + 1 < data.size && (data[i].toInt() != 0 || data[i + 1].toInt() != 0)) i += 2
            i += 2
        } else {
            while (i < data.size && data[i].toInt() != 0) i++
            i++
        }
        if (i >= data.size) return null
        return String(data, i, data.size - i, charset).trimEnd('\u0000').ifBlank { null }
    }

    /** "Song.lrc" next to "Song.mp3": (its name, its text). */
    private fun sidecar(path: String): Pair<String, String>? {
        val song = File(path)
        val lrc = listOf("lrc", "LRC").map { File(song.parentFile, "${song.nameWithoutExtension}.$it") }.firstOrNull { it.isFile } ?: return null
        if (lrc.length() > 512_000) return null
        return runCatching { lrc.name to lrc.readText() }.getOrNull()?.takeIf { it.second.isNotBlank() }
    }

    // ─── LRC ─────────────────────────────────────────────────────────────────

    private val stamp = Regex("""^\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val infoTag = Regex("""^\[[A-Za-z]+:[^\]]*]$""") // [ar:…], [ti:…], [offset:…]
    private val wordStamp = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""") // enhanced LRC word timing

    /**
     * Synced lines sorted by time when the text is LRC (a line may carry several stamps), else the plain lines.
     * tails: ignores LRC [offset:]; rare in practice. Add it here if lyrics files show up shifted.
     */
    internal fun parse(text: String): List<Line> {
        val timed = ArrayList<Line>()
        val plain = ArrayList<String>()
        for (raw in text.lines()) {
            var rest = raw.trim()
            val times = ArrayList<Long>()
            while (true) {
                val m = stamp.find(rest) ?: break
                val (min, sec, frac) = m.destructured
                times += min.toLong() * 60_000 + sec.toLong() * 1_000 + (frac.padEnd(3, '0').take(3).toLongOrNull() ?: 0)
                rest = rest.substring(m.range.last + 1).trimStart()
            }
            rest = rest.replace(wordStamp, "").trim()
            when {
                times.isNotEmpty() -> times.forEach { timed += Line(it, rest) }
                infoTag.matches(rest) -> Unit
                else -> plain += rest
            }
        }
        return if (timed.isNotEmpty()) timed.sortedBy { it.timeMs }
        else plain.dropWhile(String::isBlank).dropLastWhile(String::isBlank).map { Line(null, it) }
    }

    /** The synced line playing at [positionMs], or -1 before the first. */
    internal fun currentLine(lines: List<Line>, positionMs: Long): Int = lines.indexOfLast { (it.timeMs ?: Long.MAX_VALUE) <= positionMs }

    // ─── LRCLIB ──────────────────────────────────────────────────────────────

    private val brackets = Regex("""\s*[(\[{【][^)\]}】]*[)\]}】]""")
    private val featTail = Regex("""\s+(?:ft|feat|featuring)\b\.?.*$""", RegexOption.IGNORE_CASE)
    private val noise = Regex(
        """\b(?:official\s+(?:music\s+)?(?:video|audio)|lyrics?\s+video|lyrical\s+video|video\s+song|audio\s+song|full\s+song|with\s+lyrics|hd|hq|4k)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val trackNumber = Regex("""^\d{1,3}[\s.\-_]+""")
    private val artistNoise = Regex("""vevo$|\bofficial\b|\s*-\s*topic$""", RegexOption.IGNORE_CASE)
    private val artistSplit = Regex("""\s*(?:,|&|;|/|\bfeat\b\.?|\bft\b\.?|\bfeaturing\b)\s*""", RegexOption.IGNORE_CASE)

    /** A title as a lyrics database knows it: no bracketed extras, "feat." tail, upload noise or track number. */
    internal fun cleanTitle(s: String): String = s.replace(brackets, " ").replace(featTail, "").replace(noise, " ").replace(trackNumber, "").squash()

    /** The main artist only, without "VEVO", "official" or "- Topic". */
    internal fun cleanArtist(s: String): String = s.replace(artistNoise, "").split(artistSplit).first().squash()

    /** (artist, title) to ask for; a bare "Artist - Title" file name is split when the file names no artist. */
    internal fun queryNames(title: String, artist: String?): Pair<String?, String> {
        val a = artist?.let(::cleanArtist)?.ifBlank { null }
        if (a == null && " - " in title) {
            val (left, right) = title.split(" - ", limit = 2)
            return cleanArtist(left).ifBlank { null } to cleanTitle(right)
        }
        return a to cleanTitle(title)
    }

    private fun String.squash() = replace(Regex("""\s+"""), " ").trim(' ', '-', '–', '|', '_', '.')

    private fun tokens(s: String): Set<String> =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "")
            .split(Regex("""[^\p{L}\p{N}]+""")).filter { it.isNotEmpty() }.toSet()

    /** Shared words over the longer side's words: 1 = same words, 0 = none shared. */
    internal fun overlap(a: String, b: String): Double {
        val x = tokens(a)
        val y = tokens(b)
        if (x.isEmpty() || y.isEmpty()) return 0.0
        return x.count { it in y }.toDouble() / max(x.size, y.size)
    }

    /** Whether an LRCLIB record is this song: not instrumental, the same words, and about as long. */
    internal fun accept(r: JSONObject, title: String, artist: String?, durationSec: Int): Boolean {
        if (r.optBoolean("instrumental")) return false
        if (overlap(title, cleanTitle(r.optString("trackName"))) < 0.6) return false
        if (artist != null && overlap(artist, cleanArtist(r.optString("artistName"))) < 0.5) return false
        val d = r.optDouble("duration", 0.0)
        return durationSec <= 0 || d <= 0 || abs(d - durationSec) <= 8
    }

    private fun JSONObject.text(key: String): String? = if (isNull(key)) null else optString(key).ifBlank { null }

    /** The best acceptable record's lyrics, synced before plain. */
    internal fun pick(records: List<JSONObject>, title: String, artist: String?, durationSec: Int): String? =
        records.filter { accept(it, title, artist, durationSec) && (it.text("syncedLyrics") ?: it.text("plainLyrics")) != null }
            .sortedByDescending { it.text("syncedLyrics") != null }
            .firstNotNullOfOrNull { it.text("syncedLyrics") ?: it.text("plainLyrics") }

    /** Exact lookup first (needs an artist), then a search; null when nothing acceptable comes back. */
    private fun lrclib(t: Track): String? {
        val (artist, title) = queryNames(t.title, t.artist)
        if (title.isBlank()) return null
        val sec = (t.durationMs / 1000).toInt()
        val records = ArrayList<JSONObject>()
        if (artist != null) {
            get("/api/get", "track_name" to title, "artist_name" to artist, "album_name" to t.album?.let(::cleanTitle),
                "duration" to sec.takeIf { it in 1..3600 }?.toString())?.let { records += JSONObject(it) }
        }
        if (pick(records, title, artist, sec) == null) {
            get("/api/search", "track_name" to title, "artist_name" to artist)?.let { body ->
                val array = JSONArray(body)
                records += (0 until array.length()).mapNotNull(array::optJSONObject)
            }
        }
        return pick(records, title, artist, sec)
    }

    private fun get(path: String, vararg params: Pair<String, String?>): String? {
        val query = params.filter { !it.second.isNullOrBlank() }.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val c = URL("https://lrclib.net$path?$query").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/json")
            // LRCLIB asks clients to name themselves.
            c.setRequestProperty("User-Agent", "MACP/${BuildConfig.VERSION_NAME} (Android media player)")
            return when (c.responseCode) {
                in 200..299 -> c.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw HttpDownload.HttpStatusException(c.responseCode)
            }
        } finally {
            c.disconnect()
        }
    }

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}
