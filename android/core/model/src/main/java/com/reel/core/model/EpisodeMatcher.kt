package com.reel.core.model

/**
 * Shared 0-based episode index matcher for Phone and TV clients.
 *
 * WatchHistory.episodeIndex is standardized as 0-based, whereas Episode.index from
 * upstream providers is typically 1-based. Always route resume/highlight lookups here.
 */
object EpisodeMatcher {

    /**
     * Resolves the 0-based index into [episodes] matching saved watch history.
     * Priority: exact non-blank [episodeName] -> valid 0-based [episodeIndex] -> fallback 0 (or -1 if empty).
     */
    fun resolveResumeIndex(
        episodes: List<Episode>,
        episodeName: String?,
        episodeIndex: Int?
    ): Int {
        if (episodes.isEmpty()) return -1
        val targetName = episodeName?.trim().orEmpty()
        if (targetName.isNotEmpty()) {
            val byName = episodes.indexOfFirst { it.name.trim() == targetName }
            if (byName >= 0) return byName
        }
        if (episodeIndex != null && episodeIndex in episodes.indices) {
            return episodeIndex
        }
        return 0
    }

    /**
     * Resolves the 0-based index of a specific [ep] within [episodes].
     */
    fun indexOfEpisode(episodes: List<Episode>, ep: Episode): Int {
        val exact = episodes.indexOfFirst { it.playUrl == ep.playUrl && it.name == ep.name }
        if (exact >= 0) return exact
        return (ep.index - 1).coerceIn(0, (episodes.size - 1).coerceAtLeast(0))
    }
}
