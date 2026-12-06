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
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    private val maxBodyBytes: Int = 5 * 1024 * 1024
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _events = MutableSharedFlow<LanPushEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<LanPushEvent> = _events.asSharedFlow()

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var acceptJob: Job? = null

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    fun start(preferredPort: Int = 9978): String? {
        stop()
        val socket = runCatching { ServerSocket(preferredPort) }
            .getOrElse { runCatching { ServerSocket(0) }.getOrNull() }
            ?: return null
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
            s.soTimeout = 10_000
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
                method == "POST" && path == "/api/vod" -> handleVodPush(body, output)
                method == "POST" && path == "/api/live" -> handleLivePush(body, output)
                method == "POST" && path == "/api/search" -> handleSearchPush(body, output)
                else -> writeResponse(output, 404, "application/json; charset=utf-8", """{"ok":false,"error":"未知路径"}""")
            }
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
        when {
            url.startsWith("http://") || url.startsWith("https://") -> {
                _events.tryEmit(LanPushEvent.VodSourceUrl(url))
                writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已发送至电视，正在导入影视源"}""")
            }
            rawJson.isNotBlank() -> {
                if (runCatching { Json.parseToJsonElement(rawJson) }.isFailure) {
                    writeResponse(output, 400, "application/json; charset=utf-8", """{"ok":false,"error":"上传的文件不是合法 JSON"}""")
                    return
                }
                _events.tryEmit(LanPushEvent.VodSourceJson(name, rawJson))
                writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已发送 JSON 配置至电视"}""")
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
        when {
            url.startsWith("http://") || url.startsWith("https://") -> {
                _events.tryEmit(LanPushEvent.LiveSourceUrl(name, url, epgUrl))
                writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已发送直播源地址至电视"}""")
            }
            content.isNotBlank() -> {
                _events.tryEmit(LanPushEvent.LiveSourceContent(name, content, epgUrl))
                writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已上传直播列表至电视"}""")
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
        _events.tryEmit(LanPushEvent.SearchQuery(keyword))
        writeResponse(output, 200, "application/json; charset=utf-8", """{"ok":true,"message":"已推送至电视搜索：$keyword"}""")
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
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>掌灯 TV · 手机推送</title>
<style>
  body{margin:0;background:#16130F;color:#EFE7DA;font-family:-apple-system,BlinkMacSystemFont,"PingFang SC",sans-serif;padding:20px}
  .card{max-width:460px;margin:0 auto;background:#1F1B16;border:1px solid rgba(239,231,218,.12);border-radius:10px;padding:18px}
  h1{margin:0 0 6px;font-size:20px;color:#E9B872}
  p.sub{margin:0 0 16px;font-size:13px;color:#A0968A}
  .tabs{display:flex;gap:8px;margin-bottom:16px}
  .tab{flex:1;padding:10px;border:1px solid rgba(239,231,218,.14);background:#2A251E;color:#EFE7DA;border-radius:6px;font-size:14px}
  .tab.active{background:#E9B872;color:#2B1F0E;font-weight:700;border-color:#E9B872}
  label{display:block;font-size:13px;color:#A0968A;margin:10px 0 6px}
  input,textarea{width:100%;box-sizing:border-box;padding:10px;border-radius:6px;border:1px solid rgba(239,231,218,.16);background:#16130F;color:#EFE7DA;font-size:14px}
  button.go{width:100%;margin-top:14px;padding:12px;border:none;border-radius:6px;background:#E9B872;color:#2B1F0E;font-size:15px;font-weight:700}
  #msg{margin-top:12px;font-size:13px;min-height:18px;color:#9CC49A}
  .pane{display:none}.pane.active{display:block}
</style>
</head>
<body>
<div class="card">
  <h1>掌灯 TV · 局域网推送</h1>
  <p class="sub">手机粘贴地址或选文件，直接同步到客厅电视</p>
  <div class="tabs">
    <button class="tab active" onclick="sw('vod',this)">影视源</button>
    <button class="tab" onclick="sw('live',this)">直播源</button>
    <button class="tab" onclick="sw('search',this)">搜片</button>
  </div>
  <div id="vod" class="pane active">
    <label>TVBox / MacCMS 配置地址（URL）</label>
    <input id="vodUrl" placeholder="https://..." />
    <label>或上传本地 JSON 配置文件</label>
    <input id="vodFile" type="file" accept=".json,application/json,text/plain" />
    <button class="go" onclick="sendVod()">推送影视源到电视</button>
  </div>
  <div id="live" class="pane">
    <label>直播源名称（可选）</label>
    <input id="liveName" placeholder="例如：央视卫视" />
    <label>M3U / TXT 直播源地址</label>
    <input id="liveUrl" placeholder="https://.../live.m3u" />
    <label>EPG 节目单地址（可选）</label>
    <input id="liveEpg" placeholder="https://.../epg.xml" />
    <label>或上传本地 M3U / TXT 文件</label>
    <input id="liveFile" type="file" accept=".m3u,.m3u8,.txt,text/plain" />
    <button class="go" onclick="sendLive()">推送直播源到电视</button>
  </div>
  <div id="search" class="pane">
    <label>片名 / 演员</label>
    <input id="kw" placeholder="输入片名，例如：庆余年" />
    <button class="go" onclick="sendSearch()">推送到电视搜索</button>
  </div>
  <div id="msg"></div>
</div>
<script>
function sw(id,el){document.querySelectorAll('.pane').forEach(p=>p.classList.remove('active'));document.querySelectorAll('.tab').forEach(t=>t.classList.remove('active'));document.getElementById(id).classList.add('active');el.classList.add('active');show('');}
function show(t,err){const m=document.getElementById('msg');m.style.color=err?'#E2614B':'#9CC49A';m.textContent=t;}
async function post(path,data){const r=await fetch(path,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(data)});const j=await r.json();show(j.ok?j.message:(j.error||'失败'),!j.ok);}
async function sendVod(){const f=document.getElementById('vodFile').files[0];if(f){const txt=await f.text();await post('/api/vod',{name:f.name,json:txt});return;}await post('/api/vod',{url:document.getElementById('vodUrl').value});}
async function sendLive(){const name=document.getElementById('liveName').value;const epgUrl=document.getElementById('liveEpg').value;const f=document.getElementById('liveFile').files[0];if(f){const txt=await f.text();await post('/api/live',{name:name||f.name,content:txt,epgUrl});return;}await post('/api/live',{name,url:document.getElementById('liveUrl').value,epgUrl});}
async function sendSearch(){await post('/api/search',{keyword:document.getElementById('kw').value});}
</script>
</body>
</html>
        """.trimIndent()
    }
}
