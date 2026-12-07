package app.tgplayer.data

import app.tgplayer.BuildConfig
import app.tgplayer.player.HttpDownload
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID

/** A signed-in Jellyfin server. Only the access token is kept, never the password. */
data class JellyfinServer(val url: String, val name: String, val userId: String, val userName: String, val token: String)

/** A chapter of a video: where it starts (ms) and its name ("" when it has none). */
data class Chapter(val startMs: Long, val name: String)

/** A subtitle file the server keeps beside a video: its stream index, format and labels. */
data class JellyfinSubtitle(val index: Int, val codec: String, val language: String?, val title: String, val isDefault: Boolean, val isForced: Boolean)

/**
 * A video's seek preview pictures ("trickplay"): JPEG sheets of [tileWidth] × [tileHeight] pictures, each
 * [width] × [height], one every [intervalMs]; [count] in all.
 */
data class Trickplay(val width: Int, val height: Int, val tileWidth: Int, val tileHeight: Int, val count: Int, val intervalMs: Int)

/** What the player uses of a Jellyfin item beyond its stream: length, chapters, subtitle files, seek pictures. */
data class JellyfinPlayback(val runTimeMs: Long, val chapters: List<Chapter>, val subtitles: List<JellyfinSubtitle>, val trickplay: Trickplay?)

/** One item from the server: a library, folder, series, season, movie or episode. */
data class JellyfinItem(
    val id: String,
    val name: String,
    val type: String,
    val isFolder: Boolean,
    val year: Int?,
    val overview: String,
    val rating: Double?,
    val runTimeMs: Long,
    val season: Int?,
    val episode: Int?,
    val seriesName: String?,
    val hasImage: Boolean,
    val played: Boolean,
    val positionMs: Long,
    /** For a library view ("movies", "tvshows", "music"…); null for everything inside one. */
    val collectionType: String?,
) {
    val playable get() = !isFolder && type in PLAYABLE
    /** What the player and watch history key on: `jellyfin://item/<id>` (the token stays out of history). */
    val uri get() = "${Jellyfin.SCHEME}://item/$id"
    val fraction get() = if (runTimeMs > 0) (positionMs.toFloat() / runTimeMs).coerceIn(0f, 1f) else 0f
    val label get() = if (type == "Episode" && episode != null) "${seriesName.orEmpty()} · S%02dE%02d · $name".format(season ?: 0, episode).trimStart(' ', '·') else name

    private companion object {
        val PLAYABLE = setOf("Movie", "Episode", "Video", "MusicVideo", "Trailer")
    }
}

/**
 * Your Jellyfin server as a source: its libraries, artwork, Continue watching and Next up, with
 * positions reported back so the server and other Jellyfin apps stay in step. Endpoints as in
 * Jellyfin.Api (UserController, UserViewsController, ItemsController, TvShowsController,
 * PlaystateController, VideosController).
 * tails: one server at a time; add a list if anyone has several.
 */
object Jellyfin {
    const val SCHEME = "jellyfin"

    // Parsed once per stored value: the getter runs per poster while scrolling a Jellyfin library.
    // Keyed on the raw JSON string, so it re-parses iff the stored value actually changed (OPT-3).
    @Volatile private var cachedServer: JellyfinServer? = null
    @Volatile private var cachedJson: String? = null

    var server: JellyfinServer?
        get() {
            val json = Settings.jellyfinJson
            if (json != cachedJson) {
                cachedServer = runCatching {
                    JSONObject(json).run { JellyfinServer(getString("url"), getString("name"), getString("userId"), getString("userName"), getString("token")) }
                }.getOrNull()
                cachedJson = json
            }
            return cachedServer
        }
        private set(value) {
            Settings.jellyfinJson = value?.let {
                JSONObject().put("url", it.url).put("name", it.name).put("userId", it.userId).put("userName", it.userName).put("token", it.token).toString()
            }.orEmpty()
        }

    /**
     * https couldn't connect to an address typed without a scheme. Signing in over [httpAddress] would send the
     * password and token unencrypted, so the caller must ask the user first rather than retry silently.
     */
    class NoHttps(val httpAddress: String) : IOException("This server doesn't answer over HTTPS")

    /** Signs in and keeps the server; [address] may lack a scheme and the port is kept as typed. */
    suspend fun signIn(address: String, user: String, password: String): JellyfinServer = withContext(Dispatchers.IO) {
        val trimmed = address.trim().trimEnd('/')
        val hasScheme = trimmed.startsWith("http://") || trimmed.startsWith("https://")
        // No scheme given: https only. Silently falling back to http let anyone on the network block https and
        // read the password (and the long-lived token) in cleartext. When https can't connect (LAN servers,
        // self-signed certs), NoHttps lets the UI ask before retrying with an explicit http:// address.
        // A server that answered (e.g. 401) is never retried. A typed scheme is used as is.
        val url = if (hasScheme) trimmed else "https://$trimmed"
        val body = JSONObject().put("Username", user).put("Pw", password).toString()
        try {
            val auth = JSONObject(request(url, "/Users/AuthenticateByName", null, "POST", body))
            val name = runCatching { JSONObject(request(url, "/System/Info/Public", null)).optString("ServerName") }.getOrNull()
            JellyfinServer(
                url,
                name?.ifEmpty { null } ?: url.substringAfter("://"),
                auth.getJSONObject("User").getString("Id"),
                auth.getJSONObject("User").optString("Name", user),
                auth.getString("AccessToken"),
            ).also { server = it }
        } catch (e: Exception) {
            throw httpsUnreachable(trimmed, e) ?: e
        }
    }

    /** [NoHttps] when https couldn't even connect to [typed], an address without a scheme; null if the server answered. */
    internal fun httpsUnreachable(typed: String, e: Exception): NoHttps? {
        if (typed.startsWith("http://") || typed.startsWith("https://")) return null
        val connectFailed = e is java.net.ConnectException || e is java.net.SocketTimeoutException ||
            e is java.net.UnknownHostException || e is java.net.NoRouteToHostException || e is javax.net.ssl.SSLException
        return if (connectFailed) NoHttps("http://$typed") else null
    }

    /** Forgets the server here and ends this device's session on it. */
    suspend fun signOut() {
        val s = server ?: return
        server = null
        withContext(Dispatchers.IO) { runCatching { request(s.url, "/Sessions/Logout", s.token, "POST", "") } }
    }

    suspend fun views(): List<JellyfinItem> = items("/UserViews", emptyMap())

    /**
     * A folder's contents (a library's movies, a series' seasons, a season's episodes). For a Movies or Shows
     * library root, [collectionType] flattens nested on-disk folders into one list of movies/series — as the
     * official clients do — so a sub-folder in the library (e.g. one literally named "Movies") isn't surfaced as
     * its own tile with the films hidden inside it. Other library types and all deeper folders keep the plain,
     * non-recursive listing (seasons, episodes, box sets, music).
     */
    suspend fun children(parentId: String, collectionType: String? = null): List<JellyfinItem> {
        val flattenType = when (collectionType) {
            "movies" -> "Movie"
            "tvshows" -> "Series"
            else -> null
        }
        return if (flattenType == null)
            items("/Items", mapOf("parentId" to parentId, "sortBy" to "ParentIndexNumber,IndexNumber,SortName", "limit" to "500"))
        else
            items("/Items", mapOf("parentId" to parentId, "recursive" to "true", "includeItemTypes" to flattenType, "sortBy" to "SortName", "limit" to "500"))
    }

    suspend fun resume(): List<JellyfinItem> = items("/UserItems/Resume", mapOf("mediaTypes" to "Video", "limit" to "20"))

    suspend fun nextUp(): List<JellyfinItem> = items("/Shows/NextUp", mapOf("limit" to "20"))

    /** The item's poster (episodes: their still). Image requests don't need the token. */
    fun imageUrl(item: JellyfinItem, maxHeight: Int = 480): String? =
        if (!item.hasImage) null else server?.let { "${it.url}/Items/${item.id}/Images/Primary?maxHeight=$maxHeight&quality=90" }

    /** The [type] image ("Backdrop", or "Primary": poster, episodes their still) of the item a history [uri] plays; null for other URIs. */
    fun imageUrl(uri: String, type: String, maxWidth: Int): String? =
        itemId(uri)?.let { id -> server?.let { "${it.url}/Items/$id/Images/$type?maxWidth=$maxWidth&quality=90" } }

    /** Direct play of the original file, for the player. */
    fun streamUrl(itemId: String): String? = server?.let { "${it.url}/Videos/$itemId/stream?static=true&api_key=${it.token}" }

    /**
     * The server converting the file as it streams, for a phone that can't decode part of it: video and audio are
     * each copied as-is when [copyVideo]/[copyAudio], else re-encoded to H.264 / AAC (every Android phone decodes
     * AAC; DTS and TrueHD aren't in the bundled FFmpeg). It starts at [startMs] and its clock counts from 0 there.
     * The server serves no byte ranges for a transcode, so a seek means a new URL.
     * tails: progressive MKV only — the server this was built against (12.4) offers no HLS route. Subtitles built
     * into the file are dropped; the server's subtitle files still load beside it.
     */
    fun transcodeUrl(itemId: String, copyVideo: Boolean, copyAudio: Boolean, startMs: Long, playSessionId: String): String? = server?.let {
        "${it.url}/Videos/$itemId/stream.mkv?static=false&mediaSourceId=$itemId&deviceId=${deviceId()}&playSessionId=$playSessionId" +
            "&videoCodec=${if (copyVideo) "copy" else "h264"}&audioCodec=${if (copyAudio) "copy" else "aac"}&maxAudioChannels=6" +
            "&startTimeTicks=${startMs * 10_000}&api_key=${it.token}"
    }

    /** Whether [url] is a [transcodeUrl]: made while it's read, so it must be read once, front to back. */
    fun isTranscode(url: String): Boolean = "/Videos/" in url && "static=false" in url

    fun itemId(uri: String): String? = uri.takeIf { it.startsWith("$SCHEME://item/") }?.substringAfterLast('/')

    /**
     * Intro and recap ranges (ms) the server knows for an item (Jellyfin's MediaSegments, filled by its
     * intro-detection plugins), for the player's Skip button. Empty when there are none.
     */
    suspend fun skippable(itemId: String): List<Pair<String, LongRange>> = withContext(Dispatchers.IO) {
        val s = server ?: return@withContext emptyList()
        runCatching {
            val array = JSONObject(request(s.url, "/MediaSegments/$itemId?includeSegmentTypes=Intro&includeSegmentTypes=Recap", s.token)).optJSONArray("Items") ?: JSONArray()
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map { o ->
                o.optString("Type") to (o.optLong("StartTicks") / 10_000..o.optLong("EndTicks") / 10_000)
            }.filter { it.second.last > it.second.first }
        }.getOrDefault(emptyList())
    }

    /**
     * What the player uses of an item beyond its stream (one request), or null when the server can't be asked.
     * The last answer is kept: the subtitles, chapters and transcode length of one video all come from it.
     */
    suspend fun playback(itemId: String): JellyfinPlayback? = withContext(Dispatchers.IO) {
        lastPlayback?.takeIf { it.first == itemId }?.let { return@withContext it.second }
        val s = server ?: return@withContext null
        runCatching { parsePlayback(JSONObject(request(s.url, "/Items/$itemId?userId=${s.userId}", s.token))) }.getOrNull()
            ?.also { lastPlayback = itemId to it }
    }

    @Volatile private var lastPlayback: Pair<String, JellyfinPlayback>? = null

    /**
     * A server subtitle file, as the player can read it: SSA/ASS and WebVTT as they are (keeping styling), any other
     * text format converted by the server to SubRip. The endpoint needs no token, so the URL carries none.
     */
    fun subtitleUrl(itemId: String, sub: JellyfinSubtitle): String? = server?.let {
        val format = when (sub.codec.lowercase()) {
            "ass", "ssa" -> "ass"
            "vtt", "webvtt" -> "vtt"
            else -> "srt"
        }
        "${it.url}/Videos/$itemId/$itemId/Subtitles/${sub.index}/Stream.$format"
    }

    /** Sheet [index] of an item's [width]-wide trickplay set, as JPEG bytes, or null if it can't be had. */
    suspend fun trickplaySheet(itemId: String, width: Int, index: Int): ByteArray? = withContext(Dispatchers.IO) {
        val s = server ?: return@withContext null
        runCatching { requestBytes(s.url, "/Videos/$itemId/Trickplay/$width/$index.jpg?mediaSourceId=$itemId", s.token) }.getOrNull()
    }

    /** The parts of a BaseItemDto the player uses. Pure, so tests can feed it a saved server reply. */
    internal fun parsePlayback(o: JSONObject): JellyfinPlayback {
        val chapters = o.optJSONArray("Chapters") ?: JSONArray()
        val streams = o.optJSONArray("MediaStreams") ?: JSONArray()
        return JellyfinPlayback(
            runTimeMs = o.optLong("RunTimeTicks") / 10_000,
            chapters = (0 until chapters.length()).mapNotNull { chapters.optJSONObject(it) }
                .map { Chapter(it.optLong("StartPositionTicks") / 10_000, it.optString("Name")) },
            // Only external text files: subtitles inside the file already come with the stream, and picture-based
            // ones (PGS, VobSub) can't be served as text.
            subtitles = (0 until streams.length()).mapNotNull { streams.optJSONObject(it) }
                .filter { it.optString("Type") == "Subtitle" && it.optBoolean("IsExternal") && it.optBoolean("IsTextSubtitleStream") }
                .map {
                    JellyfinSubtitle(
                        index = it.optInt("Index"),
                        codec = it.optString("Codec"),
                        language = it.optString("Language").ifEmpty { null },
                        title = it.optString("DisplayTitle").ifEmpty { it.optString("Title") }.ifEmpty { "Server subtitle" },
                        isDefault = it.optBoolean("IsDefault"),
                        isForced = it.optBoolean("IsForced"),
                    )
                },
            // { mediaSourceId: { width: info } }: the first source, its smallest pictures (all a seek preview needs).
            trickplay = o.optJSONObject("Trickplay")?.let { bySource ->
                bySource.keys().asSequence().firstNotNullOfOrNull { bySource.optJSONObject(it) }?.let { byWidth ->
                    byWidth.keys().asSequence().mapNotNull { byWidth.optJSONObject(it) }.map {
                        Trickplay(it.optInt("Width"), it.optInt("Height"), it.optInt("TileWidth"), it.optInt("TileHeight"), it.optInt("ThumbnailCount"), it.optInt("Interval"))
                    }.filter { it.width > 0 && it.height > 0 && it.tileWidth > 0 && it.tileHeight > 0 && it.count > 0 && it.intervalMs > 0 }
                        .minByOrNull { it.width }
                }
            },
        )
    }

    /** The playback reports the server takes (PlaystateController's Sessions/Playing routes). */
    enum class PlayEvent(val path: String) { STARTED("/Sessions/Playing"), PROGRESS("/Sessions/Playing/Progress"), STOPPED("/Sessions/Playing/Stopped") }

    /**
     * Tells the server what this device is playing, as the official clients do: it shows on the dashboard, progress
     * keeps the server's resume point in step, and STOPPED past 90% marks the item played (and ends a transcode of
     * that [playSessionId]). Best effort: playback never waits on it or fails because of it.
     */
    suspend fun report(event: PlayEvent, itemId: String, positionMs: Long, paused: Boolean, playSessionId: String, transcoding: Boolean) =
        withContext(Dispatchers.IO) {
            val s = server ?: return@withContext
            val body = JSONObject()
                .put("ItemId", itemId).put("MediaSourceId", itemId).put("PlaySessionId", playSessionId)
                .put("PositionTicks", positionMs.coerceAtLeast(0) * 10_000).put("IsPaused", paused).put("CanSeek", true)
                .put("PlayMethod", if (transcoding) "Transcode" else "DirectPlay")
            runCatching { request(s.url, event.path, s.token, "POST", body.toString()) }
        }

    private suspend fun items(path: String, params: Map<String, String>): List<JellyfinItem> = withContext(Dispatchers.IO) {
        val s = server ?: throw IOException("Not signed in to Jellyfin")
        val all = params + mapOf(
            "userId" to s.userId,
            "fields" to "Overview,ProductionYear",
            "enableUserData" to "true",
            "enableImageTypes" to "Primary",
        )
        val query = all.entries.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, "UTF-8")}" }
        val array = JSONObject(request(s.url, "$path?$query", s.token)).optJSONArray("Items") ?: JSONArray()
        (0 until array.length()).mapNotNull { array.optJSONObject(it) }.map(::toItem)
    }

    private fun toItem(o: JSONObject): JellyfinItem {
        val user = o.optJSONObject("UserData")
        return JellyfinItem(
            id = o.getString("Id"),
            name = o.optString("Name"),
            type = o.optString("Type"),
            isFolder = o.optBoolean("IsFolder"),
            year = o.optInt("ProductionYear", 0).takeIf { it > 0 },
            overview = o.optString("Overview"),
            rating = o.optDouble("CommunityRating").takeIf { !it.isNaN() },
            runTimeMs = o.optLong("RunTimeTicks") / 10_000,
            season = o.optInt("ParentIndexNumber", -1).takeIf { it >= 0 },
            episode = o.optInt("IndexNumber", -1).takeIf { it >= 0 },
            seriesName = o.optString("SeriesName").ifEmpty { null },
            hasImage = o.optJSONObject("ImageTags")?.has("Primary") == true,
            played = user?.optBoolean("Played") == true,
            positionMs = (user?.optLong("PlaybackPositionTicks") ?: 0L) / 10_000,
            collectionType = o.optString("CollectionType").ifEmpty { null },
        )
    }

    private fun request(base: String, path: String, token: String?, method: String = "GET", jsonBody: String? = null): String {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Accept", "application/json")
            c.setRequestProperty("Authorization", authorization(token))
            if (jsonBody != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(jsonBody.toByteArray()) }
            }
            when (c.responseCode) {
                in 200..299 -> return c.inputStream.bufferedReader().use { it.readText() }
                401 -> throw IOException(if (token == null) "Wrong user name or password" else "Jellyfin signed this device out; sign in again")
                else -> throw HttpDownload.HttpStatusException(c.responseCode)
            }
        } finally {
            c.disconnect()
        }
    }

    /** The header Jellyfin's AuthorizationContext parses: client, device and (once signed in) the token. */
    private fun authorization(token: String?): String {
        val tokenPart = token?.let { ", Token=\"$it\"" }.orEmpty()
        return "MediaBrowser Client=\"TG Player\", Device=\"Android\", DeviceId=\"${deviceId()}\", Version=\"${BuildConfig.VERSION_NAME}\"$tokenPart"
    }

    /** A binary GET (images), authorized like [request]. */
    private fun requestBytes(base: String, path: String, token: String): ByteArray {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 30_000
            c.setRequestProperty("Authorization", authorization(token))
            if (c.responseCode !in 200..299) throw HttpDownload.HttpStatusException(c.responseCode)
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    private fun deviceId(): String = Settings.jellyfinDeviceId.ifEmpty { UUID.randomUUID().toString().also { Settings.jellyfinDeviceId = it } }
}
