package app.tgplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UnlocksTest {
    @Test
    fun unlockFor_matchesTheCodeTrimmedInAnyCase() {
        assertEquals(Unlock.SEASONS, unlockFor("unlockseasons"))
        assertEquals(Unlock.SEASONS, unlockFor("  UnlockSeasons \n"))
        assertEquals(Unlock.RADIO, unlockFor("iradio"))
        assertEquals(Unlock.RADIO, unlockFor(" IRadio "))
    }

    @Test
    fun unlockFor_rejectsAnythingElse() {
        assertNull(unlockFor(""))
        assertNull(unlockFor("   "))
        assertNull(unlockFor("unlockseason"))
        assertNull(unlockFor("unlock seasons"))
        assertNull(unlockFor("i radio"))
        assertNull(unlockFor("x".repeat(65)))
    }
}
