package com.nimaa.hidara

import com.nimaa.hidara.data.stream.potoken.BotGuardData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** Reading BotGuard's answers and writing PO tokens the way YouTube expects them. */
class BotGuardDataTest {
    @Test
    fun aPoTokenIsWebSafeBase64OfTheBytes() {
        // 251 255 190 -> "+/++" in plain base64
        assertEquals("-_--", BotGuardData.poToken("251,255,190"))
        assertEquals("YWJj", BotGuardData.poToken("97,98,99"))
    }

    @Test
    fun anIdentifierBecomesAUint8Array() {
        assertEquals("new Uint8Array([97,98,99])", BotGuardData.uint8Array("abc"))
    }

    @Test
    fun theIntegrityTokenAndItsLifetimeAreRead() {
        val (token, seconds) = BotGuardData.integrityToken("""["YWJj", 43200]""")
        assertEquals("new Uint8Array([97,98,99])", token)
        assertEquals(43200L, seconds)
    }

    @Test
    fun aPlainChallengeIsReadIntoTheObjectThePageTakes() {
        val raw = """[["msg", [null, "script()"], [null, "https://x/y.js"], "hash", "program", "vmName", null, "blob"]]"""
        val o = Json.parseToJsonElement(BotGuardData.challenge(raw)).jsonObject
        assertEquals("msg", o["messageId"]!!.jsonPrimitive.content)
        assertEquals("script()", o["interpreterJavascript"]!!.jsonObject["privateDoNotAccessOrElseSafeScriptWrappedValue"]!!.jsonPrimitive.content)
        assertEquals("vmName", o["globalName"]!!.jsonPrimitive.content)
        assertEquals("blob", o["clientExperimentsStateBlob"]!!.jsonPrimitive.content)
    }
}
