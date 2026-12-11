package com.reel.core.data.sync

import com.reel.core.model.HomeSectionDefaults
import com.reel.core.model.HomeSectionPref

/**
 * Pure deterministic conflict-free merge engine shared by LAN Seamless Sync and Local JSON Backup.
 *
 * Design guarantees:
 * 1. WatchHistory & Watchlist: Last-Write-Wins (updatedAt/addedAt) + deletion tombstones so deleted items never resurrect.
 * 2. Sources: Smart dedup merge by fingerprint (normalized URL or ID) — adds new sources, updates matching sources by newer
 *    updatedAt, deletes only via explicit tombstones newer than updatedAt, and protects existing sources from empty-device wipes.
 *    Explicit overwriteSources=true replaces local sources when user triggers "以本机覆盖全屋源".
 * 3. HomeSections: Phone <-> Pad sync all sections; TV preserves its local "short_drama" enabled flag so Phone's default-on
 *    short drama never overrides TV's default-off red line.
 */
object SyncMergeEngine {

    data class HistoryMergeResult(
        val upserts: List<SyncHistoryRecord>,
        val deletes: List<String>,
        val mergedTombstones: Map<String, Long>
    )

    data class WatchlistMergeResult(
        val upserts: List<SyncWatchlistRecord>,
        val deletes: List<String>,
        val mergedTombstones: Map<String, Long>
    )

    data class SourceMergeResult(
        val upserts: List<SyncSourceRecord>,
        val deletes: List<String>,
        val mergedTombstones: Map<String, Long>
    )

    fun mergeHistories(
        local: List<SyncHistoryRecord>,
        remote: List<SyncHistoryRecord>,
        localTombstones: Map<String, Long>,
        remoteTombstones: Map<String, Long>
    ): HistoryMergeResult {
        val tombstones = mergeTombstones(localTombstones, remoteTombstones)
        val localMap = local.associateBy { it.mediaId }
        val remoteMap = remote.associateBy { it.mediaId }
        val allKeys = localMap.keys + remoteMap.keys + tombstones.keys

        val upserts = mutableListOf<SyncHistoryRecord>()
        val deletes = mutableListOf<String>()

        for (key in allKeys) {
            val l = localMap[key]
            val r = remoteMap[key]
            val delAt = tombstones[key] ?: 0L
            val winner = when {
                l != null && r != null -> if (r.updatedAt > l.updatedAt) r else l
                r != null -> r
                else -> l
            }
            if (winner == null) continue
            if (delAt > winner.updatedAt) {
                if (l != null) deletes += key
            } else if (l == null || winner.updatedAt > l.updatedAt || (winner === r && r != l && r.updatedAt == l.updatedAt)) {
                if (winner != l) upserts += winner
            }
        }
        return HistoryMergeResult(upserts, deletes, tombstones)
    }

    fun mergeWatchlist(
        local: List<SyncWatchlistRecord>,
        remote: List<SyncWatchlistRecord>,
        localTombstones: Map<String, Long>,
        remoteTombstones: Map<String, Long>
    ): WatchlistMergeResult {
        val tombstones = mergeTombstones(localTombstones, remoteTombstones)
        val localMap = local.associateBy { it.mediaId }
        val remoteMap = remote.associateBy { it.mediaId }
        val allKeys = localMap.keys + remoteMap.keys + tombstones.keys

        val upserts = mutableListOf<SyncWatchlistRecord>()
        val deletes = mutableListOf<String>()

        for (key in allKeys) {
            val l = localMap[key]
            val r = remoteMap[key]
            val delAt = tombstones[key] ?: 0L
            val winner = when {
                l != null && r != null -> if (r.addedAt > l.addedAt) r else l
                r != null -> r
                else -> l
            }
            if (winner == null) continue
            if (delAt > winner.addedAt) {
                if (l != null) deletes += key
            } else if (l == null || winner.addedAt > l.addedAt) {
                if (winner != l) upserts += winner
            }
        }
        return WatchlistMergeResult(upserts, deletes, tombstones)
    }

    fun mergeSources(
        local: List<SyncSourceRecord>,
        remote: List<SyncSourceRecord>,
        localTombstones: Map<String, Long>,
        remoteTombstones: Map<String, Long>,
        overwriteSources: Boolean = false
    ): SourceMergeResult {
        // Empty-device safety lock: a freshly installed device with zero sources and zero tombstones
        // must NEVER clear an existing device's sources.
        if (remote.isEmpty() && remoteTombstones.isEmpty() && !overwriteSources) {
            return SourceMergeResult(emptyList(), emptyList(), localTombstones)
        }

        if (overwriteSources && remote.isNotEmpty()) {
            val remoteIds = remote.map { it.id }.toSet()
            val deletes = local.map { it.id }.filterNot { it in remoteIds }
            return SourceMergeResult(
                upserts = remote,
                deletes = deletes,
                mergedTombstones = mergeTombstones(localTombstones, remoteTombstones)
            )
        }

        val tombstones = mergeTombstones(localTombstones, remoteTombstones)
        val localByFp = local.associateBy { it.fingerprint }
        val remoteByFp = remote.associateBy { it.fingerprint }
        val allFps = localByFp.keys + remoteByFp.keys + tombstones.keys

        val upserts = mutableListOf<SyncSourceRecord>()
        val deletes = mutableListOf<String>()

        for (fp in allFps) {
            val l = localByFp[fp]
            val r = remoteByFp[fp]
            val delAt = tombstones[fp] ?: 0L
            val winner = when {
                l != null && r != null -> if (r.updatedAt > l.updatedAt) r.copy(id = l.id) else l
                r != null -> r
                else -> l
            }
            if (winner == null) continue
            if (delAt > winner.updatedAt) {
                if (l != null) deletes += l.id
            } else if (l == null || winner.updatedAt > l.updatedAt) {
                if (winner != l) upserts += winner
            }
        }
        return SourceMergeResult(upserts, deletes, tombstones)
    }

    fun mergeHomeSections(
        local: List<HomeSectionPref>,
        localUpdatedAt: Long,
        remote: SyncHomeSectionsPayload?,
        targetIsTv: Boolean
    ): List<HomeSectionPref>? {
        if (remote == null || remote.items.isEmpty() || remote.updatedAt <= localUpdatedAt) {
            return null
        }
        val localShortDramaEnabled = local.firstOrNull { it.id == "short_drama" }?.enabled ?: !targetIsTv
        val baseCatalog = (local + HomeSectionDefaults.DEFAULT_SECTIONS).distinctBy { it.id }
        val ordered = remote.items.mapNotNull { item ->
            val def = baseCatalog.firstOrNull { it.id == item.id } ?: return@mapNotNull null
            val enabled = if (targetIsTv && item.id == "short_drama") localShortDramaEnabled else item.enabled
            def.copy(enabled = enabled)
        }
        val missing = baseCatalog.filter { def -> ordered.none { it.id == def.id } }.map { def ->
            if (targetIsTv && def.id == "short_drama") def.copy(enabled = localShortDramaEnabled) else def
        }
        val merged = ordered + missing
        return if (merged == local) null else merged
    }

    private fun mergeTombstones(a: Map<String, Long>, b: Map<String, Long>): Map<String, Long> {
        val out = LinkedHashMap<String, Long>(a)
        for ((k, ts) in b) {
            val cur = out[k] ?: 0L
            if (ts > cur) out[k] = ts
        }
        return out
    }
}
