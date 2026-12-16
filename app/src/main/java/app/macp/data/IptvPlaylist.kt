package app.macp.data

import app.macp.player.HttpDownload
import app.macp.player.StreamCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * IPTV channel lists: an (extended) M3U whose entries are separate live streams, like github.com/Free-TV/IPTV's
 * playlist.m3u8. Media3 would take an .m3u8 link for one HLS stream and fail on it, so the Network stream sheet
 * reads such links first ([load]) and offers the channels instead.
 */
object IptvPlaylist {
    data class Channel(val name: String, val url: String, val group: String, val logo: String?)

    /** A channel list is an .m3u or .m3u8 file; other links aren't worth reading ahead of the player. */
    fun mightBe(url: String): Boolean =
        url.substringBefore('#').substringBefore('?').lowercase().let { it.endsWith(".m3u") || it.endsWith(".m3u8") }

    // tails: big lists run to a few MB (Free-TV's is ~0.6 MB); past this it's not a channel list we'd show anyway.
    private const val MAX_BYTES = 8 shl 20

    @Volatile private var last: Pair<String, List<Channel>>? = null

    /** The channels at [url], or null when it's a real HLS stream (or no list at all) and should just play. */
    suspend fun load(url: String): List<Channel>? =
        withContext(Dispatchers.IO) { parse(fetch(url)) }.also { if (it != null) last = url to it }

    /** What [load] read last, if it was [url]: the picker reopens without a download when its screen is rebuilt. */
    fun cached(url: String): List<Channel>? = last?.takeIf { it.first == url }?.second

    private fun fetch(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", StreamCache.USER_AGENT)
            if (c.responseCode !in 200..299) throw HttpDownload.HttpStatusException(c.responseCode)
            val out = ByteArrayOutputStream()
            c.inputStream.use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BYTES) throw IOException("Playlist too large")
                }
            }
            return out.toString("UTF-8")
        } finally {
            c.disconnect()
        }
    }

    /**
     * Channels from [text]. Any `#EXT-X-` tag means a real HLS playlist (master or media), which Media3 plays itself:
     * null. Entries that aren't http(s) links (rtmp, local paths) are dropped; nothing left is null too.
     */
    internal fun parse(text: String): List<Channel>? {
        val lines = text.removePrefix("﻿").lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.any { it.startsWith("#EXT-X-") }) return null
        val channels = ArrayList<Channel>()
        var info: String? = null
        for (line in lines) when {
            line.startsWith("#EXTINF") -> info = line
            line.startsWith("#") -> Unit // #EXTM3U, #EXTVLCOPT, comments
            else -> {
                if (line.startsWith("http://", true) || line.startsWith("https://", true)) channels += channel(info, line)
                info = null
            }
        }
        return channels.takeIf { it.isNotEmpty() }
    }

    private val attribute = Regex("""([\w-]+)="([^"]*)"""")

    /** `#EXTINF:-1 key="value" …,Display name`; the name follows the first comma outside quotes. */
    private fun channel(info: String?, url: String): Channel {
        var quoted = false
        val comma = info?.indexOfFirst { if (it == '"') quoted = !quoted; it == ',' && !quoted } ?: -1
        val attrs = info?.let { attribute.findAll(if (comma >= 0) it.substring(0, comma) else it).associate { m -> m.groupValues[1].lowercase() to m.groupValues[2].trim() } }.orEmpty()
        val name = info?.takeIf { comma >= 0 }?.substring(comma + 1)?.trim().orEmpty()
            .ifEmpty { attrs["tvg-name"].orEmpty() }
            .ifEmpty { url.substringBefore('?').trimEnd('/').substringAfterLast('/') }
        val logo = attrs["tvg-logo"]?.takeIf { it.startsWith("http://", true) || it.startsWith("https://", true) }
        return Channel(name.take(120), url, attrs["group-title"].orEmpty(), logo)
    }
}
