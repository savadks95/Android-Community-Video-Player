package app.tgplayer.player

import android.content.Context
import android.net.Uri
import app.tgplayer.BuildConfig
import app.tgplayer.Secrets
import app.tgplayer.data.Settings
import app.tgplayer.data.Tmdb
import app.tgplayer.local.LocalMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.ZipInputStream

/**
 * Online subtitle lookup across several providers, modelled on VLC's VLSub: an automatic best-match ("auto
 * find") and a manual text search the user drives ("search and find"). Nothing here runs on its own — every
 * call is started by a tap, so a build on free API credits only spends them when the viewer asks.
 *
 * The providers are NOT interchangeable, so the pool skips any that can't use what we know about a video:
 * - [OnlineSubtitles] (OpenSubtitles.com) — movie-hash + title, any file. Needs its API key.
 * - [SubdlProvider] — title (film_name), movies and TV. Downloads are ZIPs. Needs its API key.
 * - [WyzieProvider] — TMDb/IMDB id only, so it resolves the title to a TMDb id first (needs the TMDb key).
 * - [SubvaultProvider] — Addic7ed proxy: TV only, by show name + season/episode. No key.
 *
 * A chosen subtitle is cached on disk under the video's key for [RETAIN_MS] (30 days), so replaying the same
 * video silently re-attaches the earlier pick with no network call — [cached] is the only thing playback runs.
 */
object SubtitleFinder {
    private const val RETAIN_MS = 30L * 24 * 60 * 60 * 1000

    /** All providers; applicability and keys are checked per lookup. OpenSubtitles is [OnlineSubtitles]. */
    private val providers: List<SubtitleProvider> = listOf(OnlineSubtitles, SubdlProvider, WyzieProvider, SubvaultProvider)

    /** Any provider usable in this build (OpenSubtitles/SubDL/Wyzie by key, SubVault always). */
    val anyAvailable: Boolean get() = providers.any { it.available }

    private fun applicable(q: SubtitleQuery) = providers.filter { it.available && it.applicable(q) }

    class Found(val file: File, val language: String, val source: String)

    /**
     * A subtitle picked for this video on an earlier run and still within [RETAIN_MS]; local only, no network.
     * Playback calls this to restore the viewer's last choice without spending API credit.
     */
    fun cached(context: Context, mediaKey: String): Found? {
        val dir = sweep(cacheDir(context))
        val file = dir.listFiles { f -> f.name.startsWith(sha1(mediaKey) + ".") && !f.name.endsWith(".part") }?.firstOrNull()
            ?: return null
        return Found(file, file.name.split('.').getOrElse(1) { "und" }, "cache")
    }

    /**
     * Auto find: random order over the providers that can handle [q], first with any result wins, best match
     * downloaded and cached. Reuses a cached pick first. "Random, not a fixed 1·2·3 order; fall through on empty."
     */
    suspend fun autoFind(context: Context, q: SubtitleQuery): Found? = withContext(Dispatchers.IO) {
        cached(context, q.mediaKey)?.let { return@withContext it }
        val langs = preferredLangs()
        for (p in applicable(q).shuffled()) {
            val best = runCatching { p.search(context, q, langs) }.getOrNull()?.firstOrNull() ?: continue
            return@withContext runCatching { save(context, q.mediaKey, best) }.getOrNull() ?: continue
        }
        null
    }

    /** Search and find: every applicable provider at once, merged most-downloaded first, for the user to pick. */
    suspend fun searchAll(context: Context, q: SubtitleQuery): List<SubtitleHit> = withContext(Dispatchers.IO) {
        val langs = preferredLangs()
        coroutineScope {
            applicable(q).map { p -> async { runCatching { p.search(context, q, langs) }.getOrNull().orEmpty() } }
                .awaitAll().flatten().sortedByDescending { it.downloads }
        }
    }

    /** Download a chosen [hit], unzip if needed, store it under [mediaKey] and return the file. */
    suspend fun save(context: Context, mediaKey: String, hit: SubtitleHit): Found = withContext(Dispatchers.IO) {
        val (ext, bytes) = normalize(hit.download(), hit.format)
        val dir = sweep(cacheDir(context))
        val lang = hit.language.ifBlank { "und" }
        val target = File(dir, "${sha1(mediaKey)}.$lang.$ext")
        val temp = File(dir, "${sha1(mediaKey)}.part")
        temp.writeBytes(bytes)
        if (target.exists()) target.delete()
        if (!temp.renameTo(target)) { temp.delete(); throw IOException("Couldn't save the subtitle") }
        Found(target, lang, hit.provider)
    }

    private fun cacheDir(context: Context) = File(context.cacheDir, "subtitles").apply { mkdirs() }

    /** Delete subtitles older than [RETAIN_MS]; returns the same dir for chaining. */
    private fun sweep(dir: File): File {
        val now = System.currentTimeMillis()
        dir.listFiles()?.forEach { if (now - it.lastModified() > RETAIN_MS) it.delete() }
        return dir
    }

    /** A ZIP (SubDL serves these) is unpacked to its first subtitle; anything else is the raw file as-is. */
    internal fun normalize(bytes: ByteArray, hintExt: String): Pair<String, ByteArray> {
        val isZip = bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() &&
            bytes[2] == 3.toByte() && bytes[3] == 4.toByte()
        if (!isZip) return hintExt.ifBlank { "srt" } to bytes
        ZipInputStream(bytes.inputStream()).use { zin ->
            var entry = zin.nextEntry
            while (entry != null) {
                val ext = entry.name.substringAfterLast('.', "").lowercase()
                if (!entry.isDirectory && ext in LocalMedia.SUBTITLE_EXT) return ext to zin.readBytes()
                entry = zin.nextEntry
            }
        }
        throw IOException("No subtitle inside the archive")
    }

    /** Preferred subtitle languages (ISO codes), in order: the one last picked, the device's, then English. */
    private fun preferredLangs(): List<String> =
        listOf(Settings.preferredSubtitleLanguage, Locale.getDefault().language, "en")
            .map { it.lowercase() }.filter { it.isNotBlank() }.distinct()

    internal fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
}

/** What we know about the playing video, enough to look a subtitle up. [uri] feeds the OpenSubtitles file hash. */
data class SubtitleQuery(
    val title: String,
    val year: Int?,
    val isTv: Boolean,
    val season: Int?,
    val episode: Int?,
    val uri: Uri,
    val mediaKey: String,
) {
    companion object {
        private val SXXEXX = Regex("""[sS](\d{1,2})[ ._-]?[eE](\d{1,2})""")
        private val YEAR = Regex("""\b(19|20)\d{2}\b""")

        /** Parse a file or display name into a lookup, keeping [uri]/[mediaKey] for the hash match and cache key. */
        fun from(rawName: String, uri: Uri, mediaKey: String): SubtitleQuery {
            val p = parse(rawName)
            return SubtitleQuery(p.title, p.year, p.isTv, p.season, p.episode, uri, mediaKey)
        }

        internal data class Parsed(val title: String, val year: Int?, val isTv: Boolean, val season: Int?, val episode: Int?)

        /** Pure name parsing: an SxxExx marker means a TV episode (title = the show before it), else a movie by name. */
        internal fun parse(rawName: String): Parsed {
            val year = YEAR.find(rawName)?.value?.toInt()
            val tv = SXXEXX.find(rawName)
            if (tv != null) {
                val show = clean(rawName.substring(0, tv.range.first))
                return Parsed(show.ifBlank { clean(rawName) }, year, true, tv.groupValues[1].toInt(), tv.groupValues[2].toInt())
            }
            val beforeYear = YEAR.find(rawName)?.let { rawName.substring(0, it.range.first) } ?: rawName
            return Parsed(clean(beforeYear).ifBlank { clean(rawName) }, year, false, null, null)
        }

        private fun clean(s: String) = s.replace(Regex("""[._]+"""), " ").replace(Regex("""\s+"""), " ").trim()
    }
}

/** One subtitle a provider offers; [download] fetches its bytes (raw file or a ZIP, which [SubtitleFinder] unpacks). */
class SubtitleHit(
    val provider: String,
    val language: String,
    val languageLabel: String,
    val release: String,
    val downloads: Int,
    val hearingImpaired: Boolean,
    val format: String,
    val download: suspend () -> ByteArray,
)

/** A single online subtitle source. [applicable] decides whether it can use what [SubtitleQuery] holds. */
interface SubtitleProvider {
    val name: String
    val available: Boolean
    fun applicable(q: SubtitleQuery): Boolean
    /** Up to a handful of matches for [langs] (ISO codes, preferred first), best first; empty when none. */
    suspend fun search(context: Context, q: SubtitleQuery, langs: List<String>): List<SubtitleHit>
}

// ─── SubDL (title search, ZIP downloads) ────────────────────────────────────

/** subdl.com: searches by film/show name, so it works for any file; downloads are ZIP archives. */
object SubdlProvider : SubtitleProvider {
    override val name = "SubDL"
    override val available get() = BuildConfig.SUBDL_API_KEY.isNotEmpty()
    override fun applicable(q: SubtitleQuery) = q.title.isNotBlank()

    override suspend fun search(context: Context, q: SubtitleQuery, langs: List<String>): List<SubtitleHit> {
        val params = sortedMapOf(
            "api_key" to Secrets.subdl,
            "film_name" to q.title,
            "languages" to langs.joinToString(",") { it.uppercase() },
            "type" to if (q.isTv) "tv" else "movie",
            "subs_per_page" to "20",
        )
        if (q.isTv) {
            q.season?.let { params["season_number"] = it.toString() }
            q.episode?.let { params["episode_number"] = it.toString() }
        }
        val url = "https://api.subdl.com/api/v1/subtitles?" + params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        val subs = runCatching { JSONObject(httpGetString(url)).optJSONArray("subtitles") }.getOrNull() ?: return emptyList()
        return objects(subs).mapNotNull { s ->
            // Episode packs (full_season, or an episode that isn't the one asked for) aren't a single-file match.
            if (q.isTv && q.episode != null && s.optBoolean("full_season")) return@mapNotNull null
            val path = s.optString("url").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val code = s.optString("language").lowercase()
            SubtitleHit(
                provider = name,
                language = code,
                languageLabel = s.optString("lang").ifEmpty { code },
                release = s.optString("release_name"),
                downloads = 0, // SubDL doesn't report a download count
                hearingImpaired = s.optBoolean("hi"),
                format = "zip",
            ) { httpGetBytes("https://dl.subdl.com$path") }
        }
    }
}

// ─── Wyzie (TMDb/IMDB id, resolved from the title) ──────────────────────────

/** sub.wyzie.io: searches by TMDb/IMDB id only, so the title is resolved to a TMDb id via [Tmdb] first. */
object WyzieProvider : SubtitleProvider {
    override val name = "Wyzie"
    override val available get() = BuildConfig.WYZIE_API_KEY.isNotEmpty()

    // Needs an id (so TMDb must be configured); for TV it needs the episode too.
    override fun applicable(q: SubtitleQuery) =
        Tmdb.available && q.title.isNotBlank() && (!q.isTv || (q.season != null && q.episode != null))

    override suspend fun search(context: Context, q: SubtitleQuery, langs: List<String>): List<SubtitleHit> {
        val tmdbId = (if (q.isTv) Tmdb.show(q.title, q.year, offline = false) else Tmdb.movie(q.title, q.year, offline = false))
            ?.tmdbId ?: return emptyList()
        val params = buildMap {
            put("id", tmdbId.toString())
            put("key", Secrets.wyzie)
            put("language", langs.joinToString(","))
            put("limit", "20")
            if (q.isTv) { put("season", q.season.toString()); put("episode", q.episode.toString()) }
        }
        val url = "https://sub.wyzie.io/search?" + params.entries.joinToString("&") { (k, v) -> "$k=${enc(v)}" }
        val arr = runCatching { JSONArray(httpGetString(url)) }.getOrNull() ?: return emptyList()
        return objects(arr).mapNotNull { s ->
            val link = s.optString("url").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            SubtitleHit(
                provider = name,
                language = s.optString("language").lowercase(),
                languageLabel = s.optString("display").ifEmpty { s.optString("language") },
                release = s.optString("release").ifEmpty { s.optString("fileName") },
                downloads = s.optInt("downloadCount"),
                hearingImpaired = s.optBoolean("isHearingImpaired"),
                format = s.optString("format").ifEmpty { "srt" },
            ) { httpGetBytes(link) }
        }
    }
}

// ─── SubVault / Gestdown (Addic7ed proxy, TV only) ──────────────────────────

/** subvault.tv (api.gestdown.info): an Addic7ed proxy — TV only, by show name then season/episode. No key. */
object SubvaultProvider : SubtitleProvider {
    private const val API = "https://api.gestdown.info"
    override val name = "SubVault"
    override val available = true
    override fun applicable(q: SubtitleQuery) = q.isTv && q.season != null && q.episode != null && q.title.isNotBlank()

    override suspend fun search(context: Context, q: SubtitleQuery, langs: List<String>): List<SubtitleHit> {
        val shows = runCatching { JSONObject(httpGetString("$API/shows/search/${enc(q.title)}")).optJSONArray("shows") }
            .getOrNull() ?: return emptyList()
        val showId = objects(shows).firstOrNull()?.optString("id")?.takeIf { it.isNotEmpty() } ?: return emptyList()
        // Gestdown looks up one language at a time by its English name (its path takes "English", not "en").
        return langs.flatMap { code ->
            val lang = Locale.forLanguageTag(code).getDisplayLanguage(Locale.ENGLISH).ifEmpty { code }
            val matches = runCatching {
                JSONObject(httpGetString("$API/subtitles/get/$showId/${q.season}/${q.episode}/${enc(lang)}")).optJSONArray("matchingSubtitles")
            }.getOrNull() ?: return@flatMap emptyList()
            objects(matches).mapNotNull { s ->
                val path = s.optString("downloadUri").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                SubtitleHit(
                    provider = name,
                    language = code,
                    languageLabel = s.optString("language").ifEmpty { lang },
                    release = s.optString("release").ifEmpty { s.optString("version") },
                    downloads = s.optInt("downloadCount"),
                    hearingImpaired = s.optBoolean("hearingImpaired"),
                    format = "srt",
                ) { httpGetBytes("$API$path") }
            }
        }
    }
}

// ─── Shared HTTP + JSON helpers ─────────────────────────────────────────────

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

private fun objects(array: JSONArray) = (0 until array.length()).mapNotNull { array.optJSONObject(it) }

/** A GET returning the raw body; throws [HttpDownload.HttpStatusException] off the 2xx range. */
internal fun httpGetBytes(url: String, headers: Map<String, String> = emptyMap()): ByteArray {
    val c = URL(url).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 15_000
        c.readTimeout = 25_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "TG Player v${BuildConfig.VERSION_NAME}")
        headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
        if (c.responseCode !in 200..299) throw HttpDownload.HttpStatusException(c.responseCode)
        return c.inputStream.use { it.readBytes() }
    } finally {
        c.disconnect()
    }
}

internal fun httpGetString(url: String) = String(httpGetBytes(url, mapOf("Accept" to "application/json")), Charsets.UTF_8)
