package com.reel.core.source

import com.github.catvod.utils.Notify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SpiderNotifyShadowTest {

    @Before
    fun setUp() {
        Notify.clearInterceptedEvents()
        Notify.clearActiveContext()
    }

    @Test
    fun shadowNotify_silentlyLogsAllSignaturesAndPreservesAuditTrail() {
        Notify.setActiveContext("Init.init|spider.jar")
        try {
            Notify.show("本接口免费分享！切勿上当！")
            Notify.show(12345)
            Notify.progress(null)
            Notify.dismiss()
        } finally {
            Notify.clearActiveContext()
        }

        val events = Notify.getInterceptedEvents()
        assertEquals(4, events.size)
        assertEquals("Init.init|spider.jar", events[0].spiderContext)
        assertEquals("show(String)", events[0].method)
        assertEquals("本接口免费分享！切勿上当！", events[0].message)
        assertTrue(events[0].caller.contains("SpiderNotifyShadowTest"))
        assertEquals("resId=12345", events[1].message)
        assertEquals("progress(Context)", events[2].method)
        assertEquals("dismiss()", events[3].method)
        assertNotNull(Notify.get())
    }
}
