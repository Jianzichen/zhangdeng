package com.reel.core.source.spider

import android.content.Context
import android.util.Log
import com.github.catvod.utils.Notify
import com.reel.core.model.*
import com.reel.core.source.adapter.CloudDriveClassifier
import com.reel.core.source.adapter.ResolvedPlayUrl
import com.reel.core.source.adapter.SiteHomeResult
import com.reel.core.source.adapter.VodAdapter
import com.reel.core.source.probe.PlayabilityProbe
import dagger.hilt.android.qualifiers.ApplicationContext
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

data class JarLoadResult(
    val loader: DexClassLoader? = null,
    val jarUrl: String = "",
    val expectedMd5: String? = null,
    val actualMd5: String? = null,
    val md5Verified: Boolean = false,
    val error: String? = null
)

data class SpiderCallOutcome(
    val value: String = "",
    val timedOut: Boolean = false,
    val error: Throwable? = null
) {
    val succeeded: Boolean get() = !timedOut && error == null
}

@Singleton
class JarSpiderLoader @Inject constructor(
    @ApplicationContext private val context: Context,
    private val client: OkHttpClient
) : VodAdapter {

    @Volatile private var activeConfigId: String = "default"
    @Volatile private var defaultJarSpec: String = ""
    @Volatile private var baseConfigUrl: String = ""

    private val loaders = ConcurrentHashMap<String, DexClassLoader>()
    private val spiderInstances = ConcurrentHashMap<String, Any>()

    // Isolation & concurrency control (Appendix §3):
    // Dedicated daemon thread pool separate from CMS HTTP IO, global concurrency cap, per-site serial mutex.
    private val threadSeq = AtomicInteger(1)
    private val spiderExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "reel-spider-${threadSeq.getAndIncrement()}").apply { isDaemon = true }
    }
    private val globalSpiderSem = Semaphore(MAX_GLOBAL_SPIDER_CONCURRENCY)
    private val siteMutexes = ConcurrentHashMap<String, Mutex>()

    // Session cooldown: 3 consecutive failures -> skip site in aggregation & health check for this session.
    private val consecutiveFailures = ConcurrentHashMap<String, AtomicInteger>()
    private val lastErrorBySite = ConcurrentHashMap<String, String>()

    private fun siteMutex(siteKey: String): Mutex =
        siteMutexes.computeIfAbsent(siteKey) { Mutex() }

    fun configureDefaultJar(jarSpec: String, configUrl: String, configId: String = "default") {
        val safeId = sanitizeConfigId(configId.ifBlank { configUrl.hashCode().toUInt().toString() })
        if (jarSpec != defaultJarSpec || configUrl != baseConfigUrl || safeId != activeConfigId) {
            activeConfigId = safeId
            defaultJarSpec = jarSpec
            baseConfigUrl = configUrl
            spiderInstances.clear()
            resetCooldown()
        }
    }

    fun clearConfigCache(configId: String) {
        val safeId = sanitizeConfigId(configId)
        loaders.keys.filter { it.startsWith("$safeId|") }.forEach { loaders.remove(it) }
        spiderInstances.keys.filter { it.startsWith("$safeId|") }.forEach { spiderInstances.remove(it) }
        val configDir = File(File(context.codeCacheDir, "spiders"), safeId)
        runCatching { configDir.deleteRecursively() }
    }

    fun isSiteInCooldown(siteKey: String): Boolean =
        (consecutiveFailures[siteKey]?.get() ?: 0) >= COOLDOWN_FAILURE_THRESHOLD

    fun getCooldownSiteKeys(): Set<String> =
        consecutiveFailures.entries.filter { it.value.get() >= COOLDOWN_FAILURE_THRESHOLD }.map { it.key }.toSet()

    fun getSiteLastError(siteKey: String): String? = lastErrorBySite[siteKey]

    fun resetCooldown(siteKey: String? = null) {
        if (siteKey == null) {
            consecutiveFailures.clear()
            lastErrorBySite.clear()
        } else {
            consecutiveFailures.remove(siteKey)
            lastErrorBySite.remove(siteKey)
        }
    }

    private fun recordSuccess(siteKey: String) {
        consecutiveFailures[siteKey]?.set(0)
        lastErrorBySite.remove(siteKey)
    }

    private fun recordFailure(siteKey: String, reason: String) {
        val count = consecutiveFailures.computeIfAbsent(siteKey) { AtomicInteger(0) }.incrementAndGet()
        lastErrorBySite[siteKey] = reason
        if (count == COOLDOWN_FAILURE_THRESHOLD) {
            Log.w(TAG, "Site $siteKey entered session cooldown after $count consecutive failures ($reason)")
        }
    }

    override fun supports(site: SiteConfig): Boolean = site.isJarSpider()

    fun loadDexWithDiagnostics(jarSpec: String, configId: String = activeConfigId): JarLoadResult {
        val effectiveSpec = jarSpec.ifBlank { defaultJarSpec }
        val parsed = SpiderBridge.parseJarSpec(effectiveSpec, baseConfigUrl)
            ?: return JarLoadResult(error = "Invalid or empty Jar URL: $effectiveSpec")
        val safeConfigId = sanitizeConfigId(configId)
        val loaderKey = "$safeConfigId|${parsed.url}|${parsed.expectedMd5.orEmpty()}"
        loaders[loaderKey]?.let {
            return JarLoadResult(
                loader = it,
                jarUrl = parsed.url,
                expectedMd5 = parsed.expectedMd5,
                actualMd5 = parsed.expectedMd5,
                md5Verified = true
            )
        }

        synchronized(this) {
            loaders[loaderKey]?.let {
                return JarLoadResult(
                    loader = it,
                    jarUrl = parsed.url,
                    expectedMd5 = parsed.expectedMd5,
                    actualMd5 = parsed.expectedMd5,
                    md5Verified = true
                )
            }
            return runCatching {
                val configDir = File(File(context.codeCacheDir, "spiders"), safeConfigId).apply { mkdirs() }
                val dexOutDir = File(configDir, "dex_out").apply { mkdirs() }
                val jarFile = File(configDir, "spider_${parsed.url.hashCode().toUInt()}.jar")

                var actualMd5 = SpiderBridge.md5Hex(jarFile)
                val cacheValid = actualMd5 != null &&
                    (parsed.expectedMd5 == null || actualMd5.equals(parsed.expectedMd5, ignoreCase = true))

                if (!cacheValid) {
                    val tmpFile = File(configDir, "tmp_${System.nanoTime()}.jar")
                    val req = Request.Builder()
                        .url(parsed.url)
                        .header("User-Agent", "okhttp/4.12.0")
                        .build()
                    val bytes = client.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            return JarLoadResult(
                                jarUrl = parsed.url,
                                expectedMd5 = parsed.expectedMd5,
                                error = "Download jar HTTP ${resp.code}"
                            )
                        }
                        resp.body?.bytes()
                    } ?: return JarLoadResult(
                        jarUrl = parsed.url,
                        expectedMd5 = parsed.expectedMd5,
                        error = "Empty jar response body"
                    )

                    actualMd5 = SpiderBridge.md5Hex(bytes)
                    if (parsed.expectedMd5 != null && !actualMd5.equals(parsed.expectedMd5, ignoreCase = true)) {
                        tmpFile.delete()
                        return JarLoadResult(
                            jarUrl = parsed.url,
                            expectedMd5 = parsed.expectedMd5,
                            actualMd5 = actualMd5,
                            md5Verified = false,
                            error = "MD5 mismatch: expected=${parsed.expectedMd5}, actual=$actualMd5"
                        )
                    }

                    tmpFile.writeBytes(bytes)
                    if (jarFile.exists()) {
                        jarFile.setWritable(true)
                        jarFile.delete()
                    }
                    tmpFile.renameTo(jarFile)
                }

                // Required by Android 14+ (API 34+) DexClassLoader security policy
                jarFile.setReadOnly()

                val loader = DexClassLoader(
                    jarFile.absolutePath,
                    dexOutDir.absolutePath,
                    null,
                    context.classLoader
                )

                // Invoke CatVod global Init.init(Context) if present; Application context is required by WexGuard.
                val initErr = runCatching {
                    Notify.setActiveContext("Init.init|${parsed.url.substringAfterLast('/')}")
                    try {
                        val initClazz = loader.loadClass("com.github.catvod.spider.Init")
                        val initMethod = initClazz.getMethod("init", Context::class.java)
                        initMethod.invoke(null, context.applicationContext)
                    } finally {
                        Notify.clearActiveContext()
                    }
                }.exceptionOrNull()

                if (initErr != null) {
                    val rootCause = unwrapCause(initErr)
                    Log.w(TAG, "Init.init failed for ${parsed.url}: ${rootCause.javaClass.name}: ${rootCause.message}", rootCause)
                    return JarLoadResult(
                        jarUrl = parsed.url,
                        expectedMd5 = parsed.expectedMd5,
                        actualMd5 = actualMd5,
                        md5Verified = true,
                        error = "Init.init failed: ${rootCause.javaClass.name}: ${rootCause.message}"
                    )
                }

                loaders[loaderKey] = loader
                JarLoadResult(
                    loader = loader,
                    jarUrl = parsed.url,
                    expectedMd5 = parsed.expectedMd5,
                    actualMd5 = actualMd5,
                    md5Verified = true
                )
            }.getOrElse { err ->
                val rootCause = unwrapCause(err)
                Log.w(TAG, "Failed to load jar ${parsed.url}: ${rootCause.message}", rootCause)
                JarLoadResult(
                    jarUrl = parsed.url,
                    expectedMd5 = parsed.expectedMd5,
                    error = "${rootCause.javaClass.name}: ${rootCause.message}"
                )
            }
        }
    }

    private fun getOrCreateSpiderThrowing(site: SiteConfig): Any {
        val cfgId = site.configId.ifBlank { activeConfigId }
        val jarSpec = site.jar.ifBlank { defaultJarSpec }
        val cacheKey = "$cfgId|$jarSpec|${site.key}|${site.api}|${site.ext.hashCode()}"
        spiderInstances[cacheKey]?.let { return it }

        val loadRes = loadDexWithDiagnostics(jarSpec, cfgId)
        val loader = loadRes.loader ?: throw IllegalStateException(loadRes.error ?: "Jar load failed")
        val className = "com.github.catvod.spider." + site.api.removePrefix("csp_")
        val clazz = loader.loadClass(className)
        val instance = clazz.getDeclaredConstructor().newInstance()
        val init2 = clazz.methods.firstOrNull {
            it.name == "init" && it.parameterCount == 2 &&
                Context::class.java.isAssignableFrom(it.parameterTypes[0])
        }
        if (init2 != null) {
            init2.invoke(instance, context.applicationContext, site.ext)
        } else {
            val init1 = clazz.methods.firstOrNull {
                it.name == "init" && it.parameterCount == 1 &&
                    Context::class.java.isAssignableFrom(it.parameterTypes[0])
            }
            init1?.invoke(instance, context.applicationContext)
        }
        spiderInstances[cacheKey] = instance
        return instance
    }

    /**
     * Executes a single spider method with:
     * - global spider concurrency cap
     * - per-site serial mutex (CatVod Spider instances are non-thread-safe)
     * - dedicated daemon thread pool with hard timeout + Future.cancel(true)
     * - Throwable isolation + session cooldown tracking
     */
    suspend fun invokeIsolated(
        site: SiteConfig,
        method: String,
        timeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS,
        vararg args: Any
    ): SpiderCallOutcome = withContext(Dispatchers.IO) {
        globalSpiderSem.withPermit {
            siteMutex(site.key).withLock {
                val future = spiderExecutor.submit<String> {
                    Notify.setActiveContext("${site.key}(${site.name}).$method")
                    try {
                        val instance = getOrCreateSpiderThrowing(site)
                        val target = instance.javaClass.methods.firstOrNull {
                            it.name == method && it.parameterCount == args.size
                        } ?: throw NoSuchMethodException("${instance.javaClass.simpleName}.$method(${args.size})")
                        (target.invoke(instance, *args) as? String).orEmpty()
                    } finally {
                        Notify.clearActiveContext()
                    }
                }
                try {
                    val result = future.get(timeoutMs, TimeUnit.MILLISECONDS)
                    recordSuccess(site.key)
                    SpiderCallOutcome(value = result)
                } catch (e: TimeoutException) {
                    future.cancel(true)
                    recordFailure(site.key, "调用 $method 超时 (${timeoutMs}ms)")
                    Log.w(TAG, "Spider ${site.key}.$method timed out after ${timeoutMs}ms")
                    SpiderCallOutcome(timedOut = true, error = e)
                } catch (t: Throwable) {
                    val root = unwrapCause(t)
                    recordFailure(site.key, "${root.javaClass.simpleName}: ${root.message.orEmpty().take(80)}")
                    Log.w(TAG, "Spider ${site.key}.$method failed: ${root.javaClass.name}: ${root.message}")
                    SpiderCallOutcome(error = root)
                }
            }
        }
    }

    override suspend fun fetchHome(site: SiteConfig): SiteHomeResult {
        val homeOut = invokeIsolated(site, "homeContent", DEFAULT_CALL_TIMEOUT_MS, false)
        if (!homeOut.succeeded) return SiteHomeResult(emptyList(), emptyList())
        val categories = SpiderBridge.parseCategories(homeOut.value)
        var items = SpiderBridge.parseSpiderVodJson(site, homeOut.value)
        if (items.isEmpty()) {
            val hvOut = invokeIsolated(site, "homeVideoContent", DEFAULT_CALL_TIMEOUT_MS)
            if (hvOut.succeeded) {
                items = SpiderBridge.parseSpiderVodJson(site, hvOut.value)
            }
        }
        // Many CatVod spiders (e.g. AppV7, AnimeXiFan, JuXiaFan) return categories in homeContent()
        // with an empty list, requiring categoryContent(firstCat, "1") to load initial items.
        if (items.isEmpty() && categories.isNotEmpty()) {
            val firstCat = categories.first()
            val catOut = invokeIsolated(
                site,
                "categoryContent",
                DEFAULT_CALL_TIMEOUT_MS,
                firstCat.id,
                "1",
                false,
                HashMap<String, String>()
            )
            if (catOut.succeeded) {
                items = SpiderBridge.parseSpiderVodJson(site, catOut.value).map { item ->
                    if (item.rawCategory.isBlank()) item.copy(rawCategory = firstCat.name) else item
                }
            }
        }
        return SiteHomeResult(categories, items)
    }

    override suspend fun fetchCategory(site: SiteConfig, typeId: String, page: Int): List<MediaItem> {
        val out = invokeIsolated(site, "categoryContent", DEFAULT_CALL_TIMEOUT_MS, typeId, page.toString(), false, HashMap<String, String>())
        return if (out.succeeded) SpiderBridge.parseSpiderVodJson(site, out.value) else emptyList()
    }

    override suspend fun fetchDetail(site: SiteConfig, vodId: String): MediaItem? {
        val out = invokeIsolated(site, "detailContent", DEFAULT_CALL_TIMEOUT_MS, listOf(vodId))
        return if (out.succeeded) SpiderBridge.parseSpiderVodJson(site, out.value).firstOrNull() else null
    }

    suspend fun fetchDetailWithTimeout(site: SiteConfig, vodId: String, timeoutMs: Long): Pair<MediaItem?, Boolean> {
        val out = invokeIsolated(site, "detailContent", timeoutMs, listOf(vodId))
        return if (out.succeeded) {
            SpiderBridge.parseSpiderVodJson(site, out.value).firstOrNull() to false
        } else {
            null to out.timedOut
        }
    }

    override suspend fun search(site: SiteConfig, keyword: String): List<MediaItem> {
        val out = invokeIsolated(site, "searchContent", DEFAULT_CALL_TIMEOUT_MS, keyword, false)
        return if (out.succeeded) SpiderBridge.parseSpiderVodJson(site, out.value) else emptyList()
    }

    override suspend fun resolvePlayUrl(site: SiteConfig, flag: String, rawUrl: String): ResolvedPlayUrl {
        val out = invokeIsolated(site, "playerContent", DEFAULT_CALL_TIMEOUT_MS, flag, rawUrl, emptyList<String>())
        return if (out.succeeded) {
            SpiderBridge.parsePlayerContentJson(out.value, fallbackUrl = rawUrl)
        } else {
            ResolvedPlayUrl(url = rawUrl)
        }
    }

    suspend fun resolvePlayUrlWithTimeout(
        site: SiteConfig,
        flag: String,
        rawUrl: String,
        timeoutMs: Long
    ): Pair<ResolvedPlayUrl?, Boolean> {
        val out = invokeIsolated(site, "playerContent", timeoutMs, flag, rawUrl, emptyList<String>())
        return if (out.succeeded) {
            SpiderBridge.parsePlayerContentJson(out.value, fallbackUrl = rawUrl) to false
        } else {
            null to out.timedOut
        }
    }

    /**
     * Compatibility scan for a single Type 3 Jar site (init + homeContent/homeVideoContent).
     * Used by the cancellable, progress-tracked full scan in SourcesScreen.
     */
    suspend fun scanSite(
        site: SiteConfig,
        configId: String,
        jarSpec: String,
        configUrl: String,
        timeoutMs: Long = DEFAULT_CALL_TIMEOUT_MS
    ): SiteScanResult {
        if (site.isJsSpider()) {
            return SiteScanResult(
                siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
                category = SiteScanCategory.JS_UNSUPPORTED, detail = "JS 源，暂不支持"
            )
        }
        if (!site.isJarSpider()) {
            return SiteScanResult(
                siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
                category = SiteScanCategory.UNSUPPORTED_TYPE, detail = site.supportStatusLabel()
            )
        }
        configureDefaultJar(jarSpec, configUrl, configId)
        val start = System.currentTimeMillis()
        val homeOut = invokeIsolated(site, "homeContent", timeoutMs, false)
        val elapsed = (System.currentTimeMillis() - start).toInt()

        if (homeOut.timedOut) {
            return SiteScanResult(
                siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
                category = SiteScanCategory.TIMEOUT, latencyMs = elapsed, detail = "超过 ${timeoutMs}ms"
            )
        }
        if (homeOut.error != null) {
            val cat = classifyThrowable(homeOut.error)
            return SiteScanResult(
                siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
                category = cat, latencyMs = elapsed,
                detail = "${homeOut.error.javaClass.simpleName}: ${homeOut.error.message.orEmpty().take(120)}"
            )
        }

        val categories = SpiderBridge.parseCategories(homeOut.value)
        var items = SpiderBridge.parseSpiderVodJson(site, homeOut.value)
        if (items.isEmpty()) {
            val hvOut = invokeIsolated(site, "homeVideoContent", timeoutMs)
            if (hvOut.succeeded) {
                items = SpiderBridge.parseSpiderVodJson(site, hvOut.value)
            }
        }
        val totalElapsed = (System.currentTimeMillis() - start).toInt()

        val hasLocalProxyUrl = homeOut.value.contains("127.0.0.1:9978/proxy") && items.all { item ->
            item.routes.all { r -> r.episodes.any { it.playUrl.contains("127.0.0.1:9978/proxy") } }
        }
        if (hasLocalProxyUrl && items.isNotEmpty()) {
            return SiteScanResult(
                siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
                category = SiteScanCategory.LOCAL_PROXY, latencyMs = totalElapsed, itemCount = items.size,
                detail = "依赖本地代理 127.0.0.1:9978/proxy"
            )
        }
        if (categories.isEmpty() && items.isEmpty()) {
            return SiteScanResult(
                siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
                category = SiteScanCategory.EMPTY_HOME, latencyMs = totalElapsed,
                detail = "初始化通过但首页无分类与片单"
            )
        }
        return SiteScanResult(
            siteKey = site.key, siteName = site.name, siteType = site.type, api = site.api,
            category = SiteScanCategory.OK, latencyMs = totalElapsed, itemCount = items.size,
            detail = "${categories.size} 分类 / ${items.size} 片"
        )
    }

    /**
     * Phase 1 Spike diagnostic (retained in Debug builds for single-site deep inspection).
     */
    suspend fun runSpikeDiagnostic(
        site: SiteConfig,
        configId: String,
        jarSpec: String,
        configUrl: String,
        probe: PlayabilityProbe
    ): String = withContext(Dispatchers.IO) {
        val sb = StringBuilder()
        val abi = android.os.Build.SUPPORTED_ABIS.joinToString(",")
        sb.appendLine("=== 掌灯 Type3 尖峰自检报告 ===")
        sb.appendLine("设备: ${android.os.Build.MODEL} / Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) / ABI=$abi")
        sb.appendLine("目标站点: ${site.name} (key=${site.key}, api=${site.api}, ext=${site.ext.take(80)})")
        sb.appendLine()

        configureDefaultJar(jarSpec, configUrl, configId)
        val effectiveJar = site.jar.ifBlank { jarSpec }

        val t0 = System.currentTimeMillis()
        val loadRes = loadDexWithDiagnostics(effectiveJar, configId)
        val loadMs = System.currentTimeMillis() - t0
        sb.appendLine("[1] Jar 加载 (${loadMs}ms)")
        sb.appendLine("  URL: ${loadRes.jarUrl}")
        sb.appendLine("  MD5: expected=${loadRes.expectedMd5 ?: "(none)"} actual=${loadRes.actualMd5 ?: "(none)"} verified=${loadRes.md5Verified}")
        if (loadRes.loader == null) {
            sb.appendLine("  结果: FAILED -> ${loadRes.error}")
            return@withContext sb.toString()
        }
        sb.appendLine("  结果: OK (DexClassLoader + Init.init 通过)")

        val t2 = System.currentTimeMillis()
        val homeOut = invokeIsolated(site, "homeContent", DEFAULT_CALL_TIMEOUT_MS, false)
        if (!homeOut.succeeded) {
            sb.appendLine("[2-3] 初始化/首页列表 FAILED (${System.currentTimeMillis() - t2}ms)")
            sb.appendLine("  timedOut=${homeOut.timedOut}, error=${homeOut.error?.let(::formatThrowableChain)}")
            return@withContext sb.toString()
        }
        val categories = SpiderBridge.parseCategories(homeOut.value)
        var items = SpiderBridge.parseSpiderVodJson(site, homeOut.value)
        var usedHomeVideo = false
        if (items.isEmpty()) {
            val hvOut = invokeIsolated(site, "homeVideoContent", DEFAULT_CALL_TIMEOUT_MS)
            if (hvOut.succeeded) {
                items = SpiderBridge.parseSpiderVodJson(site, hvOut.value)
                usedHomeVideo = items.isNotEmpty()
            }
        }
        sb.appendLine("[2-3] 初始化 + 首页列表 (${System.currentTimeMillis() - t2}ms): categories=${categories.size}, items=${items.size} (usedHomeVideo=$usedHomeVideo)")
        if (items.isEmpty()) {
            sb.appendLine("  rawPreview=${homeOut.value.take(240)}")
            return@withContext sb.toString()
        }
        items.take(3).forEachIndexed { idx, it ->
            sb.appendLine("  #${idx + 1}: ${it.title} (vodId=${it.id.substringAfter(':')}, remarks=${it.remarks})")
        }

        val firstVodId = items.first().id.substringAfter(':')
        val t3 = System.currentTimeMillis()
        val detailOut = invokeIsolated(site, "detailContent", DEFAULT_CALL_TIMEOUT_MS, listOf(firstVodId))
        if (!detailOut.succeeded) {
            sb.appendLine("[4] detailContent FAILED (${System.currentTimeMillis() - t3}ms)")
            sb.appendLine("  timedOut=${detailOut.timedOut}, error=${detailOut.error?.let(::formatThrowableChain)}")
            return@withContext sb.toString()
        }
        val detailItem = SpiderBridge.parseSpiderVodJson(site, detailOut.value).firstOrNull()
        val firstRoute = detailItem?.routes?.firstOrNull { it.episodes.isNotEmpty() }
        val firstEp = firstRoute?.episodes?.firstOrNull()
        sb.appendLine("[4] 详情解析 (${System.currentTimeMillis() - t3}ms): routes=${detailItem?.routes?.size ?: 0}, firstFlag=${firstRoute?.flag}, eps=${firstRoute?.episodes?.size ?: 0}")
        if (firstRoute == null || firstEp == null) {
            sb.appendLine("  rawPreview=${detailOut.value.take(240)}")
            return@withContext sb.toString()
        }
        sb.appendLine("  首集: ${firstEp.name} | rawUrl=${firstEp.playUrl.take(120)}")

        val t4 = System.currentTimeMillis()
        val playOut = invokeIsolated(site, "playerContent", DEFAULT_CALL_TIMEOUT_MS, firstRoute.flag, firstEp.playUrl, emptyList<String>())
        if (!playOut.succeeded) {
            sb.appendLine("[5] playerContent FAILED (${System.currentTimeMillis() - t4}ms)")
            sb.appendLine("  timedOut=${playOut.timedOut}, error=${playOut.error?.let(::formatThrowableChain)}")
            return@withContext sb.toString()
        }
        val resolved = SpiderBridge.parsePlayerContentJson(playOut.value, fallbackUrl = firstEp.playUrl)
        val cls = CloudDriveClassifier.classify(resolved.url, firstRoute.flag, site.name)
        sb.appendLine("[5] 播放地址解析 (${System.currentTimeMillis() - t4}ms)")
        sb.appendLine("  needParse(parse/jx)=${resolved.needParse}, classify=${cls.type}, headers=${resolved.headers.keys}")
        sb.appendLine("  url=${resolved.url.take(180)}")

        val t5 = System.currentTimeMillis()
        when {
            isLocalProxyUrl(resolved.url) ->
                sb.appendLine("[6] 可播性探针: SKIPPED (依赖本地代理 127.0.0.1:9978/proxy)")
            resolved.needParse && cls.type != RouteType.DIRECT ->
                sb.appendLine("[6] 可播性探针: SKIPPED (红线5: 解析线不计入可播依据)")
            cls.type == RouteType.CLOUD_DRIVE ->
                sb.appendLine("[6] 可播性探针: SKIPPED (网盘线不计入可播依据)")
            else -> {
                val probeRes = probe.probeSingleUrl(resolved.url, resolved.headers)
                sb.appendLine("[6] 可播性探针 (${System.currentTimeMillis() - t5}ms): passed=${probeRes.passed}, latencyMs=${probeRes.latencyMs}, reason=${probeRes.reason}")
            }
        }
        sb.toString()
    }

    private fun classifyThrowable(t: Throwable): SiteScanCategory = when {
        t is ClassNotFoundException || t is NoClassDefFoundError || t is NoSuchMethodError || t is LinkageError ->
            SiteScanCategory.MISSING_HOST_API
        t is TimeoutException -> SiteScanCategory.TIMEOUT
        t is IOException -> SiteScanCategory.DEAD_UPSTREAM
        t.message?.contains("Jar load failed", ignoreCase = true) == true -> SiteScanCategory.INIT_FAILED
        t is InstantiationException || t is IllegalAccessException || t is NoSuchMethodException ->
            SiteScanCategory.INIT_FAILED
        else -> SiteScanCategory.UNKNOWN_ERROR
    }

    private fun unwrapCause(t: Throwable): Throwable {
        var cur: Throwable = t
        var depth = 0
        while (cur.cause != null && depth < 6) {
            cur = cur.cause!!
            depth++
        }
        return cur
    }

    private fun formatThrowableChain(t: Throwable): String {
        val parts = mutableListOf<String>()
        var cur: Throwable? = t
        var depth = 0
        while (cur != null && depth < 6) {
            parts += "${cur.javaClass.name}: ${cur.message}"
            cur = cur.cause
            depth++
        }
        return parts.joinToString(" -> ")
    }

    private fun sanitizeConfigId(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9._-]"), "_").take(48).ifBlank { "default" }

    companion object {
        private const val TAG = "JarSpiderLoader"
        const val DEFAULT_CALL_TIMEOUT_MS = 8_000L
        const val MAX_GLOBAL_SPIDER_CONCURRENCY = 4
        const val COOLDOWN_FAILURE_THRESHOLD = 3

        fun isLocalProxyUrl(url: String): Boolean =
            url.contains("127.0.0.1:9978/proxy", ignoreCase = true) ||
                url.contains("localhost:9978/proxy", ignoreCase = true)
    }
}
