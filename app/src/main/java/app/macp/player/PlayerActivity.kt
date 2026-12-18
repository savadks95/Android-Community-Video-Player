package app.macp.player

import android.app.PictureInPictureParams
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.cast.Cast
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceInputStream
import androidx.media3.datasource.DataSpec
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import app.macp.Telegram
import app.macp.data.Chapter
import app.macp.data.Jellyfin
import app.macp.data.Library
import app.macp.data.MediaItem
import app.macp.data.MediaKind
import app.macp.data.MediaLibrary
import app.macp.data.Ref
import app.macp.data.Settings
import app.macp.data.Storage
import app.macp.data.Store
import app.macp.data.playableKind
import app.macp.data.unsupportedFormat
import app.macp.local.LocalMedia
import app.macp.local.Locker
import app.macp.local.NetworkDrive
import app.macp.local.NetworkDrives
import app.macp.ui.Cinema
import app.macp.ui.enableCinemaEdgeToEdge
import app.macp.ui.CinemaTheme
import app.macp.ui.GradientPlaceholder
import app.macp.ui.LocalThumb
import app.macp.ui.TdImage
import app.macp.ui.VideoAdBox
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt
import android.provider.Settings as SystemSettings
import androidx.media3.common.MediaItem as ExoItem

/**
 * Full-screen player for anything: a Telegram message, local files (with the rest of the folder as
 * a playlist), network links, or files other apps open with MACP. Playback runs in
 * [PlaybackService]; this screen draws the video and [PlayerOverlay]'s controls.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity(), PlayerHost {
    private var telegramRef: Ref? = null
    private lateinit var controllerFuture: ListenableFuture<MediaController>
    private var player by mutableStateOf<Player?>(null)
    private var telegramItem by mutableStateOf<MediaItem?>(null)
    private var audioOnly by mutableStateOf(false)
    private var inPip by mutableStateOf(false)
    /** The system allows cross-window blur now (Android 12+; battery saver and some phones turn it off). */
    private var blurAllowed by mutableStateOf(false)
    private val blurListener = java.util.function.Consumer<Boolean> { blurAllowed = it }
    /** The window shows the blurred wallpaper ([showWallpaper]); its original pixel format, to restore. */
    private var wallpaperShown = false
    private var opaqueFormat = PixelFormat.OPAQUE
    private var error by mutableStateOf<String?>(null)
    private var currentTitle by mutableStateOf("")
    private var currentSubtitle by mutableStateOf("")
    private var currentUri by mutableStateOf<String?>(null)
    /** Intro/recap ranges of the current item (Jellyfin), for the Skip button. */
    private var skipRanges by mutableStateOf<List<Pair<String, LongRange>>>(emptyList())
    /** Chapters of the current item (Jellyfin), for the seek bar and the chapter list. */
    private var chapterMarks by mutableStateOf<List<Chapter>>(emptyList())
    /** Length of the current Jellyfin item per the server, for a transcode whose stream doesn't say. */
    private var itemRunTimeMs = 0L
    /** The current Jellyfin file when this phone couldn't decode it and the server is converting it. */
    private var transcode: Transcode? = null
    /** A seek during a transcode waits for the drag to settle, so it starts one new encode, not dozens. */
    private var transcodeSeek: Job? = null
    private var transcodeSeekTo: Long? = null
    /** The Jellyfin item this device last told the server it's playing, and where it was at the last tick. */
    private var jellyfinPlay: JellyfinPlay? = null
    private var jellyfinPositionMs = 0L
    /** Seek preview pictures of the current Jellyfin item, when its server made them. */
    private var seekThumbsState by mutableStateOf<SeekThumbs?>(null)
    private var skipRangesFor: String? = null
    private var subtitleDelayState by mutableStateOf(0L)
    /** The current item's subtitle files before any timing shift, so shifts don't add up. */
    private val unshiftedSubs = HashMap<String, List<ExoItem.SubtitleConfiguration>>()
    private var resizeModeState by mutableIntStateOf(AspectRatioFrameLayout.RESIZE_MODE_FIT)
    private var subtitleScaleState by mutableFloatStateOf(0.0533f)
    private var subtitleStyleState by mutableIntStateOf(0) // bumps on colour/box/edge change, to re-apply the caption style
    private var downloadedState by mutableStateOf<Float?>(null)
    /** The Telegram message now playing (a chat's video, or a Telegram file in the Library), for Telegram's video ads. */
    private var adRef by mutableStateOf<Ref?>(null)
    private var playingState by mutableStateOf(false)
    private var rotation = Rotation.AUTO
    private var brightness = -1f
    private var volume = -1f
    private val audio by lazy { getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    /** Media ids already looked up on OpenSubtitles while this screen is open. */
    private val subtitleLookups = mutableSetOf<String>()
    /** A subtitle the viewer just loaded/found: select it (not just make it eligible) once the player re-reads tracks. */
    private var pendingSubtitleSelect = false
    /** The mediaId playing now, to tell a real video change from rebuilding the same item to load/retime a subtitle. */
    private var currentMediaId: String? = null
    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(::addSubtitle) }

    private enum class Rotation(val label: String) { AUTO("Auto rotate"), LANDSCAPE("Landscape"), PORTRAIT("Portrait"), SENSOR("Follow phone") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableCinemaEdgeToEdge()
        Telegram.start(this)
        Store.init(this)
        Settings.init(this)
        Cinema.loadSaved()
        dropForeignExtras(intent)
        Cast.getSingletonInstance(this).initialize() // before the Cast button composes
        subtitleScaleState = Settings.subtitleScale
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        opaqueFormat = window.attributes.format
        if (Build.VERSION.SDK_INT >= 31) {
            blurAllowed = windowManager.isCrossWindowBlurEnabled
            windowManager.addCrossWindowBlurEnabledListener(blurListener)
        }
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        setContent { CinemaTheme { PlayerScreen() } }

        // Start the Telegram file downloading while the player service connects.
        val warmChat = intent.getLongExtra(EXTRA_CHAT, 0)
        if (savedInstanceState == null && warmChat != 0L) {
            lifecycleScope.launch { warmTelegram(warmChat, intent.getLongExtra(EXTRA_MESSAGE, 0)) }
        }

        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        controllerFuture = MediaController.Builder(this, token).buildAsync()
        controllerFuture.addListener({
            val controller = runCatching { controllerFuture.get() }.getOrElse {
                error = "Couldn't start the player."
                return@addListener
            }
            controller.addListener(listener)
            player = controller
            if (savedInstanceState == null && !intent.getBooleanExtra(EXTRA_OPEN_ONLY, false)) lifecycleScope.launch { load(controller) } else syncFromPlayer(controller)
        }, ContextCompat.getMainExecutor(this))

        lifecycleScope.launch {
            var tick = 0
            while (isActive) {
                delay(1_000)
                downloadedState = downloaded()
                trackJellyfinPosition()
                if (tick % 10 == 0) reportJellyfin(Jellyfin.PlayEvent.PROGRESS)
                if (++tick % 15 == 0 && player?.isPlaying == true) saveProgress() // crash/kill-safe checkpoint
            }
        }
    }

    /** Playing on a Chromecast: the phone is only the remote, so leaving the screen mustn't pause or stop it. */
    private val casting get() = player?.deviceInfo?.playbackType == DeviceInfo.PLAYBACK_TYPE_REMOTE

    private val listener = object : Player.Listener {
        override fun onPlayerError(e: PlaybackException) {
            // A live stream stalled past the window the server still holds: rejoin at the live edge (Media3's advice).
            if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player?.run { seekToDefaultPosition(); prepare() }
                return
            }
            if (!transcodeAfterError(e)) error = describe(e)
        }

        // Play after an error re-prepares the player and clears its error: the message goes with it.
        override fun onPlayerErrorChanged(e: PlaybackException?) {
            if (e == null) error = null
        }

        override fun onMediaItemTransition(mediaItem: ExoItem?, reason: Int) {
            error = null
            // Only a real change of video clears the subtitle shift; rebuilding the same item (to load or re-time a
            // sub) keeps the same mediaId and must keep it.
            if (mediaItem?.mediaId != currentMediaId) {
                subtitleDelayState = 0
                currentMediaId = mediaItem?.mediaId
            }
            player?.let(::syncFromPlayer)
            applyFrameRate()
        }

        override fun onTracksChanged(tracks: Tracks) {
            if (tracks.isEmpty) return
            audioOnly = !tracks.containsType(C.TRACK_TYPE_VIDEO)
            transcodeIfUndecodable(tracks)
            if (pendingSubtitleSelect) selectLoadedSubtitle(tracks)
            reattachCachedSubtitle(tracks)
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            applyRotation()
            applyFrameRate() // the video's frame rate is known once it starts decoding
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            playingState = isPlaying
            reportJellyfin(Jellyfin.PlayEvent.PROGRESS) // paused / playing shows on the server at once
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            // Played to the end: record it as finished (position = duration) so it drops out of Continue watching.
            if (playbackState == Player.STATE_ENDED) {
                saveProgress()
                reportJellyfin(Jellyfin.PlayEvent.STOPPED)
            }
        }
    }

    private fun describe(e: PlaybackException): String = when (e.errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> "The server refused this link (${e.cause?.message?.substringAfter("code: ", "")?.ifEmpty { null } ?: "HTTP error"})."
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
            "Can't reach the server. Check your connection and try again."
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "The file isn't there any more."
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION -> "MACP isn't allowed to read this file."
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ->
            // tails: by file name, so content:// and Telegram links (no extension) get the general message.
            unsupportedFormat(player?.currentMediaItem?.localConfiguration?.uri?.lastPathSegment)
                ?: "This file format isn't supported, or the file is damaged."
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ->
            "This phone can't decode this file's video or audio."
        // Name the underlying reason (e.g. "HTTP 401") rather than only Media3's error code.
        else -> "Can't play this file: ${generateSequence(e as Throwable) { it.cause }.last().message ?: e.errorCodeName}"
    }

    /** Builds the playlist from the intent and starts it, resuming where it was left. */
    private suspend fun load(controller: Player) {
        val chat = intent.getLongExtra(EXTRA_CHAT, 0)
        if (chat != 0L) return loadTelegram(controller, Ref(chat, intent.getLongExtra(EXTRA_MESSAGE, 0)))

        val uris = intent.getStringArrayListExtra(EXTRA_URIS) ?: intent.data?.let { arrayListOf(it.toString()) }
        if (uris.isNullOrEmpty()) {
            error = "Nothing to play."
            return
        }
        val titles = intent.getStringArrayListExtra(EXTRA_TITLES)
        val index = intent.getIntExtra(EXTRA_INDEX, 0).coerceIn(0, uris.lastIndex)
        // Off the main thread: it reads folders for subtitles, and a long folder playlist froze the screen (ANR).
        val folderSubs = HashMap<String, List<File>>() // each folder listed once, not once per video
        val built = withContext(Dispatchers.IO) { uris.mapIndexed { i, u -> buildItem(u, titles?.getOrNull(i), folderSubs, withServerSubs = i == index) } }
        val live = intent.getBooleanExtra(EXTRA_LIVE, false)
        val items = if (!live) built else built.map {
            it.buildUpon().setMediaMetadata(it.mediaMetadata.buildUpon().setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()).build()
        }
        val start = if (Settings.resume && !live) Store.history(uris[index])?.takeIf { it.positionMs > 5_000 && it.fraction < 0.95f }?.positionMs ?: 0L else 0L
        audioOnly = playableKind(null, Uri.parse(uris[index]).lastPathSegment) == MediaKind.AUDIO
        // Register a link for disk read-ahead before the player's first request (the service also does it on track changes).
        // A radio stream never ends, so it can't be downloaded ahead: it plays straight from HTTP.
        if (live) StreamCache.cancel()
        else Uri.parse(uris[index]).takeIf { it.scheme == "http" || it.scheme == "https" }?.let { StreamCache.readAhead(this, it) }
        controller.setMediaItems(items, index, start)
        controller.prepare()
        controller.play()
        syncFromPlayer(controller)
        // The rest of a Jellyfin queue gets the server's subtitle files in the background, well before each one plays.
        lifecycleScope.launch {
            items.forEachIndexed { i, item ->
                if (i == index || Jellyfin.itemId(item.mediaId) == null) return@forEachIndexed
                val subs = serverSubtitles(item.mediaId).ifEmpty { return@forEachIndexed }
                // Still the same queue, and not the one playing (its source is already built).
                if (i >= controller.mediaItemCount || controller.getMediaItemAt(i).mediaId != item.mediaId || i == controller.currentMediaItemIndex) return@forEachIndexed
                controller.replaceMediaItem(i, item.buildUpon().setSubtitleConfigurations(item.localConfiguration?.subtitleConfigurations.orEmpty() + subs).build())
            }
        }
    }

    /** The subtitle files the Jellyfin server keeps beside a video's file; its stream carries only those inside the file. */
    private suspend fun serverSubtitles(uriString: String): List<ExoItem.SubtitleConfiguration> {
        val id = Jellyfin.itemId(uriString) ?: return emptyList()
        return Jellyfin.playback(id)?.subtitles.orEmpty().mapNotNull { sub ->
            val url = Jellyfin.subtitleUrl(id, sub) ?: return@mapNotNull null
            val mime = subtitleMime(url) ?: return@mapNotNull null
            ExoItem.SubtitleConfiguration.Builder(Uri.parse(url)).setMimeType(mime).setLabel(sub.title).setLanguage(sub.language)
                .setSelectionFlags((if (sub.isDefault) C.SELECTION_FLAG_DEFAULT else 0) or (if (sub.isForced) C.SELECTION_FLAG_FORCED else 0))
                .build()
        }
    }

    private suspend fun buildItem(uriString: String, title: String?, folderSubs: MutableMap<String, List<File>>, withServerSubs: Boolean = false): ExoItem {
        val uri = Uri.parse(uriString)
        // Library items from Telegram keep their tgmsg:// id (history keys on it); play the file behind it.
        val playUri = when (uri.scheme) {
            MediaLibrary.TG_MESSAGE -> telegramFileUri(uri) ?: uri
            Jellyfin.SCHEME -> Jellyfin.itemId(uriString)?.let(Jellyfin::streamUrl)?.let(Uri::parse) ?: uri
            else -> uri
        }
        val name = title ?: displayName(uri)
        val sidecars: List<Pair<Uri, String>> = when (uri.scheme) {
            "file" -> {
                val path = uri.path.orEmpty()
                val dir = File(path).parent.orEmpty()
                LocalMedia.sidecarSubtitles(path, folderSubs.getOrPut(dir) { LocalMedia.subtitleFilesIn(File(dir)) }).map { Uri.fromFile(it) to it.name }
            }
            // Read through the same network data sources as the video.
            in NetworkDrive.PROTOCOLS -> runCatching { NetworkDrives.sidecarSubtitles(uri) }.getOrDefault(emptyList()).map { it.uri to it.name }
            else -> emptyList()
        }
        val subs = sidecars.mapNotNull { (subUri, fileName) ->
            subtitleMime(fileName)?.let { mime ->
                // A subtitle file beside the video is meant to be shown (like VLC/MX), so mark it default;
                // "movie.en.srt" also tells its language, which the remembered subtitle language can match.
                val language = fileName.substringBeforeLast('.').substringAfterLast('.', "").takeIf { it.length in 2..3 && it.all(Char::isLetter) }
                ExoItem.SubtitleConfiguration.Builder(subUri).setMimeType(mime).setLabel(fileName).setLanguage(language)
                    .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
            }
        }
        return ExoItem.Builder()
            // tails: mediaId is the raw URL so history / "Continue watching" can key on it (Store, LocalScreens,
            // saveHistory/saveProgress all use currentMediaItem.mediaId). Ceiling (P4 privacy): trusted /
            // notification-access MediaControllers read this mediaId, so the file path / host / Telegram ids of
            // what's playing leak (no credentials — those live in prefs, not the URL; localConfiguration.uri is
            // not sent to controllers). Upgrade path: make mediaId opaque and key history on localConfiguration.uri.
            .setMediaId(uriString)
            .setUri(playUri)
            .setSubtitleConfigurations(if (withServerSubs) subs + serverSubtitles(uriString) else subs)
            // Music keeps the artist and album from the file's own tags (the session merges them in); other files show their source.
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(name)
                    .apply { if (playableKind(null, uri.lastPathSegment) != MediaKind.AUDIO) setArtist(sourceLabel(uri)) }.build(),
            )
            .build()
    }

    /** tgmsg://msg/<chatId>/<messageId> → the TDLib stream for that message's file; null if it's gone or there's no login. */
    private suspend fun telegramFileUri(uri: Uri): Uri? {
        val ids = uri.pathSegments.mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 } ?: return null
        if (!Telegram.ready(this)) return null
        val media = Library.message(ids[0], ids[1]) ?: return null
        val file = media.file ?: return null
        return TdlibDataSource.uriFor(file.id, media.type)
    }

    /**
     * Asks TDLib for the file's first bytes before the player exists, so its own first request finds them on the way.
     * Skipped when TDLib is already downloading it (still playing, or saved for offline): that download isn't moved.
     * tails: a resume still warms the head (the player reads it first anyway); warming the resume spot would need the index.
     */
    private suspend fun warmTelegram(chatId: Long, messageId: Long) {
        runCatching {
            if (!Telegram.ready(this)) return
            val file = Library.message(chatId, messageId)?.file ?: return
            if (!file.local.isDownloadingCompleted && !file.local.isDownloadingActive) TdlibDataSource.warm(file.id)
        }
    }

    private suspend fun loadTelegram(controller: Player, ref: Ref) {
        telegramRef = ref
        val media = Library.message(ref.chatId, ref.messageId)
        val file = media?.file
        if (media == null || file == null) {
            error = "This message is gone or isn't playable."
            return
        }
        telegramItem = media
        audioOnly = media.kind == MediaKind.AUDIO
        Storage.nowPlaying = ref
        if (controller.currentMediaItem?.mediaId == media.key) return syncFromPlayer(controller) // still playing
        val start = Store.progress(ref)?.takeIf { it.fraction < 0.95f }?.positionMs ?: 0L
        val art = media.thumb?.let { runCatching { Library.download(it).local.path }.getOrNull() }?.takeIf { it.isNotEmpty() }
        val item = ExoItem.Builder()
            .setMediaId(media.key)
            .setUri(TdlibDataSource.uriFor(file.id, media.type))
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(media.title).setArtist(media.chatTitle)
                    .apply { if (art != null) setArtworkUri(Uri.fromFile(File(art))) }.build(),
            )
            .build()
        controller.setMediaItem(item, start)
        controller.prepare()
        controller.play()
        syncFromPlayer(controller)
    }

    private fun syncFromPlayer(p: Player) {
        p.currentMediaItem?.mediaId?.let(::loadSkipRanges)
        p.currentMediaItem?.mediaId?.let(::trackJellyfinItem)
        // The item's own metadata is set locally and available at once; the session's arrives later.
        val meta = p.currentMediaItem?.mediaMetadata?.takeIf { it.title != null } ?: p.mediaMetadata
        currentTitle = meta.title?.toString().orEmpty()
        currentSubtitle = meta.artist?.toString().orEmpty()
        currentUri = p.currentMediaItem?.localConfiguration?.uri?.toString()
        if (!p.currentTracks.isEmpty) audioOnly = !p.currentTracks.containsType(C.TRACK_TYPE_VIDEO)
        val mediaId = p.currentMediaItem?.mediaId.orEmpty()
        adRef = when {
            mediaId == telegramItem?.key -> telegramRef
            mediaId.startsWith("${MediaLibrary.TG_MESSAGE}:") ->
                Uri.parse(mediaId).pathSegments.mapNotNull { it.toLongOrNull() }.takeIf { it.size == 2 }?.let { Ref(it[0], it[1]) }
            else -> null
        }
        playingState = p.isPlaying
    }

    private suspend fun downloaded(): Float? {
        val uri = currentUri?.let(Uri::parse) ?: return null
        return when (uri.scheme) {
            "tdlib" -> telegramItem?.file?.let { f ->
                runCatching { Library.fileState(f) }.getOrNull()?.let { s ->
                    val size = if (s.size > 0) s.size else s.expectedSize
                    if (size > 0) s.local.downloadedSize.toFloat() / size else null
                }
            }
            "http", "https" -> if (StreamCache.readAheadUri == uri && StreamCache.readAheadTotal > 0) {
                StreamCache.readAheadBytes.toFloat() / StreamCache.readAheadTotal
            } else null
            else -> null
        }
    }

    // ─── UI ──────────────────────────────────────────────────────────────────

    @Composable
    private fun PlayerScreen() {
        val p = player
        val ui = remember(p) { p?.let { TranscodeAwarePlayer(it) } }
        val seeThrough = audioOnly && !inPip && blurAllowed && Cinema.theme.palette.glass
        LaunchedEffect(seeThrough) { showWallpaper(seeThrough) }
        Box(if (seeThrough) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                factory = { context ->
                    PlayerView(context).apply {
                        useController = false
                        setShutterBackgroundColor(android.graphics.Color.TRANSPARENT)
                        setBackgroundColor(android.graphics.Color.TRANSPARENT)
                        subtitleView?.apply {
                            setApplyEmbeddedStyles(true)
                            setStyle(captionStyle())
                        }
                    }
                },
                update = { view ->
                    view.player = p
                    view.resizeMode = resizeModeState
                    view.subtitleView?.setFractionalTextSize(subtitleScaleState)
                    subtitleStyleState // read so the style re-applies when it changes
                    view.subtitleView?.setStyle(captionStyle())
                },
                modifier = Modifier.fillMaxSize(),
            )
            if (ui != null && !inPip) {
                if (audioOnly) MusicPlayerScreen(ui, this@PlayerActivity, seeThrough) { FallbackArt(it) } else PlayerOverlay(ui, this@PlayerActivity, false)
            }
            // Telegram's video ads (required by the Telegram API terms); hidden, and their timers paused, in picture-in-picture.
            adRef?.takeIf { !audioOnly }?.let { ref ->
                VideoAdBox(
                    ref.chatId, ref.messageId, { playingState && !inPip }, visible = !inPip,
                    Modifier.align(Alignment.BottomStart).safeDrawingPadding().padding(start = 16.dp, end = 16.dp, bottom = 120.dp),
                )
            }
            when {
                // Above the centre controls, on its own card, so it never collides with the play button.
                error != null -> Row(
                    Modifier.align(Alignment.Center).offset(y = (-150).dp).padding(horizontal = 28.dp)
                        .clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.75f))
                        .padding(start = 18.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        error.orEmpty(), Modifier.weight(1f, fill = false).padding(vertical = 12.dp),
                        color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyLarge,
                    )
                    IconButton(onClick = { error = null }) { Icon(Icons.Rounded.Close, "Dismiss message", tint = Color.White) }
                }
                p == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
            }
        }
    }

    /** Cover for music without embedded art: Telegram's thumbnail, the file's picture, or a gradient. */
    @Composable
    private fun FallbackArt(modifier: Modifier) {
        val tg = telegramItem
        val uri = currentUri?.let(Uri::parse)
        when {
            tg != null -> TdImage(tg.thumb, tg.miniThumb, modifier) { GradientPlaceholder(tg.title, MediaKind.AUDIO) }
            uri?.scheme == "file" -> LocalThumb(uri.path.orEmpty(), MediaKind.AUDIO, modifier) { GradientPlaceholder(currentTitle, MediaKind.AUDIO) }
            else -> Box(modifier) { GradientPlaceholder(currentTitle, MediaKind.AUDIO) }
        }
    }

    // ─── PlayerHost (what the controls ask of the screen) ────────────────────

    override val title get() = currentTitle
    override val subtitle get() = currentSubtitle
    override val resizeMode get() = resizeModeState
    override val subtitleScale get() = subtitleScaleState
    override val subtitleColor get() = Settings.subtitleColor
    override val subtitleBox get() = Settings.subtitleBox
    override val subtitleEdge get() = Settings.subtitleEdge
    override val downloadedFraction get() = downloadedState

    override fun close() = finish()

    override fun setResize(mode: Int) {
        resizeModeState = mode
    }

    override fun setSubtitleScale(scale: Float) {
        subtitleScaleState = scale
        Settings.subtitleScale = scale
    }

    override fun setSubtitleColor(color: Int) { Settings.subtitleColor = color; subtitleStyleState++ }
    override fun setSubtitleBox(on: Boolean) { Settings.subtitleBox = on; subtitleStyleState++ }
    override fun setSubtitleEdge(edge: Int) { Settings.subtitleEdge = edge; subtitleStyleState++ }

    /** The caption style the [PlayerView] applies, built from the user's subtitle-style settings. */
    private fun captionStyle() = CaptionStyleCompat(
        Settings.subtitleColor,
        if (Settings.subtitleBox) 0xB3000000.toInt() else android.graphics.Color.TRANSPARENT,
        android.graphics.Color.TRANSPARENT,
        when (Settings.subtitleEdge) {
            1 -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
            2 -> CaptionStyleCompat.EDGE_TYPE_NONE
            else -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
        },
        android.graphics.Color.BLACK, null,
    )

    override fun pickSubtitleFile() = pickSubtitle.launch(arrayOf("*/*"))

    override val onlineSubtitlesAvailable get() = SubtitleFinder.anyAvailable

    override val subtitleQuery: SubtitleQuery? get() {
        val item = player?.currentMediaItem ?: return null
        val uri = item.localConfiguration?.uri ?: return null
        val name = item.mediaMetadata.title?.toString() ?: displayName(uri)
        return SubtitleQuery.from(name, uri, item.mediaId)
    }

    override fun attachOnlineSubtitle(file: File, label: String) =
        attachSubtitle(Uri.fromFile(file), subtitleMime(file.name) ?: MimeTypes.APPLICATION_SUBRIP, label)

    override fun cycleRotation(): String {
        rotation = Rotation.entries[(rotation.ordinal + 1) % Rotation.entries.size]
        applyRotation()
        return rotation.label
    }

    private fun applyRotation() {
        requestedOrientation = when (rotation) {
            Rotation.LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Rotation.PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            Rotation.SENSOR -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            Rotation.AUTO -> {
                val size = player?.videoSize
                when {
                    audioOnly || size == null || size.width == 0 -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    size.width >= size.height -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            }
        }
    }

    /**
     * Asks the display to run at the playing video's frame rate when the user turned matching on, so 24/25/30 fps
     * film stops juddering on a 60 Hz panel. Seamless on Android 11+ displays that support it; otherwise a brief
     * black flash on the switch. Setting 0 restores the system default (no preference).
     * tails: via [WindowManager.LayoutParams.preferredRefreshRate] (one call, API 21+). Ceiling: the system picks the
     * nearest mode and may ignore it (60 Hz-only panels, or the user's "force 60 Hz" setting). Upgrade: per-mode
     * `preferredDisplayModeId` picking, or `Surface.setFrameRate` with CHANGE_FRAME_RATE_ALWAYS on the video surface.
     */
    /**
     * Music on a glass theme: let the wallpaper show, blurred and darkened, through the window. Only ever for music:
     * video keeps the opaque window (true black, picture-in-picture, no blur cost). Needs Android 12+ with
     * cross-window blur allowed; [blurListener] turns it back off when battery saver disables blur.
     */
    private fun showWallpaper(on: Boolean) {
        if (Build.VERSION.SDK_INT < 31 || on == wallpaperShown) return
        wallpaperShown = on
        if (on) {
            window.setFormat(PixelFormat.TRANSLUCENT)
            window.setBackgroundDrawable(ColorDrawable(0x9E0B0E13.toInt())) // ~62% dark veil over the blur
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundBlurRadius(90)
        } else {
            window.setBackgroundBlurRadius(0)
            window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(ColorDrawable(android.graphics.Color.BLACK))
            window.setFormat(opaqueFormat)
        }
    }

    private fun applyFrameRate() {
        val rate = if (Settings.matchFrameRate && !audioOnly) PlaybackService.videoFrameRate() else 0f
        if (window.attributes.preferredRefreshRate == rate) return
        window.attributes = window.attributes.apply { preferredRefreshRate = rate }
    }

    override val matchFrameRate get() = Settings.matchFrameRate
    override fun setMatchFrameRate(on: Boolean) {
        Settings.matchFrameRate = on
        applyFrameRate()
    }

    override fun adjustBrightness(delta: Float): Float {
        if (brightness < 0) {
            val current = window.attributes.screenBrightness
            brightness = if (current >= 0) current
            else runCatching { SystemSettings.System.getInt(contentResolver, SystemSettings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
        }
        brightness = (brightness + delta).coerceIn(0.01f, 1f)
        window.attributes = window.attributes.apply { screenBrightness = brightness }
        return brightness
    }

    override fun adjustVolume(delta: Float): Float {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        if (volume < 0) volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        volume = (volume + delta * max * 1.2f).coerceIn(0f, max)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume.roundToInt(), 0)
        return volume / max
    }

    override fun enterPip() {
        if (!packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) || audioOnly) return
        val size = player?.videoSize
        val ratio = if (size != null && size.width > 0 && size.height > 0) {
            val r = size.width.toFloat() / size.height
            when { r > 2.39f -> Rational(239, 100); r < 1 / 2.39f -> Rational(100, 239); else -> Rational(size.width, size.height) }
        } else Rational(16, 9)
        runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(ratio).build()) }
    }

    // ─── Subtitles ───────────────────────────────────────────────────────────

    private fun loadSkipRanges(mediaId: String) {
        if (mediaId == skipRangesFor) return
        skipRangesFor = mediaId
        skipRanges = emptyList()
        chapterMarks = emptyList()
        itemRunTimeMs = 0L
        seekThumbsState = null
        val id = Jellyfin.itemId(mediaId) ?: return
        lifecycleScope.launch {
            val ranges = Jellyfin.skippable(id)
            val details = Jellyfin.playback(id)
            if (skipRangesFor == mediaId) {
                skipRanges = ranges
                chapterMarks = details?.chapters.orEmpty()
                itemRunTimeMs = details?.runTimeMs ?: 0L
                seekThumbsState = details?.trickplay?.let { SeekThumbs(id, it) }
            }
        }
    }

    override val skippable get() = skipRanges
    override val chapters get() = chapterMarks
    override val seekThumbs get() = seekThumbsState

    // ─── Jellyfin playback reports ───────────────────────────────────────────

    private data class JellyfinPlay(val mediaId: String, val itemId: String, val session: String)

    /** A new current item: the previous Jellyfin one has stopped, and this one, if from Jellyfin, has started. */
    private fun trackJellyfinItem(mediaId: String) {
        if (jellyfinPlay?.mediaId == mediaId) return
        reportJellyfin(Jellyfin.PlayEvent.STOPPED) // the one before, at its last known spot
        val id = Jellyfin.itemId(mediaId) ?: return
        jellyfinPlay = JellyfinPlay(mediaId, id, UUID.randomUUID().toString())
        jellyfinPositionMs = 0
        reportJellyfin(Jellyfin.PlayEvent.STARTED)
    }

    /** Remembers where the reported item is, for the STOPPED sent after the player has already moved on. */
    private fun trackJellyfinPosition() {
        val r = jellyfinPlay ?: return
        val p = player ?: return
        if (p.currentMediaItem?.mediaId == r.mediaId) jellyfinPositionMs = TranscodeAwarePlayer(p).currentPosition
    }

    /**
     * Sends [event] for the reported Jellyfin item, off the main thread. Uses the live position (the film's own time,
     * also during a transcode) while that item still plays, else where it was last seen.
     * tails: tied to this screen — music or background video that outlives it sends no more reports.
     */
    private fun reportJellyfin(event: Jellyfin.PlayEvent) {
        val r = jellyfinPlay ?: return
        val live = player?.let { TranscodeAwarePlayer(it) }?.takeIf { it.currentMediaItem?.mediaId == r.mediaId }
        val position = when {
            live == null -> jellyfinPositionMs
            live.playbackState == Player.STATE_ENDED -> live.duration
            else -> live.currentPosition
        }
        val paused = live?.isPlaying != true
        val transcoding = transcode?.mediaId == r.mediaId
        if (event == Jellyfin.PlayEvent.STOPPED) jellyfinPlay = null else if (live != null) jellyfinPositionMs = position
        CoroutineScope(Dispatchers.IO).launch { Jellyfin.report(event, r.itemId, position, paused, r.session, transcoding) }
    }

    // ─── Jellyfin transcode fallback ─────────────────────────────────────────

    /** A Jellyfin file playing as a server transcode that began at [startMs] of the film. */
    private data class Transcode(
        val mediaId: String, val itemId: String, val copyVideo: Boolean, val copyAudio: Boolean,
        val startMs: Long, val durationMs: Long, val session: String,
    )

    /**
     * Jellyfin plays the original file. When none of its audio tracks (DTS, TrueHD…) or none of its video tracks can
     * be decoded here, ask the server to convert just that part and carry on from the same spot. The player's own
     * capability check decides, so there's no codec list to keep up to date.
     */
    private fun transcodeIfUndecodable(tracks: Tracks) {
        val p = player ?: return
        val item = p.currentMediaItem ?: return
        val id = Jellyfin.itemId(item.mediaId) ?: return
        if (transcode?.mediaId == item.mediaId) return
        fun decodable(type: Int) = !tracks.containsType(type) ||
            tracks.groups.any { g -> g.type == type && (0 until g.length).any { g.isTrackSupported(it) } }
        val video = decodable(C.TRACK_TYPE_VIDEO)
        val audio = decodable(C.TRACK_TYPE_AUDIO)
        if (video && audio) return
        startTranscode(p, item.mediaId, id, copyVideo = video, copyAudio = audio)
    }

    /** A decoder that took the format but then failed: have the server convert both streams. False when it can't help. */
    private fun transcodeAfterError(e: PlaybackException): Boolean {
        if (e.errorCode != PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED &&
            e.errorCode != PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
        ) return false
        val p = player ?: return false
        val item = p.currentMediaItem ?: return false
        val id = Jellyfin.itemId(item.mediaId) ?: return false
        if (transcode?.mediaId == item.mediaId) return false // the transcode itself failed: show the error
        startTranscode(p, item.mediaId, id, copyVideo = false, copyAudio = false)
        return true
    }

    private fun startTranscode(p: Player, mediaId: String, itemId: String, copyVideo: Boolean, copyAudio: Boolean) {
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: itemRunTimeMs
        val t = Transcode(mediaId, itemId, copyVideo, copyAudio, p.currentPosition.coerceAtLeast(0), duration,
            // The play session the server knows this item by, so stopping it also ends the encode.
            jellyfinPlay?.takeIf { it.mediaId == mediaId }?.session ?: UUID.randomUUID().toString())
        playTranscode(p, t)
    }

    /** Points the current item at a transcode beginning at [t].startMs (a new URI, so the player rebuilds its source). */
    private fun playTranscode(p: Player, t: Transcode) {
        val item = p.currentMediaItem?.takeIf { it.mediaId == t.mediaId } ?: return
        val url = Jellyfin.transcodeUrl(t.itemId, t.copyVideo, t.copyAudio, t.startMs, t.session) ?: return
        transcode = t
        error = null
        val index = p.currentMediaItemIndex
        p.replaceMediaItem(index, item.buildUpon().setUri(url).build())
        p.seekTo(index, 0)
        p.prepare() // also leaves an error state, when this follows a decoder failure
    }

    /**
     * The player as the controls see it. A transcode's clock starts at 0 where it began and it can't seek, so this
     * adds the start back and turns a seek into a new transcode there, once the drag settles.
     * tails: the notification and lock screen read the session itself and show the transcode's own clock.
     */
    @OptIn(UnstableApi::class)
    private inner class TranscodeAwarePlayer(p: Player) : ForwardingPlayer(p) {
        private val active get() = transcode?.takeIf { it.mediaId == wrappedPlayer.currentMediaItem?.mediaId }
        override fun getCurrentPosition(): Long = active?.let { transcodeSeekTo ?: (it.startMs + super.getCurrentPosition()) } ?: super.getCurrentPosition()
        override fun getContentPosition(): Long = active?.let { transcodeSeekTo ?: (it.startMs + super.getContentPosition()) } ?: super.getContentPosition()
        override fun getBufferedPosition(): Long = active?.let { it.startMs + super.getBufferedPosition() } ?: super.getBufferedPosition()
        override fun getDuration(): Long = active?.durationMs?.takeIf { it > 0 } ?: super.getDuration()

        override fun seekTo(positionMs: Long) {
            val t = active ?: return super.seekTo(positionMs)
            val target = positionMs.coerceIn(0, if (t.durationMs > 1_000) t.durationMs - 1_000 else Long.MAX_VALUE)
            transcodeSeekTo = target
            transcodeSeek?.cancel()
            transcodeSeek = lifecycleScope.launch {
                delay(400)
                transcodeSeekTo = null
                playTranscode(wrappedPlayer, t.copy(startMs = target))
            }
        }

        override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
            if (active != null && mediaItemIndex == wrappedPlayer.currentMediaItemIndex) seekTo(positionMs) else super.seekTo(mediaItemIndex, positionMs)
        }
    }
    override val subtitleDelayMs get() = subtitleDelayState

    /**
     * Re-times the current item's subtitle files by [ms] and reloads them at the same spot. False
     * when there are none to move (subtitles built into the video can't be re-timed).
     */
    override fun setSubtitleDelay(ms: Long): Boolean {
        val p = player ?: return false
        val current = p.currentMediaItem ?: return false
        val originals = unshiftedSubs.getOrPut(current.mediaId) { current.localConfiguration?.subtitleConfigurations.orEmpty() }
        if (originals.isEmpty()) return false
        subtitleDelayState = ms
        lifecycleScope.launch {
            val shifted = withContext(Dispatchers.IO) { originals.map { c -> if (ms == 0L) c else runCatching { shiftedCopy(c, ms) }.getOrDefault(c) } }
            if (p.currentMediaItem?.mediaId != current.mediaId) return@launch
            rebuildWithSubtitles(shifted)
        }
        return true
    }

    @OptIn(UnstableApi::class)
    private fun shiftedCopy(c: ExoItem.SubtitleConfiguration, ms: Long): ExoItem.SubtitleConfiguration {
        val name = c.label?.toString() ?: c.uri.lastPathSegment.orEmpty()
        val extension = when (c.mimeType) {
            MimeTypes.TEXT_SSA -> "ass"
            MimeTypes.TEXT_VTT -> "vtt"
            else -> "srt"
        }
        // Read through the player's own data sources: the file may be on the phone, a network drive or the web.
        val source = RoutingDataSource(this)
        val text = DataSourceInputStream(source, DataSpec(c.uri)).use { it.readBytes() }.toString(Charsets.UTF_8)
        val dir = File(cacheDir, "subshift").apply { mkdirs() }
        val out = File(dir, "${(c.uri.toString() + name).hashCode().toUInt()}_$ms.$extension")
        out.writeText(SubtitleShift.shift(text, ms, extension))
        return c.buildUpon().setUri(Uri.fromFile(out)).build()
    }

    private fun addSubtitle(uri: Uri) {
        val name = displayName(uri)
        val mime = subtitleMime(name) ?: return run { error = "Not a subtitle file: $name" }
        attachSubtitle(uri, mime, name)
    }

    /**
     * A video with no subtitles of its own: silently re-attach one the viewer chose on an earlier run (kept on
     * disk for 30 days). Local cache only — no network, no API credit — so online search stays viewer-triggered.
     */
    private fun reattachCachedSubtitle(tracks: Tracks) {
        val item = player?.currentMediaItem ?: return
        if (!tracks.containsType(C.TRACK_TYPE_VIDEO) || tracks.containsType(C.TRACK_TYPE_TEXT)) return
        if (item.localConfiguration?.subtitleConfigurations.orEmpty().isNotEmpty()) return
        if (!subtitleLookups.add(item.mediaId)) return
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { SubtitleFinder.cached(this@PlayerActivity, item.mediaId) } ?: return@launch
            if (player?.currentMediaItem?.mediaId != item.mediaId) return@launch // moved on meanwhile
            val language = Locale.forLanguageTag(found.language).displayLanguage.ifEmpty { found.language }
            attachSubtitle(Uri.fromFile(found.file), subtitleMime(found.file.name) ?: MimeTypes.APPLICATION_SUBRIP, "$language · saved")
        }
    }

    private fun attachSubtitle(uri: Uri, mime: String, label: String) {
        val p = player ?: return
        val current = p.currentMediaItem ?: return
        val sub = ExoItem.SubtitleConfiguration.Builder(uri).setMimeType(mime).setLabel(label)
            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT).build()
        val subs = current.localConfiguration?.subtitleConfigurations.orEmpty() + sub
        unshiftedSubs[current.mediaId] = unshiftedSubs[current.mediaId].orEmpty() + sub
        rebuildWithSubtitles(subs)
    }

    /**
     * Apply [subs] to the current item. replaceMediaItem keeps the existing media source when only the
     * subtitleConfigurations change (canUpdateMediaItem ignores them), so a sideloaded sub never loads or re-times.
     * Add a rebuilt copy right after the current item, move playback onto it at the same spot, then drop the
     * original: that forces the source to rebuild with the subs, without flashing other playlist items.
     */
    private fun rebuildWithSubtitles(subs: List<ExoItem.SubtitleConfiguration>) {
        val p = player ?: return
        val current = p.currentMediaItem ?: return
        val index = p.currentMediaItemIndex
        val position = p.currentPosition
        p.addMediaItem(index + 1, current.buildUpon().setSubtitleConfigurations(subs).build())
        p.seekTo(index + 1, position)
        p.removeMediaItem(index)
        pendingSubtitleSelect = true // select the (re)loaded sub once the player re-reads tracks
    }

    /**
     * Show the subtitle the viewer just loaded or found online. The sideloaded track is flagged default, but a
     * saved "Off" state (disabled text) or a preferred-language selection can leave it merely eligible, not
     * selected — so it never appears. Clear any Off state and select the newly added (last) text track outright.
     */
    private fun selectLoadedSubtitle(tracks: Tracks) {
        val p = player ?: return
        val group = tracks.groups.lastOrNull { it.type == C.TRACK_TYPE_TEXT } ?: return
        pendingSubtitleSelect = false
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            .setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, 0))
            .build()
    }

    private fun subtitleMime(name: String): String? = when (name.substringAfterLast('.', "").lowercase()) {
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "vtt" -> MimeTypes.TEXT_VTT
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "ttml", "dfxp", "xml" -> MimeTypes.APPLICATION_TTML
        else -> null
    }

    private fun displayName(uri: Uri): String = when (uri.scheme) {
        "content" -> runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: "Video"
        "file" -> File(uri.path.orEmpty()).nameWithoutExtension
        else -> uri.lastPathSegment?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: uri.host ?: "Stream"
    }

    private fun sourceLabel(uri: Uri): String = when (uri.scheme) {
        "file" -> File(uri.path.orEmpty()).parentFile?.name.orEmpty()
        "http", "https", in NetworkDrive.PROTOCOLS -> uri.host.orEmpty()
        MediaLibrary.TG_MESSAGE -> "Telegram"
        Jellyfin.SCHEME -> Jellyfin.server?.name.orEmpty()
        else -> ""
    }

    // ─── Lifecycle ───────────────────────────────────────────────────────────

    private fun saveProgress() {
        val p = player?.let { TranscodeAwarePlayer(it) } ?: return // the film's own times during a transcode
        if (p.currentMediaItem?.isRadio() == true) return // live: no position to come back to
        val position = p.currentPosition
        if (position <= 0) return
        val duration = p.duration.takeIf { it != C.TIME_UNSET } ?: 0L
        val ref = telegramRef
        val uri = p.currentMediaItem?.mediaId ?: return
        if (Locker.owns(this, uri)) return // locked videos leave no trace in Continue watching
        val title = currentTitle
        reportJellyfin(Jellyfin.PlayEvent.PROGRESS) // keeps the server's resume point in step
        // Not lifecycleScope: the write must finish even while the screen is going away.
        CoroutineScope(Dispatchers.IO).launch {
            if (ref != null) Store.saveProgress(ref, position, duration) else Store.saveHistory(uri, title, position, duration)
        }
    }

    /** singleTask: playing something else while this screen exists (e.g. in PiP) lands here. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        saveProgress()
        dropForeignExtras(intent)
        setIntent(intent)
        telegramRef = null
        telegramItem = null
        error = null
        player?.let { p -> lifecycleScope.launch { load(p) } }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Settings.autoPip && player?.isPlaying == true && !audioOnly && !casting) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
    }

    override fun onStop() {
        super.onStop()
        saveProgress()
        // Music (and video with background play on) keeps going; otherwise pause when the screen goes away.
        if (!audioOnly && !Settings.backgroundVideo && !casting) player?.pause()
    }

    override fun onDestroy() {
        if (isFinishing && !audioOnly && !Settings.backgroundVideo && !casting) {
            reportJellyfin(Jellyfin.PlayEvent.STOPPED)
            player?.stop() // a closed video shouldn't linger in the notification
            player?.clearMediaItems()
        }
        player?.removeListener(listener)
        if (Build.VERSION.SDK_INT >= 31) windowManager.removeCrossWindowBlurEnabledListener(blurListener)
        MediaController.releaseFuture(controllerFuture)
        if (telegramRef != null) CoroutineScope(Dispatchers.IO).launch { runCatching { Storage.trim() } }
        super.onDestroy()
    }

    /**
     * Exported for "Open with", so any app can start this screen. Only MACP's own screens may use the private
     * extras (a Telegram chat message, a playlist, open-only): another app's intent keeps just its data URI, as a
     * normal VIEW. Reading a foreign Bundle can throw on unknown Parcelables, so that counts as foreign too.
     */
    private fun dropForeignExtras(intent: Intent) {
        val key = runCatching { intent.getStringExtra(EXTRA_KEY) }.getOrNull()
        if (key != Settings.playerIntentKey) intent.replaceExtras(null as Bundle?)
    }

    companion object {
        private const val EXTRA_KEY = "key"
        private const val EXTRA_CHAT = "chat"
        private const val EXTRA_MESSAGE = "message"
        private const val EXTRA_URIS = "uris"
        private const val EXTRA_TITLES = "titles"
        private const val EXTRA_INDEX = "index"
        private const val EXTRA_OPEN_ONLY = "open_only"
        private const val EXTRA_LIVE = "live"

        /** Every intent this app builds for the player carries the key [dropForeignExtras] checks. */
        private fun own(context: Context): Intent =
            Intent(context, PlayerActivity::class.java).putExtra(EXTRA_KEY, Settings.run { init(context); playerIntentKey })

        /** Opens the player on whatever is already playing (from the mini player), without loading anything. */
        fun openCurrent(context: Context): Intent = own(context).putExtra(EXTRA_OPEN_ONLY, true)

        fun intent(context: Context, chatId: Long, messageId: Long): Intent =
            own(context).putExtra(EXTRA_CHAT, chatId).putExtra(EXTRA_MESSAGE, messageId)

        /** A playlist of local files or links, starting at [index]. [live] = an endless stream: internet radio, an IPTV channel ([isRadio]). */
        fun intent(context: Context, uris: List<String>, titles: List<String>?, index: Int, live: Boolean = false): Intent =
            own(context)
                .putExtra(EXTRA_LIVE, live)
                .putStringArrayListExtra(EXTRA_URIS, ArrayList(uris))
                .apply { if (titles != null) putStringArrayListExtra(EXTRA_TITLES, ArrayList(titles)) }
                .putExtra(EXTRA_INDEX, index)
    }
}

/** What [PlayerOverlay] needs from the screen around it. */
interface PlayerHost {
    val title: String
    val subtitle: String
    val resizeMode: Int
    val subtitleScale: Float
    val subtitleColor: Int
    val subtitleBox: Boolean
    val subtitleEdge: Int
    /** Telegram/link download progress (0..1), or null when not applicable. */
    val downloadedFraction: Float?
    fun close()
    fun setResize(mode: Int)
    fun setSubtitleScale(scale: Float)
    fun setSubtitleColor(color: Int)
    fun setSubtitleBox(on: Boolean)
    fun setSubtitleEdge(edge: Int)
    fun pickSubtitleFile()
    /** Whether any online subtitle provider is configured in this build (OpenSubtitles/SubDL/Wyzie/SubVault). */
    val onlineSubtitlesAvailable: Boolean
    /** The playing video as a subtitle lookup (title/season/episode parsed from its name), or null. */
    val subtitleQuery: SubtitleQuery?
    /** Attach a subtitle downloaded by [SubtitleFinder] to the playing video. */
    fun attachOnlineSubtitle(file: File, label: String)
    /** Current subtitle timing shift in ms (positive = later). */
    val subtitleDelayMs: Long
    fun setSubtitleDelay(ms: Long): Boolean
    /** (kind, range in ms) the viewer can skip: Jellyfin intros and recaps. */
    val skippable: List<Pair<String, LongRange>>
    /** The playing video's chapters (seek-bar marks, names, the chapter list); empty when it has none. */
    val chapters: List<Chapter>
    /** Seek preview pictures for the seek bar, or null when there are none. */
    val seekThumbs: SeekThumbs?
    fun cycleRotation(): String
    /** Whether the display is asked to match the video's frame rate. */
    val matchFrameRate: Boolean
    fun setMatchFrameRate(on: Boolean)
    fun adjustBrightness(delta: Float): Float
    fun adjustVolume(delta: Float): Float
    fun enterPip()
}
