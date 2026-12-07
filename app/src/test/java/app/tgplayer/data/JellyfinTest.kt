package app.tgplayer.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import javax.net.ssl.SSLHandshakeException

class JellyfinTest {
    @Test
    fun signIn_asksBeforeCleartext_neverFallsBackSilently() {
        // https couldn't connect to a scheme-less address: offer http:// for the user to confirm.
        assertEquals("http://192.168.1.20:8096", Jellyfin.httpsUnreachable("192.168.1.20:8096", ConnectException())?.httpAddress)
        assertEquals("http://nas.local:8096", Jellyfin.httpsUnreachable("nas.local:8096", SSLHandshakeException("self-signed"))?.httpAddress)
        // The server answered (wrong password): never retry in cleartext.
        assertNull(Jellyfin.httpsUnreachable("192.168.1.20:8096", IOException("Wrong user name or password")))
        // A scheme the user typed is used as is.
        assertNull(Jellyfin.httpsUnreachable("https://media.example.com", ConnectException()))
        assertNull(Jellyfin.httpsUnreachable("http://192.168.1.20:8096", ConnectException()))
    }

    @Test
    fun parsePlayback_readsChaptersServerSubtitleFilesAndSmallestTrickplay() {
        // Trimmed GET /Items/{id} reply (BaseItemDto); field names as in the server's OpenAPI spec (12.4).
        val reply = JSONObject(
            """
            {
              "RunTimeTicks": 72000000000,
              "Chapters": [
                { "StartPositionTicks": 0, "Name": "Opening" },
                { "StartPositionTicks": 6000000000, "Name": "" }
              ],
              "MediaStreams": [
                { "Type": "Video", "Index": 0, "Codec": "hevc" },
                { "Type": "Subtitle", "Index": 1, "Codec": "subrip", "IsExternal": false, "IsTextSubtitleStream": true },
                { "Type": "Subtitle", "Index": 2, "Codec": "ass", "Language": "eng", "DisplayTitle": "English - ASS - External",
                  "IsExternal": true, "IsTextSubtitleStream": true, "IsDefault": true },
                { "Type": "Subtitle", "Index": 3, "Codec": "PGSSUB", "IsExternal": true, "IsTextSubtitleStream": false }
              ],
              "Trickplay": {
                "a1b2c3": {
                  "640": { "Width": 640, "Height": 360, "TileWidth": 10, "TileHeight": 10, "ThumbnailCount": 720, "Interval": 10000 },
                  "320": { "Width": 320, "Height": 180, "TileWidth": 10, "TileHeight": 10, "ThumbnailCount": 720, "Interval": 10000 }
                }
              }
            }
            """,
        )
        val p = Jellyfin.parsePlayback(reply)
        assertEquals(7_200_000L, p.runTimeMs)
        assertEquals(listOf(Chapter(0, "Opening"), Chapter(600_000, "")), p.chapters)
        // Only the external text file: the embedded one comes with the stream, a picture-based one can't be text.
        assertEquals(listOf(JellyfinSubtitle(2, "ass", "eng", "English - ASS - External", isDefault = true, isForced = false)), p.subtitles)
        // The smallest set: a seek preview needs no more.
        assertEquals(Trickplay(320, 180, 10, 10, 720, 10_000), p.trickplay)
    }

    @Test
    fun parsePlayback_bareItem_hasNothingExtra() {
        val p = Jellyfin.parsePlayback(JSONObject("{}"))
        assertEquals(0L, p.runTimeMs)
        assertTrue(p.chapters.isEmpty() && p.subtitles.isEmpty())
        assertNull(p.trickplay)
    }

    @Test
    fun isTranscode_onlyServerConversions() {
        // A transcode is made while it's read: kept out of the disk read-ahead (which needs byte ranges).
        assertTrue(Jellyfin.isTranscode("https://jf.example/Videos/abc/stream.mkv?static=false&videoCodec=copy&audioCodec=aac"))
        assertFalse(Jellyfin.isTranscode("https://jf.example/Videos/abc/stream?static=true&api_key=t"))
        assertFalse(Jellyfin.isTranscode("https://example.com/movie.mkv"))
    }
}
