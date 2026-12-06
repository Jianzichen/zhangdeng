package com.reel.tv.ui.live

object LiveChannelNavigator {

    fun stepIndex(currentIndex: Int, totalCount: Int, isUpKey: Boolean, upIsNext: Boolean): Int {
        if (totalCount <= 0) return -1
        val safeCurrent = currentIndex.coerceIn(0, totalCount - 1)
        val delta = when {
            isUpKey && upIsNext -> 1
            isUpKey && !upIsNext -> -1
            !isUpKey && upIsNext -> -1
            else -> 1
        }
        return (safeCurrent + delta + totalCount) % totalCount
    }

    fun jumpByChannelNumber(number: Int, totalCount: Int): Int? {
        if (totalCount <= 0) return null
        val target = number - 1
        return if (target in 0 until totalCount) target else null
    }
}
