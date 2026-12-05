package app.tgplayer.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SubtitleProvidersTest {
    @Test
    fun parse_readsTvShowSeasonAndEpisode() {
        val p = SubtitleQuery.parse("Breaking.Bad.S02E05.1080p.BluRay.x264-GROUP")
        assertTrue(p.isTv)
        assertEquals("Breaking Bad", p.title)
        assertEquals(2, p.season)
        assertEquals(5, p.episode)
    }

    @Test
    fun parse_readsMovieTitleAndYearWithoutEpisode() {
        val p = SubtitleQuery.parse("Inception.2010.1080p.BluRay.x265-YAWNTiC")
        assertFalse(p.isTv)
        assertEquals("Inception", p.title)
        assertEquals(2010, p.year)
        assertNull(p.season)
    }

    @Test
    fun normalize_unpacksTheSubtitleFromAZip() {
        val srt = "1\n00:00:01,000 --> 00:00:02,000\nHi\n".toByteArray()
        val zip = ByteArrayOutputStream().apply {
            ZipOutputStream(this).use { z ->
                z.putNextEntry(ZipEntry("readme.txt")); z.write("ignore me".toByteArray()); z.closeEntry()
                z.putNextEntry(ZipEntry("movie.srt")); z.write(srt); z.closeEntry()
            }
        }.toByteArray()
        val (ext, bytes) = SubtitleFinder.normalize(zip, "zip")
        assertEquals("srt", ext)
        assertEquals(String(srt), String(bytes))
    }

    @Test
    fun normalize_passesRawSubtitleThrough() {
        val srt = "WEBVTT\n\n00:00.000 --> 00:01.000\nHi\n".toByteArray()
        val (ext, bytes) = SubtitleFinder.normalize(srt, "vtt")
        assertEquals("vtt", ext)
        assertEquals(String(srt), String(bytes))
    }
}
