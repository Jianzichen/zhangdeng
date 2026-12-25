package com.reel.core.data

import com.reel.core.model.PlayRoute
import com.reel.core.model.RouteType
import org.junit.Assert.assertEquals
import org.junit.Test

class RouteAdRankerTest {

    @Test
    fun cleanDirectRoutesBeatAutoAdSitesAndManualHardAdSites() {
        val routes = listOf(
            PlayRoute(siteKey = "hard_ad", siteName = "跑马灯站", vodId = "1", latencyMs = 80, routeType = RouteType.DIRECT),
            PlayRoute(siteKey = "auto_ad", siteName = "插播站", vodId = "2", latencyMs = 90, routeType = RouteType.DIRECT),
            PlayRoute(siteKey = "clean_slow", siteName = "干净站", vodId = "3", latencyMs = 400, routeType = RouteType.DIRECT),
            PlayRoute(siteKey = "clean_parse", siteName = "解析站", vodId = "4", latencyMs = 100, routeType = RouteType.PARSE)
        )
        val penalties = mapOf(
            "auto_ad" to 2,   // tier 1
            "hard_ad" to 5    // tier 2
        )
        val sorted = RouteAdRanker.sortForAdAvoidance(routes, penalties)
        assertEquals(listOf("clean_slow", "auto_ad", "hard_ad", "clean_parse"), sorted.map { it.siteKey })
    }
}
