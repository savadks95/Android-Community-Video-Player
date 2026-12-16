package app.macp.local

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import app.macp.data.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Save as audio and Cut: a new file made from a video or song on the phone with Media3 Transformer, which uses the
 * phone's own decoders and encoders (no FFmpeg). Audio the MP4 muxer takes (AAC) is copied as it is, anything else is
 * re-encoded to AAC, so audio comes out as .m4a, not .mp3: Android has no MP3 encoder. A cut video is copied too, with
 * only the stretch before its first keyframe re-encoded. Results are filed through MediaStore in Music/MACP or
 * Movies/MACP, so they show in the Music and Video tabs; the original file is never changed.
 *
 * One batch runs at a time (several videos to audio run one after another); [progress] and [outcome] are for the UI.
 * tails: runs in the app process without a foreground service, so Android may stop a long export once the app has been
 * in the background a while. Move [start]'s loop into a foreground service if that shows up in practice.
 */
// ExperimentalApi: experimentalSetTrimOptimizationEnabled, the copy-don't-re-encode cut.
@OptIn(UnstableApi::class, ExperimentalApi::class)
object MediaTools {
    /** The file being made: [index] of [count], [percent] 0–100 or -1 while Transformer can't tell yet. */
    data class Progress(val title: String, val index: Int, val count: Int, val percent: Int)

    /** How the last batch went, shown once and then cleared by the UI. */
    data class Outcome(val saved: Int, val failed: Int, val folder: String, val error: String?, val cancelled: Boolean)

    private val _progress = MutableStateFlow<Progress?>(null)
    val progress: StateFlow<Progress?> = _progress
    val outcome = MutableStateFlow<Outcome?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var batch: Job? = null

    val busy: Boolean get() = batch?.isActive == true

    /** Filing into Music/Movies through MediaStore without a storage permission needs Android 10. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 29

    private class Request(val item: LocalItem, val audioOnly: Boolean, val startMs: Long = 0, val endMs: Long = C.TIME_END_OF_SOURCE) {
        val clipped get() = startMs > 0 || endMs != C.TIME_END_OF_SOURCE
    }

    /** Each of [items]' sound as an .m4a in Music/MACP. False when another export is running. */
    fun saveAsAudio(context: Context, items: List<LocalItem>): Boolean = start(context, items.map { Request(it, audioOnly = true) })

    /** [startMs]–[endMs] of [item] as a new file; a song, or a video with [audioOnly], becomes .m4a. False when busy. */
    fun cut(context: Context, item: LocalItem, startMs: Long, endMs: Long, audioOnly: Boolean): Boolean =
        start(context, listOf(Request(item, audioOnly || item.kind == MediaKind.AUDIO, startMs, endMs)))

    fun cancel() {
        batch?.cancel()
    }

    private fun start(context: Context, requests: List<Request>): Boolean {
        if (busy || requests.isEmpty() || !supported) return false
        val app = context.applicationContext
        val folder = if (requests.all { it.audioOnly }) "Music/MACP" else "Movies/MACP"
        outcome.value = null
        batch = scope.launch {
            var saved = 0
            var failed = 0
            var error: String? = null
            var cancelled = false
            try {
                requests.forEachIndexed { i, r ->
                    _progress.value = Progress(r.item.title, i + 1, requests.size, -1)
                    try {
                        export(app, r) { p -> _progress.value = Progress(r.item.title, i + 1, requests.size, p) }
                        saved++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        failed++
                        error = (e as? ExportException)?.let(::friendly) ?: e.message ?: "Something went wrong"
                    }
                }
            } catch (e: CancellationException) {
                cancelled = true
            } finally {
                _progress.value = null
                outcome.value = Outcome(saved, failed, folder, error, cancelled)
            }
        }
        return true
    }

    private suspend fun export(context: Context, r: Request, onProgress: (Int) -> Unit) {
        if (Build.VERSION.SDK_INT < 29) error("Needs Android 10 or newer") // [start] already refuses; this tells lint
        val ext = if (r.audioOnly) "m4a" else "mp4"
        // One export at a time, so one scratch name; the cache dir is app-private and cleared by Android when short.
        val temp = File(context.cacheDir, "export/out.$ext").apply { parentFile?.mkdirs(); delete() }
        try {
            val media = MediaItem.Builder().setUri(Uri.fromFile(File(r.item.path))).apply {
                if (r.clipped) setClippingConfiguration(
                    MediaItem.ClippingConfiguration.Builder().setStartPositionMs(r.startMs).setEndPositionMs(r.endMs).build(),
                )
            }.build()
            transform(context, EditedMediaItem.Builder(media).setRemoveVideo(r.audioOnly).build(), temp.path, trim = r.clipped && !r.audioOnly, onProgress)
            val name = outputName(r.item.title, if (r.clipped) " (cut)" else "", ext)
            publishToMediaStore(context, temp, name, if (r.audioOnly) "audio/mp4" else "video/mp4", r.audioOnly)
        } finally {
            temp.delete()
        }
    }

    /** Runs one Transformer export to [out]; cancelling the coroutine cancels the export. */
    private suspend fun transform(context: Context, item: EditedMediaItem, out: String, trim: Boolean, onProgress: (Int) -> Unit) = coroutineScope {
        val done = CompletableDeferred<Unit>()
        val transformer = Transformer.Builder(context)
            // A cut copies the video and re-encodes only up to the first keyframe after the start (MP4 input; others re-encode).
            .experimentalSetTrimOptimizationEnabled(trim)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    done.complete(Unit)
                }

                override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                    done.completeExceptionally(exportException)
                }
            })
            .build()
        transformer.start(item, out)
        val poll = launch {
            val holder = ProgressHolder()
            while (true) {
                if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress)
                delay(500)
            }
        }
        try {
            done.await()
        } catch (e: CancellationException) {
            transformer.cancel()
            throw e
        } finally {
            poll.cancel()
        }
    }

    private fun friendly(e: ExportException): String = when (e.errorCode) {
        ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
        -> "This phone can't convert this file's format"
        ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION -> "Couldn't read the file"
        else -> "Couldn't convert (${e.errorCodeName})"
    }
}

/**
 * Copies [file] into Music/MACP ([audio]) or Movies/MACP as [name] through MediaStore, which needs no storage
 * permission on Android 10+. A half-written entry is removed on failure. Used by [MediaTools] and [Locker].
 */
@RequiresApi(29)
internal suspend fun publishToMediaStore(context: Context, file: File, name: String, mime: String, audio: Boolean) = withContext(Dispatchers.IO) {
    check(file.length() > 0) { "The file is empty" }
    val resolver = context.contentResolver
    val collection =
        if (audio) MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        else MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, (if (audio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES) + "/MACP")
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = resolver.insert(collection, values) ?: error("Couldn't create the file in ${if (audio) "Music" else "Movies"}")
    try {
        resolver.openOutputStream(uri)?.use { out -> file.inputStream().use { it.copyTo(out) } } ?: error("Couldn't write the file")
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (e: Exception) {
        runCatching { resolver.delete(uri, null, null) }
        throw e
    }
}

/** A file name for an export of [title]: characters file systems refuse swapped for "_", kept to a sane length. */
internal fun outputName(title: String, suffix: String, ext: String): String =
    title.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), "_").trim().take(120).ifEmpty { "MACP" } + "$suffix.$ext"
