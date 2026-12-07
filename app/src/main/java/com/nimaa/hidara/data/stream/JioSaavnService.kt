package com.nimaa.hidara.data.stream

import android.util.Base64
import android.util.Log
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

@Serializable
internal data class SaavnArtistMapItem(val id: String = "", val name: String = "")

@Serializable
internal data class SaavnArtistMap(
    @SerialName("primary_artists") val primaryArtists: List<SaavnArtistMapItem> = emptyList(),
)

@Serializable
internal data class SaavnMoreInfo(
    val album_id: String = "",
    val album: String = "",
    @SerialName("encrypted_media_url") val encryptedMediaUrl: String = "",
    val duration: String = "",
    @SerialName("320kbps") val has320: String = "",
    val artistMap: SaavnArtistMap = SaavnArtistMap(),
) {
    val supports320: Boolean get() = has320.equals("true", ignoreCase = true)
}

@Serializable
internal data class SaavnSongItem(
    val id: String = "",
    val title: String = "",
    val image: String = "",
    @SerialName("explicit_content") val explicitContent: String = "",
    @SerialName("more_info") val moreInfo: SaavnMoreInfo = SaavnMoreInfo(),
) {
    val isExplicit: Boolean
        get() = explicitContent == "1" || explicitContent.equals("true", ignoreCase = true)
}

@Serializable
internal data class SaavnSearchResponse(val results: List<SaavnSongItem> = emptyList())

data class SaavnStream(val url: String, val kbps: Int?)

internal fun selectBestSaavnStream(decryptedUrl: String, supports320: Boolean): SaavnStream? {
    if (decryptedUrl.isBlank()) return null
    val rendition = Regex(
        "_(48|96|160|320)\\.(mp4|aac|mp3)(?=[?#]|$)",
        RegexOption.IGNORE_CASE,
    ).find(decryptedUrl)
        ?: return SaavnStream(decryptedUrl, null)

    val offered = rendition.groupValues[1].toInt()
    if (!supports320) return SaavnStream(decryptedUrl, offered)

    val extension = rendition.groupValues[2]
    return SaavnStream(
        decryptedUrl.replaceRange(rendition.range, "_320.$extension"),
        320,
    )
}

object JioSaavnService {
    private const val TAG = "hidara"
    private const val MIN_USABLE_KBPS = 96

    private val BASE_URL = String(
        Base64.decode("aHR0cHM6Ly93d3cuamlvc2Fhdm4uY29tL2FwaS5waHA=", Base64.DEFAULT),
        Charsets.UTF_8,
    )

    private val json = Json {
        isLenient = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(6, TimeUnit.SECONDS)
            .build()
    }

    private fun saavnRequest(call: String, params: Map<String, String>): Request {
        val url = BASE_URL.toHttpUrl().newBuilder().apply {
            addQueryParameter("__call", call)
            addQueryParameter("_format", "json")
            addQueryParameter("_marker", "0")
            addQueryParameter("api_version", "4")
            addQueryParameter("ctx", "android")
            params.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        return Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36")
            .header("X-Forwarded-For", "49.36.0.1")
            .header("X-Real-IP", "49.36.0.1")
            .header("Accept-Language", "en-IN,en;q=0.9")
            .header("Cookie", "explicit_content=1")
            .build()
    }

    private fun decryptUrl(encryptedUrl: String): String {
        if (encryptedUrl.isBlank()) return ""
        return try {
            val key = "38346591"
            val secretKey = SecretKeySpec(key.toByteArray(Charsets.UTF_8), "DES")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            cipher.init(Cipher.DECRYPT_MODE, secretKey)
            val decodedBytes = Base64.decode(encryptedUrl, Base64.DEFAULT)
            String(cipher.doFinal(decodedBytes), Charsets.UTF_8).trim()
        } catch (e: Exception) {
            Log.e(TAG, "JioSaavn URL decryption failed", e)
            ""
        }
    }

    private fun bestStream(encryptedUrl: String, supports320: Boolean): SaavnStream? {
        val decryptedUrl = decryptUrl(encryptedUrl)
        return selectBestSaavnStream(decryptedUrl, supports320)
    }

    private fun searchSongs(query: String): List<SaavnSongItem> = runCatching {
        val request = saavnRequest("search.getResults", mapOf("q" to query, "p" to "1", "n" to "10"))
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "Saavn search failed: HTTP ${response.code}")
                return@runCatching emptyList()
            }
            val body = json.decodeFromString<SaavnSearchResponse>(response.body.string())
            body.results.sortedByDescending { it.isExplicit }
        }
    }.getOrElse {
        Log.w(TAG, "Saavn search error: ${it.message}")
        emptyList()
    }

    private fun getStreamUrl(saavnSongId: String): SaavnStream? = runCatching {
        val request = saavnRequest("song.getDetails", mapOf("pids" to saavnSongId))
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                Log.w(TAG, "Saavn getDetails failed: HTTP ${response.code}")
                return@runCatching null
            }
            val root = json.parseToJsonElement(response.body.string()) as? JsonObject
                ?: return@runCatching null
            val songElement = (root["songs"] as? JsonArray)?.firstOrNull()
                ?: root.values.firstOrNull { it is JsonObject }
                ?: run {
                    Log.w(TAG, "Saavn getDetails held no song for $saavnSongId")
                    return@runCatching null
                }
            val rawSong: SaavnSongItem = json.decodeFromJsonElement(songElement)
            bestStream(rawSong.moreInfo.encryptedMediaUrl, rawSong.moreInfo.supports320)
        }
    }.onFailure { Log.w(TAG, "Saavn getDetails error: ${it.message}") }.getOrNull()

    /**
     * Search JioSaavn for a song by title and artist, then return a stream URL.
     * Blocking; call off the main thread.
     */
    fun resolve(title: String, artist: String): SaavnStream? {
        val query = "$title $artist".trim()
        if (query.isBlank()) return null
        val results = searchSongs(query)
        if (results.isEmpty()) return null
        for (song in results) {
            val stream = getStreamUrl(song.id) ?: continue
            if (stream.kbps != null && stream.kbps < MIN_USABLE_KBPS) continue
            return stream
        }
        return null
    }
}
