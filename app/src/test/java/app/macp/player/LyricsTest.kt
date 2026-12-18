package app.macp.player

import androidx.media3.extractor.metadata.id3.BinaryFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsTest {
    @Test
    fun lrc_parsesStampsSortsAndSkipsInfoTags() {
        val lines = Lyrics.parse("[ar:Someone]\n[00:12.5]Second\n[00:01.00][00:20.250]Hello <00:01.50>world\n[01:02]")
        assertEquals(
            listOf(Lyrics.Line(1_000, "Hello world"), Lyrics.Line(12_500, "Second"), Lyrics.Line(20_250, "Hello world"), Lyrics.Line(62_000, "")),
            lines,
        )
        assertEquals(-1, Lyrics.currentLine(lines, 500))
        assertEquals(1, Lyrics.currentLine(lines, 13_000))
        assertEquals(3, Lyrics.currentLine(lines, 99_000))
    }

    @Test
    fun plainText_staysPlainWithoutEdgeBlanks() {
        assertEquals(listOf(Lyrics.Line(null, "One"), Lyrics.Line(null, ""), Lyrics.Line(null, "Two")), Lyrics.parse("\n\nOne\n\nTwo\n\n"))
    }

    /**
     * Frames as Media3's Id3Decoder hands them over: it has no USLT parser, so USLT arrives as a raw BinaryFrame;
     * TXXX:LYRICS and the MP4 lyrics atom as text frames. (The decoder itself needs Android, so it isn't run here.)
     */
    @Test
    fun embeddedLyrics_fromTagFrames() {
        val uslt = byteArrayOf(0) + "eng".toByteArray() + "desc".toByteArray() + byteArrayOf(0) + "[00:01.00]Hi there".toByteArray()
        assertEquals("[00:01.00]Hi there", Lyrics.fromTags(listOf(BinaryFrame("USLT", uslt))))

        val utf16 = byteArrayOf(1) + "eng".toByteArray() + byteArrayOf(0xFF.toByte(), 0xFE.toByte(), 0, 0) +
            byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "Ünï".toByteArray(Charsets.UTF_16LE)
        assertEquals("Ünï", Lyrics.usltText(utf16))

        assertEquals("Plain words", Lyrics.fromTags(listOf(TextInformationFrame("TXXX", "UNSYNCED LYRICS", listOf("Plain words")))))
        assertEquals("From mp4", Lyrics.fromTags(listOf(TextInformationFrame("USLT", null, listOf("From mp4")))))
        assertEquals("Ogg words", Lyrics.fromTags(listOf(VorbisComment("LYRICS", "Ogg words"))))
        assertNull(Lyrics.fromTags(listOf(TextInformationFrame("TIT2", null, listOf("Title")))))
    }

    @Test
    fun names_cleanedForTheLookup() {
        assertEquals("Kesariya", Lyrics.cleanTitle("Kesariya (Official Video) [4K] ft. Arijit Singh"))
        assertEquals("Malare", Lyrics.cleanTitle("03 - Malare Video Song HD"))
        assertEquals("Video Games", Lyrics.cleanTitle("Video Games")) // a real title keeps its words
        assertEquals("Simon", Lyrics.cleanArtist("Simon & Garfunkel"))
        assertEquals("TaylorSwift", Lyrics.cleanArtist("TaylorSwiftVEVO"))
        assertEquals("Coldplay" to "Yellow", Lyrics.queryNames("Coldplay - Yellow (Official Audio)", null))
    }

    @Test
    fun lrclibRecords_pickedOnlyWhenTheyMatch() {
        fun record(track: String, artist: String, duration: Int, synced: String?, plain: String?, instrumental: Boolean = false) =
            JSONObject().put("trackName", track).put("artistName", artist).put("duration", duration).put("instrumental", instrumental)
                .put("syncedLyrics", synced ?: JSONObject.NULL).put("plainLyrics", plain ?: JSONObject.NULL)
        val good = record("Yellow", "Coldplay", 269, "[00:01.00]Look", "Look")
        val plainOnly = record("Yellow", "Coldplay", 268, null, "Look at the stars")
        assertEquals("[00:01.00]Look", Lyrics.pick(listOf(plainOnly, good), "Yellow", "Coldplay", 270))
        assertNull(Lyrics.pick(listOf(record("Yellow", "Coldplay", 300, "[00:01]x", null)), "Yellow", "Coldplay", 270)) // too long
        assertNull(Lyrics.pick(listOf(record("Yellow Submarine", "The Beatles", 270, "[00:01]x", null)), "Yellow", "Coldplay", 270))
        assertNull(Lyrics.pick(listOf(record("Yellow", "Coldplay", 270, null, null, instrumental = true)), "Yellow", "Coldplay", 270))
        assertTrue(Lyrics.overlap("kesariya", "Kesariya") == 1.0)
    }
}
