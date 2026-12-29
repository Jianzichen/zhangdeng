package com.reel.tv.lan

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TvLanSyncServerTest {
    private lateinit var server: TvLanSyncServer
    private lateinit var baseUrl: String
    private val client = OkHttpClient()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    @Before
    fun setUp() {
        server = TvLanSyncServer(maxBodyBytes = 1024)
        server.start(preferredPort = 0)
        baseUrl = "http://127.0.0.1:${server.boundPort}"
    }

    @After
    fun tearDown() {
        server.stop()
    }

    @Test
    fun getRoot_returnsChineseHtmlPage() {
        val resp = client.newCall(Request.Builder().url("$baseUrl/").build()).execute()
        assertEquals(200, resp.code)
        assertTrue(resp.body?.string().orEmpty().contains("掌灯 TV"))
    }

    @Test
    fun postVodLiveAndSearch_emitEvents() = runBlocking {
        withTimeout(5_000L) {
            val vodDeferred = async(start = CoroutineStart.UNDISPATCHED) { server.events.first() }
            val r1 = client.newCall(
                Request.Builder().url("$baseUrl/api/vod")
                    .post("""{"url":"https://example.com/tvbox.json"}""".toRequestBody(jsonType))
                    .build()
            ).execute()
            assertEquals(200, r1.code)
            assertEquals(LanPushEvent.VodSourceUrl("https://example.com/tvbox.json"), vodDeferred.await())

            val liveDeferred = async(start = CoroutineStart.UNDISPATCHED) { server.events.first() }
            val r2 = client.newCall(
                Request.Builder().url("$baseUrl/api/live")
                    .post("""{"name":"央视","url":"https://example.com/live.m3u","epgUrl":""}""".toRequestBody(jsonType))
                    .build()
            ).execute()
            assertEquals(200, r2.code)
            assertEquals(LanPushEvent.LiveSourceUrl("央视", "https://example.com/live.m3u", ""), liveDeferred.await())

            val searchDeferred = async(start = CoroutineStart.UNDISPATCHED) { server.events.first() }
            val r3 = client.newCall(
                Request.Builder().url("$baseUrl/api/search")
                    .post("""{"keyword":"庆余年"}""".toRequestBody(jsonType))
                    .build()
            ).execute()
            assertEquals(200, r3.code)
            assertEquals(LanPushEvent.SearchQuery("庆余年"), searchDeferred.await())
        }
    }

    @Test
    fun postInvalidOrOversizedPayload_returns400Or413WithoutCrashing() {
        val badJson = client.newCall(
            Request.Builder().url("$baseUrl/api/vod")
                .post("not-json".toRequestBody(jsonType))
                .build()
        ).execute()
        assertEquals(400, badJson.code)

        val emptyUrl = client.newCall(
            Request.Builder().url("$baseUrl/api/vod")
                .post("""{"url":""}""".toRequestBody(jsonType))
                .build()
        ).execute()
        assertEquals(400, emptyUrl.code)

        val hugeBody = "x".repeat(2048)
        val tooLarge = client.newCall(
            Request.Builder().url("$baseUrl/api/vod")
                .post(hugeBody.toRequestBody(jsonType))
                .build()
        ).execute()
        assertEquals(413, tooLarge.code)
    }

    @Test
    fun isRunning_reflectsStartAndStopLifecycle() {
        assertTrue(server.isRunning)
        server.stop()
        assertFalse(server.isRunning)
    }
}
