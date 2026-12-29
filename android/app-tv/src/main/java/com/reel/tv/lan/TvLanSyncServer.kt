package com.reel.tv.lan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket

sealed interface LanPushEvent {
    data class VodSourceUrl(val url: String) : LanPushEvent
    data class VodSourceJson(val name: String, val json: String) : LanPushEvent
    data class LiveSourceUrl(val name: String, val url: String, val epgUrl: String) : LanPushEvent
    data class LiveSourceContent(val name: String, val content: String, val epgUrl: String) : LanPushEvent
    data class SearchQuery(val keyword: String) : LanPushEvent
}

class TvLanSyncServer(
    private val maxBodyBytes: Int = 5 * 1024 * 1024,
    private val adminBridge: TvLanAdminBridge? = null
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<LanPushEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<LanPushEvent> = _events.asSharedFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptJob: Job? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    val isRunning: Boolean
        get() = serverSocket?.let { !it.isClosed && it.isBound } == true

    fun start(preferredPort: Int = 9978): String? {
        stop()
        val socket = runCatching {
            ServerSocket().apply {
                reuseAddress = true
                bind(java.net.InetSocketAddress(preferredPort))
            }
        }.getOrElse {
            runCatching {
                ServerSocket().apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(0))
                }
            }.getOrNull()
        } ?: return null
        serverSocket = socket
        acceptJob = scope.launch {
            while (isActive && !socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                launch { handleClient(client) }
            }
        }
        val ip = findLanIpv4Address() ?: "127.0.0.1"
        return "http://$ip:${socket.localPort}"
    }

    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 30_000
            val input = BufferedInputStream(s.getInputStream())
            val output = s.getOutputStream()

            val headerBytes = readUntilHeaderEnd(input) ?: return
            val headerText = String(headerBytes, Charsets.UTF_8)
            val lines = headerText.split("\r\n")
            val requestLine = lines.firstOrNull()?.split(" ") ?: return
            if (requestLine.size < 2) return
            val method = requestLine[0].uppercase()
            val path = requestLine[1].substringBefore("?")

            val headers = lines.drop(1).mapNotNull { line ->
                val idx = line.indexOf(':')
                if (idx <= 0) null else line.substring(0, idx).trim().lowercase() to line.substring(idx + 1).trim()
            }.toMap()

            val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
            if (method == "POST" && path == "/api/apk/install") {
                handleApkInstallPush(s, input, output, headers, contentLength)
                return
            }
            if (contentLength < 0 || contentLength > maxBodyBytes) {
                writeResponse(output, 413, "application/json; charset=utf-8", """{"ok":false,"error":"上传内容超过 5MB 上限"}""")
                return
            }

            val bodyBytes = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)
            val body = String(bodyBytes, Charsets.UTF_8)

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    writeResponse(output, 200, "text/html; charset=utf-8", WEB_UI_HTML)
                }
                method == "GET" && path == "/api/state" -> handleAdminGetState(output)
                method == "POST" && path == "/api/vod" -> handleVodPush(body, output)
                method == "POST" && path == "/api/vod/activate" -> handleAdminAction(body, output) { obj ->
                    val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                    require(id.isNotBlank()) { "缺少影视源 ID" }
                    adminBridge!!.activateVodConfig(id)
                }
                method == "POST" && path == "/api/vod/delete" -> handleAdminAction(body, output) { obj ->
                    val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                    require(id.isNotBlank()) { "缺少影视源 ID" }
                    adminBridge!!.deleteVodConfig(id)
                }
                method == "POST" && path == "/api/live" -> handleLivePush(body, output)
                method == "POST" && path == "/api/live/select" -> handleAdminAction(body, output) { obj ->
                    val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty().ifBlank { null }
                    adminBridge!!.selectLiveSource(id)
                }
                method == "POST" && path == "/api/live/delete" -> handleAdminAction(body, output) { obj ->
                    val id = obj["id"]?.jsonPrimitive?.content?.trim().orEmpty()
                    require(id.isNotBlank()) { "缺少直播源 ID" }
                    adminBridge!!.deleteLiveSource(id)
                }
                method == "POST" && path == "/api/settings" -> handleAdminAction(body, output) { obj ->
                    val key = obj["key"]?.jsonPrimitive?.content?.trim().orEmpty()
                    val value = obj["value"]?.jsonPrimitive?.booleanOrNull
                        ?: throw IllegalArgumentException("缺少开关参数")
                    require(key.isNotBlank()) { "缺少设置项名称" }
                    adminBridge!!.updateSetting(key, value)
                }
                method == "POST" && path == "/api/cache/clear" -> handleAdminAction(body, output) {
                    adminBridge!!.clearCache()
                }
                method == "POST" && path == "/api/search" -> handleSearchPush(body, output)
                else -> writeResponse(output, 404, "application/json; charset=utf-8", """{"ok":false,"error":"未知路径"}""")
            }
        }
    }

    private fun handleApkInstallPush(
        socket: Socket,
        input: BufferedInputStream,
        output: OutputStream,
        headers: Map<String, String>,
        contentLength: Int
    ) {
        val bridge = adminBridge
        if (bridge == null) {
            writeResponse(output, 503, "application/json; charset=utf-8", """{"ok":false,"error":"当前页面暂不支持推送安装包"}""")
            return
        }
        val maxApkBytes = 80 * 1024 * 1024
        if (contentLength < 500_000) {
            writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"安装包文件过小或为空"}""")
            return
        }
        if (contentLength > maxApkBytes) {
            writeResponse(output, 413, "application/json; charset=utf-8", """{"ok":false,"error":"安装包超过 80MB 上限"}""")
            return
        }
        runCatching { socket.soTimeout = 90_000 }
        val tmpFile = bridge.createTempApkFile()
        val expectedSha256 = headers["x-apk-sha256"]?.trim()?.takeIf(String::isNotBlank)
        val displayName = headers["x-apk-filename"]?.trim()?.takeIf(String::isNotBlank) ?: "zhangdeng-tv.apk"
        val writeOk = runCatching {
            tmpFile.outputStream().use { fos ->
                val buf = ByteArray(32 * 1024)
                var remaining = contentLength
                while (remaining > 0) {
                    val toRead = minOf(buf.size, remaining)
                    val n = input.read(buf, 0, toRead)
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                    remaining -= n
                }
                if (remaining != 0) {
                    error("安装包传输中断（缺少 $remaining 字节）")
                }
            }
        }
        if (writeOk.isFailure) {
            runCatching { tmpFile.delete() }
            val payload = buildJsonObject {
                put("ok", false)
                put("error", writeOk.exceptionOrNull()?.message ?: "接收安装包失败")
            }.toString()
            writeResponse(output, 400, "application/json; charset=utf-8", payload)
            return
        }
        runCatching { runBlocking { bridge.verifyAndInstallPushedApk(tmpFile, expectedSha256, displayName) } }
            .onSuccess { msg ->
                val payload = buildJsonObject {
                    put("ok", true)
                    put("message", msg)
                }.toString()
                writeResponse(output, 200, "application/json; charset=utf-8", payload)
            }
            .onFailure { err ->
                runCatching { tmpFile.delete() }
                val payload = buildJsonObject {
                    put("ok", false)
                    put("error", err.message ?: "安装包校验或调起安装失败")
                }.toString()
                writeResponse(output, 400, "application/json; charset=utf-8", payload)
            }
    }

    private fun handleAdminGetState(output: OutputStream) {
        val bridge = adminBridge
        if (bridge == null) {
            writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":false,"error":"当前页面暂不支持远程管理"}""")
            return
        }
        runCatching { runBlocking { bridge.getStateJson() } }
            .onSuccess { json -> writeResponse(output, 200, "application/json; charset=utf-8", json) }
            .onFailure { err ->
                val payload = buildJsonObject {
                    put("ok", false)
                    put("error", err.message ?: "读取电视状态失败")
                }.toString()
                writeResponse(output, 500, "application/json; charset=utf-8", payload)
            }
    }

    private fun handleAdminAction(
        body: String,
        output: OutputStream,
        action: suspend (kotlinx.serialization.json.JsonObject) -> String
    ) {
        if (adminBridge == null) {
            writeResponse(output, 503, "application/json; charset=utf-8", """{"ok":false,"error":"当前页面暂不支持远程管理"}""")
            return
        }
        val obj = if (body.isBlank()) {
            kotlinx.serialization.json.JsonObject(emptyMap())
        } else {
            runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        }
        if (obj == null) {
            writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"请求不是有效的 JSON 格式"}""")
            return
        }
        runCatching { runBlocking { action(obj) } }
            .onSuccess { msg ->
                val payload = buildJsonObject {
                    put("ok", true)
                    put("message", msg)
                }.toString()
                writeResponse(output, 200, "application/json; charset=utf-8", payload)
            }
            .onFailure { err ->
                val payload = buildJsonObject {
                    put("ok", false)
                    put("error", err.message ?: "操作失败")
                }.toString()
                writeResponse(output, 400, "application/json; charset=utf-8", payload)
            }
    }

    private fun handleVodPush(body: String, output: OutputStream) {
        val obj = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (obj == null) {
            writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"请求不是有效的 JSON 格式"}""")
            return
        }
        val url = obj["url"]?.jsonPrimitive?.content?.trim().orEmpty()
        val rawJson = obj["json"]?.jsonPrimitive?.content?.trim().orEmpty()
        val name = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty().ifBlank { "手机推送源" }
        val bridge = adminBridge
        when {
            url.startsWith("http://") || url.startsWith("https://") -> {
                if (bridge != null) {
                    runCatching { runBlocking { bridge.importVodUrl(url) } }
                        .onSuccess { msg ->
                            val payload = buildJsonObject { put("ok", true); put("message", msg) }.toString()
                            writeResponse(output, 200, "application/json; charset=utf-8", payload)
                        }
                        .onFailure { err ->
                            val payload = buildJsonObject { put("ok", false); put("error", err.message ?: "导入影视源失败") }.toString()
                            writeResponse(output, 400, "application/json; charset=utf-8", payload)
                        }
                } else {
                    _events.tryEmit(LanPushEvent.VodSourceUrl(url))
                    writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已发送至电视，正在导入影视源"}""")
                }
            }
            rawJson.isNotBlank() -> {
                if (runCatching { Json.parseToJsonElement(rawJson) }.isFailure) {
                    writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"上传的文件不是合法 JSON"}""")
                    return
                }
                if (bridge != null) {
                    runCatching { runBlocking { bridge.importVodJson(name, rawJson) } }
                        .onSuccess { msg ->
                            val payload = buildJsonObject { put("ok", true); put("message", msg) }.toString()
                            writeResponse(output, 200, "application/json; charset=utf-8", payload)
                        }
                        .onFailure { err ->
                            val payload = buildJsonObject { put("ok", false); put("error", err.message ?: "导入 JSON 失败") }.toString()
                            writeResponse(output, 400, "application/json; charset=utf-8", payload)
                        }
                } else {
                    _events.tryEmit(LanPushEvent.VodSourceJson(name, rawJson))
                    writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已发送 JSON 配置至电视"}""")
                }
            }
            else -> {
                writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"请输入 http(s) 影视源地址或上传 JSON 文件"}""")
            }
        }
    }

    private fun handleLivePush(body: String, output: OutputStream) {
        val obj = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        if (obj == null) {
            writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"请求不是有效的 JSON 格式"}""")
            return
        }
        val name = obj["name"]?.jsonPrimitive?.content?.trim().orEmpty().ifBlank { "手机推送直播源" }
        val url = obj["url"]?.jsonPrimitive?.content?.trim().orEmpty()
        val content = obj["content"]?.jsonPrimitive?.content?.trim().orEmpty()
        val epgUrl = obj["epgUrl"]?.jsonPrimitive?.content?.trim().orEmpty()
        val bridge = adminBridge
        when {
            url.startsWith("http://") || url.startsWith("https://") -> {
                if (bridge != null) {
                    runCatching { runBlocking { bridge.importLiveUrl(name, url, epgUrl) } }
                        .onSuccess { msg ->
                            val payload = buildJsonObject { put("ok", true); put("message", msg) }.toString()
                            writeResponse(output, 200, "application/json; charset=utf-8", payload)
                        }
                        .onFailure { err ->
                            val payload = buildJsonObject { put("ok", false); put("error", err.message ?: "导入直播源失败") }.toString()
                            writeResponse(output, 400, "application/json; charset=utf-8", payload)
                        }
                } else {
                    _events.tryEmit(LanPushEvent.LiveSourceUrl(name, url, epgUrl))
                    writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已发送直播源地址至电视"}""")
                }
            }
            content.isNotBlank() -> {
                if (bridge != null) {
                    runCatching { runBlocking { bridge.importLiveContent(name, content, epgUrl) } }
                        .onSuccess { msg ->
                            val payload = buildJsonObject { put("ok", true); put("message", msg) }.toString()
                            writeResponse(output, 200, "application/json; charset=utf-8", payload)
                        }
                        .onFailure { err ->
                            val payload = buildJsonObject { put("ok", false); put("error", err.message ?: "解析直播列表失败") }.toString()
                            writeResponse(output, 400, "application/json; charset=utf-8", payload)
                        }
                } else {
                    _events.tryEmit(LanPushEvent.LiveSourceContent(name, content, epgUrl))
                    writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已上传直播列表至电视"}""")
                }
            }
            else -> {
                writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"请输入直播源 URL 或上传 M3U/TXT 文件"}""")
            }
        }
    }

    private fun handleSearchPush(body: String, output: OutputStream) {
        val obj = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
        val keyword = obj?.get("keyword")?.jsonPrimitive?.content?.trim().orEmpty()
        if (keyword.isBlank()) {
            writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"请输入要搜索的片名"}""")
            return
        }
        val bridge = adminBridge
        if (bridge != null) {
            runCatching { runBlocking { bridge.pushSearch(keyword) } }
                .onSuccess { msg ->
                    val payload = buildJsonObject { put("ok", true); put("message", msg) }.toString()
                    writeResponse(output, 200, "application/json; charset=utf-8", payload)
                }
                .onFailure { err ->
                    val payload = buildJsonObject { put("ok", false); put("error", err.message ?: "推搜失败") }.toString()
                    writeResponse(output, 400, "application/json; charset=utf-8", payload)
                }
        } else {
            _events.tryEmit(LanPushEvent.SearchQuery(keyword))
            writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已推送至电视搜索：$keyword"}""")
        }
    }

    private fun readUntilHeaderEnd(input: BufferedInputStream): ByteArray? {
        val buf = ByteArrayOutputStream()
        var matched = 0
        val marker = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
        while (buf.size() < 16 * 1024) {
            val b = input.read()
            if (b == -1) return null
            buf.write(b)
            matched = if (b.toByte() == marker[matched]) matched + 1 else if (b.toByte() == marker[0]) 1 else 0
            if (matched == 4) return buf.toByteArray()
        }
        return null
    }

    private fun readExact(input: BufferedInputStream, length: Int): ByteArray {
        val out = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = input.read(out, offset, length - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == length) out else out.copyOf(offset)
    }

    private fun writeResponse(output: OutputStream, status: Int, contentType: String, body: String) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        val statusText = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            404 -> "Not Found"
            413 -> "Payload Too Large"
            else -> "Error"
        }
        val header = "HTTP/1.1 $status $statusText\r\n" +
            "Content-Type: $contentType\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n\r\n"
        output.write(header.toByteArray(Charsets.UTF_8))
        output.write(bytes)
        output.flush()
    }

    companion object {
        fun findLanIpv4Address(): String? = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            interfaces
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                ?.hostAddress
        }.getOrNull()

        private val WEB_UI_HTML = """
<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no" />
<meta name="theme-color" content="#16130F" />
<meta name="color-scheme" content="dark only" />
<meta name="supported-color-schemes" content="dark" />
<title>掌灯 TV 控制台</title>
<style>
  :root{
    color-scheme:only dark;
    --ink:#16130F;--ink2:#1F1B16;--ink3:#2A251E;
    --lamp:#E9B872;--lamp-ink:#2B1F0E;
    --paper:#EFE7DA;--body:#D6CDBF;--dim:#A0968A;--faint:#6C6358;
    --line:rgba(239,231,218,.12);--red:#E2614B;--green:#9CC49A;
  }
  *{box-sizing:border-box;-webkit-tap-highlight-color:transparent}
  html,body{background-color:#16130F;color:#EFE7DA;forced-color-adjust:none}
  body{margin:0;min-height:100vh;background:radial-gradient(circle at 50% 0%,#2A221A 0%,var(--ink) 55%);color:var(--paper);font-family:-apple-system,BlinkMacSystemFont,"PingFang SC","Noto Sans SC",sans-serif;padding:18px 14px 44px;color-scheme:only dark}
  .card{max-width:480px;margin:0 auto;background:var(--ink2);border:1px solid var(--line);border-radius:16px;padding:22px 18px;box-shadow:0 16px 40px rgba(0,0,0,.45)}
  .brand{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:8px;flex-wrap:nowrap}
  .brand-left{display:flex;align-items:center;gap:11px;min-width:0;flex:1}
  .logo{width:38px;height:38px;border-radius:10px;background:radial-gradient(circle at 50% 45%,#2A221A 0%,var(--ink) 100%);border:1px solid rgba(233,184,114,.42);display:flex;align-items:center;justify-content:center;flex-shrink:0}
  h1{margin:0;font-family:"Songti SC","Noto Serif SC","STSong",Georgia,serif;font-size:19px;font-weight:900;letter-spacing:.5px;color:var(--paper);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .refresh-btn{border:1px solid var(--line);background:var(--ink3);color:var(--lamp);border-radius:8px;padding:7px 12px;font-size:12.5px;font-weight:700;cursor:pointer;white-space:nowrap;flex-shrink:0}
  .refresh-btn:active{background:rgba(233,184,114,.16)}
  p.sub{margin:0 0 16px;font-size:13px;line-height:1.55;color:var(--dim)}
  .tabs{display:grid;grid-template-columns:repeat(4,1fr);gap:5px;padding:4px;background:var(--ink);border:1px solid var(--line);border-radius:11px;margin-bottom:16px}
  .tab{padding:9px 4px;border:none;background:transparent;color:var(--dim);border-radius:8px;font-size:13.5px;font-weight:600;transition:all .16s ease;cursor:pointer}
  .tab.active{background:rgba(233,184,114,.16);color:var(--lamp);box-shadow:inset 0 0 0 1px rgba(233,184,114,.35)}
  label{display:block;font-size:13px;font-weight:600;color:var(--body);margin:12px 0 6px}
  input[type="text"],input:not([type]){width:100%;padding:11px 13px;border-radius:10px;border:1px solid var(--line);background:var(--ink3);color:var(--paper);font-size:14.5px;outline:none;transition:border-color .15s,box-shadow .15s}
  input::placeholder{color:var(--faint)}
  input:focus{border-color:var(--lamp);box-shadow:0 0 0 3px rgba(233,184,114,.16)}
  .file-box{position:relative;display:flex;align-items:center;justify-content:space-between;padding:12px 13px;border-radius:10px;border:1px dashed rgba(233,184,114,.42);background:var(--ink3);color:var(--body);font-size:13.5px;cursor:pointer}
  .file-box input[type="file"]{position:absolute;inset:0;opacity:0;cursor:pointer}
  .file-tag{font-size:12px;color:var(--lamp);font-weight:700;flex-shrink:0;margin-left:10px}
  button.go{width:100%;margin-top:16px;padding:13px;border:none;border-radius:10px;background:linear-gradient(180deg,#F0C788 0%,var(--lamp) 55%,#D9A258 100%);color:var(--lamp-ink);font-size:15.5px;font-weight:800;letter-spacing:.4px;transition:transform .1s ease,opacity .15s ease;cursor:pointer;box-shadow:0 6px 18px rgba(233,184,114,.20)}
  button.go:active{transform:scale(.98);opacity:.9}
  button.go:disabled{opacity:.55;cursor:not-allowed}
  button.secondary{width:100%;margin-top:14px;padding:11px;border:1px solid rgba(233,184,114,.45);border-radius:10px;background:rgba(233,184,114,.12);color:var(--lamp);font-size:14.5px;font-weight:700;cursor:pointer}
  button.secondary:active{background:rgba(233,184,114,.22)}
  .section-title{margin:20px 0 10px;padding-top:14px;border-top:1px solid var(--line);font-family:"Songti SC","Noto Serif SC",Georgia,serif;font-size:15px;font-weight:700;color:var(--paper);display:flex;align-items:center;justify-content:space-between}
  .section-title span:last-child{font-family:-apple-system,BlinkMacSystemFont,sans-serif;font-size:12px;color:var(--dim);font-weight:500}
  .item-list{display:flex;flex-direction:column;gap:10px}
  .item{border:1px solid var(--line);border-radius:11px;padding:12px 13px;background:var(--ink3);display:flex;align-items:center;justify-content:space-between;gap:10px}
  .item.active{border-color:rgba(233,184,114,.55);background:rgba(233,184,114,.12)}
  .item-info{min-width:0;flex:1}
  .item-name{font-size:14.5px;font-weight:700;color:var(--paper);white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .item-sub{font-size:12px;color:var(--dim);margin-top:3px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .item-ops{display:flex;gap:6px;flex-shrink:0}
  .pill{border:none;border-radius:8px;padding:7px 11px;font-size:12.5px;font-weight:700;cursor:pointer}
  .pill.use{background:var(--ink2);color:var(--paper);border:1px solid var(--line)}
  .pill.on{background:var(--lamp);color:var(--lamp-ink);cursor:default}
  .pill.del{background:rgba(226,97,75,.16);color:var(--red);border:1px solid rgba(226,97,75,.32)}
  .toggle-row{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 13px;border:1px solid var(--line);border-radius:11px;background:var(--ink3)}
  .toggle-title{font-size:14.5px;font-weight:700;color:var(--paper)}
  .toggle-desc{font-size:12px;color:var(--dim);margin-top:2px;line-height:1.45}
  .switch{position:relative;display:inline-block;width:46px;height:26px;flex-shrink:0}
  .switch input{opacity:0;width:0;height:0}
  .slider{position:absolute;cursor:pointer;inset:0;background:var(--ink);border:1px solid var(--line);border-radius:26px;transition:.2s}
  .slider:before{position:absolute;content:"";height:18px;width:18px;left:3px;bottom:3px;background:var(--dim);border-radius:50%;transition:.2s}
  input:checked + .slider{background:rgba(233,184,114,.28);border-color:var(--lamp)}
  input:checked + .slider:before{transform:translateX(20px);background:var(--lamp)}
  .device-box{padding:12px 13px;border-radius:10px;background:rgba(233,184,114,.12);border:1px solid rgba(233,184,114,.28);font-size:12.5px;color:var(--body);line-height:1.6;margin-bottom:12px}
  .device-box b{color:var(--lamp)}
  .empty{font-size:13px;color:var(--faint);text-align:center;padding:15px 8px;background:var(--ink);border:1px solid var(--line);border-radius:10px}
  #msg{margin-top:14px;padding:11px 13px;border-radius:9px;font-size:13.5px;line-height:1.45;display:none;font-weight:500}
  #msg.ok{display:block;background:rgba(156,196,154,.14);border:1px solid rgba(156,196,154,.38);color:var(--green)}
  #msg.err{display:block;background:rgba(226,97,75,.14);border:1px solid rgba(226,97,75,.38);color:var(--red)}
  #msg.wait{display:block;background:rgba(233,184,114,.14);border:1px solid rgba(233,184,114,.38);color:var(--lamp)}
  .pane{display:none}.pane.active{display:block}
</style>
</head>
<body>
<div class="card">
  <div class="brand">
    <div class="brand-left">
      <div class="logo"><svg width="24" height="24" viewBox="0 0 24 24" fill="none"><defs><linearGradient id="fg" x1="12" y1="2" x2="12" y2="22" gradientUnits="userSpaceOnUse"><stop offset="0%" stop-color="#F7DAA8"/><stop offset="45%" stop-color="#E9B872"/><stop offset="100%" stop-color="#D2914A"/></linearGradient></defs><path d="M12 2C12 2 6 8.2 6 13.8C6 17.5 8.7 20.5 12 20.5C15.3 20.5 18 17.5 18 13.8C18 8.2 12 2 12 2Z" fill="url(#fg)"/><path d="M10.4 11.4L15 14L10.4 16.6V11.4Z" fill="#16130F"/></svg></div>
      <h1>掌灯 TV 控制台</h1>
    </div>
    <button class="refresh-btn" type="button" onclick="loadState(true)">刷新状态</button>
  </div>
  <p class="sub">手机一键导源、切换/删除配置、远程管理 TV 设置，电视端实时生效</p>
  <div class="tabs">
    <button class="tab active" type="button" onclick="sw('vod',this)">影视源</button>
    <button class="tab" type="button" onclick="sw('live',this)">直播源</button>
    <button class="tab" type="button" onclick="sw('settings',this)">TV 设置</button>
    <button class="tab" type="button" onclick="sw('search',this)">搜片</button>
  </div>

  <div id="vod" class="pane active">
    <label>新增影视源地址（URL）</label>
    <input id="vodUrl" type="text" placeholder="粘贴 https://... 配置链接" />
    <label>或上传本地 JSON 配置文件</label>
    <div class="file-box">
      <span id="vodFileName">点击选择 .json 文件</span>
      <span class="file-tag">选择文件</span>
      <input id="vodFile" type="file" accept=".json,application/json,text/plain" onchange="pickName(this,'vodFileName','点击选择 .json 文件')" />
    </div>
    <button class="go" type="button" onclick="sendVod(this)">推送影视源到电视</button>
    <div class="section-title"><span>电视已有影视源</span><span id="vodCount"></span></div>
    <div id="vodList" class="item-list"><div class="empty">正在读取电视源列表...</div></div>
  </div>

  <div id="live" class="pane">
    <label>直播源名称（可选）</label>
    <input id="liveName" type="text" placeholder="例如：央视卫视高清" />
    <label>M3U / TXT 直播源地址</label>
    <input id="liveUrl" type="text" placeholder="https://.../live.m3u" />
    <label>EPG 节目单地址（可选）</label>
    <input id="liveEpg" type="text" placeholder="https://.../epg.xml" />
    <label>或上传本地 M3U / TXT 列表</label>
    <div class="file-box">
      <span id="liveFileName">点击选择 .m3u / .txt 文件</span>
      <span class="file-tag">选择文件</span>
      <input id="liveFile" type="file" accept=".m3u,.m3u8,.txt,text/plain" onchange="pickName(this,'liveFileName','点击选择 .m3u / .txt 文件')" />
    </div>
    <button class="go" type="button" onclick="sendLive(this)">推送直播源到电视</button>
    <div class="section-title"><span>电视已有直播源（单选生效）</span><span id="liveCount"></span></div>
    <div id="liveList" class="item-list"><div class="empty">正在读取电视直播源...</div></div>
  </div>

  <div id="settings" class="pane">
    <div id="deviceBox" class="device-box">正在读取电视设备信息...</div>
    <div id="coreSettings" class="item-list"></div>
    <div class="section-title"><span>首页板块定制（含短剧开关）</span></div>
    <div id="sectionSettings" class="item-list"></div>
    <button class="secondary" type="button" onclick="clearCache(this)">清理电视图片与临时缓存</button>
  </div>

  <div id="search" class="pane">
    <label>片名 / 演员关键词</label>
    <input id="kw" type="text" placeholder="例如：庆余年、花样年华" />
    <button class="go" type="button" onclick="sendSearch(this)">推送到电视立即搜索</button>
  </div>

  <div id="msg"></div>
</div>
<script>
function sw(id,el){document.querySelectorAll('.pane').forEach(p=>p.classList.remove('active'));document.querySelectorAll('.tab').forEach(t=>t.classList.remove('active'));document.getElementById(id).classList.add('active');el.classList.add('active');show('','');if(id!=='search')loadState(false);}
function pickName(inp,labelId,fallback){document.getElementById(labelId).textContent=inp.files[0]?inp.files[0].name:fallback;}
function show(t,kind){const m=document.getElementById('msg');m.className=kind||'';m.textContent=t;}
function esc(s){return String(s||'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;').replace(/"/g,'&quot;');}
async function post(btn,path,data,onSuccess){
  const old=btn?btn.textContent:'';if(btn){btn.disabled=true;btn.textContent='同步中...';}
  show('正在同步到电视...','wait');
  try{
    const r=await fetch(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data||{})});
    const j=await r.json();
    show(j.ok?('✓ '+(j.message||'操作成功')):('✕ '+(j.error||'操作失败')),j.ok?'ok':'err');
    if(j.ok && onSuccess) onSuccess();
    if(j.ok) setTimeout(()=>loadState(false), 150);
  }catch(e){show('✕ 无法连接电视，请确认手机与电视在同一 Wi-Fi','err');}
  finally{if(btn){btn.disabled=false;btn.textContent=old;}}
}
async function sendVod(btn){
  const clearVod=()=>{document.getElementById('vodUrl').value='';document.getElementById('vodFile').value='';document.getElementById('vodFileName').textContent='点击选择 .json 文件';};
  const f=document.getElementById('vodFile').files[0];
  if(f){const txt=await f.text();await post(btn,'/api/vod',{name:f.name,json:txt},clearVod);return;}
  await post(btn,'/api/vod',{url:document.getElementById('vodUrl').value},clearVod);
}
async function sendLive(btn){
  const clearLive=()=>{document.getElementById('liveName').value='';document.getElementById('liveUrl').value='';document.getElementById('liveEpg').value='';document.getElementById('liveFile').value='';document.getElementById('liveFileName').textContent='点击选择 .m3u / .txt 文件';};
  const name=document.getElementById('liveName').value;const epgUrl=document.getElementById('liveEpg').value;const f=document.getElementById('liveFile').files[0];
  if(f){const txt=await f.text();await post(btn,'/api/live',{name:name||f.name,content:txt,epgUrl},clearLive);return;}
  await post(btn,'/api/live',{name,url:document.getElementById('liveUrl').value,epgUrl},clearLive);
}
async function sendSearch(btn){
  await post(btn,'/api/search',{keyword:document.getElementById('kw').value},()=>{document.getElementById('kw').value='';});
}
async function actVod(id){await post(null,'/api/vod/activate',{id});}
async function delVod(id,name){if(!confirm('确定删除影视源「'+name+'」吗？'))return;await post(null,'/api/vod/delete',{id});}
async function selLive(id){await post(null,'/api/live/select',{id});}
async function delLive(id,name){if(!confirm('确定删除直播源「'+name+'」吗？'))return;await post(null,'/api/live/delete',{id});}
async function setToggle(key,val){await post(null,'/api/settings',{key,value:val});}
async function clearCache(btn){await post(btn,'/api/cache/clear',{});}

function renderToggle(key,title,desc,checked){
  return '<div class="toggle-row"><div><div class="toggle-title">'+esc(title)+'</div><div class="toggle-desc">'+esc(desc)+'</div></div><label class="switch"><input type="checkbox" '+(checked?'checked':'')+' onchange="setToggle(\''+esc(key)+'\',this.checked)"><span class="slider"></span></label></div>';
}

async function loadState(announce){
  try{
    const r=await fetch('/api/state');
    const st=await r.json();
    if(!st.ok){
      document.getElementById('vodList').innerHTML='<div class="empty">当前页面仅支持推送</div>';
      document.getElementById('liveList').innerHTML='<div class="empty">当前页面仅支持推送</div>';
      return;
    }
    const vods=st.vodConfigs||[];
    document.getElementById('vodCount').textContent='共 '+vods.length+' 条';
    document.getElementById('vodList').innerHTML=vods.length?vods.map(v=>
      '<div class="item'+(v.isActive?' active':'')+'"><div class="item-info"><div class="item-name">'+esc(v.name)+'</div><div class="item-sub">'+v.siteCount+' 个站点 · '+esc(v.url)+'</div></div><div class="item-ops">'+(v.isActive?'<button class="pill on" type="button">使用中</button>':'<button class="pill use" type="button" onclick="actVod(\''+esc(v.id)+'\')">启用</button>')+'<button class="pill del" type="button" onclick="delVod(\''+esc(v.id)+'\',\''+esc(v.name)+'\')">删除</button></div></div>'
    ).join(''):'<div class="empty">暂未导入影视源</div>';

    const lives=st.liveSources||[];
    const defaultActive=!st.activeLiveSourceId;
    document.getElementById('liveCount').textContent='共 '+(lives.length+1)+' 项';
    let liveHtml='<div class="item'+(defaultActive?' active':'')+'"><div class="item-info"><div class="item-name">当前影视源附带直播</div><div class="item-sub">自动读取当前激活影视源内附带的直播频道</div></div><div class="item-ops">'+(defaultActive?'<button class="pill on" type="button">使用中</button>':'<button class="pill use" type="button" onclick="selLive(\'\')">启用</button>')+'</div></div>';
    liveHtml+=lives.map(l=>
      '<div class="item'+(l.isActive?' active':'')+'"><div class="item-info"><div class="item-name">'+esc(l.name)+'</div><div class="item-sub">'+esc(l.url)+'</div></div><div class="item-ops">'+(l.isActive?'<button class="pill on" type="button">使用中</button>':'<button class="pill use" type="button" onclick="selLive(\''+esc(l.id)+'\')">启用</button>')+'<button class="pill del" type="button" onclick="delLive(\''+esc(l.id)+'\',\''+esc(l.name)+'\')">删除</button></div></div>'
    ).join('');
    document.getElementById('liveList').innerHTML=liveHtml;

    document.getElementById('deviceBox').innerHTML='<b>设备性能档位：</b>'+esc(st.deviceSummary)+'<br><b>当前缓存占用：</b>'+esc(st.cacheSizeText);
    const s=st.settings||{};
    document.getElementById('coreSettings').innerHTML=
      renderToggle('launchDirectlyToLive','启动直达电视直播','每次打开掌灯直接全屏播放上次看的电视频道',!!s.launchDirectlyToLive)+
      renderToggle('liveChannelUpIsNext','遥控器上键切下一台','关闭时改为上键上一台、下键下一台',!!s.liveChannelUpIsNext)+
      renderToggle('audioPassthroughEnabled','HDMI 音频源码直通（杜比 / DTS）','将原始音轨直接透传给回音壁或功放解码',!!s.audioPassthroughEnabled)+
      renderToggle('voiceEnhanceEnabled','夜间人声增强','提升人物对白清晰度、柔和大动态音效',!!s.voiceEnhanceEnabled)+
      renderToggle('hlsAdFilterEnabled','智能过滤片源插播广告','自动剔除第三方 m3u8 切片插播的 5-45 秒赌博/贴片广告',s.hlsAdFilterEnabled!==false)+
      renderToggle('vodPrefetchEnabled','多线程分片预取','晚高峰并发预拉后续视频分片，遇限流自动降级',s.vodPrefetchEnabled!==false);

    const secs=st.homeSections||[];
    document.getElementById('sectionSettings').innerHTML=secs.map(sec=>
      renderToggle('section:'+sec.id,sec.title,sec.id==='short_drama'?'默认关闭，开启后将在首页展示短剧精选行':'控制该板块是否在首页显示',!!sec.enabled)
    ).join('');
    if(announce) show('✓ 已同步电视最新状态','ok');
  }catch(e){}
}
loadState(false);
</script>
</body>
</html>
        """.trimIndent()
    }
}
