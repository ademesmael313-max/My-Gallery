package com.mygallery

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.mygallery.core.domain.DownloadState
import com.mygallery.core.domain.MediaItem
import com.mygallery.core.domain.MediaKind
import com.mygallery.core.theme.MyGalleryTheme
import com.mygallery.core.tdlib.TdlibState
import com.mygallery.core.tdlib.TdlibStatus
import com.mygallery.feature.ui.components.MediaImage
import com.mygallery.feature.ui.login.ConnectionSetupScreen
import com.mygallery.feature.ui.login.ConnectionSetupViewModel
import com.mygallery.feature.ui.login.LoginScreen
import com.mygallery.feature.ui.login.LoginViewModel
import com.mygallery.feature.ui.security.AppLockGate
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainFlowUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun phoneAndCodeFlowUsesTheMainLoginDestination() {
        val controller = FakeTdlibController(
            TdlibState(status = TdlibStatus.WAITING_FOR_PHONE_NUMBER),
        )
        val viewModel = LoginViewModel(controller)
        composeRule.setContent {
            MyGalleryTheme { LoginScreen(viewModel = viewModel) }
        }

        composeRule.onNode(hasSetTextAction()).performTextInput("+1 555 123 4567")
        composeRule.onNodeWithText("Send code").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Authentication code").assertIsDisplayed()
        composeRule.onNode(hasSetTextAction()).performTextInput("123456")
        composeRule.onNodeWithText("Verify code").performClick()
        composeRule.waitForIdle()

        assertEquals("+1 555 123 4567", controller.submittedPhone)
        assertEquals("123456", controller.submittedCode)
        composeRule.onNodeWithText("Sign in again").assertIsDisplayed()
    }

    @Test
    fun connectionSetupSavesApiCredentialsThroughTheApp() {
        val controller = FakeTdlibController(
            TdlibState(status = TdlibStatus.WAITING_FOR_API_CREDENTIALS),
        )
        composeRule.setContent {
            MyGalleryTheme {
                ConnectionSetupScreen(viewModel = ConnectionSetupViewModel(controller))
            }
        }

        composeRule.onAllNodes(hasSetTextAction())[0].performTextInput("12345")
        composeRule.onAllNodes(hasSetTextAction())[1].performTextInput("test-hash")
        composeRule.onNodeWithText("Save and sign in").performClick()
        composeRule.waitForIdle()

        assertEquals("12345", controller.savedApiId)
        assertEquals("test-hash", controller.savedApiHash)
    }

    @Test
    fun lockScreenDoesNotComposeSensitiveContent() {
        composeRule.setContent {
            MyGalleryTheme {
                AppLockGate(enabled = true) {
                    androidx.compose.material3.Text("Sensitive gallery")
                }
            }
        }

        composeRule.onNodeWithText("Sensitive gallery").assertDoesNotExist()
        composeRule.onNodeWithText("My Gallery is locked").assertIsDisplayed()
    }

    @Test
    fun loginRemainsVisibleAtLargeFontScale() {
        val configuration = Configuration(
            ApplicationProvider.getApplicationContext<Context>().resources.configuration,
        ).apply { fontScale = 2f }
        val controller = FakeTdlibController(
            TdlibState(status = TdlibStatus.WAITING_FOR_PHONE_NUMBER),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalConfiguration provides configuration) {
                MyGalleryTheme {
                    LoginScreen(viewModel = LoginViewModel(controller))
                }
            }
        }

        composeRule.onNodeWithText("Sign in to your cloud account").assertIsDisplayed()
        composeRule.onNodeWithText("Phone number").assertIsDisplayed()
    }

    @Test
    fun mediaFallbackHasTalkBackDescription() {
        composeRule.setContent {
            MyGalleryTheme { MediaImage(item = photo()) }
        }

        composeRule.onNodeWithContentDescription("Photo thumbnail").assertIsDisplayed()
    }

    private fun photo() = MediaItem(
        id = "photo-1",
        chatId = 1L,
        messageId = 1L,
        takenAt = 1L,
        width = 100,
        height = 100,
        localPath = null,
        remoteUniqueId = "remote-1",
        tdlibFileId = 1,
        mimeType = "image/jpeg",
        byteCount = 100L,
        kind = MediaKind.PHOTO,
        downloadState = DownloadState.NOT_DOWNLOADED,
    )
}
