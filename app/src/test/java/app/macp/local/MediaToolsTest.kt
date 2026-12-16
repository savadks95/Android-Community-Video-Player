package app.macp.local

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Files

class MediaToolsTest {
    @Test
    fun outputName_makesASafeFileName() {
        assertEquals("Song.m4a", outputName("Song", "", "m4a"))
        assertEquals("AC_DC_ Live (cut).mp4", outputName("AC/DC: Live", " (cut)", "mp4"))
        assertEquals("MACP.m4a", outputName("  ", "", "m4a"))
    }

    @Test
    fun uniqueFile_neverReusesAName() {
        val dir = Files.createTempDirectory("locker").toFile()
        try {
            assertEquals("a.mp4", uniqueFile(dir, "a.mp4").name)
            dir.resolve("a.mp4").writeText("x")
            assertEquals("a (2).mp4", uniqueFile(dir, "a.mp4").name)
            dir.resolve("a (2).mp4").writeText("x")
            assertEquals("a (3).mp4", uniqueFile(dir, "a.mp4").name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
