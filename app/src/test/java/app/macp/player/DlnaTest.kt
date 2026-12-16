package app.macp.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DlnaTest {
    private val description = """
        <?xml version="1.0"?>
        <root xmlns="urn:schemas-upnp-org:device-1-0">
          <device>
            <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
            <friendlyName>[TV] Samsung &amp; Co</friendlyName>
            <serviceList>
              <service>
                <serviceType>urn:schemas-upnp-org:service:RenderingControl:1</serviceType>
                <controlURL>/upnp/control/RenderingControl1</controlURL>
              </service>
              <service>
                <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
                <controlURL>upnp/control/AVTransport1</controlURL>
              </service>
            </serviceList>
          </device>
        </root>
    """.trimIndent()

    @Test
    fun ssdpLocation_readsTheHeaderAnyCase() {
        val reply = "HTTP/1.1 200 OK\r\nCACHE-CONTROL: max-age=1800\r\nLocation: http://192.168.1.40:9197/dmr\r\nST: x\r\n\r\n"
        assertEquals("http://192.168.1.40:9197/dmr", Dlna.ssdpLocation(reply))
        assertNull(Dlna.ssdpLocation("HTTP/1.1 200 OK\r\nLOCATION: file:///etc/passwd\r\n\r\n"))
    }

    @Test
    fun parseDescription_findsAvTransportAndResolvesItsUrl() {
        val d = Dlna.parseDescription(description, "http://192.168.1.40:9197/dmr/desc.xml")!!
        assertEquals("[TV] Samsung & Co", d.name)
        assertEquals("http://192.168.1.40:9197/dmr/upnp/control/AVTransport1", d.controlUrl)
    }

    @Test
    fun parseDescription_refusesAnotherHostOrNoTransport() {
        val elsewhere = description.replace("upnp/control/AVTransport1", "http://203.0.113.9/control")
        assertNull(Dlna.parseDescription(elsewhere, "http://192.168.1.40:9197/dmr/desc.xml"))
        val noTransport = description.replace("AVTransport:1", "ConnectionManager:1")
        assertNull(Dlna.parseDescription(noTransport, "http://192.168.1.40:9197/dmr/desc.xml"))
    }

    @Test
    fun clock_roundTripsAndSkipsUnknowns() {
        assertEquals(3_723_500L, Dlna.parseClock("1:02:03.5"))
        assertEquals(0L, Dlna.parseClock("00:00:00"))
        assertNull(Dlna.parseClock("NOT_IMPLEMENTED"))
        assertNull(Dlna.parseClock(null))
        assertEquals("1:02:03", Dlna.formatClock(3_723_999))
    }

    @Test
    fun didl_escapesTitleAndUrl() {
        val didl = Dlna.didl("Tom & Jerry <1>", "http://10.0.0.2:4000/t/0?a=1&b=2", "video/mp4")
        assertTrue("Tom &amp; Jerry &lt;1&gt;" in didl)
        assertTrue("a=1&amp;b=2" in didl)
        assertTrue("object.item.videoItem" in didl)
    }
}
