package com.reel.core.player.dlna

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import javax.inject.Inject
import javax.inject.Singleton

data class DlnaDevice(
    val friendlyName: String,
    val locationUrl: String,
    val controlUrl: String
)

@Singleton
class DlnaCaster @Inject constructor(
    private val client: OkHttpClient
) {
    suspend fun discoverLocations(timeoutMs: Int = 2500): List<String> = withContext(Dispatchers.IO) {
        val locations = linkedSetOf<String>()
        val payload = (
            "M-SEARCH * HTTP/1.1\r\n" +
                "HOST: 239.255.255.250:1900\r\n" +
                "MAN: \"ssdp:discover\"\r\n" +
                "MX: 2\r\n" +
                "ST: urn:schemas-upnp-org:service:AVTransport:1\r\n\r\n"
            ).toByteArray()

        runCatching {
            DatagramSocket().use { socket ->
                socket.soTimeout = timeoutMs
                val group = InetAddress.getByName("239.255.255.250")
                socket.send(DatagramPacket(payload, payload.size, group, 1900))
                val buf = ByteArray(4096)
                val end = System.currentTimeMillis() + timeoutMs
                while (System.currentTimeMillis() < end) {
                    val packet = DatagramPacket(buf, buf.size)
                    try {
                        socket.receive(packet)
                    } catch (_: Exception) {
                        break
                    }
                    val resp = String(packet.data, 0, packet.length)
                    parseLocationHeader(resp)?.let { locations += it }
                }
            }
        }
        locations.toList()
    }

    suspend fun discoverDevices(timeoutMs: Int = 2500): List<DlnaDevice> = withContext(Dispatchers.IO) {
        val locs = discoverLocations(timeoutMs)
        locs.mapNotNull { loc -> fetchDeviceDescription(loc) }
            .distinctBy { it.controlUrl }
    }

    private fun fetchDeviceDescription(locationUrl: String): DlnaDevice? = runCatching {
        val req = Request.Builder().url(locationUrl).build()
        val xml = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@runCatching null
            resp.body?.string().orEmpty()
        }
        if (xml.isBlank()) return@runCatching null
        val friendlyName = Regex("<friendlyName>([^<]+)</friendlyName>", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.getOrNull(1)?.trim().orEmpty().ifBlank { "客厅电视" }
        val avSection = Regex(
            "<service>.*?AVTransport:1.*?</service>",
            setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
        ).find(xml)?.value ?: return@runCatching null
        val rawControl = Regex("<controlURL>([^<]+)</controlURL>", RegexOption.IGNORE_CASE)
            .find(avSection)?.groupValues?.getOrNull(1)?.trim() ?: return@runCatching null
        val baseUri = java.net.URI(locationUrl)
        val resolvedControl = baseUri.resolve(rawControl).toString()
        DlnaDevice(
            friendlyName = friendlyName,
            locationUrl = locationUrl,
            controlUrl = resolvedControl
        )
    }.getOrNull()

    suspend fun cast(controlUrl: String, mediaUrl: String, title: String): Boolean = withContext(Dispatchers.IO) {
        val setUriBody = buildSetAvTransportUriSoap(mediaUrl, title)
        val ok1 = sendSoap(controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#SetAVTransportURI", setUriBody)
        if (!ok1) return@withContext false
        val playBody = buildPlaySoap()
        sendSoap(controlUrl, "urn:schemas-upnp-org:service:AVTransport:1#Play", playBody)
    }

    private fun sendSoap(controlUrl: String, soapAction: String, xmlBody: String): Boolean = runCatching {
        val req = Request.Builder()
            .url(controlUrl)
            .header("SOAPACTION", "\"$soapAction\"")
            .post(xmlBody.toRequestBody("text/xml; charset=utf-8".toMediaType()))
            .build()
        client.newCall(req).execute().use { it.isSuccessful }
    }.getOrDefault(false)

    companion object {
        fun parseLocationHeader(ssdpResponse: String): String? =
            ssdpResponse.lineSequence()
                .firstOrNull { it.startsWith("LOCATION:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
                ?.takeIf { it.startsWith("http", ignoreCase = true) }

        fun buildSetAvTransportUriSoap(mediaUrl: String, title: String): String {
            val safeUrl = xmlEscape(mediaUrl)
            val safeTitle = xmlEscape(title)
            val didl = xmlEscape(
                "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\" " +
                    "xmlns:dc=\"http://purl.org/dc/elements/1.1/\">" +
                    "<item id=\"0\" parentID=\"-1\" restricted=\"1\"><dc:title>$safeTitle</dc:title>" +
                    "<res protocolInfo=\"http-get:*:video/*:*\">$safeUrl</res></item></DIDL-Lite>"
            )
            return """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:SetAVTransportURI xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
      <InstanceID>0</InstanceID>
      <CurrentURI>$safeUrl</CurrentURI>
      <CurrentURIMetaData>$didl</CurrentURIMetaData>
    </u:SetAVTransportURI>
  </s:Body>
</s:Envelope>"""
        }

        fun buildPlaySoap(): String = """<?xml version="1.0" encoding="utf-8"?>
<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">
  <s:Body>
    <u:Play xmlns:u="urn:schemas-upnp-org:service:AVTransport:1">
      <InstanceID>0</InstanceID>
      <Speed>1</Speed>
    </u:Play>
  </s:Body>
</s:Envelope>"""

        private fun xmlEscape(s: String): String = s
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
    }
}
