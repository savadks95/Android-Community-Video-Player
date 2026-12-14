package app.macp.data

import app.macp.BuildConfig
import app.macp.player.HttpDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.URLEncoder

/**
 * Internet radio stations from Radio Browser (radio-browser.info), a free community directory whose API
 * may be used in free and non-free apps. Its client rules (api.radio-browser.info): find servers through
 * DNS rather than one fixed host, send a descriptive User-Agent, and report each station played ([played]).
 * Written from those API docs alone (clean room): no code from other radio players.
 */
object RadioBrowser {
    /** A station as the Music tab's Radio page lists and stores it. [url] is the stream itself. */
    data class Station(
        val uuid: String,
        val name: String,
        val url: String,
        val favicon: String?,
        val tags: String,
        val country: String,
        val codec: String,
        val bitrate: Int,
        /** Recent plays in the directory, for ordering merged results; not kept with favourites. */
        val clicks: Int = 0,
    )

    private const val SERVERS = "all.api.radio-browser.info"
    private const val LIMIT = 60
    @Volatile private var server: String? = null

    /** The most played stations in [countryCode] (ISO 3166-1, e.g. "IN"), or worldwide when it's blank. */
    suspend fun popular(countryCode: String): List<Station> =
        search(if (countryCode.isBlank()) emptyMap() else mapOf("countrycode" to countryCode))

    /**
     * Stations whose name or language contains [text] ("malayalam" finds the stations tagged Malayalam, most of which
     * don't say so in their name), most played first. The API ANDs its filters, so it's two searches merged.
     */
    suspend fun find(text: String): List<Station> = coroutineScope {
        val q = text.trim()
        val byName = async { search(mapOf("name" to q)) }
        val byLanguage = async { search(mapOf("language" to q.lowercase())) } // stored in lower case; matched as typed
        merge(byName.await(), byLanguage.await())
    }

    internal fun merge(a: List<Station>, b: List<Station>): List<Station> =
        (a + b).distinctBy { it.uuid }.sortedByDescending { it.clicks }.take(LIMIT)

    /** Counts a play (the API asks clients to); failures don't matter to playback. */
    suspend fun played(s: Station) {
        runCatching { get("/json/url/${URLEncoder.encode(s.uuid, "UTF-8")}") }
    }

    private suspend fun search(params: Map<String, String>): List<Station> {
        val all = params + mapOf("limit" to "$LIMIT", "hidebroken" to "true", "order" to "clickcount", "reverse" to "true")
        val query = all.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        return parseStations(get("/json/stations/search?$query"))
    }

    /** GET [path] from a working mirror, trying the next one when a server fails. */
    private suspend fun get(path: String): String = withContext(Dispatchers.IO) {
        server?.let { known -> runCatching { return@withContext fetch("https://$known$path") } }
        var last: Exception = IOException("No Radio Browser server answered")
        for (host in servers()) {
            try {
                return@withContext fetch("https://$host$path").also { server = host }
            } catch (e: IOException) {
                last = e
            }
        }
        throw last
    }

    /**
     * The mirrors behind [SERVERS], by reverse DNS of its addresses (HTTPS needs the name, not the IP), shuffled
     * so clients spread over them. Falls back to the round-robin name itself, whose certificate also holds.
     */
    private fun servers(): List<String> {
        val named = runCatching { InetAddress.getAllByName(SERVERS).map { it.canonicalHostName } }.getOrDefault(emptyList())
            .filter { it.endsWith(".api.radio-browser.info") && it != SERVERS }
            .distinct().shuffled()
        return named + SERVERS
    }

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("User-Agent", "MACP/${BuildConfig.VERSION_NAME}")
            if (c.responseCode !in 200..299) throw HttpDownload.HttpStatusException(c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    /** Starred stations, newest first. */
    fun favourites(): List<Station> = parseStations(Settings.radioFavourites.ifEmpty { "[]" }, fromApi = false)

    fun setFavourites(list: List<Station>) {
        Settings.radioFavourites = JSONArray(list.map { s ->
            JSONObject().put("stationuuid", s.uuid).put("name", s.name).put("url_resolved", s.url).put("favicon", s.favicon.orEmpty())
                .put("tags", s.tags).put("countrycode", s.country).put("codec", s.codec).put("bitrate", s.bitrate)
        }).toString()
    }

    /**
     * Stations from the API's JSON (or the stored favourites). The directory is crowd-edited, so anything that
     * isn't a plain http(s) stream with a name is dropped, and an odd favicon is just not shown.
     */
    internal fun parseStations(json: String, fromApi: Boolean = true): List<Station> {
        val array = runCatching { JSONArray(json) }.getOrElse { if (fromApi) throw IOException("Radio Browser sent an unreadable answer") else return emptyList() }
        return (0 until array.length()).mapNotNull { array.optJSONObject(it) }.mapNotNull { o ->
            val url = o.optString("url_resolved").ifEmpty { o.optString("url") }.trim()
            val name = o.optString("name").trim()
            val uuid = o.optString("stationuuid")
            if (!url.isWebUrl() || name.isEmpty() || uuid.isEmpty()) return@mapNotNull null
            Station(
                uuid = uuid,
                name = name.take(120),
                url = url,
                favicon = o.optString("favicon").trim().takeIf { it.isWebUrl() },
                tags = o.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }.take(3).joinToString(", "),
                country = o.optString("countrycode"),
                codec = o.optString("codec"),
                bitrate = o.optInt("bitrate"),
                clicks = o.optInt("clickcount"),
            )
        }.distinctBy { it.uuid }
    }

    private fun String.isWebUrl() = startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)
}
