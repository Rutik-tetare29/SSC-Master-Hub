package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import com.example.ui.WelcomeAuthScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WelcomeAuthScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `welcome screen renders Login with Google and Register with Google buttons`() {
    composeTestRule.setContent {
      MyApplicationTheme {
        WelcomeAuthScreen(isCheckingSession = false, onAuthSuccess = {})
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("SSC Master Hub").assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("login_with_google_button")
      .performScrollTo()
      .assertIsDisplayed()
      .assertIsEnabled()
    composeTestRule
      .onNodeWithTag("register_with_google_button")
      .performScrollTo()
      .assertIsDisplayed()
      .assertIsEnabled()
  }

  @Test
  fun `welcome screen disables auth buttons while checking existing session`() {
    composeTestRule.setContent {
      MyApplicationTheme {
        WelcomeAuthScreen(isCheckingSession = true, onAuthSuccess = {})
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("Checking existing session…").performScrollTo().assertIsDisplayed()
    composeTestRule
      .onNodeWithTag("login_with_google_button")
      .performScrollTo()
      .assertIsNotEnabled()
    composeTestRule
      .onNodeWithTag("register_with_google_button")
      .performScrollTo()
      .assertIsNotEnabled()
  }
}
