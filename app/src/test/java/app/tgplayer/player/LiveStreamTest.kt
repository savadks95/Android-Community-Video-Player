package app.tgplayer.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveStreamTest {
    @Test
    fun isLiveStream_onlyAPlain200WithoutLength() {
        assertTrue(isLiveStream(200, -1)) // Icecast/Shoutcast radio: Range ignored, no Content-Length
        assertFalse(isLiveStream(200, 5_000_000)) // a file from a server without Range support
        assertFalse(isLiveStream(206, -1)) // a ranged answer is a file, even without a total
        assertFalse(isLiveStream(206, 1_113))
    }
}
