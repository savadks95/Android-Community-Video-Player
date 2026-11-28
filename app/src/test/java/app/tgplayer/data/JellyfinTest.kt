package app.tgplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
}
