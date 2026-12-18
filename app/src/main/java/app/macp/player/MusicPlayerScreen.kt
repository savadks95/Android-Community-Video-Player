package app.macp.player

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import androidx.annotation.OptIn
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Lyrics
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.cast.MediaRouteButton
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import app.macp.data.Settings
import app.macp.local.Locker
import app.macp.ui.Cinema
import app.macp.ui.artTint
import app.macp.ui.formatDuration
import app.macp.ui.hazeBackdrop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

private enum class MusicSheet { OPTIONS, EQUALIZER, QUEUE, LAYOUT, LYRICS }

/** Now Playing arrangements the user can pick ([Settings.musicLayout] stores the ordinal). */
private enum class MusicLayout(val label: String, val blurb: String) {
    CLASSIC("Classic", "Large cover, full controls"),
    MINIMAL("Minimal", "Small cover, controls only"),
    IMMERSIVE("Immersive", "Cover fills the screen"),
}

/**
 * Now Playing for music: cover art (from the file's tags, else [fallbackArt]) over a blurred copy of itself,
 * title / artist / album, seek bar, shuffle and repeat, and the equalizer, sleep timer, speed and queue.
 * Swipe the cover sideways to skip. The arrangement follows [Settings.musicLayout]. Clean-room design; the
 * sheets are the video player's own. On a glass theme the backdrop is the cover's tint instead of a blurred
 * copy; [seeThrough] means the window shows the blurred wallpaper, so the screen paints no solid background.
 */
/**
 * A counter bumped on every Player event. Read it in composition to re-read live player state
 * (metadata, isPlaying, shuffle/repeat) that isn't Compose-observable. Extracted from the identical
 * listener MusicPlayerScreen and MiniBar both had.
 */
@Composable
fun rememberPlayerEvents(player: Player): Int {
    var version by remember(player) { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) { version++ }
        }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    return version
}

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@OptIn(UnstableApi::class)
@Composable
fun MusicPlayerScreen(player: Player, host: PlayerHost, seeThrough: Boolean = false, fallbackArt: @Composable (Modifier) -> Unit) {
    val version = rememberPlayerEvents(player)
    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var buffered by remember { mutableLongStateOf(0L) }
    var feedback by remember { mutableStateOf<String?>(null) }
    var sheet by remember { mutableStateOf<MusicSheet?>(null) }
    var layout by remember { mutableStateOf(MusicLayout.entries.getOrElse(Settings.musicLayout) { MusicLayout.CLASSIC }) }
    val timers = remember { PlaybackTimers() }

    LaunchedEffect(player) {
        while (true) {
            position = player.currentPosition
            duration = player.duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0
            buffered = player.bufferedPosition
            timers.tick(player, position, duration)?.let { feedback = it }
            delay(250)
        }
    }
    LaunchedEffect(feedback) {
        if (feedback != null) {
            delay(1_500)
            feedback = null
        }
    }

    version // re-read the player's state after every change
    val meta = player.mediaMetadata
    val title = meta.title?.toString()?.ifBlank { null } ?: host.title
    val artist = (meta.artist ?: meta.albumArtist)?.toString()?.ifBlank { null } ?: host.subtitle.ifBlank { null }
    val album = meta.albumTitle?.toString()?.ifBlank { null }
    val artData = meta.artworkData
    val art by produceState<ImageBitmap?>(null, artData) {
        value = artData?.let { bytes ->
            withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap() }.getOrNull() }
        }
    }
    val playing = player.isPlaying
    val buffering = player.playbackState == Player.STATE_BUFFERING && player.playWhenReady
    val setFeedback: (String) -> Unit = { feedback = it }
    // Glass theme: the backdrop takes the cover's tint, worked out off the main thread from a 12×12 downscale.
    val haze = Cinema.theme.palette.Backdrop
    val coverTint by produceState<Color?>(null, art, haze) {
        value = art?.takeIf { haze != null }?.let { a ->
            withContext(Dispatchers.Default) {
                runCatching {
                    val small = Bitmap.createScaledBitmap(a.asAndroidBitmap(), 12, 12, true)
                    artTint(IntArray(144).also { small.getPixels(it, 0, 12, 0, 0, 12, 12) })
                }.getOrNull()
            }
        }
    }
    val tint by animateColorAsState(coverTint ?: haze ?: Cinema.Stage, tween(650, easing = FastOutSlowInEasing), label = "tint")

    Box(if (seeThrough) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(Cinema.Stage)) {
        if (layout == MusicLayout.IMMERSIVE && art != null) {
            // Immersive: the cover is the whole backdrop, under scrims so the top bar and docked controls stay readable.
            Image(art!!, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent, Color.Black.copy(alpha = 0.88f)))))
        } else if (haze != null) {
            // Glass: the tinted gradient, thinner when the blurred wallpaper shows through the window.
            Box(Modifier.fillMaxSize().hazeBackdrop(if (seeThrough) 0.62f else 1f) { tint })
        } else {
            // Stacked: a blurred copy of the cover (Android 12+ can blur) under a dark wash so text stays readable.
            art?.takeIf { Build.VERSION.SDK_INT >= 31 }?.let {
                Image(it, null, Modifier.fillMaxSize().blur(70.dp), contentScale = ContentScale.Crop, alpha = 0.55f)
            }
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.35f), Cinema.Stage.copy(alpha = 0.92f)))))
        }

        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TopRow(host, onLayout = { sheet = MusicSheet.LAYOUT }, onOptions = { sheet = MusicSheet.OPTIONS })

            when (layout) {
                MusicLayout.IMMERSIVE -> {
                    Spacer(Modifier.weight(1f))
                    TitleTexts(title, artist, album, showAlbum = true)
                    Spacer(Modifier.height(14.dp))
                    Live { SeekArea(position, duration, buffered, host) { player.seekTo(it) } } // only the bar redraws per tick
                    Transport(player, playing, buffering, shuffle = player.shuffleModeEnabled, repeat = player.repeatMode, setFeedback = setFeedback)
                    ToolsRow(timers, player.playbackParameters.speed) { sheet = it }
                }
                else -> {
                    val compact = layout == MusicLayout.MINIMAL
                    Spacer(Modifier.weight(1f))
                    SwipeCover(player, art, title, fallbackArt, Modifier.widthIn(max = if (compact) 300.dp else 420.dp))
                    Spacer(Modifier.weight(1f))
                    TitleTexts(title, artist, album, showAlbum = !compact)
                    Spacer(Modifier.height(14.dp))
                    Live { SeekArea(position, duration, buffered, host) { player.seekTo(it) } } // only the bar redraws per tick
                    Transport(player, playing, buffering, shuffle = player.shuffleModeEnabled, repeat = player.repeatMode, setFeedback = setFeedback)
                    if (!compact) ToolsRow(timers, player.playbackParameters.speed) { sheet = it }
                }
            }
        }

        feedback?.let {
            Text(
                it,
                Modifier.align(Alignment.Center).clip(RoundedCornerShape(18.dp)).background(Color.Black.copy(alpha = 0.7f))
                    .padding(horizontal = 22.dp, vertical = 12.dp),
                color = Color.White, style = MaterialTheme.typography.titleMedium,
            )
        }
    }

    when (sheet) {
        MusicSheet.OPTIONS -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Cinema.Sheet) {
            OptionsSheet(player, timers, host) { sheet = MusicSheet.EQUALIZER }
        }
        MusicSheet.EQUALIZER -> ModalBottomSheet(
            onDismissRequest = { sheet = null }, containerColor = Cinema.Sheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) { EqualizerSheet() }
        MusicSheet.QUEUE -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Cinema.Sheet) { QueueSheet(player, version) }
        MusicSheet.LAYOUT -> ModalBottomSheet(onDismissRequest = { sheet = null }, containerColor = Cinema.Sheet) {
            LayoutSheet(layout) { picked -> layout = picked; Settings.musicLayout = picked.ordinal; sheet = null }
        }
        MusicSheet.LYRICS -> ModalBottomSheet(
            onDismissRequest = { sheet = null }, containerColor = Cinema.Sheet,
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) { LyricsSheet(player, title, artist, album, duration) { position } }
        null -> Unit
    }
}

/** Top bar: close, "Now playing", cast, layout picker, more. Shared by every layout. */
@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TopRow(host: PlayerHost, onLayout: () -> Unit, onOptions: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = host::close) { Icon(Icons.Rounded.KeyboardArrowDown, "Close", Modifier.size(32.dp), tint = Color.White) }
        Text("Now playing", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = Cinema.TextDim, textAlign = TextAlign.Center)
        CompositionLocalProvider(LocalContentColor provides Color.White) { MediaRouteButton() }
        DlnaButton()
        IconButton(onClick = onLayout) { Icon(Icons.Rounded.ViewAgenda, "Player layout", tint = Color.White) }
        IconButton(onClick = onOptions) { Icon(Icons.Rounded.MoreVert, "More options", tint = Color.White) }
    }
}

/** The cover, swipe left for the next song, right for the previous one. [modifier] caps its width per layout. */
@Composable
private fun SwipeCover(player: Player, art: ImageBitmap?, title: String, fallbackArt: @Composable (Modifier) -> Unit, modifier: Modifier = Modifier) {
    var drag by remember { mutableFloatStateOf(0f) }
    Box(
        modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(22.dp))
            .then(if (Cinema.theme.palette.glass) Modifier.border(1.dp, Cinema.Line, RoundedCornerShape(22.dp)) else Modifier) // glass edge
            .pointerInput(player) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = {
                        if (abs(drag) > size.width / 4f) if (drag < 0) player.seekToNext() else player.seekToPrevious()
                        drag = 0f
                    },
                    onHorizontalDrag = { change, amount -> drag += amount; change.consume() },
                )
            },
    ) {
        if (art != null) Image(art, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) else fallbackArt(Modifier.fillMaxSize())
    }
}

/** Title / artist / (optional) album, left-aligned. */
@Composable
private fun TitleTexts(title: String, artist: String?, album: String?, showAlbum: Boolean) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, Modifier.basicMarquee(), style = MaterialTheme.typography.headlineSmall, color = Color.White, maxLines = 1)
        artist?.let { Text(it, style = MaterialTheme.typography.titleMedium, color = Cinema.AccentText, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        if (showAlbum) album?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Cinema.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

/** Seek bar plus the elapsed / remaining times. */
@Composable
private fun SeekArea(position: Long, duration: Long, buffered: Long, host: PlayerHost, onSeek: (Long) -> Unit) {
    SeekBar(position, duration, buffered, host.downloadedFraction, null, onSeek = onSeek)
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp)) {
        Text(formatDuration((position / 1000).toInt()), style = MaterialTheme.typography.labelMedium, color = Cinema.TextDim)
        Spacer(Modifier.weight(1f))
        Text("−" + formatDuration(((duration - position).coerceAtLeast(0) / 1000).toInt()), style = MaterialTheme.typography.labelMedium, color = Cinema.TextDim)
    }
}

/** Shuffle, previous, play/pause, next, repeat. */
@Composable
private fun Transport(player: Player, playing: Boolean, buffering: Boolean, shuffle: Boolean, repeat: Int, setFeedback: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { player.shuffleModeEnabled = !shuffle; setFeedback(if (shuffle) "Shuffle off" else "Shuffle on") }) {
            Icon(Icons.Rounded.Shuffle, "Shuffle", tint = if (shuffle) Cinema.AccentFill else Color.White.copy(alpha = 0.7f))
        }
        IconButton(onClick = player::seekToPrevious, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(38.dp), tint = Color.White) }
        Box(
            Modifier.size(76.dp).clip(CircleShape).background(Cinema.AccentFill).clickable { if (playing) player.pause() else player.play() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(42.dp), tint = Cinema.OnAccent)
            if (buffering) CircularProgressIndicator(Modifier.size(76.dp), color = Cinema.OnAccent.copy(alpha = 0.6f), strokeWidth = 3.dp)
        }
        IconButton(onClick = player::seekToNext, Modifier.size(56.dp)) { Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(38.dp), tint = Color.White) }
        IconButton(onClick = {
            val next = when (repeat) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
            player.repeatMode = next
            setFeedback(when (next) { Player.REPEAT_MODE_ALL -> "Repeat all"; Player.REPEAT_MODE_ONE -> "Repeat this song"; else -> "Repeat off" })
        }) {
            Icon(
                if (repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, "Repeat",
                tint = if (repeat != Player.REPEAT_MODE_OFF) Cinema.AccentFill else Color.White.copy(alpha = 0.7f),
            )
        }
    }
}

/** Equalizer, sleep timer, speed, queue, lyrics. */
@Composable
private fun ToolsRow(timers: PlaybackTimers, speed: Float, onSheet: (MusicSheet) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        Tool(Icons.Rounded.Equalizer, "Equalizer", AudioFx.eq.enabled) { onSheet(MusicSheet.EQUALIZER) }
        Tool(Icons.Rounded.Bedtime, if (timers.sleepChoice != 0) "Sleep on" else "Sleep", timers.sleepChoice != 0) { onSheet(MusicSheet.OPTIONS) }
        Tool(Icons.Rounded.Speed, "${speed.toString().removeSuffix(".0")}×", speed != 1f) { onSheet(MusicSheet.OPTIONS) }
        Tool(Icons.AutoMirrored.Rounded.QueueMusic, "Queue", false) { onSheet(MusicSheet.QUEUE) }
        Tool(Icons.Rounded.Lyrics, "Lyrics", false) { onSheet(MusicSheet.LYRICS) }
    }
}

/** Pick the Now Playing arrangement; the chosen one is ticked. */
@Composable
private fun LayoutSheet(current: MusicLayout, onPick: (MusicLayout) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        SheetTitle("Player layout")
        MusicLayout.entries.forEach { l ->
            val selected = l == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (selected) Cinema.PanelHigh else Color.Transparent)
                    .clickable { onPick(l) }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(l.label, style = MaterialTheme.typography.bodyLarge, color = if (selected) Cinema.AccentText else Color.White)
                    Text(l.blurb, style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
                }
                if (selected) Icon(Icons.Rounded.Check, "Selected", tint = Cinema.AccentText)
            }
        }
    }
}

@Composable
private fun Tool(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    val tint = if (active) Cinema.AccentText else Color.White.copy(alpha = 0.8f)
    Column(
        Modifier.width(64.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 6.dp), // five fit a 360 dp phone
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = tint)
        Spacer(Modifier.height(4.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The play queue in playlist order: tap a song to play it, ✕ to take it out. [version] re-reads it after changes. */
@Composable
private fun QueueSheet(player: Player, version: Int) {
    version
    val count = player.mediaItemCount
    val current = player.currentMediaItemIndex
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        SheetTitle("Queue · $count song${if (count == 1) "" else "s"}")
        if (player.shuffleModeEnabled) Dim("Shuffle is on: songs play in a random order, listed here in the original one.")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), state = list) {
            items(count) { i ->
                val item = player.getMediaItemAt(i)
                val isCurrent = i == current
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                        .background(if (isCurrent) Cinema.PanelHigh else Color.Transparent)
                        .clickable { player.seekTo(i, 0); player.play() }
                        .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${i + 1}", Modifier.width(34.dp), style = MaterialTheme.typography.labelMedium, color = if (isCurrent) Cinema.AccentText else Cinema.TextDim)
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(
                            item.mediaMetadata.title?.toString() ?: "Song ${i + 1}",
                            style = MaterialTheme.typography.bodyLarge, color = if (isCurrent) Cinema.AccentText else Color.White,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        item.mediaMetadata.artist?.let { Text(it.toString(), style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim, maxLines = 1) }
                    }
                    if (!isCurrent) IconButton(onClick = { player.removeMediaItem(i) }) { Icon(Icons.Rounded.Close, "Remove from queue", tint = Cinema.TextDim) }
                    else Spacer(Modifier.size(48.dp))
                }
            }
        }
    }
}

private sealed interface LyricsState {
    data object Loading : LyricsState
    data object Missing : LyricsState
    data object Offline : LyricsState
    class Shown(val lyrics: Lyrics.Result) : LyricsState
}

/**
 * The playing song's lyrics ([Lyrics.find]). Synced lyrics light the current line, follow the song (unless the
 * listener is scrolling) and seek when a line is tapped; plain lyrics just scroll. Reloads when the song changes.
 */
@Composable
private fun LyricsSheet(player: Player, title: String, artist: String?, album: String?, durationMs: Long, position: () -> Long) {
    val context = LocalContext.current
    val item = player.currentMediaItem ?: return
    val id = item.mediaId.ifEmpty { title }
    val uri = item.localConfiguration?.uri
    // Nothing leaves the phone for Locker songs or radio.
    val online = !item.isRadio() && !Locker.owns(context, item.mediaId) && !(uri != null && Locker.owns(context, uri.toString()))
    val state by produceState<LyricsState>(LyricsState.Loading, id) {
        value = LyricsState.Loading
        val track = Lyrics.Track(id, title, artist, album, durationMs, uri?.takeIf { it.scheme == "file" }?.path, PlaybackService.currentTags(), online)
        value = try {
            Lyrics.find(context, track)?.let { LyricsState.Shown(it) } ?: LyricsState.Missing
        } catch (e: java.io.IOException) {
            LyricsState.Offline
        } catch (e: org.json.JSONException) {
            LyricsState.Offline
        }
    }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        SheetTitle("Lyrics")
        when (val s = state) {
            LyricsState.Loading -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Cinema.AccentFill)
            }
            LyricsState.Missing -> Dim(if (online) "No lyrics found for this song." else "No lyrics in this file. Lyrics aren't looked up online for Locker songs or radio.")
            LyricsState.Offline -> Dim("Couldn't reach LRCLIB, the online lyrics service. Check the connection and open Lyrics again.")
            is LyricsState.Shown -> LyricsLines(s.lyrics, player, position)
        }
    }
}

@Composable
private fun LyricsLines(lyrics: Lyrics.Result, player: Player, position: () -> Long) {
    val list = rememberLazyListState()
    val current by remember(lyrics) { derivedStateOf { if (lyrics.synced) Lyrics.currentLine(lyrics.lines, position()) else -1 } }
    LaunchedEffect(current) {
        if (current >= 0 && !list.isScrollInProgress) list.animateScrollToItem((current - 2).coerceAtLeast(0))
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), state = list) {
        itemsIndexed(lyrics.lines) { i, line ->
            val seek = line.timeMs?.let { t -> Modifier.clickable { player.seekTo(t) } } ?: Modifier
            Text(
                line.text.ifEmpty { "♪" },
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).then(seek)
                    .padding(horizontal = 8.dp, vertical = if (lyrics.synced) 7.dp else 2.dp),
                style = if (lyrics.synced) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                color = when {
                    !lyrics.synced || i == current -> Color.White
                    i < current -> Cinema.TextDim.copy(alpha = 0.6f)
                    else -> Cinema.TextDim
                },
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Dim(if (lyrics.source == Lyrics.LRCLIB) "Lyrics: LRCLIB (lrclib.net)" else "From ${lyrics.source}")
}
