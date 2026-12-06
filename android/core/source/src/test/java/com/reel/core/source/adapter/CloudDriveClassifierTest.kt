package com.reel.core.source.adapter

import com.reel.core.model.RouteType
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertEquals
import org.junit.Test

class CloudDriveClassifierTest {

    @Test
    fun classify_decodesBase64EncodedCloudUrlWithoutJavaUtilBase64() {
        val payload = """{"host":"https://pan.quark.cn/s/abc123"}""".encodeUtf8().base64()
        val result = CloudDriveClassifier.classify(sampleUrl = payload)
        assertEquals(RouteType.CLOUD_DRIVE, result.type)
        assertEquals("quark", result.cloudProvider)
    }

    @Test
    fun classify_handlesUnpaddedAndMalformedBase64Gracefully() {
        val unpadded = """{"drive":"alipan"}""".encodeUtf8().base64().trimEnd('=')
        val result = CloudDriveClassifier.classify(sampleUrl = unpadded)
        assertEquals(RouteType.CLOUD_DRIVE, result.type)
        assertEquals("aliyun", result.cloudProvider)

        val malformed = "eyJ!!!invalid_base64!!!"
        val malformedResult = CloudDriveClassifier.classify(sampleUrl = malformed)
        assertEquals(RouteType.PARSE, malformedResult.type)
    }
}
