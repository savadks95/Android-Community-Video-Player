package app.tgplayer.local

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class FileUriPresentTest {
    /** A deleted local file must drop out of resume/"Continue watching" lists. */
    @Test
    fun fileUri_keptWhilePresent_droppedOnceDeleted() {
        val f = File.createTempFile("tgp song ", ".mp3") // space exercises %20-encoded paths
        val uri = f.toURI().toString() // file:/.../tgp%20song....mp3
        assertTrue("existing file should be kept", fileUriPresent(uri))
        assertTrue(f.delete())
        assertFalse("deleted file should be dropped", fileUriPresent(uri))
    }

    /** Network links can't be cheaply checked, so they are always kept (never wrongly hidden). */
    @Test
    fun networkLinks_areAlwaysKept() {
        assertTrue(fileUriPresent("http://example.com/a.mp3"))
        assertTrue(fileUriPresent("smb://host/share/song.flac"))
        assertTrue(fileUriPresent("ftp://host/song.flac"))
    }

    /** A malformed URI must not hide the entry. */
    @Test
    fun malformedUri_isKept() {
        assertTrue(fileUriPresent("not a uri at all"))
    }
}
