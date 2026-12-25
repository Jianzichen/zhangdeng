package com.reel.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PosterUrlUpgraderTest {

    @Test
    fun upgradesDoubanSmallAndMediumPostersToLarge() {
        val raw = "https://img1.doubanio.com/view/photo/s_ratio_poster/public/p123456.jpg"
        assertEquals(
            "https://img1.doubanio.com/view/photo/l_ratio_poster/public/p123456.jpg",
            PosterUrlUpgrader.upgrade(raw)
        )
        assertEquals(PosterUrlUpgrader.DOUBAN_REFERER, PosterUrlUpgrader.resolveReferer(raw))
        assertEquals(2, PosterUrlUpgrader.fallbackChain(raw).size)
    }

    @Test
    fun upgradesTmdbPosterAndBackdropProperly() {
        val poster = "https://image.tmdb.org/t/p/w185/abc.jpg"
        assertEquals("https://image.tmdb.org/t/p/w780/abc.jpg", PosterUrlUpgrader.upgrade(poster, isBackdrop = false))
        assertEquals("https://image.tmdb.org/t/p/w1280/abc.jpg", PosterUrlUpgrader.upgrade(poster, isBackdrop = true))
    }

    @Test
    fun upgradesTencentAndIqiyiThumbnails() {
        val tencent = "https://puui.qpic.cn/vcover_vt_pic/0/abc123/220"
        assertEquals("https://puui.qpic.cn/vcover_vt_pic/0/abc123/0", PosterUrlUpgrader.upgrade(tencent))
        val iqiyi = "https://pic0.iqiyipic.com/image/2026/a_195_260.jpg"
        assertEquals("https://pic0.iqiyipic.com/image/2026/a_480_640.jpg", PosterUrlUpgrader.upgrade(iqiyi))
    }

    @Test
    fun isHighResDetectsThumbnailsVsUpgraded() {
        assertFalse(PosterUrlUpgrader.isHighRes("https://img1.doubanio.com/view/photo/s_ratio_poster/p1.jpg"))
        assertFalse(PosterUrlUpgrader.isHighRes("https://image.tmdb.org/t/p/w185/a.jpg"))
        assertTrue(PosterUrlUpgrader.isHighRes("https://img1.doubanio.com/view/photo/l_ratio_poster/p1.jpg"))
        assertTrue(PosterUrlUpgrader.isHighRes("https://image.tmdb.org/t/p/w780/a.jpg"))
    }
}
