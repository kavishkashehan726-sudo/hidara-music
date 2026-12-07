package com.nimaa.hidara.data.innertube

import com.nimaa.hidara.data.model.Song
import java.util.Collections

/** Finds and remembers each song's Best Part, so Now Playing asks YouTube at most once a song. */
class BestParts(private val innerTube: InnerTube) {
    private val known = Collections.synchronizedMap(object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?) = size > 200
    })

    /** The Best Part in ms, or null when there's none (or no connection). Never throws. */
    suspend fun of(song: Song): Long? {
        if (song.isLocalFile) return null
        known[song.id]?.let { return it.takeIf { it >= 0 } }
        val found = runCatching { BestPart.parse(innerTube.webNext(song.id), song.durationMs) }
        // Only a real answer is remembered; a failed request is tried again next time
        found.onSuccess { known[song.id] = it ?: -1L }
        return found.getOrNull()
    }
}
