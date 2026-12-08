package app.tgplayer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class RadioBrowserTest {
    @Test
    fun parseStations_keepsPlayableStations_dropsJunk() {
        val json = """[
            {"stationuuid":"a","name":" Jazz FM ","url":"http://old","url_resolved":"https://jazz.example/live","favicon":"https://jazz.example/i.png","tags":"jazz, smooth,lounge,extra","countrycode":"GB","codec":"MP3","bitrate":128},
            {"stationuuid":"b","name":"No resolved url","url":"http://b.example/stream","favicon":"javascript:alert(1)","tags":"","codec":"AAC","bitrate":0},
            {"stationuuid":"c","name":"Bad scheme","url_resolved":"rtsp://c.example/live"},
            {"stationuuid":"d","name":"","url_resolved":"https://d.example/live"},
            {"stationuuid":"","name":"No id","url_resolved":"https://e.example/live"},
            {"stationuuid":"a","name":"Duplicate","url_resolved":"https://dup.example/live"}
        ]"""
        val list = RadioBrowser.parseStations(json)
        assertEquals(listOf("a", "b"), list.map { it.uuid })
        with(list[0]) {
            assertEquals("Jazz FM", name)
            assertEquals("https://jazz.example/live", url)
            assertEquals("jazz, smooth, lounge", tags)
        }
        assertEquals("http://b.example/stream", list[1].url)
        assertNull(list[1].favicon)
    }

    @Test
    fun parseStations_unreadableAnswerIsAnError_butBrokenFavouritesAreEmpty() {
        assertTrue(runCatching { RadioBrowser.parseStations("<html>") }.exceptionOrNull() is IOException)
        assertEquals(emptyList<RadioBrowser.Station>(), RadioBrowser.parseStations("<html>", fromApi = false))
    }
}
