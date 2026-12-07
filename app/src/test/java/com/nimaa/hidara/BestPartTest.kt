package com.nimaa.hidara

import com.nimaa.hidara.data.innertube.BestPart
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BestPartTest {
    /** A "next" answer shaped like youtube.com's, with 100 heat buckets over [totalMs]. */
    private fun next(totalMs: Long, heat: (Int) -> Double, peaks: List<Long> = emptyList()): JsonObject {
        val step = totalMs / 100
        val markers = (0 until 100).joinToString(",") { i ->
            """{"startMillis":"${i * step}","durationMillis":"$step","intensityScoreNormalized":${heat(i)}}"""
        }
        val decorations = peaks.joinToString(",") { """{"decorationTimeMillis":$it}""" }
        return Json.parseToJsonElement(
            """{"frameworkUpdates":{"entityBatchUpdate":{"mutations":[
              {"payload":{"somethingElse":{}}},
              {"payload":{"macroMarkersListEntity":{"markersList":{
                "markerType":"MARKER_TYPE_HEATMAP",
                "markers":[$markers],
                "markersDecoration":{"timedMarkerDecorations":[$decorations]}
              }}}}
            ]}}}""",
        ).jsonObject
    }

    @Test fun markedPeakWins() {
        // Hot opening (ignored), a chorus peak at 120 s marked by YouTube
        val json = next(200_000, { i -> if (i < 3) 1.0 else if (i in 59..61) 0.9 else 0.2 }, peaks = listOf(1_000, 120_500))
        assertEquals(120_500L, BestPart.parse(json, 200_000))
    }

    @Test fun hottestBucketWhenNothingIsMarked() {
        val json = next(200_000, { i -> if (i == 40) 0.95 else 0.3 })
        assertEquals(81_000L, BestPart.parse(json, 200_000))
    }

    @Test fun flatHeatHasNoBestPart() {
        assertNull(BestPart.parse(next(200_000, { 0.4 }), 200_000))
    }

    @Test fun onlyTheOpeningIsHot() {
        assertNull(BestPart.parse(next(200_000, { i -> if (i < 2) 1.0 else 0.3 }), 200_000))
    }

    @Test fun noHeatMap() {
        assertNull(BestPart.parse(Json.parseToJsonElement("""{"contents":{}}""").jsonObject))
    }
}
