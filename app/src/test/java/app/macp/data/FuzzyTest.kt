package app.macp.data

import org.junit.Assert.assertEquals
import org.junit.Test

class FuzzyTest {
    @Test
    fun spellings_foldTogether() {
        assertEquals(Fuzzy.fold("Kolikode"), Fuzzy.fold("Kozhikode"))
        assertEquals(Fuzzy.fold("Bumi"), Fuzzy.fold("Bhoomi"))
        assertEquals(Fuzzy.fold("Jindagi"), Fuzzy.fold("Zindagi"))
        assertEquals(Fuzzy.fold("Mira"), Fuzzy.fold("Meera"))
        assertEquals(Fuzzy.fold("Caya"), Fuzzy.fold("Chhaya"))
        assertEquals(Fuzzy.fold("Vada Chennai"), Fuzzy.fold("Wada Chenai"))
        assertEquals("pularikal", Fuzzy.fold("Pularikal!"))
        assertEquals("kesariya arijit", Fuzzy.fold("Kesariyā — Arijit"))
    }

    @Test
    fun grades_exactThenContainsThenSimilar() {
        assertEquals(Fuzzy.EXACT, Fuzzy.grade("malare", "Malare", "Vijay Yesudas"))
        assertEquals(Fuzzy.EXACT, Fuzzy.grade("Kozhikode", "Kolikode"))
        assertEquals(Fuzzy.CONTAINS, Fuzzy.grade("thalli", "Thalli Pogathey", null))
        assertEquals(Fuzzy.SIMILAR, Fuzzy.grade("kesarya", "Kesariya")) // a typo
        assertEquals(Fuzzy.SIMILAR, Fuzzy.grade("Yellow by Coldplay", "Yellow", "Coldplay")) // most of the words
        assertEquals(Fuzzy.NONE, Fuzzy.grade("metallica", "Yellow", "Coldplay"))
        assertEquals(Fuzzy.NONE, Fuzzy.grade("  ", "Yellow"))
    }

    @Test
    fun filter_ordersByGrade_keepingTies() {
        val titles = listOf("Pularikal Sandhya", "Pularikal", "Ente Pularikalil", "Malare")
        assertEquals(listOf("Pularikal", "Pularikal Sandhya", "Ente Pularikalil"), Fuzzy.filter("pularikal", titles) { arrayOf(it) })
        assertEquals(titles, Fuzzy.filter("", titles) { arrayOf(it) })
    }
}
