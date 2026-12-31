package com.mygallery.tdlib

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DocumentPostingPermissionTest {
    @Test
    fun `channel owner can post even when ordinary permissions deny documents`() = runBlocking {
        val requestedIds = mutableListOf<Long>()
        val allowed = supergroupAllowsDocumentPosting(chat(canSendDocuments = false)) { id ->
            requestedIds += id
            supergroup(status = status("chatMemberStatusCreator", isMember = true))
        }

        assertTrue(allowed)
        assertEquals(listOf(SUPERGROUP_ID), requestedIds)
    }

    @Test
    fun `creator must still be a member`() = runBlocking {
        val allowed = supergroupAllowsDocumentPosting(chat()) { id ->
            assertEquals(SUPERGROUP_ID, id)
            supergroup(status = status("chatMemberStatusCreator", isMember = false))
        }

        assertFalse(allowed)
    }

    @Test
    fun `administrator needs can_post_messages`() = runBlocking {
        val allowed = supergroupAllowsDocumentPosting(chat(canSendDocuments = false)) {
            supergroup(status = status("chatMemberStatusAdministrator", canPostMessages = true))
        }
        val denied = supergroupAllowsDocumentPosting(chat(canSendDocuments = true)) {
            supergroup(status = status("chatMemberStatusAdministrator", canPostMessages = false))
        }
        val missingRights = supergroupAllowsDocumentPosting(chat(canSendDocuments = true)) {
            supergroup(status = status("chatMemberStatusAdministrator"))
        }

        assertTrue(allowed)
        assertFalse(denied)
        assertFalse(missingRights)
    }

    @Test
    fun `plain subscriber is refused despite ordinary document permission`() = runBlocking {
        val allowed = supergroupAllowsDocumentPosting(chat(canSendDocuments = true)) {
            supergroup(status = status("chatMemberStatusMember"))
        }

        assertFalse(allowed)
    }

    @Test
    fun `non-supergroup chat is refused without a supergroup request`() = runBlocking {
        var requested = false
        val allowed = supergroupAllowsDocumentPosting(chat(type = "chatTypeBasicGroup")) {
            requested = true
            supergroup(status = status("chatMemberStatusCreator", isMember = true))
        }

        assertFalse(allowed)
        assertFalse(requested)
    }

    @Test
    fun `missing membership status is refused`() = runBlocking {
        val allowed = supergroupAllowsDocumentPosting(chat()) {
            JSONObject().put("id", SUPERGROUP_ID)
        }

        assertFalse(allowed)
    }

    private fun chat(
        type: String = "chatTypeSupergroup",
        canSendDocuments: Boolean = false,
    ): JSONObject = JSONObject()
        .put(
            "permissions",
            JSONObject().put("can_send_documents", canSendDocuments),
        )
        .put(
            "type",
            JSONObject()
                .put("@type", type)
                .put("supergroup_id", SUPERGROUP_ID),
        )

    private fun supergroup(status: JSONObject): JSONObject = JSONObject()
        .put("id", SUPERGROUP_ID)
        .put("status", status)

    private fun status(
        type: String,
        isMember: Boolean? = null,
        canPostMessages: Boolean? = null,
    ): JSONObject {
        val status = JSONObject().put("@type", type)
        if (isMember != null) status.put("is_member", isMember)
        if (canPostMessages != null) {
            status.put("rights", JSONObject().put("can_post_messages", canPostMessages))
        }
        return status
    }

    private companion object {
        const val SUPERGROUP_ID = 42L
    }
}
