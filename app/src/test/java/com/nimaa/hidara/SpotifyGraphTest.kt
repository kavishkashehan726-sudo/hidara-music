package com.nimaa.hidara.data.spotify

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyGraphTest {
    private fun track(id: String, name: String, artists: List<String>, ms: Long, key: String = "trackDuration") =
        """{"__typename":"Track","uri":"spotify:track:$id","name":"$name",
            "albumOfTrack":{"__typename":"Album","name":"Album $name","uri":"spotify:album:a$id"},
            "artists":{"items":[${artists.joinToString(",") { """{"__typename":"Artist","profile":{"name":"$it"}}""" }}]},
            "$key":{"totalMilliseconds":$ms}}"""

    /** A playlist page shaped like the web player's fetchPlaylist answer. */
    private val playlist = Json.parseToJsonElement(
        """{"data":{"playlistV2":{"__typename":"Playlist","name":"Night Drive","uri":"spotify:playlist:pl1",
            "content":{"__typename":"PlaylistItemsPage","items":[
              {"itemV2":{"__typename":"TrackResponseWrapper","data":${track("t1", "Blinding Lights", listOf("The Weeknd"), 200040)}},
               "itemV3":{"data":{"__typename":"Track","uri":"spotify:track:t1","name":"Blinding Lights"}}},
              {"itemV2":{"__typename":"TrackResponseWrapper","data":${track("t2", "STAY", listOf("The Kid LAROI", "Justin Bieber"), 141805)}}},
              {"itemV2":{"__typename":"EpisodeResponseWrapper","data":{"__typename":"Episode","uri":"spotify:episode:e1","name":"A show"}}}
            ],"pagingInfo":{"limit":25,"offset":0},"totalCount":3},
            "images":{"items":[{"sources":[{"url":"https://i/small","width":60},{"url":"https://i/big","width":640}]}]},
            "ownerV2":{"data":{"__typename":"User","name":"nimaa"}}}}}""",
    )

    @Test fun songsInOrderOnceEach() {
        val tracks = SpotifyGraph.tracks(playlist)
        assertEquals(listOf("Blinding Lights", "STAY"), tracks.map { it.title })
        assertEquals(listOf("The Kid LAROI", "Justin Bieber"), tracks[1].artists)
        assertEquals(200040L, tracks[0].durationMs)
        assertEquals("spotify:track:t1", tracks[0].uri)
        assertEquals(3, SpotifyGraph.total(playlist))
    }

    @Test fun searchAnswersUseDuration() {
        val search = Json.parseToJsonElement(
            """{"data":{"searchV2":{"tracksV2":{"items":[{"item":{"__typename":"TrackResponseWrapper","data":${track("s1", "Sunflower", listOf("Post Malone", "Swae Lee"), 158040, key = "duration")}}}],"totalCount":1}}}}""",
        )
        val hit = SpotifyGraph.tracks(search).single()
        assertEquals(158040L, hit.durationMs)
        assertEquals("Sunflower", hit.plain().title)
    }

    @Test fun libraryListsPlaylistsWithCoverAndOwner() {
        val library = Json.parseToJsonElement(
            """{"data":{"me":{"libraryV3":{"__typename":"LibraryPage","items":[
              {"item":{"__typename":"PlaylistResponseWrapper","data":{"__typename":"PseudoPlaylist","name":"Liked Songs","uri":"spotify:user:me:collection"}}},
              {"item":{"__typename":"PlaylistResponseWrapper","data":{"__typename":"Playlist","name":"Gym","uri":"spotify:playlist:g1",
                "images":{"items":[{"sources":[{"url":"https://i/g","width":300}]}]},"ownerV2":{"data":{"name":"nimaa"}}}}},
              {"item":{"__typename":"ArtistResponseWrapper","data":{"__typename":"Artist","name":"Drake","uri":"spotify:artist:d"}}}
            ],"totalCount":3}}}}""",
        )
        val lists = SpotifyGraph.playlists(library)
        assertEquals(1, lists.size)
        assertEquals(SpotifyPlaylistRef("g1", "Gym", "https://i/g", -1, "nimaa"), lists[0])
        assertEquals(3, SpotifyGraph.total(library))
        val own = SpotifyGraph.playlists(playlist).single()
        assertEquals("https://i/big", own.cover)
        assertEquals(3, own.count)
    }

    @Test fun profileNameAndPicture() {
        val answer = Json.parseToJsonElement(
            """{"data":{"me":{"profile":{"name":"NiMAA","avatar":{"sources":[{"url":"https://a/s","width":64},{"url":"https://a/l","width":300}]}}}}}""",
        )
        assertEquals(SpotifyMe("NiMAA", "https://a/l"), SpotifyGraph.profile(answer))
        assertNull(SpotifyGraph.profile(Json.parseToJsonElement("""{"data":{}}""")))
    }

    @Test fun rewriteKeepsTheQueryAndChangesOnlyItsVariables() {
        val body = Json.parseToJsonElement(
            """{"variables":{"uri":"spotify:playlist:a","offset":0,"limit":25,"enableWatchFeedEntrypoint":false},"operationName":"fetchPlaylist","extensions":{"persistedQuery":{"version":1,"sha256Hash":"abc"}}}""",
        ).jsonObject
        val out = SpotifyGraph.rewrite(
            body,
            mapOf("uri" to JsonPrimitive("spotify:playlist:b"), "offset" to JsonPrimitive(50), "flatten" to JsonPrimitive(true)),
            add = setOf("offset", "limit"),
        )
        val vars = out["variables"]!!.jsonObject
        assertEquals("spotify:playlist:b", vars["uri"]!!.jsonPrimitive.content)
        assertEquals(50, vars["offset"]!!.jsonPrimitive.int)
        assertEquals(25, vars["limit"]!!.jsonPrimitive.int)
        assertTrue("flatten" !in vars)
        assertEquals("fetchPlaylist", out["operationName"]!!.jsonPrimitive.content)
        assertEquals("abc", (out["extensions"] as JsonObject)["persistedQuery"]!!.jsonObject["sha256Hash"]!!.jsonPrimitive.content)
    }
}
