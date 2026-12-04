package com.reel.core.metadata

import okhttp3.OkHttpClient
import org.junit.Assert.*
import org.junit.Test

class TmdbClientTest {

    @Test
    fun buildRequest_supportsBothV3ApiKeyAndV4BearerToken() {
        val client = TmdbClient(OkHttpClient())

        val v3Req = client.buildRequest("https://api.themoviedb.org", "/trending/movie/week", mapOf("language" to "zh-CN"), "a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4")!!
        assertEquals("https://api.themoviedb.org/3/trending/movie/week?language=zh-CN&api_key=a1b2c3d4e5f6a1b2c3d4e5f6a1b2c3d4", v3Req.url.toString())
        assertNull(v3Req.header("Authorization"))

        val jwt = "eyJhbGciOiJIUzI1NiJ9.eyJhdWQiOiIxMjM0NTY3ODkwIn0.signature_payload_here"
        val v4Req = client.buildRequest("https://tmdb-mirror.example/3", "/trending/movie/week", mapOf("language" to "zh-CN"), jwt)!!
        assertEquals("https://tmdb-mirror.example/3/trending/movie/week?language=zh-CN", v4Req.url.toString())
        assertEquals("Bearer $jwt", v4Req.header("Authorization"))
    }
}
