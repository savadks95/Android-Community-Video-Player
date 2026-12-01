package app.tgplayer.local

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.Settings
import app.tgplayer.data.MediaKind
import app.tgplayer.data.playableKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * True unless [uri] is a `file://` path whose file no longer exists — so deleted local files drop out
 * of resume/"Continue watching" lists (the history table keeps a row per played file and is not pruned
 * on delete). Non-`file://` URIs (http/ftp/smb network links) are kept: their reachability isn't a cheap
 * local check. Matches [LocalMedia.videos], which already filters MediaStore rows by `File(path).exists()`.
 */
fun fileUriPresent(uri: String): Boolean = runCatching {
    val u = java.net.URI(uri)
    if (u.scheme != "file") true else u.path?.let { File(it).exists() } ?: true
}.getOrDefault(true)

/**
 * Android 11+: a one-tap system delete-confirm request for [uris] (MediaStore `content://` items). Nothing is
 * deleted until the user approves the dialog the caller launches. Returns null on older Android.
 * tails: the pre-11 path (Q `RecoverableSecurityException` / legacy `WRITE_EXTERNAL_STORAGE`) isn't handled —
 * [mediaDeleteNow] is a best-effort fallback there. Realistic base is 11+ (targetSdk 37). Upgrade: add the Q flow.
 */
fun mediaDeleteRequest(context: Context, uris: List<Uri>): IntentSender? =
    if (Build.VERSION.SDK_INT >= 30 && uris.isNotEmpty())
        MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender
    else null

/** Best-effort direct delete for pre-Android-11; returns how many MediaStore rows were removed. */
suspend fun mediaDeleteNow(context: Context, uris: List<Uri>): Int = withContext(Dispatchers.IO) {
    uris.count { runCatching { context.contentResolver.delete(it, null, null) > 0 }.getOrDefault(false) }
}

/** A playable file on the phone. [uri] is a file:// URI, which the player and history key on. */
data class LocalItem(
    val path: String,
    val title: String,
    val kind: MediaKind,
    val sizeBytes: Long,
    val modified: Long,
    val durationMs: Long = 0,
    val artist: String? = null,
    val album: String? = null,
    val albumId: Long = 0,
    val track: Int = 0,
    /** MediaStore `content://` id, set for library items (video/music); null for folder-browser files. Used to delete. */
    val contentUri: String? = null,
) {
    val uri: String get() = Uri.fromFile(File(path)).toString()
}

/** A row in the file browser: a folder or a playable file. */
data class Entry(val file: File, val item: LocalItem?) {
    val isDir get() = item == null
}

/**
 * Files on the phone: the media-permission gate, a folder browser, and MediaStore libraries.
 *
 * With the media permissions the folder browser still works on file paths, but Android 11+ shows it only
 * folders and media files (no all-files access, which Google Play allows only for file managers). Subtitle
 * files beside a local video are then not visible; the player's "Load subtitle file…" opens them instead.
 */
object LocalMedia {
    /** What to ask for: videos and music on Android 13+, the storage permission before. */
    val permissions: Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.READ_MEDIA_AUDIO)
        else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun hasAccess(context: Context): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    /** This app's page in system settings, for when the permission was denied for good. */
    fun appSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))

    /** Internal storage first, then SD cards / USB drives. */
    fun roots(context: Context): List<Pair<String, File>> {
        val internal = "Internal storage" to Environment.getExternalStorageDirectory()
        val removable = context.getExternalFilesDirs(null).drop(1).mapNotNull { dir ->
            dir?.path?.substringBefore("/Android/")?.let { File(it) }?.takeIf { it.canRead() }
        }.mapIndexed { i, f -> (if (i == 0) "SD card" else "External drive ${i + 1}") to f }
        return listOf(internal) + removable
    }

    /** Folders first, then playable files, both by name. Other files (PDFs, APKs…) are hidden. */
    suspend fun list(dir: File, showHidden: Boolean): List<Entry> = withContext(Dispatchers.IO) {
        val children = dir.listFiles().orEmpty().filter { showHidden || !it.name.startsWith('.') }
        val folders = children.filter { it.isDirectory }.sortedBy { it.name.lowercase() }.map { Entry(it, null) }
        val files = children.filter { it.isFile }.mapNotNull { f -> itemOf(f)?.let { Entry(f, it) } }.sortedBy { it.file.name.lowercase() }
        folders + files
    }

    fun itemOf(f: File): LocalItem? {
        val kind = playableKind(null, f.name) ?: return null
        return LocalItem(f.path, f.nameWithoutExtension, kind, f.length(), f.lastModified())
    }

    /** True if [path] is a user-hidden folder/file, or sits inside one (kept out of Videos/Music and Browse). */
    fun isExcluded(path: String): Boolean =
        app.tgplayer.data.Settings.excludedFolders.any { val e = it.trimEnd('/'); path == e || path.startsWith("$e/") }

    /**
     * MediaStore `content://` URIs for the media files at [paths] that the app can see, for a system delete
     * request. Non-media files aren't visible under the media permissions, so they come back empty (deleted
     * best-effort by the caller as plain files). Blocking I/O.
     */
    @Suppress("DEPRECATION")
    suspend fun contentUrisFor(context: Context, paths: Collection<String>): List<Uri> = withContext(Dispatchers.IO) {
        if (paths.isEmpty()) return@withContext emptyList()
        val wanted = paths.toHashSet()
        buildList {
            for (base in listOf(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)) {
                context.contentResolver.query(base, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        if (c.getString(1) in wanted) add(ContentUris.withAppendedId(base, c.getLong(0)))
                    }
                }
            }
        }
    }

    /** Every video on the phone (MediaStore), newest first, for the Video tab's grid. */
    suspend fun allVideos(context: Context): List<LocalItem> = withContext(Dispatchers.IO) {
        videos(context).sortedByDescending { it.modified }
    }

    @Suppress("DEPRECATION") // DATA is still filled in, and media files at those paths are readable with the media permissions
    private fun videos(context: Context): List<LocalItem> {
        val cols = arrayOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DATA, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE, MediaStore.Video.Media.DATE_MODIFIED)
        return context.contentResolver.query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, null, null, null)?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val path = c.getString(1) ?: continue
                    val content = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0)).toString()
                    add(LocalItem(path, File(path).nameWithoutExtension, MediaKind.VIDEO, c.getLong(3), c.getLong(4) * 1000, c.getLong(2), contentUri = content))
                }
            }
        }.orEmpty().filter { File(it.path).exists() && !isExcluded(it.path) }
    }

    /** Folders whose audio is chat voice notes and recordings, not music (lower-case path fragments). */
    private val NOT_MUSIC_DIRS = listOf(
        "/whatsapp", "/android/media/com.whatsapp", "/telegram", "/android/media/org.telegram",
        "/signal", "/messenger", "/recordings", "/voice recorder", "/voicerecorder",
    )
    private const val MIN_SONG_MS = 30_000L

    /**
     * The phone's music library, the way music apps read it: MediaStore's own "music" flag, minus ringtones,
     * notifications, alarms, podcasts, audiobooks and recordings. With [hideChatAudio], also minus clips under
     * 30 s and files in chat-app folders (WhatsApp, Telegram…), since those voice notes are tagged as music too.
     */
    @Suppress("DEPRECATION")
    suspend fun songs(context: Context, hideChatAudio: Boolean = true): List<LocalItem> = withContext(Dispatchers.IO) {
        val cols = arrayOf(
            MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.SIZE, MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.ALBUM, MediaStore.Audio.Media.ALBUM_ID, MediaStore.Audio.Media.TRACK,
        )
        val where = buildList {
            add("${MediaStore.Audio.Media.IS_MUSIC} != 0")
            add("${MediaStore.Audio.Media.IS_RINGTONE} = 0")
            add("${MediaStore.Audio.Media.IS_NOTIFICATION} = 0")
            add("${MediaStore.Audio.Media.IS_ALARM} = 0")
            add("${MediaStore.Audio.Media.IS_PODCAST} = 0")
            if (Build.VERSION.SDK_INT >= 29) add("${MediaStore.Audio.Media.IS_AUDIOBOOK} = 0")
            if (Build.VERSION.SDK_INT >= 31) add("${MediaStore.Audio.Media.IS_RECORDING} = 0")
            if (hideChatAudio) add("${MediaStore.Audio.Media.DURATION} >= $MIN_SONG_MS")
        }.joinToString(" AND ")
        context.contentResolver.query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols, where, null, "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE")?.use { c ->
            buildList {
                while (c.moveToNext()) {
                    val path = c.getString(0) ?: continue
                    if (isExcluded(path)) continue
                    if (hideChatAudio && path.lowercase().let { p -> NOT_MUSIC_DIRS.any { it in p } }) continue
                    val artist = c.getString(2)?.takeIf { it != MediaStore.UNKNOWN_STRING }
                    val album = c.getString(6)?.takeIf { it.isNotBlank() }
                    // TRACK is disc*1000+track on many files; keep the track part.
                    add(
                        LocalItem(
                            path, c.getString(1) ?: File(path).nameWithoutExtension, MediaKind.AUDIO, c.getLong(4), c.getLong(5) * 1000,
                            c.getLong(3), artist, album, c.getLong(7), c.getInt(8) % 1000,
                        ),
                    )
                }
            }
        }.orEmpty()
    }

    /**
     * Subtitle files next to a video with the same base name (movie.mkv → movie.srt, movie.en.srt…).
     * [folderSubs] is the folder's [subtitleFilesIn]; a playlist passes one shared list per folder, because
     * listing a big folder (WhatsApp Video) once per video made opening it take seconds.
     */
    fun sidecarSubtitles(videoPath: String, folderSubs: List<File> = subtitleFilesIn(File(videoPath).parentFile)): List<File> {
        val name = File(videoPath).name
        return folderSubs.filter { isSidecar(name, it.name) }.sortedBy { it.name }
    }

    /** Just the subtitle files in [dir] (usually none), so matching them against videos is cheap. Blocking I/O. */
    fun subtitleFilesIn(dir: File?): List<File> =
        dir?.listFiles().orEmpty().filter { it.name.substringAfterLast('.', "").lowercase() in SUBTITLE_EXT }

    /** [fileName] is a subtitle for [videoName]: same base name, maybe a language tag (movie.en.srt). */
    fun isSidecar(videoName: String, fileName: String): Boolean {
        val base = videoName.substringBeforeLast('.')
        val name = fileName.substringBeforeLast('.')
        return fileName.substringAfterLast('.', "").lowercase() in SUBTITLE_EXT && (name == base || name.startsWith("$base."))
    }

    val SUBTITLE_EXT = setOf("srt", "vtt", "ass", "ssa", "ttml")
}
