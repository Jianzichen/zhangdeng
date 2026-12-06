package com.reel.tv.ui.detail

object EpisodeRangeChunker {
    fun chunk(totalCount: Int, pageSize: Int = 20): List<IntRange> {
        if (totalCount <= 0 || pageSize <= 0) return emptyList()
        val result = mutableListOf<IntRange>()
        var start = 0
        while (start < totalCount) {
            val end = (start + pageSize - 1).coerceAtMost(totalCount - 1)
            result += start..end
            start += pageSize
        }
        return result
    }

    fun formatLabel(range: IntRange): String = "${range.first + 1}-${range.last + 1}"
}
