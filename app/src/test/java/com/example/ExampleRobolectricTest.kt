package com.example

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `app name matches Java2Bedrock`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("Java2Bedrock", context.getString(R.string.app_name))
    }

    @Test
    fun `home screen renders primary actions and navigates to import`() {
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("import_mod_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("history_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("my_addons_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("settings_button").assertIsDisplayed()

        composeTestRule.onNodeWithTag("import_mod_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("select_mod_file_button").assertIsDisplayed()
    }
}
