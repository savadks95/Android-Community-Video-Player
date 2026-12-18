package app.macp.player

import app.macp.data.MediaKind
import app.macp.data.Store
import app.macp.local.LocalItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarTreeTest {
    private fun song(path: String, title: String, artist: String?, album: String? = null, albumId: Long = 0, track: Int = 0) =
        LocalItem(path, title, MediaKind.AUDIO, 1, 1, 200_000, artist, album, albumId, track)

    private val yellow = song("/m/yellow.mp3", "Yellow", "Coldplay", "Parachutes", 7, 5)
    private val shiver = song("/m/shiver.mp3", "Shiver", "Coldplay", "Parachutes", 7, 2)
    private val kesariya = song("/m/kesariya.mp3", "Kesariya", "Arijit Singh", "Brahmastra", 9, 1)
    private val songs = listOf(kesariya, shiver, yellow)
    private val drive = Store.Playlist(4, "Night drive", listOf("/m/yellow.mp3", "/locker/hidden.mp3", "/m/kesariya.mp3"))

    @Test
    fun ids_roundTrip_withSlashesInPathsAndNames() {
        val id = CarTree.entry(CarTree.artist("AC/DC"), "/m/a|b.mp3")
        assertEquals(CarTree.artist("AC/DC") to "/m/a|b.mp3", CarTree.split(id))
        assertNull(CarTree.split(CarTree.ALBUMS))
    }

    @Test
    fun lists_keepOrder_andDropSongsNotInTheLibrary() {
        // A playlist path outside MediaStore (deleted, or a Locker file) never reaches the car.
        assertEquals(listOf(yellow, kesariya), CarTree.songsOf(CarTree.playlist(4), songs, listOf(drive), emptyList()))
        assertEquals(listOf(shiver, yellow), CarTree.songsOf(CarTree.album("id:7"), songs, emptyList(), emptyList())) // by track
        assertEquals(listOf(kesariya), CarTree.songsOf(CarTree.RECENT, songs, emptyList(), listOf("/m/kesariya.mp3", "/m/video.mp4")))
        assertEquals(2, CarTree.songsOf(CarTree.artist("Coldplay"), songs, emptyList(), emptyList())?.size)
        assertNull(CarTree.songsOf("nonsense", songs, emptyList(), emptyList()))
    }

    @Test
    fun paging() {
        val items = (1..70).toList()
        assertEquals((31..60).toList(), CarTree.page(items, 1, 30))
        assertEquals((61..70).toList(), CarTree.page(items, 2, 30))
        assertEquals(emptyList<Int>(), CarTree.page(items, 3, 30))
        assertEquals(items, CarTree.page(items, 0, Int.MAX_VALUE))
    }

    @Test
    fun voiceAndSearch_matchPlaylistThenSongs() {
        assertEquals(listOf(yellow, kesariya), CarTree.voice("night drive", songs, listOf(drive)))
        assertEquals(listOf(shiver, yellow), CarTree.voice("coldplay", songs, listOf(drive)))
        assertEquals(listOf(yellow), CarTree.voice("Yellow by Coldplay", songs, emptyList()))
        assertEquals(listOf(kesariya), CarTree.matches("kesar", songs)) // a word may be cut short
        assertEquals(songs, CarTree.voice("", songs, listOf(drive)))
        assertEquals(emptyList<LocalItem>(), CarTree.voice("metallica", songs, listOf(drive)))
    }
}
