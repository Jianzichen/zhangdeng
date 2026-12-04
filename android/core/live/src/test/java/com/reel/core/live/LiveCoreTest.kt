package com.reel.core.live

import com.reel.core.model.LiveChannel
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream

class LiveCoreTest {

    @Test
    fun playlistParser_parsesM3uAndTxtAndDeduplicatesStreams() {
        val m3u = """
            #EXTM3U
            #EXTINF:-1 group-title="央视",CCTV-6 电影
            http://stream1/cctv6.m3u8
            #EXTINF:-1 group-title="央视",CCTV-6 电影
            http://stream2/cctv6.m3u8
        """.trimIndent()
        val m3uChannels = LivePlaylistParser.parse(m3u)
        assertEquals(1, m3uChannels.size)
        assertEquals(2, m3uChannels[0].streams.size)

        val txt = """
            卫视,#genre#
            东方卫视,http://a/df.m3u8#http://b/df.m3u8
        """.trimIndent()
        val txtChannels = LivePlaylistParser.parse(txt)
        assertEquals(1, txtChannels.size)
        assertEquals("卫视", txtChannels[0].group)
        assertEquals(2, txtChannels[0].streams.size)
    }

    @Test
    fun xmltvParser_identifiesCurrentAndNextProgram() {
        val xml = """
            <tv>
              <channel id="cctv6"><display-name>CCTV-6 电影</display-name></channel>
              <programme start="20261129190000 +0800" stop="20261129210000 +0800" channel="cctv6"><title>电影：让子弹飞</title></programme>
              <programme start="20261129210000 +0800" stop="20261129230000 +0800" channel="cctv6"><title>电影：海街日记</title></programme>
            </tv>
        """.trimIndent()
        val now = XmltvEpgParser.parseTime("20261129193000 +0800")
        val map = XmltvEpgParser.parse(ByteArrayInputStream(xml.toByteArray()), now)
        val epg = map["CCTV-6 电影"]
        assertNotNull(epg)
        assertEquals("电影：让子弹飞", epg?.current?.title)
        assertEquals("电影：海街日记", epg?.next?.title)
    }

    @Test
    fun failover_cyclesThroughBackupStreamsUntilExhausted() {
        val ch = LiveChannel("1", 1, "CCTV-6", "央视", listOf("http://1", "http://2", "http://3"))
        val f = LiveStreamFailover(ch)
        assertEquals("http://1", f.currentStream())
        assertEquals("http://2", f.nextBackup())
        assertEquals("http://3", f.nextBackup())
        assertNull(f.nextBackup())
    }
}
