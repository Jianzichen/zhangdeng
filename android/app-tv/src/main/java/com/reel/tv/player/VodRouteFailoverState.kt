package com.reel.tv.player

class VodRouteFailoverState(private val totalRoutes: Int) {
    private val tried = mutableSetOf<Int>()

    fun markTried(routeIndex: Int) {
        if (routeIndex in 0 until totalRoutes) tried += routeIndex
    }

    fun nextUntriedAfter(currentIndex: Int): Int? {
        if (totalRoutes <= 1) return null
        markTried(currentIndex)
        for (offset in 1 until totalRoutes) {
            val candidate = (currentIndex + offset) % totalRoutes
            if (candidate !in tried) {
                tried += candidate
                return candidate
            }
        }
        return null
    }

    fun reset() {
        tried.clear()
    }
}
