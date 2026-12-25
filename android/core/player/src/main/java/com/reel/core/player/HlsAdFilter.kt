package com.reel.core.player

import java.net.URI
import kotlin.math.abs

/**
 * Pure local HLS `.m3u8` ad-splicing killer designed for Chinese MacCMS / TVBox VOD streams.
 *
 * Detects and cleanly removes mid-roll / pre-roll 5-45s gambling/chess/promo ad breaks using:
 * 1. Explicit ad keyword URL matching (`/ad/`, `/ads/`, `adjump`, `qipai`, `bocai`, `caipiao`, etc.)
 * 2. Foreign host / directory prefix discontinuity islands
 * 3. Same-directory sequence-continuity bridge (`00120.ts` -> [ad] -> `00121.ts`)
 * 4. Encryption key mismatch islands (e.g. AES-128 movie vs METHOD=NONE ad)
 * 5. Repeated identical segment URLs across separate discontinuity blocks
 * 6. Isolated short discontinuity mid-roll / pre-roll islands (catches MD5/random-hash same-dir ads)
 * 7. Non-discontinuity explicit ad / foreign-host short segment runs
 *
 * Safety guardrails:
 * - Preserves RFC 8216 `#EXT-X-KEY` (including per-segment explicit `IV=` when removing segments shifts
 *   implicit-IV AES-128 sequence numbers) and `#EXT-X-MAP` init segments.
 * - Omits redundant `#EXT-X-DISCONTINUITY` when kept neighbors are contiguous same-key movie segments.
 * - Never touches master playlists, byte-range playlists, live rolling windows, or broken per-segment
 *   discontinuity playlists.
 * - Aborts and returns original playlist if >35% duration would be removed or <30s would remain.
 */
object HlsAdFilter {

    data class Result(
        val playlistBody: String,
        val removedBlocks: Int = 0,
        val removedSegments: Int = 0,
        val removedSeconds: Double = 0.0
    )

    private data class NumericStem(val prefix: String, val number: Long)

    private data class SegmentEntry(
        val origSeq: Long,
        val extInfLine: String,
        val extraTagLines: List<String>,
        val rawUri: String,
        val resolvedUrl: String,
        val host: String,
        val dirPrefix: String,
        val fileName: String,
        val nameLength: Int,
        val stem: NumericStem?,
        val durationSec: Double,
        val activeKeyLine: String?,
        val activeMapLine: String?
    )

    private data class Block(
        val index: Int,
        val hadLeadingDiscontinuity: Boolean,
        val segments: List<SegmentEntry>
    ) {
        val totalDuration: Double = segments.sumOf { it.durationSec }
        val dominantDir: Pair<String, String>
            get() = segments.groupBy { it.host to it.dirPrefix }
                .maxByOrNull { (_, list) -> list.sumOf { it.durationSec } }?.key ?: ("" to "")
        val dominantKey: String?
            get() = segments.groupBy { it.activeKeyLine }
                .maxByOrNull { (_, list) -> list.sumOf { it.durationSec } }?.key
        val dominantStemPrefix: String?
            get() = segments.mapNotNull { it.stem?.prefix }
                .groupingBy { it }
                .eachCount()
                .maxByOrNull { it.value }?.key
        val medianNameLength: Int
            get() {
                if (segments.isEmpty()) return 0
                val sorted = segments.map { it.nameLength }.sorted()
                return sorted[sorted.size / 2]
            }
    }

    private val AD_KEYWORD_REGEX = Regex(
        pattern = """(?i)(/(ad|ads|adjump|advert|adbreak|gg|promo|qipai|bocai|caipiao)/|adjump|guanggao|qipai|bocai|caipiao|casino|bet365|macau|_ad_|-ad-|_gg_|-gg-|ad\d+\.ts)""",
    )
    private val EXTINF_DUR_REGEX = Regex("""#EXTINF:([0-9]+(?:\.[0-9]+)?)""")
    private val NUMERIC_STEM_REGEX = Regex("""^(.*?)(\d+)\.[A-Za-z0-9]{2,5}(?:\?.*)?$""")
    private val MEDIA_SEQ_REGEX = Regex("""#EXT-X-MEDIA-SEQUENCE:(\d+)""")
    private val HAS_IV_REGEX = Regex("""(?i)\bIV=""")
    private val IS_ENCRYPTED_KEY_REGEX = Regex("""(?i)METHOD=(?!NONE\b)[A-Z0-9-]+""")

    fun filter(playlistUrl: String, playlistBody: String): Result {
        if (!playlistBody.contains("#EXTM3U")) return Result(playlistBody)
        if (playlistBody.contains("#EXT-X-STREAM-INF")) return Result(playlistBody)
        if (playlistBody.contains("#EXT-X-BYTERANGE")) return Result(playlistBody)
        if (!playlistBody.contains("#EXTINF")) return Result(playlistBody)

        val baseUri = runCatching { URI(playlistUrl) }.getOrNull() ?: return Result(playlistBody)
        val hasEndList = playlistBody.contains("#EXT-X-ENDLIST")
        val mediaSeqStart = MEDIA_SEQ_REGEX.find(playlistBody)?.groupValues?.get(1)?.toLongOrNull() ?: 0L

        val headerLines = mutableListOf<String>()
        val rawBlocks = mutableListOf<Block>()
        var currentSegs = mutableListOf<SegmentEntry>()
        var currentHadDisc = false
        var activeKeyLine: String? = null
        var activeMapLine: String? = null
        var pendingExtInf: String? = null
        var pendingDur = 0.0
        val pendingExtraTags = mutableListOf<String>()
        var seenFirstSegmentOrDisc = false
        var nextOrigSeq = mediaSeqStart

        fun flushBlock() {
            if (currentSegs.isNotEmpty()) {
                rawBlocks.add(Block(rawBlocks.size, currentHadDisc, currentSegs.toList()))
                currentSegs = mutableListOf()
            }
        }

        for (rawLine in playlistBody.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line == "#EXT-X-ENDLIST") continue

            when {
                line == "#EXT-X-DISCONTINUITY" -> {
                    seenFirstSegmentOrDisc = true
                    flushBlock()
                    currentHadDisc = true
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    activeKeyLine = line
                    if (!seenFirstSegmentOrDisc) {
                        // Tracked per-segment and re-emitted cleanly during reconstruction
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    activeMapLine = line
                }
                line.startsWith("#EXTINF:") -> {
                    seenFirstSegmentOrDisc = true
                    pendingExtInf = line
                    pendingDur = EXTINF_DUR_REGEX.find(line)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
                }
                line.startsWith("#") -> {
                    if (!seenFirstSegmentOrDisc) {
                        headerLines.add(line)
                    } else if (pendingExtInf != null) {
                        pendingExtraTags.add(line)
                    } else if (line.startsWith("#EXT-X-PROGRAM-DATE-TIME:")) {
                        pendingExtraTags.add(line)
                    }
                }
                pendingExtInf != null -> {
                    val resolved = resolveUrl(baseUri, line) ?: line
                    val parsed = runCatching { URI(resolved) }.getOrNull()
                    val host = parsed?.host?.lowercase().orEmpty()
                    val path = parsed?.path.orEmpty()
                    val fileName = path.substringAfterLast('/', line.substringBefore('?'))
                    val parentPath = path.substringBeforeLast('/', "")
                    val scheme = parsed?.scheme?.lowercase().orEmpty()
                    val dirPrefix = if (host.isNotEmpty()) "$scheme://$host$parentPath/" else ""
                    val stem = parseNumericStem(fileName)
                    currentSegs.add(
                        SegmentEntry(
                            origSeq = nextOrigSeq++,
                            extInfLine = pendingExtInf!!,
                            extraTagLines = pendingExtraTags.toList(),
                            rawUri = line,
                            resolvedUrl = resolved,
                            host = host,
                            dirPrefix = dirPrefix,
                            fileName = fileName,
                            nameLength = fileName.substringBefore('?').length,
                            stem = stem,
                            durationSec = pendingDur,
                            activeKeyLine = activeKeyLine,
                            activeMapLine = activeMapLine
                        )
                    )
                    pendingExtInf = null
                    pendingDur = 0.0
                    pendingExtraTags.clear()
                }
                else -> {
                    if (!seenFirstSegmentOrDisc) headerLines.add(line)
                }
            }
        }
        flushBlock()

        val allSegments = rawBlocks.flatMap { it.segments }
        if (allSegments.size < 3) return Result(playlistBody)

        val totalDuration = allSegments.sumOf { it.durationSec }
        // Guard against short rolling live playlists
        if (!hasEndList && totalDuration < 120.0) return Result(playlistBody)

        // Dominant movie profile weighted by duration
        val dirDurations = allSegments.groupBy { it.host to it.dirPrefix }.mapValues { (_, l) -> l.sumOf { it.durationSec } }
        val dominantDirEntry = dirDurations.maxByOrNull { it.value }
        val dominantDir = dominantDirEntry?.key ?: ("" to "")
        val dominantDirShare = if (totalDuration > 0.0) (dominantDirEntry?.value ?: 0.0) / totalDuration else 0.0

        val hostDurations = allSegments.groupBy { it.host }.mapValues { (_, l) -> l.sumOf { it.durationSec } }
        val dominantHostEntry = hostDurations.maxByOrNull { it.value }
        val dominantHost = dominantHostEntry?.key.orEmpty()
        val dominantHostShare = if (totalDuration > 0.0) (dominantHostEntry?.value ?: 0.0) / totalDuration else 0.0

        val dominantKey = allSegments.groupBy { it.activeKeyLine }
            .maxByOrNull { (_, l) -> l.sumOf { it.durationSec } }?.key
        val dominantStemPrefix = allSegments.mapNotNull { it.stem?.prefix }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key
        val movieNameLen = run {
            val lengths = allSegments.map { it.nameLength }.sorted()
            lengths[lengths.size / 2]
        }

        // Detect repeated segment URLs across separate discontinuity blocks (classic re-used gambling ad clip)
        val urlBlockCounts = mutableMapOf<String, MutableSet<Int>>()
        for (b in rawBlocks) {
            for (seg in b.segments) {
                urlBlockCounts.getOrPut(seg.resolvedUrl) { mutableSetOf() }.add(b.index)
            }
        }
        val repeatedCrossBlockUrls = urlBlockCounts.filterValues { it.size >= 2 }.keys

        val perSegmentDiscontinuity = rawBlocks.size > (allSegments.size * 0.4)
        val removeBlockIndices = mutableSetOf<Int>()

        for (i in rawBlocks.indices) {
            val b = rawBlocks[i]
            val dur = b.totalDuration
            val isInterior = i in 1 until rawBlocks.lastIndex
            val isPreRoll = i == 0 && rawBlocks.size >= 2

            // Rule 1: Explicit ad keyword URL inside a short block (always active)
            if (dur <= 65.0 && b.segments.any { AD_KEYWORD_REGEX.containsMatchIn(it.resolvedUrl) }) {
                removeBlockIndices.add(i)
                continue
            }

            // Rule 2: Foreign host / directory prefix island (always active)
            if (rawBlocks.size >= 2 && dur <= 65.0 && dominantDirShare >= 0.55 && b.dominantDir != dominantDir) {
                removeBlockIndices.add(i)
                continue
            }

            if (perSegmentDiscontinuity || rawBlocks.size < 2) continue

            // Rule 3: Sequence continuity bridge (proves same-directory spliced ad!)
            if (isInterior && dur <= 65.0) {
                val prevLast = rawBlocks[i - 1].segments.lastOrNull()?.stem
                val nextFirst = rawBlocks[i + 1].segments.firstOrNull()?.stem
                if (prevLast != null && nextFirst != null &&
                    prevLast.prefix == nextFirst.prefix &&
                    nextFirst.number in (prevLast.number + 1)..(prevLast.number + 3)
                ) {
                    val blockContinues = b.segments.all { seg ->
                        val st = seg.stem
                        st != null && st.prefix == prevLast.prefix && st.number in prevLast.number..nextFirst.number
                    }
                    if (!blockContinues) {
                        removeBlockIndices.add(i)
                        continue
                    }
                }
            }

            // Rule 4: Encryption key mismatch island (AES-128 movie vs METHOD=NONE / foreign key ad)
            if (dur <= 65.0 && b.dominantKey != dominantKey && (isInterior || isPreRoll || b.segments.size <= 12)) {
                removeBlockIndices.add(i)
                continue
            }

            // Rule 5: Repeated identical clip reused across multiple short blocks
            if (dur <= 55.0 && b.segments.any { it.resolvedUrl in repeatedCrossBlockUrls }) {
                removeBlockIndices.add(i)
                continue
            }

            // Rule 6: Isolated short discontinuity mid-roll / pre-roll island
            // Catches same-directory MD5 / random-hash gambling ads (5-45s) sandwiched in VOD episodes/movies.
            if (totalDuration >= 180.0 && dur in 2.0..50.0 && b.segments.size in 1..18) {
                if (isInterior) {
                    val prevDur = rawBlocks[i - 1].totalDuration
                    val nextDur = rawBlocks[i + 1].totalDuration
                    if (prevDur >= 45.0 || nextDur >= 45.0) {
                        removeBlockIndices.add(i)
                        continue
                    }
                } else if (isPreRoll) {
                    val nextBlock = rawBlocks[1]
                    val nextFirstNum = nextBlock.segments.firstOrNull()?.stem?.number
                    val looksDifferent = b.dominantDir != nextBlock.dominantDir ||
                        b.dominantKey != nextBlock.dominantKey ||
                        (dominantStemPrefix != null && b.dominantStemPrefix != dominantStemPrefix) ||
                        abs(b.medianNameLength - movieNameLen) >= 4 ||
                        nextFirstNum == 0L || nextFirstNum == 1L
                    if (nextBlock.totalDuration >= 120.0 && looksDifferent) {
                        removeBlockIndices.add(i)
                        continue
                    }
                }
            }
        }

        // Rule 7: Non-discontinuity short ad segment runs inside kept blocks (keyword or foreign host)
        val keptBlocksCleaned = mutableListOf<Block>()
        var extraRemovedSegs = 0
        var extraRemovedSecs = 0.0
        var extraRemovedBlocks = 0

        for (b in rawBlocks) {
            if (b.index in removeBlockIndices) continue
            val cleaned = stripInlineAdRuns(b.segments, dominantHost, dominantHostShare)
            if (cleaned.removedCount > 0) {
                extraRemovedSegs += cleaned.removedCount
                extraRemovedSecs += cleaned.removedSeconds
                extraRemovedBlocks += cleaned.removedRuns
            }
            if (cleaned.kept.isNotEmpty()) {
                keptBlocksCleaned.add(b.copy(segments = cleaned.kept))
            }
        }

        val removedBlockCount = removeBlockIndices.size + extraRemovedBlocks
        if (removedBlockCount == 0) return Result(playlistBody)

        val blockRemovedSegs = rawBlocks.filter { it.index in removeBlockIndices }.sumOf { it.segments.size }
        val blockRemovedSecs = rawBlocks.filter { it.index in removeBlockIndices }.sumOf { it.totalDuration }
        val totalRemovedSegs = blockRemovedSegs + extraRemovedSegs
        val totalRemovedSecs = blockRemovedSecs + extraRemovedSecs
        val remainingSecs = (totalDuration - totalRemovedSecs).coerceAtLeast(0.0)

        // Safety floor: abort if heuristic would cut too much of the movie
        if (totalRemovedSecs > totalDuration * 0.35 || remainingSecs < 30.0) {
            return Result(playlistBody)
        }

        val reconstructed = reconstructPlaylist(
            headerLines = headerLines,
            keptBlocks = keptBlocksCleaned,
            mediaSeqStart = mediaSeqStart,
            hasEndList = hasEndList
        )
        return Result(
            playlistBody = reconstructed,
            removedBlocks = removedBlockCount,
            removedSegments = totalRemovedSegs,
            removedSeconds = totalRemovedSecs
        )
    }

    private data class InlineStripResult(
        val kept: List<SegmentEntry>,
        val removedCount: Int,
        val removedSeconds: Double,
        val removedRuns: Int
    )

    private fun stripInlineAdRuns(
        segments: List<SegmentEntry>,
        dominantHost: String,
        dominantHostShare: Double
    ): InlineStripResult {
        val isAd = BooleanArray(segments.size)
        for (i in segments.indices) {
            val s = segments[i]
            if (AD_KEYWORD_REGEX.containsMatchIn(s.resolvedUrl) ||
                (dominantHostShare >= 0.70 && dominantHost.isNotEmpty() && s.host.isNotEmpty() && s.host != dominantHost)
            ) {
                isAd[i] = true
            }
        }
        if (isAd.none { it }) return InlineStripResult(segments, 0, 0.0, 0)

        val finalRemove = BooleanArray(segments.size)
        var runs = 0
        var i = 0
        while (i < segments.size) {
            if (!isAd[i]) {
                i++
                continue
            }
            var j = i
            var runDur = 0.0
            while (j < segments.size && isAd[j]) {
                runDur += segments[j].durationSec
                j++
            }
            if (runDur <= 45.0) {
                for (k in i until j) finalRemove[k] = true
                runs++
            }
            i = j
        }
        val kept = mutableListOf<SegmentEntry>()
        var remCount = 0
        var remSec = 0.0
        for (k in segments.indices) {
            if (finalRemove[k]) {
                remCount++
                remSec += segments[k].durationSec
            } else {
                kept.add(segments[k])
            }
        }
        return InlineStripResult(kept, remCount, remSec, runs)
    }

    private fun reconstructPlaylist(
        headerLines: List<String>,
        keptBlocks: List<Block>,
        mediaSeqStart: Long,
        hasEndList: Boolean
    ): String {
        val sb = StringBuilder(4096)
        var wroteExtM3u = false
        for (h in headerLines) {
            if (h == "#EXTM3U") wroteExtM3u = true
            sb.append(h).append('\n')
        }
        if (!wroteExtM3u) sb.insert(0, "#EXTM3U\n")

        var lastEmittedKey: String? = null
        var lastEmittedMap: String? = null
        var lastKeyUsedExplicitSeqIv = false
        var outSeq = mediaSeqStart

        for (bIdx in keptBlocks.indices) {
            val block = keptBlocks[bIdx]
            if (bIdx > 0) {
                val prevLast = keptBlocks[bIdx - 1].segments.lastOrNull()
                val curFirst = block.segments.firstOrNull()
                val contiguousMovie = prevLast != null && curFirst != null &&
                    prevLast.dirPrefix == curFirst.dirPrefix &&
                    prevLast.activeKeyLine == curFirst.activeKeyLine &&
                    prevLast.activeMapLine == curFirst.activeMapLine &&
                    prevLast.stem != null && curFirst.stem != null &&
                    prevLast.stem.prefix == curFirst.stem.prefix &&
                    curFirst.stem.number == prevLast.stem.number + 1
                if (!contiguousMovie) {
                    sb.append("#EXT-X-DISCONTINUITY\n")
                }
            }

            for (seg in block.segments) {
                if (seg.activeMapLine != lastEmittedMap) {
                    seg.activeMapLine?.let { sb.append(it).append('\n') }
                    lastEmittedMap = seg.activeMapLine
                }

                val key = seg.activeKeyLine
                val shifted = outSeq != seg.origSeq
                val needsExplicitSeqIv = key != null &&
                    shifted &&
                    IS_ENCRYPTED_KEY_REGEX.containsMatchIn(key) &&
                    !HAS_IV_REGEX.containsMatchIn(key)

                if (needsExplicitSeqIv && key != null) {
                    val ivHex = "%032x".format(seg.origSeq)
                    sb.append(key).append(",IV=0x").append(ivHex).append('\n')
                    lastEmittedKey = key
                    lastKeyUsedExplicitSeqIv = true
                } else if (key != lastEmittedKey || lastKeyUsedExplicitSeqIv) {
                    if (key != null) {
                        sb.append(key).append('\n')
                    } else if (lastEmittedKey != null) {
                        sb.append("#EXT-X-KEY:METHOD=NONE\n")
                    }
                    lastEmittedKey = key
                    lastKeyUsedExplicitSeqIv = false
                }

                for (extra in seg.extraTagLines) {
                    sb.append(extra).append('\n')
                }
                sb.append(seg.extInfLine).append('\n')
                sb.append(seg.resolvedUrl).append('\n')
                outSeq++
            }
        }
        if (hasEndList) {
            sb.append("#EXT-X-ENDLIST\n")
        }
        return sb.toString()
    }

    private fun parseNumericStem(fileName: String): NumericStem? {
        val m = NUMERIC_STEM_REGEX.matchEntire(fileName) ?: return null
        val prefix = m.groupValues[1]
        val num = m.groupValues[2].toLongOrNull() ?: return null
        return NumericStem(prefix, num)
    }

    private fun resolveUrl(baseUri: URI, ref: String): String? = runCatching {
        if (ref.startsWith("http://", ignoreCase = true) || ref.startsWith("https://", ignoreCase = true)) {
            ref
        } else {
            baseUri.resolve(ref).toString()
        }
    }.getOrNull()
}
