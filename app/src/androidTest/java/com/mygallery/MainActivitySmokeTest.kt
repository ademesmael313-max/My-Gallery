package com.mygallery

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun activityReachesAGalleryLoginOrConnectionDestination() {
        val gallery = composeRule.onAllNodesWithText("My Gallery").fetchSemanticsNodes()
        val login = composeRule.onAllNodesWithText("Sign in to your cloud account")
            .fetchSemanticsNodes()
        val connection = composeRule.onAllNodesWithText("Connect Telegram").fetchSemanticsNodes()

        assertTrue(
            "Expected the gallery, login, or connection main destination",
            gallery.isNotEmpty() || login.isNotEmpty() || connection.isNotEmpty(),
        )
    }
}
