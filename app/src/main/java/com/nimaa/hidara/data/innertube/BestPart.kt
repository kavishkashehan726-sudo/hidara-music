package com.nimaa.hidara.data.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The Best Part: the moment people replay most, from YouTube's own "most replayed" heat map.
 * YouTube marks its peaks; the one that's hottest wins. The opening seconds never count
 * (every play starts there), and a song without a heat map simply has no Best Part.
 */
object BestPart {
    /** The Best Part in ms, or null. [durationMs] is the song's length when known. */
    fun parse(next: JsonObject, durationMs: Long? = null): Long? {
        val list = markers(next) ?: return null
        val buckets = (list["markers"] as? JsonArray).orEmpty().mapNotNull { m ->
            val o = m as? JsonObject ?: return@mapNotNull null
            val start = o.num("startMillis") ?: return@mapNotNull null
            val length = o.num("durationMillis") ?: return@mapNotNull null
            val heat = (o["intensityScoreNormalized"] as? JsonPrimitive)?.doubleOrNull ?: return@mapNotNull null
            Bucket(start, length, heat)
        }
        if (buckets.size < 10) return null
        val total = durationMs?.takeIf { it > 0 } ?: buckets.maxOf { it.start + it.length }
        val earliest = maxOf(MIN_START_MS, (total * 0.04).toLong())
        val latest = total - 5_000
        fun heatAt(ms: Long) = buckets.firstOrNull { ms >= it.start && ms < it.start + it.length }?.heat ?: 0.0

        val marked = ((list["markersDecoration"] as? JsonObject)?.get("timedMarkerDecorations") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.num("decorationTimeMillis") }
            .filter { it in earliest..latest }
        marked.maxByOrNull(::heatAt)?.let { return it }

        // No peak marked: the hottest stretch after the opening, if it really stands out
        val later = buckets.filter { it.start >= earliest && it.start + it.length <= latest }
        val hottest = later.maxByOrNull { it.heat } ?: return null
        val typical = later.map { it.heat }.sorted()[later.size / 2]
        if (hottest.heat < 0.5 || hottest.heat - typical < 0.2) return null
        return hottest.start + hottest.length / 2
    }

    private data class Bucket(val start: Long, val length: Long, val heat: Double)

    private fun markers(next: JsonObject): JsonObject? {
        val mutations = next.at("frameworkUpdates", "entityBatchUpdate", "mutations") as? JsonArray ?: return null
        return mutations.firstNotNullOfOrNull { m ->
            val list = (m as? JsonObject)?.at("payload", "macroMarkersListEntity", "markersList") as? JsonObject
            list?.takeIf { (it["markerType"] as? JsonPrimitive)?.contentOrNull == "MARKER_TYPE_HEATMAP" }
        }
    }

    private fun JsonObject.num(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.contentOrNull?.toLongOrNull() }

    private const val MIN_START_MS = 8_000L
}
