package app.macp.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IptvPlaylistTest {
    @Test
    fun parse_channelList_withHeaderAttributes() {
        // The shape of github.com/Free-TV/IPTV's playlist.m3u8: attributes on the #EXTM3U line, which Media3's HLS parser rejects.
        val text = "﻿#EXTM3U x-tvg-url=\"https://epg.example/a.xml.gz, https://epg.example/b.xml.gz\"\r\n" +
            "#EXTINF:-1 tvg-name=\"Kanali 7\" tvg-logo=\"https://i.example/k7.png\" group-title=\"Albania\",Kanali 7 Ⓢ\r\n" +
            "https://fe.example/105/out/u/1200_1.m3u8\r\n" +
            "\r\n" +
            "#EXTINF:-1 group-title=\"News, World\" tvg-logo=\"\",A2, CNN\n" +
            "#EXTVLCOPT:http-user-agent=Foo\n" +
            "http://a2.example/live/playlist.m3u8\n" +
            "#EXTINF:-1,Not a web link\n" +
            "rtmp://bad.example/live\n" +
            "https://bare.example/tv/stream.ts\n"
        val list = IptvPlaylist.parse(text)!!
        assertEquals(listOf("Kanali 7 Ⓢ", "A2, CNN", "stream.ts"), list.map { it.name })
        assertEquals(listOf("Albania", "News, World", ""), list.map { it.group })
        assertEquals("https://i.example/k7.png", list[0].logo)
        assertNull(list[1].logo)
        assertEquals("http://a2.example/live/playlist.m3u8", list[1].url)
    }

    @Test
    fun parse_realHlsPlaylists_areNotChannelLists() {
        val master = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nhttps://cdn.example/low.m3u8\n"
        val media = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXTINF:6.0,\nhttps://cdn.example/seg1.ts\n"
        assertNull(IptvPlaylist.parse(master))
        assertNull(IptvPlaylist.parse(media))
        assertNull(IptvPlaylist.parse("<html>Not found</html>"))
    }
}
