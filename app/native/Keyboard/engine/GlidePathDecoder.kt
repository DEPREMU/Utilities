package com.package.name.keyboard.engine

import com.package.name.keyboard.models.KeyHitbox
import com.package.name.keyboard.models.KeyRole
import com.package.name.keyboard.models.KeyboardHitboxGrid
import com.package.name.keyboard.models.LayoutStyle
import com.package.name.keyboard.models.SpatialKeyModel
import com.package.name.keyboard.models.TrajectoryPoint
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.hypot
import kotlin.math.ln

internal data class GlideCandidate(
    val word: String,
    val pathScore: Double,
    val contextScore: Double,
    val combinedScore: Double,
)

internal data class GlideTrajectory(
    val points: List<TrajectoryPoint>,
    val anchorKeys: List<KeyHitbox>,
    val candidates: List<GlideCandidate>,
)

internal class GlidePathDecoder(
    private val suggestionEngine: SuggestionEngine,
    private val bigramModel: BigramModel,
    private val adaptationStore: GlideAdaptationStore? = null,
) {
    fun decode(
        points: List<TrajectoryPoint>,
        hitboxGrid: KeyboardHitboxGrid,
        previousWordLower: String?,
        maxCandidates: Int,
        layoutStyle: LayoutStyle = LayoutStyle.QWERTY,
    ): List<GlideCandidate> {
        return decodeTrajectory(
            points = points,
            hitboxGrid = hitboxGrid,
            previousWordLower = previousWordLower,
            maxCandidates = maxCandidates,
            layoutStyle = layoutStyle,
        ).candidates
    }

    fun decodeTrajectory(
        points: List<TrajectoryPoint>,
        hitboxGrid: KeyboardHitboxGrid,
        previousWordLower: String?,
        maxCandidates: Int,
        layoutStyle: LayoutStyle = LayoutStyle.QWERTY,
    ): GlideTrajectory {
        if (points.size < 2 || maxCandidates <= 0) {
            return GlideTrajectory(points = points, anchorKeys = emptyList(), candidates = emptyList())
        }

        val letterKeys = hitboxGrid.keys.filter { it.role == KeyRole.LETTER }
        if (letterKeys.isEmpty()) {
            return GlideTrajectory(points = points, anchorKeys = emptyList(), candidates = emptyList())
        }

        val resampled = resamplePath(points, RESAMPLE_COUNT)
        val anchorKeys = extractAnchorKeys(resampled, letterKeys)
        if (anchorKeys.size < 2) {
            return GlideTrajectory(points = points, anchorKeys = anchorKeys, candidates = emptyList())
        }

        val kbBounds = hitboxGrid.keyboardBounds
        val kbW = kbBounds.width().coerceAtLeast(1f)
        val kbH = kbBounds.height().coerceAtLeast(1f)

        val pathNormalized = resampled.map { pt ->
            val nx = ((pt.x - kbBounds.left) / kbW).toDouble().coerceIn(0.0, 1.0)
            val ny = ((pt.y - kbBounds.top) / kbH).toDouble().coerceIn(0.0, 1.0)
            nx to ny
        }

        val spatialMap = buildSpatialLookupMap(letterKeys, layoutStyle)
        val startNorm = pathNormalized.first()
        val endNorm = pathNormalized.last()
        val firstChars = collectNearbyChars(startNorm.first, startNorm.second, spatialMap, ENDPOINT_RADIUS)
        val lastChars = collectNearbyChars(endNorm.first, endNorm.second, spatialMap, ENDPOINT_RADIUS)

        if (firstChars.isEmpty() || lastChars.isEmpty()) {
            return GlideTrajectory(points = points, anchorKeys = anchorKeys, candidates = emptyList())
        }

        val minLen = 2
        val maxLen = (anchorKeys.size + 7).coerceIn(6, 16)
        val rawPool = suggestionEngine.collectGlideCandidates(
            firstChars = firstChars,
            lastChars = lastChars,
            minLen = minLen,
            maxLen = maxLen,
            pathNormalized = pathNormalized,
            spatialLookup = { ch -> spatialMap[ch] },
            maxSpatialRadius = PATH_PRUNE_RADIUS,
            maxCandidates = 64,
        )

        if (rawPool.isEmpty()) {
            return GlideTrajectory(points = points, anchorKeys = anchorKeys, candidates = emptyList())
        }

        val prevWord = previousWordLower?.trim()?.lowercase(Locale.ROOT)
        val scored = ArrayList<GlideCandidate>(rawPool.size)

        for (raw in rawPool) {
            val foldedWord = foldWordLower(raw.word)
            if (foldedWord.length < 2) continue

            val pathScore = scorePolylineAlignment(foldedWord, pathNormalized, spatialMap, anchorKeys)
            if (pathScore <= 0.05) continue

            val bigramCount = if (!prevWord.isNullOrEmpty()) {
                bigramModel.scoreTransition(prevWord, foldedWord)
            } else {
                0
            }
            val contextScore = if (bigramCount > 0) {
                (ln(bigramCount.toDouble() + 1.0) / 14.0).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val freqScore = if (raw.frequency > 0) {
                (ln(raw.frequency.toDouble() + 1.0) / 16.0).coerceIn(0.0, 1.0)
            } else {
                0.0
            }

            val adaptBoost = adaptationStore?.getAdaptationBoost(
                firstChar = foldedWord.first(),
                lastChar = foldedWord.last(),
                anchorCount = anchorKeys.size,
                candidateLower = foldedWord,
            ) ?: 0.0
            val combined = (pathScore * 0.72) + (freqScore * 0.16) + (contextScore * 0.12) + adaptBoost
            scored.add(
                GlideCandidate(
                    word = raw.word,
                    pathScore = pathScore,
                    contextScore = contextScore,
                    combinedScore = combined,
                ),
            )
        }

        val topCandidates = scored
            .sortedByDescending { it.combinedScore }
            .take(maxCandidates)

        return GlideTrajectory(
            points = points,
            anchorKeys = anchorKeys,
            candidates = topCandidates,
        )
    }

    internal fun extractAnchorKeys(
        resampled: List<TrajectoryPoint>,
        letterKeys: List<KeyHitbox>,
    ): List<KeyHitbox> {
        if (resampled.isEmpty() || letterKeys.isEmpty()) return emptyList()
        val rawIndices = ArrayList<Int>(resampled.size)
        rawIndices.add(0)

        for (i in 1 until resampled.lastIndex) {
            val prev = resampled[i - 1]
            val curr = resampled[i]
            val next = resampled[i + 1]
            val v1x = curr.x - prev.x
            val v1y = curr.y - prev.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val m1 = hypot(v1x.toDouble(), v1y.toDouble())
            val m2 = hypot(v2x.toDouble(), v2y.toDouble())
            if (m1 > 1.0 && m2 > 1.0) {
                val cos = ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1.0, 1.0)
                val angleDeg = Math.toDegrees(acos(cos))
                if (angleDeg >= INFLECTION_ANGLE_DEG) {
                    rawIndices.add(i)
                }
            }
        }
        rawIndices.add(resampled.lastIndex)

        val anchors = ArrayList<KeyHitbox>(rawIndices.size)
        for (idx in rawIndices) {
            val pt = resampled[idx]
            val nearest = nearestLetterKey(pt.x, pt.y, letterKeys) ?: continue
            if (anchors.lastOrNull()?.lowerKey != nearest.lowerKey) {
                anchors.add(nearest)
            }
        }
        return anchors
    }

    private fun resamplePath(points: List<TrajectoryPoint>, targetCount: Int): List<TrajectoryPoint> {
        if (points.size <= 2) return points
        val cumLengths = DoubleArray(points.size)
        var totalLength = 0.0
        for (i in 1 until points.size) {
            val seg = hypot(
                (points[i].x - points[i - 1].x).toDouble(),
                (points[i].y - points[i - 1].y).toDouble(),
            )
            totalLength += seg
            cumLengths[i] = totalLength
        }
        if (totalLength <= 1.0) return listOf(points.first(), points.last())

        val count = targetCount.coerceAtLeast(4)
        val out = ArrayList<TrajectoryPoint>(count)
        out.add(points.first())
        val step = totalLength / (count - 1).toDouble()
        var segIdx = 0

        for (sampleIdx in 1 until count - 1) {
            val targetDist = step * sampleIdx
            while (segIdx < points.lastIndex - 1 && cumLengths[segIdx + 1] < targetDist) {
                segIdx += 1
            }
            val startDist = cumLengths[segIdx]
            val endDist = cumLengths[segIdx + 1]
            val span = (endDist - startDist).coerceAtLeast(1e-6)
            val ratio = ((targetDist - startDist) / span).toFloat().coerceIn(0f, 1f)
            val p0 = points[segIdx]
            val p1 = points[segIdx + 1]
            out.add(
                TrajectoryPoint(
                    x = p0.x + (p1.x - p0.x) * ratio,
                    y = p0.y + (p1.y - p0.y) * ratio,
                    timestampMs = p0.timestampMs + ((p1.timestampMs - p0.timestampMs) * ratio).toLong(),
                ),
            )
        }
        out.add(points.last())
        return out
    }

    private fun buildSpatialLookupMap(
        letterKeys: List<KeyHitbox>,
        layoutStyle: LayoutStyle,
    ): Map<Char, Pair<Double, Double>> {
        val map = HashMap<Char, Pair<Double, Double>>(letterKeys.size * 2)
        for (key in letterKeys) {
            val ch = key.lowerKey.firstOrNull() ?: continue
            val folded = foldChar(ch)
            map[folded] = key.spatialX to key.spatialY
            map[ch] = key.spatialX to key.spatialY
        }
        if (map.isEmpty()) {
            for (c in 'a'..'z') {
                val p = SpatialKeyModel.normalizedPosition(c, layoutStyle) ?: continue
                map[c] = p
            }
        }
        return map
    }

    private fun collectNearbyChars(
        nx: Double,
        ny: Double,
        spatialMap: Map<Char, Pair<Double, Double>>,
        radius: Double,
    ): Set<Char> {
        val out = LinkedHashSet<Char>()
        val radiusSq = radius * radius
        var bestChar: Char? = null
        var bestDistSq = Double.MAX_VALUE

        for ((ch, coords) in spatialMap) {
            val dSq = (coords.first - nx) * (coords.first - nx) + (coords.second - ny) * (coords.second - ny)
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                bestChar = ch
            }
            if (dSq <= radiusSq) {
                out.add(ch)
            }
        }
        if (out.isEmpty() && bestChar != null) {
            out.add(bestChar)
        }
        return out
    }

    private fun scorePolylineAlignment(
        foldedWord: String,
        pathNormalized: List<Pair<Double, Double>>,
        spatialMap: Map<Char, Pair<Double, Double>>,
        anchorKeys: List<KeyHitbox>,
    ): Double {
        val startKey = spatialMap[foldedWord.first()] ?: return 0.0
        val endKey = spatialMap[foldedWord.last()] ?: return 0.0

        val startDist = hypot(startKey.first - pathNormalized.first().first, startKey.second - pathNormalized.first().second)
        val endDist = hypot(endKey.first - pathNormalized.last().first, endKey.second - pathNormalized.last().second)

        var pathCursor = 0
        var totalError = 0.0
        var matchedChars = 0

        for (idx in foldedWord.indices) {
            val coords = spatialMap[foldedWord[idx]] ?: continue
            var bestIdx = pathCursor
            var bestDist = Double.MAX_VALUE
            val lookStart = (pathCursor - 1).coerceAtLeast(0)
            for (p in lookStart until pathNormalized.size) {
                val pt = pathNormalized[p]
                val d = hypot(coords.first - pt.first, coords.second - pt.second)
                if (d < bestDist) {
                    bestDist = d
                    bestIdx = p
                }
            }
            pathCursor = bestIdx
            totalError += bestDist
            matchedChars += 1
        }
        if (matchedChars == 0) return 0.0

        val meanKeyError = totalError / matchedChars.toDouble()
        val endError = (startDist + endDist) * 0.5
        val anchorMatchBonus = countMatchingAnchors(foldedWord, anchorKeys) * 0.04
        val lenPenalty = if (foldedWord.length < anchorKeys.size - 1) {
            (anchorKeys.size - foldedWord.length) * 0.03
        } else {
            0.0
        }

        val coverageRatio = matchedChars.toDouble() / foldedWord.length.toDouble()
        val score = (1.0 - (meanKeyError * 2.1) - (endError * 1.6) - lenPenalty) * coverageRatio + anchorMatchBonus
        return abs(score.coerceIn(0.0, 1.0))
    }

    private fun countMatchingAnchors(foldedWord: String, anchorKeys: List<KeyHitbox>): Int {
        var wordIdx = 0
        var hits = 0
        for (anchor in anchorKeys) {
            val anchorCh = anchor.lowerKey.firstOrNull()?.let { foldChar(it) } ?: continue
            while (wordIdx < foldedWord.length && foldedWord[wordIdx] != anchorCh) {
                wordIdx += 1
            }
            if (wordIdx < foldedWord.length) {
                hits += 1
                wordIdx += 1
            }
        }
        return hits
    }

    private fun nearestLetterKey(x: Float, y: Float, letterKeys: List<KeyHitbox>): KeyHitbox? {
        var best: KeyHitbox? = null
        var bestDistSq = Float.MAX_VALUE
        for (key in letterKeys) {
            val dx = key.centerX - x
            val dy = key.centerY - y
            val dSq = dx * dx + dy * dy
            if (dSq < bestDistSq) {
                bestDistSq = dSq
                best = key
            }
        }
        return best
    }

    private fun foldWordLower(word: String): String {
        val lower = word.lowercase(Locale.ROOT)
        return buildString(lower.length) {
            for (ch in lower) {
                append(foldChar(ch))
            }
        }
    }

    private fun foldChar(ch: Char): Char {
        val lower = ch.lowercaseChar()
        if (lower.code < 128) return lower
        val normalized = Normalizer.normalize(lower.toString(), Normalizer.Form.NFD)
        for (i in normalized.indices) {
            val c = normalized[i]
            if (Character.getType(c) != Character.NON_SPACING_MARK.toInt()) {
                return c.lowercaseChar()
            }
        }
        return lower
    }

    private companion object {
        private const val RESAMPLE_COUNT = 22
        private const val INFLECTION_ANGLE_DEG = 22.0
        private const val ENDPOINT_RADIUS = 0.16
        private const val PATH_PRUNE_RADIUS = 0.22
    }
}
