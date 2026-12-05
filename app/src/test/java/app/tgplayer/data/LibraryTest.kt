package app.tgplayer.data

import org.drinkless.tdlib.TdApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LibraryTest {
    @Test
    fun playableKind_usesMimeThenExtension() {
        assertEquals(MediaKind.VIDEO, playableKind("video/x-matroska", "Movie.2024.mkv"))
        assertEquals(MediaKind.VIDEO, playableKind("application/octet-stream", "Episode.01.MKV"))
        assertEquals(MediaKind.AUDIO, playableKind("audio/mpeg", "song"))
        assertEquals(MediaKind.AUDIO, playableKind(null, "track.flac"))
        assertNull(playableKind("application/pdf", "book.pdf"))
        assertNull(playableKind("application/vnd.android.package-archive", "app.apk"))
        // Folder listings pass no MIME: formats Media3 reads must be listed by extension.
        for (name in listOf("Old Show.mpg", "dvd.VOB", "film.divx", "flash.f4v", "rec.mpeg")) assertEquals(name, MediaKind.VIDEO, playableKind(null, name))
        for (name in listOf("album.mka", "book.m4b", "movie.ac3", "movie.eac3", "memo.amr")) assertEquals(name, MediaKind.AUDIO, playableKind(null, name))
    }

    @Test
    fun unsupportedFormat_explainsWindowsMediaOnly() {
        assertEquals(true, unsupportedFormat("Holiday.WMV")?.contains("WMV"))
        assertEquals(true, unsupportedFormat("song.wma")?.contains("WMA"))
        assertNull(unsupportedFormat("movie.mkv"))
        assertNull(unsupportedFormat(null))
    }

    @Test
    fun containerType_usesExtensionThenMediaMime() {
        assertEquals("video/x-matroska", containerType("application/octet-stream", "Movie.2024.MKV"))
        assertEquals("video/mp4", containerType("video/quicktime", "clip.mov"))
        assertEquals("video/mp4", containerType("video/mp4", null))
        assertEquals("audio/mpeg", containerType("audio/mpeg", "song"))
        assertNull(containerType("application/octet-stream", "file.bin"))
        assertNull(containerType(null, null))
        assertEquals("video/mp2p", containerType("application/octet-stream", "dvd.vob"))
        assertEquals("audio/eac3", containerType(null, "movie.eac3"))
    }

    @Test
    fun titleOf_prefersFirstCaptionLine_thenCleanFileName() {
        val caption = TdApi.FormattedText("\n  The Movie (2024)  \n1080p HEVC", emptyArray())
        assertEquals("The Movie (2024)", titleOf(caption, "x.mkv", "Video"))
        assertEquals("The Movie 2024 1080p", titleOf(TdApi.FormattedText("", emptyArray()), "The.Movie_2024.1080p.mkv", "Video"))
        assertEquals("Video", titleOf(null, null, "Video"))
    }

    @Test
    fun mergeVideoPage_interleavesVideosWithFiles_andHoldsBackUnreachedIds() {
        // Documents exhausted: the lone video-file slots in by id; videos continue from 80.
        assertEquals(
            listOf("v100", "d95", "v90", "v80") to 80L,
            mergeVideoPage(listOf(100L to "v100", 90L to "v90", 80L to "v80"), 80L, listOf(95L to "d95"), null),
        )
        // Both searches continue at different depths: complete only down to the higher cursor (80); the older file (50) waits.
        assertEquals(
            listOf("v100", "d95", "v90", "v80") to 80L,
            mergeVideoPage(listOf(100L to "v100", 90L to "v90", 80L to "v80"), 80L, listOf(95L to "d95", 50L to "d50"), 50L),
        )
        // Both exhausted: everything shows and there is no next page.
        assertEquals(
            listOf("v60", "d55") to null,
            mergeVideoPage(listOf(60L to "v60"), null, listOf(55L to "d55"), null),
        )
    }
}
