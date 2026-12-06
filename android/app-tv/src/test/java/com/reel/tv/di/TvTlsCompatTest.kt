package com.reel.tv.di

import org.junit.Assert.assertTrue
import org.junit.Test

class TvTlsCompatTest {

    @Test
    fun buildCompatTrustManager_includesIsrgRootX1() {
        val tm = TvTlsCompat.buildCompatTrustManager()
        val hasIsrg = tm.acceptedIssuers.any {
            it.subjectX500Principal.name.contains("ISRG Root X1", ignoreCase = true)
        }
        assertTrue("Expected ISRG Root X1 in merged trust manager", hasIsrg)
    }
}
