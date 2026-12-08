/*
 * Adapted from NewPipe (https://github.com/TeamNewPipe/NewPipe), app/src/main/java/org/schabi/newpipe/util/potoken,
 * GPL-3.0-or-later, like hidara.
 */
package com.nimaa.hidara.data.stream.potoken

import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Something went wrong while getting a PO token. */
class PoTokenException(message: String) : Exception(message)

/** The phone's WebView is too old to run BotGuard (it doesn't understand the script at all). */
class BadWebViewException(message: String) : Exception(message)

internal fun exceptionForJsError(error: String): Exception =
    if (error.contains("SyntaxError")) BadWebViewException(error) else PoTokenException(error)

/** Turning what YouTube's BotGuard service sends into JavaScript for the page, and back. */
internal object BotGuardData {
    private fun JsonArray.text(i: Int): String? = (getOrNull(i) as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The challenge from the Create endpoint, as an object literal the page's runBotGuard() takes. */
    fun challenge(raw: String): String {
        val scrambled = Json.parseToJsonElement(raw).jsonArray
        val data = if (scrambled.size > 1 && scrambled.text(1) != null) {
            Json.parseToJsonElement(descramble(scrambled.text(1)!!)).jsonArray
        } else {
            scrambled[0].jsonArray
        }
        val script = (data.getOrNull(1) as? JsonArray)?.firstOrNull { it is JsonPrimitive && it.isString }
        val scriptUrl = (data.getOrNull(2) as? JsonArray)?.firstOrNull { it is JsonPrimitive && it.isString }
        return buildJsonObject {
            put("messageId", data.text(0))
            putJsonObject("interpreterJavascript") {
                put("privateDoNotAccessOrElseSafeScriptWrappedValue", script ?: JsonNull)
                put("privateDoNotAccessOrElseTrustedResourceUrlWrappedValue", scriptUrl ?: JsonNull)
            }
            put("interpreterHash", data.text(3))
            put("program", data.text(4))
            put("globalName", data.text(5))
            put("clientExperimentsStateBlob", data.text(7))
        }.toString()
    }

    /** The integrity token from GenerateIT, as a JavaScript Uint8Array, and how many seconds it lasts. */
    fun integrityToken(raw: String): Pair<String, Long> {
        val data = Json.parseToJsonElement(raw).jsonArray
        val token = data.text(0) ?: throw PoTokenException("GenerateIT gave no token")
        val seconds = (data.getOrNull(1) as? JsonPrimitive)?.longOrNull ?: throw PoTokenException("GenerateIT gave no lifetime")
        return uint8Array(decode(token)) to seconds
    }

    /** A string as a JavaScript Uint8Array. */
    fun uint8Array(text: String): String = uint8Array(text.toByteArray())

    /** The page's Uint8Array.toString() ("97,98,99") as a PO token, in YouTube's web-safe base64. */
    fun poToken(bytes: String): String {
        val raw = bytes.split(",").map { it.trim().toUByte().toByte() }.toByteArray()
        return Base64.getEncoder().encodeToString(raw).replace('+', '-').replace('/', '_')
    }

    private fun uint8Array(bytes: ByteArray): String =
        "new Uint8Array([" + bytes.joinToString(",") { it.toUByte().toString() } + "])"

    /** YouTube's scrambled challenge: base64, with 97 taken off each byte. */
    private fun descramble(scrambled: String): String =
        decode(scrambled).map { (it + 97).toByte() }.toByteArray().decodeToString()

    /** YouTube's web-safe base64 ('-', '_' and '.' for '+', '/' and '='). */
    private fun decode(text: String): ByteArray = runCatching {
        Base64.getDecoder().decode(text.replace('-', '+').replace('_', '/').replace('.', '='))
    }.getOrElse { throw PoTokenException("Cannot base64 decode") }
}
