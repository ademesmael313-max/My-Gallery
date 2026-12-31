package com.mygallery.tdlib

import org.json.JSONObject

/**
 * Resolves the current user's posting rights from the supergroup, not the ordinary chat
 * permissions. The callback performs TDLib's getSupergroup request for the extracted ID.
 */
internal suspend fun supergroupAllowsDocumentPosting(
    chat: JSONObject,
    getSupergroup: suspend (Long) -> JSONObject,
): Boolean {
    val chatType = chat.optJSONObject("type") ?: return false
    if (chatType.optString("@type", "") != "chatTypeSupergroup") return false
    val supergroupId = chatType.optLong("supergroup_id", 0L)
    if (supergroupId <= 0L) return false

    val supergroup = getSupergroup(supergroupId)
    val status = supergroup.optJSONObject("status") ?: return false
    return when (status.optString("@type", "")) {
        "chatMemberStatusCreator" -> status.optBoolean("is_member", false)
        "chatMemberStatusAdministrator" -> status.optJSONObject("rights")
            ?.optBoolean("can_post_messages", false) == true
        else -> false
    }
}
