package app.tgplayer.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SeasonsTest {
    @Test
    fun seasonOf_followsNorthernMonths() {
        val expected = listOf(
            Season.WINTER, Season.WINTER, // Jan, Feb
            Season.SPRING, Season.SPRING, Season.SPRING,
            Season.SUMMER, Season.SUMMER, Season.SUMMER,
            Season.AUTUMN, Season.AUTUMN, Season.AUTUMN,
            Season.WINTER, // Dec
        )
        assertEquals(expected, (1..12).map(::seasonOf))
    }

    @Test(expected = IllegalArgumentException::class)
    fun seasonOf_rejectsMonthZero() {
        seasonOf(0)
    }
}
