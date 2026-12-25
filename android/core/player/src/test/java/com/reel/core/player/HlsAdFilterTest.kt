package com.reel.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HlsAdFilterTest {

    private fun buildSegments(
        count: Int,
        duration: Double = 6.0,
        prefix: String = "seg_",
        ext: String = "ts",
        startNum: Int = 0
    ): String = buildString {
        for (i in 0 until count) {
            append("#EXTINF:").append(duration).append(",\n")
            append(prefix).append("%05d".format(startNum + i)).append('.').append(ext).append('\n')
        }
    }

    @Test
    fun stripsForeignHostDiscontinuityMidRollGamblingAd() {
        val m3u8 = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
            append(buildSegments(20, 6.0, "ep_", startNum = 0))
            append("#EXT-X-DISCONTINUITY\n")
            append("#EXTINF:5.0,\nhttps://ad.qipai888.cc/clip/a1.ts\n")
            append("#EXTINF:5.0,\nhttps://ad.qipai888.cc/clip/a2.ts\n")
            append("#EXTINF:5.0,\nhttps://ad.qipai888.cc/clip/a3.ts\n")
            append("#EXT-X-DISCONTINUITY\n")
            append(buildSegments(20, 6.0, "ep_", startNum = 20))
            append("#EXT-X-ENDLIST\n")
        }

        val res = HlsAdFilter.filter("https://cdn.movie.com/hls/ep1/index.m3u8", m3u8)
        assertEquals(1, res.removedBlocks)
        assertEquals(3, res.removedSegments)
        assertEquals(15.0, res.removedSeconds, 0.01)
        assertFalse(res.playlistBody.contains("qipai888"))
        assertFalse(res.playlistBody.contains("#EXT-X-DISCONTINUITY")) // contiguous ep_00019 -> ep_00020!
        assertTrue(res.playlistBody.contains("ep_00019.ts"))
        assertTrue(res.playlistBody.contains("ep_00020.ts"))
    }

    @Test
    fun stripsSameDirectorySequenceBridgeMidRollAdAndRemovesRedundantDiscontinuity() {
        val m3u8 = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
            append(buildSegments(15, 6.0, "index", startNum = 100))
            append("#EXT-X-DISCONTINUITY\n")
            append("#EXTINF:4.0,\n9948ab12cd34ef56.ts\n")
            append("#EXTINF:4.0,\n7731cd90aa11bb22.ts\n")
            append("#EXTINF:4.0,\n5520ef01cc33dd44.ts\n")
            append("#EXT-X-DISCONTINUITY\n")
            append(buildSegments(15, 6.0, "index", startNum = 115))
            append("#EXT-X-ENDLIST\n")
        }

        val res = HlsAdFilter.filter("https://cdn.movie.com/v1/index.m3u8", m3u8)
        assertEquals(1, res.removedBlocks)
        assertEquals(3, res.removedSegments)
        assertFalse(res.playlistBody.contains("9948ab12cd34ef56.ts"))
        assertFalse(res.playlistBody.contains("#EXT-X-DISCONTINUITY"))
        assertTrue(res.playlistBody.contains("index00114.ts"))
        assertTrue(res.playlistBody.contains("index00115.ts"))
    }

    @Test
    fun stripsSameDirectoryRandomHashShortMidRollIslandBetweenLongMovieBlocks() {
        val m3u8 = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
            for (i in 0 until 25) {
                append("#EXTINF:6.0,\n").append("m_hash_%02d_aa11.ts\n".format(i))
            }
            append("#EXT-X-DISCONTINUITY\n")
            append("#EXTINF:5.0,\nff0011223344.ts\n")
            append("#EXTINF:5.0,\nff0011223355.ts\n")
            append("#EXTINF:5.0,\nff0011223366.ts\n")
            append("#EXTINF:5.0,\nff0011223377.ts\n")
            append("#EXT-X-DISCONTINUITY\n")
            for (i in 0 until 25) {
                append("#EXTINF:6.0,\n").append("m_part2_%02d_bb22.ts\n".format(i))
            }
            append("#EXT-X-ENDLIST\n")
        }

        val res = HlsAdFilter.filter("https://cdn.movie.com/v2/index.m3u8", m3u8)
        assertEquals(1, res.removedBlocks)
        assertEquals(4, res.removedSegments)
        assertEquals(20.0, res.removedSeconds, 0.01)
        assertFalse(res.playlistBody.contains("ff0011223344.ts"))
        assertTrue(res.playlistBody.contains("m_hash_24_aa11.ts"))
        assertTrue(res.playlistBody.contains("m_part2_00_bb22.ts"))
    }

    @Test
    fun stripsUnencryptedMidRollAdAndPreservesAes128KeyWithExplicitOriginalSequenceIv() {
        val m3u8 = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-MEDIA-SEQUENCE:10\n#EXT-X-TARGETDURATION:6\n")
            append("#EXT-X-KEY:METHOD=AES-128,URI=\"enc.key\"\n")
            append(buildSegments(10, 6.0, "enc_", startNum = 0))
            append("#EXT-X-DISCONTINUITY\n")
            append("#EXT-X-KEY:METHOD=NONE\n")
            append("#EXTINF:6.0,\nplain_ad_1.ts\n")
            append("#EXTINF:6.0,\nplain_ad_2.ts\n")
            append("#EXT-X-DISCONTINUITY\n")
            append("#EXT-X-KEY:METHOD=AES-128,URI=\"enc.key\"\n")
            append(buildSegments(10, 6.0, "enc_", startNum = 10))
            append("#EXT-X-ENDLIST\n")
        }

        val res = HlsAdFilter.filter("https://cdn.movie.com/secure/index.m3u8", m3u8)
        assertEquals(1, res.removedBlocks)
        assertFalse(res.playlistBody.contains("plain_ad_1.ts"))
        // Original sequence of enc_00010.ts was 10 (mediaSeq) + 10 (first block) + 2 (ad segs) = 22 = 0x16!
        assertTrue(res.playlistBody.contains("METHOD=AES-128,URI=\"enc.key\",IV=0x00000000000000000000000000000016"))
    }

    @Test
    fun stripsPreRollShortAdBeforeLongEpisode() {
        val m3u8 = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
            append("#EXTINF:5.0,\npre_xyz1.ts\n")
            append("#EXTINF:5.0,\npre_xyz2.ts\n")
            append("#EXTINF:5.0,\npre_xyz3.ts\n")
            append("#EXT-X-DISCONTINUITY\n")
            append(buildSegments(40, 6.0, "ep_", startNum = 1))
            append("#EXT-X-ENDLIST\n")
        }

        val res = HlsAdFilter.filter("https://cdn.movie.com/show/ep1.m3u8", m3u8)
        assertEquals(1, res.removedBlocks)
        assertFalse(res.playlistBody.contains("pre_xyz1.ts"))
        assertTrue(res.playlistBody.contains("ep_00001.ts"))
    }

    @Test
    fun stripsInlineAdKeywordSegmentsWithoutDiscontinuity() {
        val m3u8 = buildString {
            append("#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n")
            append(buildSegments(10, 6.0, "ep_", startNum = 0))
            append("#EXTINF:6.0,\nhttps://cdn.movie.com/ad/qipai_01.ts\n")
            append("#EXTINF:6.0,\nhttps://cdn.movie.com/ad/qipai_02.ts\n")
            append(buildSegments(10, 6.0, "ep_", startNum = 10))
            append("#EXT-X-ENDLIST\n")
        }

        val res = HlsAdFilter.filter("https://cdn.movie.com/hls/ep1.m3u8", m3u8)
        assertEquals(1, res.removedBlocks)
        assertEquals(2, res.removedSegments)
        assertFalse(res.playlistBody.contains("qipai_01.ts"))
        assertTrue(res.playlistBody.contains("ep_00010.ts"))
    }

    @Test
    fun guardrailsLeaveCleanLiveDegenerateAndOverCutPlaylistsUntouched() {
        // 1. Clean VOD movie
        val clean = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n" + buildSegments(30, 6.0) + "#EXT-X-ENDLIST\n"
        assertEquals(0, HlsAdFilter.filter("https://cdn.movie.com/index.m3u8", clean).removedBlocks)

        // 2. Short rolling live playlist (no ENDLIST, < 120s)
        val live = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n" + buildSegments(4, 6.0)
        assertEquals(0, HlsAdFilter.filter("https://live.tv.com/cctv1.m3u8", live).removedBlocks)

        // 3. Per-segment discontinuity encoder
        val perSegDisc = buildString {
            append("#EXTM3U\n#EXT-X-TARGETDURATION:6\n")
            for (i in 0 until 10) {
                append("#EXTINF:6.0,\nseg_$i.ts\n#EXT-X-DISCONTINUITY\n")
            }
            append("#EXT-X-ENDLIST\n")
        }
        assertEquals(0, HlsAdFilter.filter("https://cdn.movie.com/odd.m3u8", perSegDisc).removedBlocks)

        // 4. Removal > 35% safety floor aborts cleanly (42 + 58 + 42 = 142s; 58/142 = 40.8% > 35%)
        val mostlyForeign = buildString {
            append("#EXTM3U\n#EXT-X-TARGETDURATION:6\n")
            append(buildSegments(7, 6.0, "a_", startNum = 0))
            append("#EXT-X-DISCONTINUITY\n")
            append("#EXTINF:58.0,\nhttps://other.cdn.com/part.ts\n")
            append("#EXT-X-DISCONTINUITY\n")
            append(buildSegments(7, 6.0, "a_", startNum = 7))
            append("#EXT-X-ENDLIST\n")
        }
        assertEquals(0, HlsAdFilter.filter("https://cdn.movie.com/split.m3u8", mostlyForeign).removedBlocks)
    }
}
