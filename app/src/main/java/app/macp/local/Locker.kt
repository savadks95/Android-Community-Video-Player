package app.macp.local

import android.content.Context
import android.net.Uri
import android.os.Build
import android.webkit.MimeTypeMap
import app.macp.data.MediaKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The Locker: videos (and songs) moved into MACP's private storage, where the gallery, other apps and file managers
 * can't see them, opened only behind the phone's own screen lock ([app.macp.ui.LockerScreen]).
 *
 * Moving in is copy-then-delete: [copyIn] copies and checks the size, then the caller deletes the originals through
 * Android's delete dialog and calls [discard] if that's refused, so a file is never in neither place. Moving out
 * files the copy in Movies/MACP or Music/MACP. Locked files are app data: uninstalling MACP or clearing its storage
 * deletes them, which the UI warns about before the first move. Playing them leaves no history ([owns]).
 * tails: Android 11+ only, the first release with a one-dialog delete of other apps' files (createDeleteRequest);
 * older phones would need the per-file RecoverableSecurityException flow.
 */
object Locker {
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 30

    private fun dir(context: Context) = File(context.filesDir, "locker")

    /** True if [uri] is a file in the Locker: the player keeps no history or resume point for it. */
    fun owns(context: Context, uri: String): Boolean =
        uri.startsWith(Uri.fromFile(dir(context)).toString() + "/")

    /** What's locked, newest first. */
    suspend fun list(context: Context): List<LocalItem> = withContext(Dispatchers.IO) {
        dir(context).listFiles().orEmpty().filter { it.isFile }.mapNotNull(LocalMedia::itemOf).sortedByDescending { it.modified }
    }

    /**
     * Copies [items] into the Locker and returns the copies, each checked to be the original's full size. On any
     * failure (no space, unreadable) the copies made so far are removed and the error is thrown: nothing is half-locked.
     */
    suspend fun copyIn(context: Context, items: List<LocalItem>): List<File> = withContext(Dispatchers.IO) {
        val target = dir(context).apply { mkdirs() }
        val needed = items.sumOf { File(it.path).length() }
        check(target.usableSpace > needed + RESERVE_BYTES) { "Not enough free space to lock ${if (items.size == 1) "this file" else "these files"}" }
        val copies = ArrayList<File>()
        try {
            for (item in items) {
                val source = File(item.path)
                val copy = uniqueFile(target, source.name)
                copies += copy
                source.copyTo(copy)
                check(copy.length() == source.length()) { "Copying ${source.name} didn't finish" }
                copy.setLastModified(System.currentTimeMillis()) // newest first in the Locker
            }
            copies
        } catch (e: Exception) {
            copies.forEach { it.delete() }
            throw e
        }
    }

    /** Removes copies whose originals weren't deleted after all (the delete dialog was refused). */
    suspend fun discard(copies: List<File>) = withContext(Dispatchers.IO) { copies.forEach { it.delete() } }

    /** Moves [item] back out to Movies/MACP (Music/MACP for audio), then removes the locked copy. */
    suspend fun moveOut(context: Context, item: LocalItem) {
        if (Build.VERSION.SDK_INT < 29) error("Needs Android 10 or newer")
        val file = File(item.path)
        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase())
            ?: if (item.kind == MediaKind.AUDIO) "audio/*" else "video/*"
        publishToMediaStore(context, file, file.name, mime, audio = item.kind == MediaKind.AUDIO)
        withContext(Dispatchers.IO) { file.delete() }
    }

    /** Deletes a locked file for good. */
    suspend fun delete(item: LocalItem) = withContext(Dispatchers.IO) { File(item.path).delete() }

    /** Room left on the phone after locking, so a move never fills it to the last byte. */
    private const val RESERVE_BYTES = 200L shl 20
}

/** [name] in [dir], or "name (2).ext", "name (3).ext"… when taken. */
internal fun uniqueFile(dir: File, name: String): File {
    var file = File(dir, name)
    val base = name.substringBeforeLast('.')
    val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    var n = 2
    while (file.exists()) file = File(dir, "$base (${n++})$ext")
    return file
}
