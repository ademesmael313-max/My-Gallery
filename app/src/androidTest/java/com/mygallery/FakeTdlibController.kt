package com.mygallery

import com.mygallery.core.domain.MediaItem
import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class FakeTdlibController(initial: TdlibState) : TdlibController {
    private val mutableState = MutableStateFlow(initial)
    private val mutableSyncState = MutableStateFlow(ChannelSyncState())
    override val state: StateFlow<TdlibState> = mutableState
    override val syncState: StateFlow<ChannelSyncState> = mutableSyncState
    var submittedPhone: String? = null
    var submittedCode: String? = null
    var savedApiId: String? = null
    var savedApiHash: String? = null

    override fun start() = Unit

    override suspend fun saveTelegramApiCredentials(apiId: String, apiHash: String) {
        savedApiId = apiId
        savedApiHash = apiHash
        mutableState.value = TdlibState(status = TdlibStatus.WAITING_FOR_PHONE_NUMBER)
    }
    override fun syncChannel() = Unit
    override fun logout() {
        mutableState.value = TdlibState(status = TdlibStatus.CLOSED)
    }

    override fun close() = Unit

    override suspend fun cancelDownloadForItem(item: MediaItem) = Unit

    override suspend fun submitPhoneNumber(phoneNumber: String) {
        submittedPhone = phoneNumber
        mutableState.value = TdlibState(status = TdlibStatus.WAITING_FOR_CODE)
    }

    override suspend fun submitAuthenticationCode(code: String) {
        submittedCode = code
        mutableState.value = TdlibState(status = TdlibStatus.CLOSED)
    }

    override suspend fun submitPassword(password: String) {
        mutableState.value = TdlibState(status = TdlibStatus.READY)
    }
}
