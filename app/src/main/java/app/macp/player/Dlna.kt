package app.macp.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.Executors

/** A TV, box or speaker on the Wi-Fi that plays what it's told to over UPnP/DLNA (a "media renderer"). */
data class DlnaDevice(val name: String, val controlUrl: String)

/**
 * DLNA casting, for TVs without Chromecast (most Samsung, LG, Sony and Hisense sets, older Mi TVs, set-top boxes):
 * renderers are found with SSDP and driven with UPnP AVTransport SOAP calls, and the TV fetches the file from
 * [CastServer], as a Chromecast does. [DlnaPlayer] wraps that as a Media3 player so the player screens work unchanged.
 *
 * SSDP is multicast, which many home routers drop between Wi-Fi clients (DropIt hit the same thing), so the search is
 * also sent unicast to every address on the /24; renderers answer either. Only answers from the LAN are used, and a
 * device's control URL must be on the same host as the device that answered.
 */
object Dlna {
    private const val SSDP_ADDRESS = "239.255.255.250"
    private const val SSDP_PORT = 1900
    private const val AV_TRANSPORT = "urn:schemas-upnp-org:service:AVTransport:1"
    private const val SEARCH_MS = 3_000L

    /** The renderers that answer within a few seconds, by name. Empty when the phone isn't on Wi-Fi or Ethernet. */
    suspend fun search(context: Context): List<DlnaDevice> = withContext(Dispatchers.IO) {
        val local = CastServer.lanAddress(context) ?: return@withContext emptyList()
        val locations = LinkedHashSet<String>()
        DatagramSocket(InetSocketAddress(local, 0)).use { socket ->
            socket.soTimeout = 300
            val prefix = local.hostAddress.orEmpty().substringBeforeLast('.')
            val targets = listOf(SSDP_ADDRESS) + (1..254).map { "$prefix.$it" }.filter { it != local.hostAddress }
            repeat(2) { // UDP may drop one
                for (target in targets) runCatching {
                    val host = if (target == SSDP_ADDRESS) "$SSDP_ADDRESS:$SSDP_PORT" else "$target:$SSDP_PORT"
                    val bytes = mSearch(host).toByteArray(Charsets.ISO_8859_1)
                    socket.send(DatagramPacket(bytes, bytes.size, InetAddress.getByName(target), SSDP_PORT))
                }
            }
            val deadline = SystemClock.elapsedRealtime() + SEARCH_MS
            val buffer = ByteArray(4096)
            while (SystemClock.elapsedRealtime() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (e: SocketTimeoutException) {
                    continue
                }
                val from = packet.address
                if (!(from.isSiteLocalAddress || from.isLinkLocalAddress)) continue
                val location = ssdpLocation(String(packet.data, 0, packet.length, Charsets.ISO_8859_1)) ?: continue
                if (runCatching { URL(location).host }.getOrNull() == from.hostAddress) locations += location
            }
        }
        coroutineScope { locations.map { async { runCatching { parseDescription(httpGet(it), it) }.getOrNull() } }.awaitAll() }
            .filterNotNull().distinctBy { it.controlUrl }.sortedBy { it.name.lowercase() }
    }

    internal fun mSearch(host: String) =
        "M-SEARCH * HTTP/1.1\r\nHOST: $host\r\nMAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n\r\n"

    /** The LOCATION header of an SSDP answer (the device description's URL), if it's an http URL. */
    internal fun ssdpLocation(response: String): String? =
        response.lineSequence().firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.takeIf { it.startsWith("http://", ignoreCase = true) }

    /**
     * The renderer described by [xml] (fetched from [location]): its friendly name and AVTransport control URL. Null
     * when it has no AVTransport service, or its control URL points at another host than [location].
     */
    internal fun parseDescription(xml: String, location: String): DlnaDevice? {
        val service = Regex("""<(?:\w+:)?service>(.*?)</(?:\w+:)?service>""", RegexOption.DOT_MATCHES_ALL).findAll(xml)
            .map { it.groupValues[1] }.firstOrNull { tag(it, "serviceType")?.contains(":AVTransport:") == true } ?: return null
        val control = tag(service, "controlURL") ?: return null
        val home = runCatching { URL(location) }.getOrNull() ?: return null
        val base = tag(xml, "URLBase")?.ifBlank { null }?.let { runCatching { URL(it) }.getOrNull() } ?: home
        val url = runCatching { URL(base, control) }.getOrNull() ?: return null
        if (url.protocol != "http" || url.host != home.host) return null
        val name = tag(xml, "friendlyName")?.take(80)?.ifBlank { null } ?: home.host
        return DlnaDevice(name, url.toString())
    }

    /** The text of the first <[name]> element (any namespace prefix), unescaped. */
    internal fun tag(xml: String, name: String): String? =
        Regex("""<(?:\w+:)?$name(?:\s[^>]*)?>(.*?)</(?:\w+:)?$name>""", RegexOption.DOT_MATCHES_ALL).find(xml)
            ?.groupValues?.get(1)?.trim()?.let(::xmlUnescape)

    /** Calls AVTransport [action] on [controlUrl] with [args] (XML elements after InstanceID); returns the reply. */
    internal fun soap(controlUrl: String, action: String, args: String = ""): String {
        val body = ("<?xml version=\"1.0\" encoding=\"utf-8\"?><s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
            "s:encodingStyle=\"http://schemas.xmlsoap.org/soap/encoding/\"><s:Body><u:$action xmlns:u=\"$AV_TRANSPORT\">" +
            "<InstanceID>0</InstanceID>$args</u:$action></s:Body></s:Envelope>").toByteArray()
        val c = URL(controlUrl).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 3_000
            c.readTimeout = 6_000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            c.setRequestProperty("SOAPACTION", "\"$AV_TRANSPORT#$action\"")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            val ok = c.responseCode in 200..299
            val reply = (if (ok) c.inputStream else c.errorStream)?.use { it.readCapped() }.orEmpty()
            if (!ok) throw IOException(tag(reply, "errorDescription") ?: "The TV refused $action (HTTP ${c.responseCode})")
            return reply
        } finally {
            c.disconnect()
        }
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 3_000
            c.readTimeout = 4_000
            c.instanceFollowRedirects = false // stay on the device that answered
            if (c.responseCode !in 200..299) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { it.readCapped() }
        } finally {
            c.disconnect()
        }
    }

    /** At most 256 KB as UTF-8: descriptions and SOAP replies are a few KB; anything bigger isn't one. */
    private fun InputStream.readCapped(): String {
        val bytes = readNBytesCompat(256 * 1024)
        return String(bytes, Charsets.UTF_8)
    }

    private fun InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buffer, 0, minOf(buffer.size, max - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    /** DIDL-Lite metadata for SetAVTransportURI: many TVs (Samsung especially) refuse a URI without it. */
    internal fun didl(title: String, url: String, mime: String): String {
        val upnpClass = if (mime.startsWith("audio/")) "object.item.audioItem.musicTrack" else "object.item.videoItem"
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\" " +
            "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\"><item id=\"0\" parentID=\"-1\" restricted=\"1\">" +
            "<dc:title>${xmlEscape(title)}</dc:title><upnp:class>$upnpClass</upnp:class>" +
            "<res protocolInfo=\"http-get:*:$mime:${CastServer.DLNA_FEATURES}\">${xmlEscape(url)}</res></item></DIDL-Lite>"
    }

    /** "H:MM:SS(.fff)" → ms; null for "NOT_IMPLEMENTED", blank or anything else. */
    internal fun parseClock(text: String?): Long? {
        val (h, m, s, frac) = Regex("""(\d+):(\d{1,2}):(\d{1,2})(?:\.(\d+))?""").matchEntire(text?.trim().orEmpty())?.destructured ?: return null
        val ms = frac.take(3).padEnd(3, '0').toLongOrNull() ?: 0
        return ((h.toLong() * 60 + m.toLong()) * 60 + s.toLong()) * 1000 + ms
    }

    /** ms → "H:MM:SS", the Seek target format. */
    internal fun formatClock(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60)
    }

    internal fun xmlEscape(text: String) =
        text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    internal fun xmlUnescape(text: String) =
        text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
}

/**
 * Plays the session's queue on a DLNA [device]: Media3's player interface over AVTransport, so play/pause, seeking,
 * next/previous and the queue work from the player screens, notification and lock screen as they do on the phone.
 * The TV is asked where it is every second; it plays the next item itself when one ends near its end. [release]
 * stops the TV. Calls to the TV run one at a time off the main thread, in the order they were made.
 * tails: no subtitles or volume on the TV yet (UPnP has no common subtitle field; RenderingControl would add volume).
 */
@OptIn(UnstableApi::class)
internal class DlnaPlayer(
    private val context: Context,
    val device: DlnaDevice,
    items: List<MediaItem>,
    startIndex: Int,
    startPositionMs: Long,
) : SimpleBasePlayer(Looper.getMainLooper()) {
    private class Entry(val item: MediaItem) {
        val uid = Any() // Media3 tells queue entries apart by uid; the same file may be queued twice
    }

    private val queue = items.map(::Entry).toMutableList()
    private var index = startIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    private var playWhenReady = true
    private var playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
    private var playbackState = Player.STATE_BUFFERING
    private var position: PositionSupplier = PositionSupplier.getConstant(startPositionMs)
    private var durationMs = C.TIME_UNSET
    private var error: PlaybackException? = null
    private var pendingSeekMs: Long? = null // a start position, sent once the TV is playing (many refuse a Seek before)
    private var started = false // the TV has played the current item, so STOPPED now means it ended or was stopped
    private var lastPositionMs = startPositionMs
    private var loadedAt = 0L
    private var quietUntil = 0L // the TV's answers lag a command: don't let a stale one undo it
    private var failures = 0
    private var loadId = 0 // answers for an item since replaced are dropped
    private var polling = false
    private var released = false
    private val calls = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            ask()
            main.postDelayed(this, 1_000)
        }
    }

    private val commands = Player.Commands.Builder().addAll(
        Player.COMMAND_PLAY_PAUSE, Player.COMMAND_PREPARE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
        Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
        Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
        Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS,
        Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_TIMELINE, Player.COMMAND_GET_METADATA,
    ).build()

    // After every property above: load() reads the state, which needs [commands].
    init {
        if (queue.isNotEmpty()) load(index, startPositionMs)
        main.postDelayed(poll, 1_000)
    }

    override fun getState(): State {
        val playlist = queue.mapIndexed { i, e ->
            MediaItemData.Builder(e.uid).setMediaItem(e.item).setIsSeekable(true)
                .setDurationUs(if (i == index && durationMs > 0) durationMs * 1000 else C.TIME_UNSET).build()
        }
        return State.Builder()
            .setAvailableCommands(commands)
            .setPlaylist(playlist)
            .setCurrentMediaItemIndex(if (queue.isEmpty()) C.INDEX_UNSET else index)
            .setPlayWhenReady(playWhenReady, playWhenReadyReason)
            .setPlaybackState(if (queue.isEmpty()) Player.STATE_IDLE else playbackState)
            .setContentPositionMs(position)
            .setPlayerError(error)
            .setDeviceInfo(DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE).build())
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        this.playWhenReady = playWhenReady
        playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST
        if (playWhenReady && playbackState == Player.STATE_ENDED) {
            load(index, 0)
        } else {
            setPosition(position.get(), moving = playWhenReady && playbackState == Player.STATE_READY)
            quiet()
            call(if (playWhenReady) "Play" else "Pause", if (playWhenReady) "<Speed>1</Speed>" else "")
        }
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        // "Retry" after an error, or play again after a stop.
        if ((error != null || playbackState == Player.STATE_IDLE) && queue.isNotEmpty()) load(index, lastPositionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        call("Stop")
        playbackState = Player.STATE_IDLE
        setPosition(position.get(), moving = false)
        started = false
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        released = true
        main.removeCallbacks(poll)
        call("Stop")
        calls.shutdown()
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val ms = if (positionMs == C.TIME_UNSET) 0 else positionMs.coerceAtLeast(0)
        if (mediaItemIndex != index || !started || playbackState == Player.STATE_ENDED) {
            if (mediaItemIndex in queue.indices) load(mediaItemIndex, ms)
        } else {
            quiet()
            setPosition(ms, moving = playWhenReady && playbackState == Player.STATE_READY)
            call("Seek", "<Unit>REL_TIME</Unit><Target>${Dlna.formatClock(ms)}</Target>")
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetMediaItems(mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        queue.clear()
        queue += mediaItems.map(::Entry)
        if (queue.isEmpty()) handleStop()
        else load(if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, queue.size - 1), if (startPositionMs == C.TIME_UNSET) 0 else startPositionMs)
        return Futures.immediateVoidFuture()
    }

    override fun handleAddMediaItems(index: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        val wasEmpty = queue.isEmpty()
        val at = index.coerceIn(0, queue.size)
        queue.addAll(at, mediaItems.map(::Entry))
        if (wasEmpty) load(0, 0) else if (at <= this.index) this.index += mediaItems.size
        return Futures.immediateVoidFuture()
    }

    override fun handleRemoveMediaItems(fromIndex: Int, toIndex: Int): ListenableFuture<*> {
        val removingCurrent = index in fromIndex until toIndex
        repeat(toIndex - fromIndex) { queue.removeAt(fromIndex) }
        when {
            queue.isEmpty() -> { index = 0; handleStop() }
            removingCurrent -> load(fromIndex.coerceAtMost(queue.size - 1), 0)
            index >= toIndex -> index -= toIndex - fromIndex
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleMoveMediaItems(fromIndex: Int, toIndex: Int, newIndex: Int): ListenableFuture<*> {
        val current = queue.getOrNull(index)
        val moved = queue.subList(fromIndex, toIndex).toList()
        repeat(toIndex - fromIndex) { queue.removeAt(fromIndex) }
        queue.addAll(newIndex.coerceAtMost(queue.size), moved)
        index = queue.indexOf(current).coerceAtLeast(0)
        return Futures.immediateVoidFuture()
    }

    override fun handleReplaceMediaItems(fromIndex: Int, toIndex: Int, mediaItems: MutableList<MediaItem>): ListenableFuture<*> {
        val oldUri = queue.getOrNull(index)?.item?.localConfiguration?.uri
        val replacingCurrent = index in fromIndex until toIndex
        repeat(toIndex - fromIndex) { queue.removeAt(fromIndex) }
        queue.addAll(fromIndex, mediaItems.map(::Entry))
        when {
            queue.isEmpty() -> { index = 0; handleStop() }
            // The player rebuilds an item to add a subtitle: same file, so the TV carries on.
            replacingCurrent && index < fromIndex + mediaItems.size && queue[index].item.localConfiguration?.uri == oldUri -> {}
            replacingCurrent -> load(index.coerceAtMost(queue.size - 1), 0)
            index >= toIndex -> index += mediaItems.size - (toIndex - fromIndex)
        }
        return Futures.immediateVoidFuture()
    }

    /** Hands item [i] to the TV and starts it (at [startMs] once it plays). */
    private fun load(i: Int, startMs: Long) {
        index = i
        loadId++
        started = false
        durationMs = C.TIME_UNSET
        error = null
        failures = 0
        playbackState = Player.STATE_BUFFERING
        setPosition(startMs, moving = false)
        pendingSeekMs = startMs.takeIf { it > 1_000 }
        loadedAt = SystemClock.elapsedRealtime()
        quiet()
        val item = queue[i].item
        val play = playWhenReady
        val id = loadId
        calls.execute {
            val failure = runCatching {
                val mime = castMimeOf(item)
                val uri = item.localConfiguration?.uri ?: error("Nothing to play")
                // tails: https links go to the TV as they are; an old TV without current TLS can't open them. Routing
                // them through CastServer would fix that at the cost of the phone relaying the stream.
                val url = if (uri.scheme?.lowercase() in setOf("http", "https")) uri.toString()
                else CastServer.urlFor(context, uri, mime) ?: error("The phone isn't on Wi-Fi")
                runCatching { Dlna.soap(device.controlUrl, "Stop") } // some TVs won't take a new file while playing
                val title = item.mediaMetadata.title?.toString() ?: uri.lastPathSegment.orEmpty()
                Dlna.soap(
                    device.controlUrl, "SetAVTransportURI",
                    "<CurrentURI>${Dlna.xmlEscape(url)}</CurrentURI><CurrentURIMetaData>${Dlna.xmlEscape(Dlna.didl(title, url, mime))}</CurrentURIMetaData>",
                )
                if (play) Dlna.soap(device.controlUrl, "Play", "<Speed>1</Speed>")
            }.exceptionOrNull()
            if (failure != null) main.post {
                if (id == loadId && !released) fail("${device.name} couldn't play this: ${failure.message}", failure)
            }
        }
        invalidateState()
    }

    /** One status check: transport state, then position and length. */
    private fun ask() {
        if (released || polling || queue.isEmpty() || playbackState == Player.STATE_IDLE) return
        polling = true
        val id = loadId
        calls.execute {
            val answer = runCatching {
                val transport = Dlna.tag(Dlna.soap(device.controlUrl, "GetTransportInfo"), "CurrentTransportState").orEmpty()
                val info = Dlna.soap(device.controlUrl, "GetPositionInfo")
                Triple(transport, Dlna.parseClock(Dlna.tag(info, "RelTime")), Dlna.parseClock(Dlna.tag(info, "TrackDuration")))
            }
            main.post {
                polling = false
                if (!released && id == loadId) onAnswer(answer)
            }
        }
    }

    private fun onAnswer(answer: Result<Triple<String, Long?, Long?>>) {
        val (transport, at, length) = answer.getOrElse {
            if (++failures >= 5) fail("Lost the connection to ${device.name}", it)
            return
        }
        failures = 0
        length?.takeIf { it > 0 }?.let { durationMs = it }
        val settled = SystemClock.elapsedRealtime() >= quietUntil
        when (transport) {
            "PLAYING", "PAUSED_PLAYBACK" -> {
                started = true
                playbackState = Player.STATE_READY
                pendingSeekMs?.let {
                    pendingSeekMs = null
                    quiet()
                    call("Seek", "<Unit>REL_TIME</Unit><Target>${Dlna.formatClock(it)}</Target>")
                    setPosition(it, moving = transport == "PLAYING")
                    invalidateState()
                    return
                }
                // Paused or resumed with the TV's own remote.
                val tvPlaying = transport == "PLAYING"
                if (settled && tvPlaying != playWhenReady) {
                    playWhenReady = tvPlaying
                    playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
                }
                if (settled && at != null) setPosition(at, moving = tvPlaying)
            }
            "STOPPED", "NO_MEDIA_PRESENT" -> if (started && settled) {
                started = false
                val atEnd = durationMs > 0 && lastPositionMs >= durationMs - 4_000
                when {
                    atEnd && index + 1 < queue.size -> return load(index + 1, 0)
                    atEnd -> playbackState = Player.STATE_ENDED
                    else -> { // stopped from the TV
                        playWhenReady = false
                        playWhenReadyReason = Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE
                    }
                }
                setPosition(lastPositionMs, moving = false)
            } else if (!started && SystemClock.elapsedRealtime() - loadedAt > 20_000) {
                fail("${device.name} didn't start playing. It may not support this file's format.", null)
                return
            }
        }
        invalidateState()
    }

    private fun setPosition(ms: Long, moving: Boolean) {
        lastPositionMs = ms
        position = if (moving) PositionSupplier.getExtrapolating(ms, 1f) else PositionSupplier.getConstant(ms)
    }

    private fun quiet() {
        quietUntil = SystemClock.elapsedRealtime() + 3_000
    }

    private fun fail(message: String, cause: Throwable?) {
        error = PlaybackException(message, cause, PlaybackException.ERROR_CODE_REMOTE_ERROR)
        playbackState = Player.STATE_IDLE
        invalidateState()
    }

    /** Fire-and-forget: a TV that refuses a Seek or Pause just keeps going, and the next status check shows it. */
    private fun call(action: String, args: String = "") {
        if (calls.isShutdown) return
        calls.execute { runCatching { Dlna.soap(device.controlUrl, action, args) } }
    }
}
