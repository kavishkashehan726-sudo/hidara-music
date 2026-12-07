package com.nimaa.hidara

import com.nimaa.hidara.data.account.YtmProfiles
import com.nimaa.hidara.data.innertube.YtmAuth
import com.nimaa.hidara.data.innertube.YtmProfileId
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtmProfilesTest {
    private fun item(
        name: String,
        handle: String? = null,
        byline: String? = null,
        pageId: String? = null,
        dataSync: String? = null,
        authUser: Int? = null,
        selected: Boolean = false,
        disabled: Boolean = false,
    ): String {
        val tokens = buildList {
            add("""{"accountStateToken":{"hasChannel":true,"isMerged":false}}""")
            pageId?.let { add("""{"pageIdToken":{"pageId":"$it"}}""") }
            authUser?.let { add("""{"accountSigninToken":{"signinUrl":"/signin?action_handle_signin=true&authuser=$it&next=%2F"}}""") }
            dataSync?.let { add("""{"datasyncIdToken":{"datasyncIdToken":"$it"}}""") }
        }.joinToString(",")
        val extra = buildList {
            handle?.let { add(""""channelHandle":{"runs":[{"text":"$it"}]}""") }
            byline?.let { add(""""accountByline":{"simpleText":"$it"}""") }
        }.joinToString(",").let { if (it.isEmpty()) "" else ",$it" }
        return """{"accountItem":{"accountName":{"simpleText":"$name"},
            "accountPhoto":{"thumbnails":[{"url":"https://yt3/small"},{"url":"https://yt3/$name"}]},
            "isSelected":$selected,"isDisabled":$disabled,"hasChannel":true$extra,
            "serviceEndpoint":{"selectActiveIdentityEndpoint":{"supportedTokens":[$tokens]}}}}"""
    }

    /** The account switcher's answer: one section per Google account in the session. */
    private fun answer(vararg sections: List<String>) = Json.parseToJsonElement(
        """{"actions":[{"getMultiPageMenuAction":{"menu":{"multiPageMenuRenderer":{"sections":[
        ${sections.joinToString(",") { s -> """{"accountSectionListRenderer":{"contents":[{"accountItemSectionRenderer":{"contents":[${s.joinToString(",")}]}}]}}""" }}
        ]}}}}]}""",
    )

    @Test fun readsTheAccountAndItsChannels() {
        val list = YtmProfiles.parse(
            answer(
                listOf(
                    item("Nimaa", byline = "someone@example.com", dataSync = "111||", authUser = 0, selected = true),
                    item("Night Drives", handle = "@nightdrives", pageId = "1098765432109876543", dataSync = "1098765432109876543||111", authUser = 0),
                ),
            ),
        )
        assertEquals(2, list.size)
        val own = list[0]
        assertEquals("Nimaa", own.name)
        assertEquals("someone@example.com", own.detail)
        assertEquals("https://yt3/Nimaa", own.photo)
        assertTrue(own.selected)
        assertEquals(YtmProfileId(0, null, "111||"), own.id)
        val channel = list[1]
        assertEquals("@nightdrives", channel.detail)
        assertEquals("1098765432109876543", channel.id.pageId)
        assertFalse(channel.selected)
    }

    @Test fun secondGoogleAccountKeepsItsAuthUser() {
        val list = YtmProfiles.parse(
            answer(
                listOf(item("First", authUser = 0, selected = true)),
                listOf(item("Second", authUser = 1), item("Second's channel", pageId = "222", authUser = 1)),
            ),
        )
        assertEquals(listOf(0, 1, 1), list.map { it.id.authUser })
        assertEquals("222", list[2].id.pageId)
    }

    @Test fun skipsDisabledAndRepeatedProfiles() {
        val list = YtmProfiles.parse(
            answer(listOf(item("A", authUser = 0), item("A again", authUser = 0), item("Off", pageId = "9", disabled = true))),
        )
        assertEquals(listOf("A"), list.map { it.name })
    }

    @Test fun nothingWhenTheShapeIsUnknown() {
        assertTrue(YtmProfiles.parse(Json.parseToJsonElement("""{"responseContext":{}}""")).isEmpty())
    }

    @Test fun requestsSpeakForTheChosenChannel() {
        val auth = YtmAuth("SAPISID=abc; SID=x", YtmProfileId(authUser = 1, pageId = "222"))
        val request = auth.sign(Request.Builder().url("https://music.youtube.com/"), "https://music.youtube.com").build()
        assertEquals("1", request.header("X-Goog-AuthUser"))
        assertEquals("222", request.header("X-Goog-PageId"))
        assertTrue(request.header("Authorization")!!.startsWith("SAPISIDHASH "))
        assertEquals("""{"onBehalfOfUser":"222"}""", buildJsonObject { auth.user(this) }.toString())

        val plain = YtmAuth("SAPISID=abc").sign(Request.Builder().url("https://music.youtube.com/"), "https://music.youtube.com").build()
        assertEquals("0", plain.header("X-Goog-AuthUser"))
        assertNull(plain.header("X-Goog-PageId"))
        assertEquals("{}", buildJsonObject { YtmAuth("SAPISID=abc").user(this) }.toString())
    }
}
