package app.macp.player

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSession.MediaItemsWithStartPosition
import app.macp.data.Fuzzy
import app.macp.data.RadioBrowser
import app.macp.data.Settings
import app.macp.data.Store
import app.macp.local.LocalItem
import app.macp.local.LocalMedia
import app.macp.ui.albums
import app.macp.ui.artists
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * The music Android Auto (and the other controllers [PlaybackService.onGetSession] trusts: Assistant, System UI) can
 * browse, search and ask for by voice. Built from MACP's clean-room spec (section 4) and the public Media3 docs.
 * Only MediaStore songs are listed, so Locker files (app-private storage) never appear; radio only when unlocked.
 */
@OptIn(UnstableApi::class)
internal class CarLibrary(private val context: Context) : MediaLibrarySession.Callback {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    fun release() = scope.cancel()

    private var cached: List<LocalItem>? = null
    private var cachedAt = 0L

    /** The Music tab's songs, re-read at most once a minute (a car opens many lists in a row). */
    private suspend fun songs(): List<LocalItem> {
        val now = System.currentTimeMillis()
        cached?.takeIf { now - cachedAt < 60_000 }?.let { return it }
        val fresh = if (LocalMedia.hasAccess(context)) LocalMedia.songs(context, Settings.hideChatAudio) else emptyList()
        cached = fresh
        cachedAt = now
        return fresh
    }

    private suspend fun recentPaths(): List<String> =
        Store.recentHistory(100).mapNotNull { h -> Uri.parse(h.uri).takeIf { it.scheme == "file" }?.path }

    private suspend fun songsOf(list: String) = CarTree.songsOf(list, songs(), Store.playlists(), if (list == CarTree.RECENT) recentPaths() else emptyList())

    /** Runs [block] on the main thread's coroutine scope as the future Media3 waits for. */
    private fun <T> future(block: suspend () -> T): ListenableFuture<T> = SettableFuture.create<T>().also { f ->
        scope.launch {
            try {
                f.set(block())
            } catch (e: CancellationException) {
                f.cancel(false)
                throw e
            } catch (e: Exception) {
                f.setException(e)
            }
        }
    }

    // ─── Browsing ────────────────────────────────────────────────────────────

    override fun onGetLibraryRoot(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, params: LibraryParams?): ListenableFuture<LibraryResult<MediaItem>> {
        // Plain lists everywhere: the car would show grid tiles without cover art otherwise.
        val style = Bundle().apply {
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
            putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM)
        }
        val root = folder(CarTree.ROOT, "MACP", MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
        return Futures.immediateFuture(LibraryResult.ofItem(root, LibraryParams.Builder().setExtras(style).build()))
    }

    override fun onGetChildren(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, parentId: String, page: Int, pageSize: Int, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future {
        val items = children(parentId) ?: return@future LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
        LibraryResult.ofItemList(CarTree.page(items, page, pageSize), params)
    }

    private suspend fun children(id: String): List<MediaItem>? = when (id) {
        CarTree.ROOT -> listOfNotNull(
            folder(CarTree.RECENT, "Recently played", MediaMetadata.MEDIA_TYPE_PLAYLIST),
            folder(CarTree.PLAYLISTS, "Playlists", MediaMetadata.MEDIA_TYPE_FOLDER_PLAYLISTS),
            folder(CarTree.ALBUMS, "Albums", MediaMetadata.MEDIA_TYPE_FOLDER_ALBUMS),
            folder(CarTree.ARTISTS, "Artists", MediaMetadata.MEDIA_TYPE_FOLDER_ARTISTS),
            folder(CarTree.SONGS, "All songs", MediaMetadata.MEDIA_TYPE_PLAYLIST),
            folder(CarTree.RADIO, "Radio favourites", MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS).takeIf { Settings.internetRadio },
        )
        CarTree.PLAYLISTS -> Store.playlists().map { folder(CarTree.playlist(it.id), it.name, MediaMetadata.MEDIA_TYPE_PLAYLIST, plural(it.paths.size, "song")) }
        CarTree.ALBUMS -> songs().albums().map { folder(CarTree.album(it.key), it.name, MediaMetadata.MEDIA_TYPE_ALBUM, it.artist) }
        CarTree.ARTISTS -> songs().artists().map { folder(CarTree.artist(it.name), it.name, MediaMetadata.MEDIA_TYPE_ARTIST, plural(it.songs.size, "song")) }
        CarTree.RADIO -> if (!Settings.internetRadio) emptyList() else RadioBrowser.favourites().map { s ->
            item(CarTree.entry(CarTree.RADIO, s.uuid), s.name, s.tags.ifBlank { null }, MediaMetadata.MEDIA_TYPE_RADIO_STATION)
        }
        else -> songsOf(id)?.let { songs -> songList(id, songs) }
    }

    /** A song list as the car shows it: "Play all" first, then each song. */
    private fun songList(list: String, songs: List<LocalItem>): List<MediaItem> =
        if (songs.isEmpty()) emptyList()
        else listOf(item(CarTree.entry(list, CarTree.ALL), "Play all", plural(songs.size, "song"), MediaMetadata.MEDIA_TYPE_PLAYLIST)) +
            songs.map { s -> item(CarTree.entry(list, s.path), s.title, s.artist, MediaMetadata.MEDIA_TYPE_MUSIC, s.durationMs) }

    // ─── Search ──────────────────────────────────────────────────────────────

    override fun onSearch(session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, params: LibraryParams?): ListenableFuture<LibraryResult<Void>> = future {
        session.notifySearchResultChanged(browser, query, search(query).size, params)
        LibraryResult.ofVoid()
    }

    override fun onGetSearchResult(
        session: MediaLibrarySession, browser: MediaSession.ControllerInfo, query: String, page: Int, pageSize: Int, params: LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = future { LibraryResult.ofItemList(CarTree.page(search(query), page, pageSize), params) }

    /** Playlists named like [query], then matching songs (a result plays on through All songs). */
    private suspend fun search(query: String): List<MediaItem> =
        Fuzzy.filter(query, Store.playlists()) { arrayOf(it.name) }
            .map { folder(CarTree.playlist(it.id), it.name, MediaMetadata.MEDIA_TYPE_PLAYLIST, plural(it.paths.size, "song")) } +
            CarTree.matches(query, songs()).take(50).map { s -> item(CarTree.entry(CarTree.SONGS, s.path), s.title, s.artist, MediaMetadata.MEDIA_TYPE_MUSIC, s.durationMs) }

    // ─── Playing what the car picked ─────────────────────────────────────────

    // The app's own screens send ready items (with a URI): those pass through untouched. The car sends only ids from
    // the tree above, or an empty item with a voice query, which become the real songs here.

    override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
        if (mediaItems.all { it.localConfiguration != null }) super.onAddMediaItems(session, controller, mediaItems)
        else future { mediaItems.flatMap { request -> resolve(request)?.let { it.mediaItems.subList(it.startIndex, it.mediaItems.size) }.orEmpty() }.toMutableList() }

    override fun onSetMediaItems(
        session: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>, startIndex: Int, startPositionMs: Long,
    ): ListenableFuture<MediaItemsWithStartPosition> =
        if (mediaItems.all { it.localConfiguration != null }) super.onSetMediaItems(session, controller, mediaItems, startIndex, startPositionMs)
        else future {
            val one = mediaItems.singleOrNull()
            if (one != null) resolve(one) ?: throw IllegalArgumentException("Nothing to play for ${one.mediaId}")
            else MediaItemsWithStartPosition(mediaItems.mapNotNull { r -> resolve(r)?.let { it.mediaItems.getOrNull(it.startIndex) } }, startIndex, startPositionMs)
        }

    /** A picked entry as its whole list, starting at it; a voice query as what it names. Null when it's gone. */
    private suspend fun resolve(request: MediaItem): MediaItemsWithStartPosition? {
        request.localConfiguration?.let { return MediaItemsWithStartPosition(listOf(request), 0, 0) }
        val query = request.requestMetadata.searchQuery
        if (request.mediaId.isEmpty() && query != null) {
            val songs = CarTree.voice(query, songs(), Store.playlists())
            return songs.takeIf { it.isNotEmpty() }?.let { MediaItemsWithStartPosition(it.map(::playable), 0, 0) }
        }
        val (list, key) = CarTree.split(request.mediaId) ?: return null
        if (list == CarTree.RADIO) {
            val s = RadioBrowser.favourites().firstOrNull { it.uuid == key }?.takeIf { Settings.internetRadio } ?: return null
            val station = MediaItem.Builder().setMediaId(s.url).setUri(s.url)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(s.name).setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION).build()).build()
            return MediaItemsWithStartPosition(listOf(station), 0, 0)
        }
        val songs = songsOf(list)?.takeIf { it.isNotEmpty() } ?: return null
        val index = if (key == CarTree.ALL) 0 else songs.indexOfFirst { it.path == key }.takeIf { it >= 0 } ?: return null
        val start = if (Settings.resume && key != CarTree.ALL) Store.history(songs[index].uri)?.takeIf { it.positionMs > 5_000 && it.fraction < 0.95f }?.positionMs ?: 0L else 0L
        return MediaItemsWithStartPosition(songs.map(::playable), index, start)
    }

    /** The item the player screen builds for a song: media id = file URI, which history and lyrics key on. */
    private fun playable(s: LocalItem): MediaItem = MediaItem.Builder().setMediaId(s.uri).setUri(s.uri)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(s.title).setArtist(s.artist).setAlbumTitle(s.album).setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC).build())
        .build()

    // tails: no cover art in the car's lists (MediaStore album art needs a permission the car app lacks); add a small
    // ContentProvider serving album art if lists look bare. The playing song's cover comes from its tags as usual.
    private fun folder(id: String, title: String, type: Int, subtitle: String? = null) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(title).setArtist(subtitle).setIsBrowsable(true).setIsPlayable(false).setMediaType(type).build())
        .build()

    private fun item(id: String, title: String, subtitle: String?, type: Int, durationMs: Long = 0) = MediaItem.Builder().setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setArtist(subtitle).setIsBrowsable(false).setIsPlayable(true).setMediaType(type)
                .apply { if (durationMs > 0) setDurationMs(durationMs) }.build(),
        )
        .build()

    private fun plural(n: Int, one: String) = "$n $one" + if (n == 1) "" else "s"
}

/** The car tree's ids, lists, paging and matching: plain Kotlin, so [CarTreeTest] can check it. */
internal object CarTree {
    const val ROOT = "root"
    const val RECENT = "recent"
    const val PLAYLISTS = "playlists"
    const val ALBUMS = "albums"
    const val ARTISTS = "artists"
    const val SONGS = "songs"
    const val RADIO = "radio"
    /** The key of a list's "Play all" entry. */
    const val ALL = "*"
    // Entries are "<list>␟<song path or station id>": the unit separator never occurs in paths or names.
    private const val SEP = '\u001F'

    fun playlist(id: Long) = "playlist:$id"
    fun album(key: String) = "album:$key"
    fun artist(name: String) = "artist:$name"
    fun entry(list: String, key: String) = "$list$SEP$key"
    fun split(id: String): Pair<String, String>? = id.indexOf(SEP).takeIf { it > 0 }?.let { id.substring(0, it) to id.substring(it + 1) }

    /** The songs of song list [list], in play order (paths no longer in [songs], e.g. deleted, are dropped). */
    fun songsOf(list: String, songs: List<LocalItem>, playlists: List<Store.Playlist>, recentPaths: List<String>): List<LocalItem>? {
        val byPath by lazy { songs.associateBy { it.path } }
        return when {
            list == SONGS -> songs
            list == RECENT -> recentPaths.mapNotNull(byPath::get)
            list.startsWith("playlist:") -> playlists.firstOrNull { playlist(it.id) == list }?.paths?.mapNotNull(byPath::get)
            list.startsWith("album:") -> songs.albums().firstOrNull { album(it.key) == list }?.songs
            list.startsWith("artist:") -> songs.artists().firstOrNull { artist(it.name) == list }?.songs
            else -> null
        }
    }

    /** Page [page] of [size] items; a size the car leaves open (0 or Int.MAX_VALUE) means everything. */
    fun <T> page(items: List<T>, page: Int, size: Int): List<T> {
        if (size <= 0 || size == Int.MAX_VALUE) return items
        val from = page.toLong() * size
        return if (page < 0 || from >= items.size) emptyList() else items.subList(from.toInt(), minOf(items.size.toLong(), from + size).toInt())
    }

    /** Songs whose title, artist or album match [query] ([Fuzzy]: romanised spellings forgiven), best first. */
    fun matches(query: String, songs: List<LocalItem>): List<LocalItem> =
        if (Fuzzy.fold(query).isEmpty()) emptyList() else Fuzzy.filter(query, songs) { arrayOf(it.title, it.artist, it.album) }

    /** Voice "play X": the playlist called X (or holding it), else the songs matching X; a bare "play music" plays every song. */
    fun voice(query: String, songs: List<LocalItem>, playlists: List<Store.Playlist>): List<LocalItem> {
        if (Fuzzy.fold(query).isEmpty()) return songs
        val byPath = songs.associateBy { it.path }
        playlists.map { it to Fuzzy.grade(query, it.name) }.filter { it.second >= Fuzzy.CONTAINS }.maxByOrNull { it.second }?.first
            ?.paths?.mapNotNull(byPath::get)?.takeIf { it.isNotEmpty() }?.let { return it }
        return matches(query, songs)
    }
}
