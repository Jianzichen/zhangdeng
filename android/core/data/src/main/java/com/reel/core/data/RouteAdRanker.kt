package com.reel.core.data

import com.reel.core.model.PlayRoute
import com.reel.core.model.RouteType

/**
 * Pure route ranking helper ensuring clean direct sites always beat sites flagged
 * with auto-detected HLS mid-roll ads (tier 1) or manually reported marquee/hard ads (tier 2).
 */
object RouteAdRanker {
    fun tierRank(penaltyScore: Int): Int = when {
        penaltyScore >= 5 -> 2 // Manually reported marquee / hard-burned ad
        penaltyScore >= 1 -> 1 // Auto-detected HLS mid-roll ad hit
        else -> 0              // Clean site
    }

    fun sortForAdAvoidance(
        routes: List<PlayRoute>,
        adPenalties: Map<String, Int>,
        feedbackScores: Map<String, Int> = emptyMap()
    ): List<PlayRoute> = routes.sortedWith(
        compareBy<PlayRoute> { typeRank(it.routeType) }
            .thenBy { tierRank(adPenalties[it.siteKey] ?: 0) }
            .thenByDescending { (feedbackScores[it.siteKey] ?: 0) - (adPenalties[it.siteKey] ?: 0) * 15 }
            .thenBy { it.latencyMs ?: Int.MAX_VALUE }
    )

    private fun typeRank(type: RouteType): Int = when (type) {
        RouteType.DIRECT -> 0
        RouteType.PARSE -> 1
        RouteType.CLOUD_DRIVE -> 2
    }
}
