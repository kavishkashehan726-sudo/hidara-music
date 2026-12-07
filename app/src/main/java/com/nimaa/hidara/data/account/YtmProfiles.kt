package com.nimaa.hidara.data.account

import com.nimaa.hidara.data.innertube.YtmProfileId
import com.nimaa.hidara.data.innertube.arr
import com.nimaa.hidara.data.innertube.at
import com.nimaa.hidara.data.innertube.findAll
import com.nimaa.hidara.data.innertube.str
import com.nimaa.hidara.data.innertube.text
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** One profile the signed-in Google accounts can use YouTube Music as: the account itself or one of its channels. */
data class YtmProfile(
    val id: YtmProfileId,
    val name: String,
    /** The channel's @handle, or the line YouTube shows under the name (often the email). */
    val detail: String?,
    val photo: String?,
    val selected: Boolean,
)

/**
 * Reads YouTube Music's account switcher (`account/accounts_list`). Every profile is an
 * `accountItem`; how to switch to it is in its `selectActiveIdentityEndpoint` tokens: the
 * channel's page id, its data sync id, and a sign-in link whose `authuser` says which of the
 * Google accounts in the session it belongs to.
 */
object YtmProfiles {
    fun parse(answer: JsonElement): List<YtmProfile> {
        val seen = HashSet<YtmProfileId>()
        return answer.findAll("accountItem").mapNotNull { item ->
            if (item.at("isDisabled").bool == true) return@mapNotNull null
            val name = item.at("accountName").text ?: return@mapNotNull null
            val tokens = item.at("serviceEndpoint", "selectActiveIdentityEndpoint", "supportedTokens").arr.orEmpty()
            fun token(kind: String, field: String) = tokens.firstNotNullOfOrNull { it.at(kind, field).str }
            val signIn = token("accountSigninToken", "signinUrl")
            val id = YtmProfileId(
                authUser = signIn?.let { AUTH_USER.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: 0,
                pageId = token("pageIdToken", "pageId")?.takeIf { it.isNotBlank() },
                dataSyncId = token("datasyncIdToken", "datasyncIdToken")?.takeIf { it.isNotBlank() },
            )
            if (!seen.add(id)) return@mapNotNull null
            YtmProfile(
                id = id,
                name = name,
                detail = item.at("channelHandle").text ?: item.at("accountByline").text,
                photo = item.at("accountPhoto", "thumbnails").arr?.lastOrNull().at("url").str,
                selected = item.at("isSelected").bool == true,
            )
        }
    }

    private val AUTH_USER = Regex("""[?&]authuser=(\d+)""")

    private val JsonElement?.bool: Boolean? get() = (this as? JsonPrimitive)?.booleanOrNull
}
