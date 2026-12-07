package com.nimaa.hidara.data.spotify

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Reads the answers of Spotify's web player API. The shapes change without notice, so
 * nothing walks a fixed path: songs are the objects typed `Track`, playlists the ones typed
 * `Playlist`, found wherever they sit, in the order the answer lists them.
 */
internal object SpotifyGraph {
    /** A found song with its Spotify id, for Canvas. */
    data class Track(val uri: String, val title: String, val artists: List<String>, val durationMs: Long?) {
        fun plain() = SpotifyTrack(title, artists, durationMs)
    }

    fun tracks(answer: JsonElement): List<Track> {
        val out = LinkedHashMap<String, Track>()
        typed(answer, "Track") { node ->
            val uri = node.text("uri") ?: node.text("_uri") ?: return@typed
            if (!uri.startsWith("spotify:track:")) return@typed
            val title = node.text("name")?.takeIf { it.isNotBlank() } ?: return@typed
            val artists = ((node["artists"] as? JsonObject)?.get("items") as? JsonArray).orEmpty().mapNotNull {
                ((it as? JsonObject)?.get("profile") as? JsonObject)?.text("name")
            }
            val duration = ((node["trackDuration"] ?: node["duration"]) as? JsonObject)?.long("totalMilliseconds")
            out.putIfAbsent(uri, Track(uri, title, artists, duration))
        }
        return out.values.toList()
    }

    fun playlists(answer: JsonElement): List<SpotifyPlaylistRef> {
        val out = LinkedHashMap<String, SpotifyPlaylistRef>()
        typed(answer, "Playlist") { node ->
            val uri = node.text("uri") ?: return@typed
            if (!uri.startsWith("spotify:playlist:")) return@typed
            val name = node.text("name")?.takeIf { it.isNotBlank() } ?: return@typed
            val cover = ((node["images"] as? JsonObject)?.get("items") as? JsonArray)?.firstOrNull()
                ?.let { ((it as? JsonObject)?.get("sources") as? JsonArray) }
                ?.mapNotNull { it as? JsonObject }
                ?.maxByOrNull { it.long("width") ?: 0 }
                ?.text("url")
            val owner = ((node["ownerV2"] as? JsonObject)?.get("data") as? JsonObject)?.text("name")
            val count = (node["content"] as? JsonObject)?.long("totalCount")?.toInt() ?: -1
            out.putIfAbsent(uri, SpotifyPlaylistRef(uri.removePrefix("spotify:playlist:"), name, cover, count, owner))
        }
        return out.values.toList()
    }

    /** How many Liked Songs there are, as the person's library lists them. Null when it doesn't say. */
    fun likedCount(answer: JsonElement): Int? {
        var count: Int? = null
        typed(answer, "PseudoPlaylist") { node ->
            if (count == null && node.text("uri") == "spotify:collection:tracks") count = node.long("count")?.toInt()
        }
        return count
    }

    /** The `uri` a query was asked about, from its body. */
    fun uriOf(body: JsonElement): String? = ((body as? JsonObject)?.get("variables") as? JsonObject)?.text("uri")

    /** The first `totalCount` in an answer: how many songs a list has in all. */
    fun total(answer: JsonElement): Int? = first(answer, "totalCount")?.let { (it as? JsonPrimitive)?.longOrNull?.toInt() }

    /** The signed-in person's name and picture, from the player's profile query. */
    fun profile(answer: JsonElement): SpotifyMe? {
        val profile = first(answer, "profile") as? JsonObject ?: return null
        val name = profile.text("name")?.takeIf { it.isNotBlank() } ?: return null
        val photo = ((profile["avatar"] as? JsonObject)?.get("sources") as? JsonArray)
            ?.mapNotNull { it as? JsonObject }?.maxByOrNull { it.long("width") ?: 0 }?.text("url")
        return SpotifyMe(name, photo)
    }

    /**
     * A query's body with [changes] laid over its variables (only keys the player sent, plus
     * the ones in [add]), keeping its name and stored-query hash.
     */
    fun rewrite(body: JsonObject, changes: Map<String, JsonElement>, add: Set<String> = emptySet()): JsonObject {
        val variables = (body["variables"] as? JsonObject).orEmpty()
        return buildJsonObject {
            body.forEach { (key, value) ->
                if (key != "variables") {
                    put(key, value)
                    return@forEach
                }
                put(
                    "variables",
                    buildJsonObject {
                        variables.forEach { (k, v) -> put(k, changes[k] ?: v) }
                        changes.forEach { (k, v) -> if (k !in variables && k in add) put(k, v) }
                    },
                )
            }
        }
    }

    private fun typed(node: JsonElement?, type: String, onEach: (JsonObject) -> Unit) {
        when (node) {
            is JsonObject -> {
                if ((node["__typename"] as? JsonPrimitive)?.contentOrNull == type) onEach(node)
                node.values.forEach { typed(it, type, onEach) }
            }
            is JsonArray -> node.forEach { typed(it, type, onEach) }
            else -> Unit
        }
    }

    private fun first(node: JsonElement?, key: String): JsonElement? {
        when (node) {
            is JsonObject -> {
                node[key]?.let { return it }
                for (value in node.values) first(value, key)?.let { return it }
            }
            is JsonArray -> for (value in node) first(value, key)?.let { return it }
            else -> Unit
        }
        return null
    }

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject?.orEmpty(): JsonObject = this ?: JsonObject(emptyMap())
}
