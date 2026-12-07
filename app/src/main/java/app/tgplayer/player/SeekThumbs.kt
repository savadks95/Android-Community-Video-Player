package app.tgplayer.player

import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import android.os.Build
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.tgplayer.data.Jellyfin
import app.tgplayer.data.Trickplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Seek preview pictures for one Jellyfin video, from its trickplay set. A sheet decodes to ~23 MB, so each one is
 * kept as its (few hundred KB) JPEG, and only the asked-for picture is decoded from it.
 * tails: sheets stay in memory while the video plays (~4 MB for a two-hour film); add an LRU if that grows.
 */
class SeekThumbs(private val itemId: String, private val t: Trickplay) {
    private val sheets = HashMap<Int, ByteArray>()

    /** Width over height of a picture, for laying out its frame before it loads. */
    val aspect get() = t.width.toFloat() / t.height

    /** The picture shown for [positionMs]: pictures change every interval, so callers key on this. */
    fun index(positionMs: Long): Int = (positionMs / t.intervalMs).toInt().coerceIn(0, t.count - 1)

    /** Picture [index], or null when the server can't give it. */
    suspend fun picture(index: Int): ImageBitmap? = withContext(Dispatchers.IO) {
        val perSheet = t.tileWidth * t.tileHeight
        val sheet = index / perSheet
        val bytes = synchronized(sheets) { sheets[sheet] }
            ?: Jellyfin.trickplaySheet(itemId, t.width, sheet)?.also { synchronized(sheets) { sheets[sheet] = it } }
            ?: return@withContext null
        val k = index % perSheet
        val x = (k % t.tileWidth) * t.width
        val y = (k / t.tileWidth) * t.height
        runCatching {
            val decoder = if (Build.VERSION.SDK_INT >= 31) BitmapRegionDecoder.newInstance(bytes, 0, bytes.size)
            else @Suppress("DEPRECATION") BitmapRegionDecoder.newInstance(bytes, 0, bytes.size, false)
            try {
                decoder?.decodeRegion(Rect(x, y, x + t.width, y + t.height), null)?.asImageBitmap()
            } finally {
                decoder?.recycle()
            }
        }.getOrNull()
    }
}
