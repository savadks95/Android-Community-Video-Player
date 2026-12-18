package app.macp.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.cast.Cast
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.common.AudioAttributes
import androidx.media3.common.DeviceInfo
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import app.macp.MainActivity
import app.macp.Telegram
import app.macp.data.Settings
import app.macp.data.Store
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Owns the one ExoPlayer, so playback survives the player screen (music in the background, PiP).
 * [PlayerActivity] drives it through a MediaController; Android Auto also browses the music through it ([CarLibrary]).
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private var car: CarLibrary? = null
    private var castPlayer: Player? = null // the phone's player (Chromecast-aware); the session's player unless on a DLNA TV

    companion object {
        /** True while the service is alive, so the UI's mini player connects only to a player that exists. */
        @Volatile var running = false

        // Set by the live service so the player screen can toggle silence-skipping on the real ExoPlayer
        // (the UI only holds a MediaController, which can't). Cleared in onDestroy, so no leak.
        @Volatile private var applySkipSilence: ((Boolean) -> Unit)? = null
        fun setSkipSilence(on: Boolean) { Settings.skipSilence = on; applySkipSilence?.invoke(on) }

        // The ExoPlayer knows the video's frame rate (the UI's MediaController doesn't); the player screen
        // reads it to switch the display to that rate. Cleared in onDestroy, so no leak.
        @Volatile private var frameRateOf: (() -> Float)? = null
        /** The playing video's frame rate in fps, or 0 when unknown. */
        fun videoFrameRate(): Float = frameRateOf?.invoke()?.takeIf { it > 0f } ?: 0f

        // Likewise the file's tags: they don't cross to a MediaController. Cleared in onDestroy, so no leak.
        @Volatile private var tagsOf: (() -> List<Metadata.Entry>)? = null
        /** The playing track's tags (ID3 frames, Vorbis comments, MP4 atoms), for embedded lyrics. Main thread. */
        fun currentTags(): List<Metadata.Entry> = tagsOf?.invoke().orEmpty()

        /** The DLNA TV playing now, or null while playback is on the phone or a Chromecast. */
        val dlnaDevice = MutableStateFlow<DlnaDevice?>(null)

        // Set by the live service; the player screens hold only a MediaController, which can't swap the session's
        // player. Cleared in onDestroy, so no leak.
        @Volatile private var switchDlna: ((DlnaDevice?) -> Unit)? = null
        /** Moves what's playing to the DLNA TV [device], or back to the phone with null. Main thread. */
        fun playOnDlna(device: DlnaDevice?) { switchDlna?.invoke(device) }
    }

    override fun onCreate() {
        super.onCreate()
        running = true
        Telegram.start(this)
        Store.init(this)
        Settings.init(this)

        val renderers = object : DefaultRenderersFactory(this) {
            // The equalizer runs in the sink both the phone's decoders and FFmpeg play through.
            override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParameters: Boolean): AudioSink =
                DefaultAudioSink.Builder(context)
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParameters)
                    .setAudioProcessors(arrayOf(EqualizerProcessor()))
                    .build()

            // Video: the phone's decoders first, dav1d (AV1) only when the phone has none for the file. Always, since
            // "Prefer FFmpeg" is about audio and must not swap a phone's hardware AV1 decoder for software.
            override fun buildVideoRenderers(
                context: Context, extensionRendererMode: Int, mediaCodecSelector: MediaCodecSelector, enableDecoderFallback: Boolean,
                eventHandler: Handler, eventListener: VideoRendererEventListener, allowedVideoJoiningTimeMs: Long, out: ArrayList<Renderer>,
            ) = super.buildVideoRenderers(
                context, EXTENSION_RENDERER_MODE_ON, mediaCodecSelector, enableDecoderFallback,
                eventHandler, eventListener, allowedVideoJoiningTimeMs, out,
            )
        }
            // Phone decoders first, FFmpeg (AC3/E-AC3) when the phone can't; "prefer" flips the order (audio only).
            .setExtensionRendererMode(
                if (Settings.preferFfmpeg) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
            )
            .setEnableDecoderFallback(true)

        // Big buffer: up to 15 minutes ahead, capped at a quarter of the app's heap.
        // Network files also get a full disk read-ahead (StreamCache); Telegram files are downloaded whole by TDLib.
        val bufferBytes = (Runtime.getRuntime().maxMemory() / 4).coerceIn(32L shl 20, 256L shl 20).toInt()
        val loadControl = PlayableFirstLoadControl(
            DefaultLoadControl.Builder()
                .setBufferDurationsMs(30_000, 15 * 60_000, 2_000, 4_000)
                .setTargetBufferBytes(bufferBytes)
                .setPrioritizeTimeOverSizeThresholds(false)
                .build(),
            // Past the target only while almost nothing can play: up to half the heap.
            ceilingBytes = maxOf(bufferBytes.toLong(), Runtime.getRuntime().maxMemory() / 2),
            startUs = 2_000_000,
            restartUs = 4_000_000,
        )

        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(DefaultMediaSourceFactory(RoutingDataSource.Factory(this), CuelessMatroskaExtractor.Factory()))
            .setLoadControl(loadControl)
            .setAudioAttributes(AudioAttributes.DEFAULT, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .setPauseAtEndOfMediaItems(!Settings.autoPlayNext)
            .build()
        player.skipSilenceEnabled = Settings.skipSilence
        applySkipSilence = { player.skipSilenceEnabled = it }
        frameRateOf = { player.videoFormat?.frameRate ?: 0f }
        tagsOf = {
            player.currentTracks.groups.flatMap { g -> (0 until g.length).mapNotNull { g.getTrackFormat(it).metadata } }
                .flatMap { m -> (0 until m.length()).map { m[it] } }
        }
        // Start every file in the languages picked last time (the track list in the player remembers them).
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().apply {
            Settings.preferredAudioLanguage.ifEmpty { null }?.let { setPreferredAudioLanguage(it) }
            Settings.preferredSubtitleLanguage.ifEmpty { null }?.let { setPreferredTextLanguage(it) }
            // A subtitle the viewer loaded, found online or had cached usually has no language tag. With a preferred
            // subtitle language also set, the selector would otherwise skip the undetermined track and show nothing,
            // even though it's flagged default. Keep those tracks eligible so a deliberately loaded sub still appears.
            setSelectUndeterminedTextLanguage(true)
        }.build()
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) = AudioFx.attach(audioSessionId)

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                val uri = mediaItem?.localConfiguration?.uri
                if (uri != null && mediaItem?.isRadio() != true && uri.scheme?.lowercase() in setOf("http", "https")) StreamCache.readAhead(this@PlaybackService, uri)
                else StreamCache.cancel()
            }
        })
        AudioFx.attach(player.audioSessionId)

        // Casting: the session's player moves playback (queue, position) between this ExoPlayer and a Chromecast.
        Cast.getSingletonInstance(this).initialize()
        val remote = RemoteCastPlayer.Builder(this)
            .setMediaItemConverter(CastItemConverter(this))
            .setTrackSelector(CastTracks())
            .setSeekBackIncrementMs(10_000)
            .setSeekForwardIncrementMs(10_000)
            .build()
        val castPlayer = CastPlayer.Builder(this).setLocalPlayer(player).setRemotePlayer(remote).build()
        castPlayer.addListener(object : Player.Listener {
            // The file server only lives while the TV plays from it.
            override fun onDeviceInfoChanged(deviceInfo: DeviceInfo) {
                if (deviceInfo.playbackType == DeviceInfo.PLAYBACK_TYPE_LOCAL) CastServer.stop()
            }
        })

        // tails: the notification reopens the app's home, not the exact track; pass the item along if wanted.
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val library = CarLibrary(this)
        session = MediaLibrarySession.Builder(this, castPlayer, library).setSessionActivity(openApp).build()
        car = library
        this.castPlayer = castPlayer
        switchDlna = ::switchDlna
    }

    /**
     * DLNA: the session's player becomes a [DlnaPlayer] with the queue and position, so every controller (player
     * screen, notification, lock screen) drives the TV; null hands the queue and the TV's position back to the phone,
     * paused. The phone's player is paused meanwhile, not released, so its decoders and equalizer stay set up.
     */
    private fun switchDlna(device: DlnaDevice?) {
        val s = session ?: return
        val phone = castPlayer ?: return
        val from = s.player
        val items = (0 until from.mediaItemCount).map(from::getMediaItemAt)
        val index = from.currentMediaItemIndex
        val position = from.currentPosition
        if (device == null) {
            if (from !is DlnaPlayer) return
            s.player = phone
            from.release()
            CastServer.stop()
            dlnaDevice.value = null
            if (items.isNotEmpty()) {
                phone.setMediaItems(items, index, position)
                phone.playWhenReady = false
                phone.prepare()
            }
            return
        }
        if (items.isEmpty()) return
        if (from is DlnaPlayer) from.release() else phone.pause()
        s.player = DlnaPlayer(this, device, items, index, position)
        dlnaDevice.value = device
    }

    // The service is exported so media controllers can bind, but not every installed app may read what's playing
    // (titles from private Telegram chats) or drive it. Allowed: this app (player screen, notification) and trusted
    // controllers — system apps, or apps granted MEDIA_CONTENT_CONTROL or notification access (Android Auto, Wear).
    // The lock screen, shade and Bluetooth use the platform session, which this doesn't affect. Browsing the music
    // ([CarLibrary]) is behind the same check.
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        session.takeIf { controllerInfo.packageName == packageName || controllerInfo.isTrusted }

    // Swiping the app away stops a paused/finished player instead of leaving a dead notification.
    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        running = false
        applySkipSilence = null
        frameRateOf = null
        tagsOf = null
        switchDlna = null
        dlnaDevice.value = null
        StreamCache.cancel()
        car?.release()
        car = null
        AudioFx.release()
        CastServer.stop()
        session?.run {
            if (player is DlnaPlayer) player.release() // stops the TV
            castPlayer?.release() // the CastPlayer releases the ExoPlayer too
            release()
        }
        session = null
        castPlayer = null
        super.onDestroy()
    }
}

/** A live internet radio station (Music → Radio): endless, so never read ahead to disk, resumed or kept in history. */
internal fun MediaItem.isRadio() = mediaMetadata.mediaType == MediaMetadata.MEDIA_TYPE_RADIO_STATION
