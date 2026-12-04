package com.reel.core.data.home

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.reel.core.database.ReelDatabase
import com.reel.core.model.*
import com.reel.core.source.adapter.SiteHomeResult
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.aggregate.SourceAggregator
import com.reel.core.source.spider.JarSpiderLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
class Type3AcceptanceRegressionTest {

    private lateinit var context: Context
    private lateinit var db: ReelDatabase
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, ReelDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        db.close()
        server.shutdown()
    }

    @Test
    fun redLine3_jarMd5Mismatch_isRejectedAndNeverPersisted() {
        val fakeJarBytes = "PK\u0003\u0004fake-tampered-jar-payload".toByteArray()
        server.enqueue(MockResponse().setResponseCode(200).setBody(String(fakeJarBytes)))

        val wrongMd5 = "00000000000000000000000000000000"
        val jarUrl = server.url("/spider.jar").toString()
        val jarSpec = "$jarUrl;md5;$wrongMd5"

        val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).build()
        val loader = JarSpiderLoader(context, client)
        val configId = "test_md5_reject"
        loader.clearConfigCache(configId)
        loader.configureDefaultJar(jarSpec, server.url("/config.json").toString(), configId)

        val res = loader.loadDexWithDiagnostics(jarSpec, configId)

        val evidence = buildString {
            appendLine("=== RED LINE #3 MD5 MISMATCH REJECTION EVIDENCE ===")
            appendLine("jarSpec=$jarSpec")
            appendLine("md5Verified=${res.md5Verified}")
            appendLine("loader=${res.loader}")
            appendLine("expectedMd5=${res.expectedMd5}")
            appendLine("actualMd5=${res.actualMd5}")
            appendLine("error=${res.error}")
        }
        File("build/redline3_md5_evidence.txt").writeText(evidence)
        println(evidence)

        assertFalse("MD5 mismatch must NOT verify", res.md5Verified)
        assertNull("MD5 mismatch must refuse to create DexClassLoader", res.loader)
        assertNotNull(res.error)
        assertTrue("Error should explain MD5 mismatch: ${res.error}", res.error!!.contains("MD5 mismatch"))

        val configDir = File(File(context.codeCacheDir, "spiders"), configId)
        val persistedJars = configDir.listFiles { f -> f.name.startsWith("spider_") && f.name.endsWith(".jar") }.orEmpty()
        assertTrue("Rejected Jar must not be persisted to cache", persistedJars.isEmpty())
    }

    @Test
    fun isolationRegression_hangingAndThrowingSitesDoNotBreakHealthySitesOrCap() = runBlocking {
        val sites = listOf(
            SiteConfig("healthy_site", "正常站", 3, "csp_HealthyGuard"),
            SiteConfig("hanging_site", "卡死站", 3, "csp_HangGuard"),
            SiteConfig("crashing_site", "抛异常站", 3, "csp_CrashGuard")
        )
        val mockAdapter = object : VodAdapter {
            override fun supports(site: SiteConfig) = site.type == 3
            override suspend fun fetchHome(site: SiteConfig): SiteHomeResult = when (site.key) {
                "healthy_site" -> SiteHomeResult(
                    categories = emptyList(),
                    items = listOf(
                        MediaItem(
                            id = "healthy_site:101",
                            title = "隔离测试影片",
                            year = 2025,
                            kind = MediaKind.MOVIE,
                            rawCategory = "国产电影",
                            routes = listOf(
                                PlayRoute("healthy_site", "正常站", "101", "直连", routeType = RouteType.DIRECT)
                            )
                        )
                    )
                )
                "hanging_site" -> {
                    delay(20_000L) // Exceeds per-site timeout & overall cap
                    SiteHomeResult(emptyList(), emptyList())
                }
                else -> throw RuntimeException("Simulated spider crash")
            }
            override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int) = emptyList<MediaItem>()
            override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? = null
            override suspend fun search(site: SiteConfig, keyword: String) = emptyList<MediaItem>()
        }

        val client = OkHttpClient()
        val sourceAgg = SourceAggregator(listOf(mockAdapter), client)
        val homeAgg = HomeAggregator(sourceAgg, db.aggregatedHomeDao(), db.playabilityDao())

        val t0 = System.currentTimeMillis()
        val summary = homeAgg.aggregateFromSites(
            sites = sites,
            perSiteTimeoutMs = 1_500L,
            pagesPerSite = 1,
            overallTimeoutMs = 2_500L
        )
        val wallMs = System.currentTimeMillis() - t0

        assertTrue("Wall time ($wallMs ms) must stay within overall cap + small scheduling margin", wallMs < 4_500L)
        assertEquals(1, summary.succeededSites)
        assertTrue("hanging_site" in summary.failedSiteKeys)
        assertTrue("crashing_site" in summary.failedSiteKeys)
        assertEquals(1, summary.mergedFilmCount)
    }
}
