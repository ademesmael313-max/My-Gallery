package com.mygallery.feature.ui.login

import com.mygallery.core.tdlib.ChannelSyncState
import com.mygallery.core.tdlib.TdlibController
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginViewModelTest {
    private lateinit var dispatcher: StandardTestDispatcher

    @Before
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun phonePasteKeepsPlusAndCompleteCodeSubmitsOnlyOnce() = runTest(dispatcher) {
        val controller = FakeController(TdlibState(TdlibStatus.WAITING_FOR_PHONE_NUMBER))
        val viewModel = LoginViewModel(controller)
        testScheduler.advanceUntilIdle()

        viewModel.onPhoneNumberChange("+1 (555) 123-4567")
        viewModel.submitPhoneNumber()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("+1 (555) 123-4567"), controller.phoneNumbers)
        assertEquals(6, viewModel.uiState.value.codeLength)

        viewModel.onCodeChange("12 3456")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("123456"), controller.codes)

        // A repeated input event for the same completed value is not another request.
        viewModel.onCodeChange("123456")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("123456"), controller.codes)
    }

    @Test
    fun unknownCodeLengthUsesManualSubmission() = runTest(dispatcher) {
        val controller = FakeController(TdlibState(TdlibStatus.WAITING_FOR_CODE))
        val viewModel = LoginViewModel(controller)
        testScheduler.advanceUntilIdle()

        viewModel.onCodeChange("12 34")
        testScheduler.advanceUntilIdle()

        assertNull(viewModel.uiState.value.codeLength)
        assertEquals("1234", viewModel.uiState.value.code)
        assertTrue(controller.codes.isEmpty())

        viewModel.submitAuthenticationCode()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("1234"), controller.codes)
    }

    @Test
    fun nonPositiveCodeLengthIsTreatedAsUnknown() = runTest(dispatcher) {
        val controller = FakeController(
            TdlibState(TdlibStatus.WAITING_FOR_CODE, codeLength = 0),
        )
        val viewModel = LoginViewModel(controller)
        testScheduler.advanceUntilIdle()

        assertNull(viewModel.uiState.value.codeLength)
        viewModel.onCodeChange("1234")
        testScheduler.advanceUntilIdle()
        assertTrue(controller.codes.isEmpty())
    }

    private class FakeController(initial: TdlibState) : TdlibController {
        private val mutableState = MutableStateFlow(initial)
        override val state: StateFlow<TdlibState> = mutableState
        override val syncState: StateFlow<ChannelSyncState> =
            MutableStateFlow(ChannelSyncState())

        val phoneNumbers = mutableListOf<String>()
        val codes = mutableListOf<String>()

        override fun start() = Unit

        override suspend fun submitPhoneNumber(phoneNumber: String) {
            phoneNumbers += phoneNumber
            mutableState.value = TdlibState(
                status = TdlibStatus.WAITING_FOR_CODE,
                codeLength = 6,
            )
        }

        override suspend fun submitAuthenticationCode(code: String) {
            codes += code
            mutableState.value = TdlibState(TdlibStatus.AUTHENTICATING)
        }

        override suspend fun submitPassword(password: String) {
            mutableState.value = TdlibState(TdlibStatus.READY)
        }

        override fun syncChannel() = Unit
        override fun logout() = Unit
        override fun close() = Unit
    }
}
