package app.macp.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.macp.data.MediaKind
import app.macp.local.LocalItem
import app.macp.local.MediaTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** Starts Save as audio for [items] (videos), or says why it can't. */
fun Context.saveAsAudio(items: List<LocalItem>) {
    val videos = items.filter { it.kind == MediaKind.VIDEO }
    val message = when {
        !MediaTools.supported -> "Saving as audio needs Android 10 or newer."
        videos.isEmpty() -> "Pick videos to save as audio."
        !MediaTools.saveAsAudio(this, videos) -> "Wait for the file being saved to finish."
        else -> null
    }
    message?.let { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
}

/**
 * Cut: pick a stretch of [item] with the two handles (fine-tune each by a second), see the video frame at both ends,
 * and save it as a new file next to the original's kind (Movies/MACP, or Music/MACP for a song or "Audio only").
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CutSheet(item: LocalItem, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Browse rows don't carry a length: read it from the file.
    val duration by produceState(item.durationMs, item.path) {
        if (value <= 0) value = withContext(Dispatchers.IO) { durationOf(item.path) }
    }
    var range by remember(duration) { mutableStateOf(0f..duration.coerceAtLeast(0).toFloat()) }
    var audioOnly by remember { mutableStateOf(item.kind == MediaKind.AUDIO) }
    val video = item.kind == MediaKind.VIDEO
    val total = duration.toFloat()
    fun nudge(start: Boolean, byMs: Float) {
        range = if (start) (range.start + byMs).coerceIn(0f, range.endInclusive - MIN_CUT_MS)..range.endInclusive
        else range.start..(range.endInclusive + byMs).coerceIn(range.start + MIN_CUT_MS, total)
    }
    fun save() {
        val start = range.start.toLong()
        val end = range.endInclusive.toLong()
        val message = when {
            !MediaTools.supported -> "Cutting needs Android 10 or newer."
            end - start < MIN_CUT_MS -> "Pick at least a second."
            // The whole file asks for no clipping, so Transformer copies it as it is.
            !MediaTools.cut(context, item, start, if (end >= duration) androidx.media3.common.C.TIME_END_OF_SOURCE else end, audioOnly) ->
                "Wait for the file being saved to finish."
            else -> null
        }
        if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show() else onDismiss()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Cinema.Sheet) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp).navigationBarsPadding()) {
            Text("Cut", style = MaterialTheme.typography.headlineSmall)
            Text(item.title, style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(14.dp))
            if (duration <= 0) {
                Text("Couldn't read this file's length, so it can't be cut.", style = MaterialTheme.typography.bodyMedium)
                return@Column
            }
            if (video) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    FrameAt(item.path, range.start, "Start", Modifier.weight(1f))
                    FrameAt(item.path, range.endInclusive, "End", Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
            }
            RangeSlider(
                value = range,
                onValueChange = { if (it.endInclusive - it.start >= MIN_CUT_MS) range = it },
                valueRange = 0f..total,
                colors = SliderDefaults.colors(thumbColor = Cinema.AccentText, activeTrackColor = Cinema.AccentText),
            )
            EdgeRow("Start", range.start, { nudge(true, -1000f) }, { nudge(true, 1000f) })
            EdgeRow("End", range.endInclusive, { nudge(false, -1000f) }, { nudge(false, 1000f) })
            Text(
                "Length ${formatDuration(((range.endInclusive - range.start) / 1000).toInt())}",
                Modifier.padding(vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = Cinema.TextDim,
            )
            if (video) Row(Modifier.clickable { audioOnly = !audioOnly }, verticalAlignment = Alignment.CenterVertically) {
                Checkbox(audioOnly, { audioOnly = it })
                Text("Audio only (.m4a)", style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(10.dp))
            PrimaryButton("Save copy", icon = Icons.Rounded.ContentCut, onClick = ::save)
            Text(
                "Saved to ${if (audioOnly) "Music" else "Movies"}/MACP. The original isn't changed.",
                Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim,
            )
        }
    }
}

private const val MIN_CUT_MS = 1000f

@Composable
private fun EdgeRow(label: String, atMs: Float, onBack: () -> Unit, onForward: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(52.dp), style = MaterialTheme.typography.labelLarge, color = Cinema.TextDim)
        TextButton(onClick = onBack) { Text("−1s") }
        Text(formatDuration((atMs / 1000).toInt()), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        TextButton(onClick = onForward) { Text("+1s") }
    }
}

/** The video frame at [atMs] (to the second), so the cut points can be seen; the last one stays up while the next loads. */
@Composable
private fun FrameAt(path: String, atMs: Float, label: String, modifier: Modifier) {
    val second = (atMs / 1000).toLong()
    val frame by produceState<ImageBitmap?>(null, path, second) {
        delay(150) // a handle being dragged passes many seconds: decode where it settles
        value = withContext(Dispatchers.IO) { frameOf(path, second * 1_000_000) }?.asImageBitmap() ?: value
    }
    Column(modifier) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Cinema.PanelHigh)) {
            frame?.let { Image(it, label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Text(label, style = MaterialTheme.typography.labelMedium, color = Cinema.TextDim)
    }
}

private fun durationOf(path: String): Long = withRetriever(path) { it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() } ?: 0L

private fun frameOf(path: String, atUs: Long): Bitmap? = withRetriever(path) {
    if (Build.VERSION.SDK_INT >= 27) it.getScaledFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST, 480, 270)
    else it.getFrameAtTime(atUs, MediaMetadataRetriever.OPTION_CLOSEST)
}

private fun <T> withRetriever(path: String, block: (MediaMetadataRetriever) -> T?): T? {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(path)
        block(retriever)
    } catch (e: Exception) {
        null
    } finally {
        runCatching { retriever.release() }
    }
}

/**
 * A strip above the tab bar while Save as audio or Cut runs: what's being made, how far along, Cancel. When a batch
 * ends it says where the files went (or why not) and has the Video and Music lists re-read.
 */
@Composable
fun ExportStrip(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val progress by MediaTools.progress.collectAsState()
    val outcome by MediaTools.outcome.collectAsState()
    LaunchedEffect(outcome) {
        val o = outcome ?: return@LaunchedEffect
        val text = when {
            o.cancelled && o.saved == 0 -> "Cancelled"
            o.failed == 0 -> "Saved ${if (o.saved == 1) "to" else "${o.saved} files to"} ${o.folder}"
            o.saved == 0 -> "Couldn't save: ${o.error}"
            else -> "Saved ${o.saved} to ${o.folder}; ${o.failed} failed (${o.error})"
        }
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
        MediaTools.outcome.value = null
        if (o.saved > 0) AppEvents.resumed.value++ // the new files appear in Video / Music
    }
    val p = progress ?: return
    Row(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Cinema.PanelHigh)
            .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (p.percent >= 0) CircularProgressIndicator({ p.percent / 100f }, Modifier.size(28.dp), color = Cinema.AccentText, strokeWidth = 3.dp)
        else CircularProgressIndicator(Modifier.size(28.dp), color = Cinema.AccentText, strokeWidth = 3.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("Saving “${p.title}”", style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val count = if (p.count > 1) "${p.index} of ${p.count}" else null
            val percent = if (p.percent >= 0) "${p.percent}%" else "Starting…"
            Text(listOfNotNull(count, percent).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = Cinema.TextDim)
        }
        TextButton(onClick = MediaTools::cancel) { Text("Cancel") }
    }
}
