package com.nimaa.hidara.data.lyrics

import android.os.Build
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Lyric translation and romanisation through Google Translate's public web endpoint (the
 * one its own widgets use, no key; the desktop app uses the same). One request carries
 * many lines joined by a pilcrow, which comes back in both the translation and the
 * romanisation, so each result maps back to its own line. Cached per song.
 */
class LyricsTranslator(private val http: OkHttpClient) {
    /** Per line: the translation and the romanisation (null where there's nothing to add). */
    data class Extras(val translated: List<String?>, val romanised: List<String?>, val from: String?)

    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, Extras>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Extras>?) = size > 40
    })

    /** [lines] translated to [to]; throws when offline. */
    suspend fun of(key: String, lines: List<String>, to: String): Extras {
        val id = "$key\n$to"
        cache[id]?.let { return it }
        val translated = arrayOfNulls<String>(lines.size)
        val romanised = arrayOfNulls<String>(lines.size)
        var from: String? = null
        val todo = lines.withIndex().filter { it.value.isNotBlank() }
        var start = 0
        while (start < todo.size) {
            var end = start
            var size = 0
            while (end < todo.size && size + todo[end].value.length < CHUNK_CHARS) size += todo[end++].value.length + 3
            end = maxOf(end, start + 1)
            val batch = todo.subList(start, end)
            val answer = request(batch.map { it.value.trim() }, to)
            from = from ?: answer.from
            batch.forEachIndexed { j, line ->
                translated[line.index] = answer.translated.getOrNull(j)
                romanised[line.index] = answer.romanised.getOrNull(j)
            }
            start = end
        }
        val result = Extras(
            translated = lines.indices.map { i -> translated[i]?.takeIf { it.isNotBlank() && !same(it, lines[i]) } },
            romanised = lines.indices.map { i ->
                if (!needsRomanising(lines[i])) null
                else (romanised[i]?.takeIf { it.isNotBlank() && !needsRomanising(it) } ?: offline(lines[i]))
            },
            from = from,
        )
        cache[id] = result
        return result
    }

    internal class Answer(val translated: List<String?>, val romanised: List<String?>, val from: String?)

    private suspend fun request(lines: List<String>, to: String): Answer = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url("$ENDPOINT&sl=auto&tl=$to")
            .post(FormBody.Builder().add("q", lines.joinToString(SEPARATOR)).build())
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw java.io.IOException("Translation failed (${response.code})")
            parse(response.body.string(), lines.size)
        }
    }

    companion object {
        private const val ENDPOINT = "https://translate.googleapis.com/translate_a/single?client=gtx&dt=t&dt=rm"
        private const val MARK = "¶"
        private const val SEPARATOR = "\n$MARK\n"
        private const val CHUNK_CHARS = 1_800
        private val json = Json { ignoreUnknownKeys = true }
        private val PLAIN = setOf(
            Character.UnicodeScript.LATIN, Character.UnicodeScript.COMMON,
            Character.UnicodeScript.INHERITED, Character.UnicodeScript.UNKNOWN,
        )

        /** A line in a script other than Latin, so there's something to romanise. */
        fun needsRomanising(text: String): Boolean =
            text.codePoints().anyMatch { Character.isLetter(it) && Character.UnicodeScript.of(it) !in PLAIN }

        private fun same(a: String, b: String) = a.trim().equals(b.trim(), ignoreCase = true)

        /** Google's answer, split back into [count] lines. */
        internal fun parse(body: String, count: Int): Answer {
            val root = json.parseToJsonElement(body) as? JsonArray ?: return Answer(emptyList(), emptyList(), null)
            val segments = root.getOrNull(0) as? JsonArray ?: JsonArray(emptyList())
            val text = StringBuilder()
            var roman: String? = null
            for (segment in segments) {
                val s = segment as? JsonArray ?: continue
                val first = (s.getOrNull(0) as? JsonPrimitive)?.contentOrNull
                if (first != null) text.append(first)
                // The romanisation rides in its own segment: [null, null, target's, source's]
                else roman = (s.getOrNull(3) as? JsonPrimitive)?.contentOrNull ?: roman
            }
            val from = (root.getOrNull(2) as? JsonPrimitive)?.contentOrNull
            fun split(value: String?): List<String?> {
                val parts = value?.split(MARK)?.map { it.trim() } ?: return List(count) { null }
                return if (parts.size == count) parts else List(count) { null }
            }
            return Answer(split(text.toString()), split(roman), from)
        }

        /** Romanisation on the phone itself (Android 10+), for when Google can't be reached. */
        fun offline(text: String): String? {
            if (Build.VERSION.SDK_INT < 29) return null
            return runCatching { android.icu.text.Transliterator.getInstance("Any-Latin").transliterate(text) }.getOrNull()
                ?.takeIf { it.isNotBlank() && !needsRomanising(it) }
        }
    }
}
