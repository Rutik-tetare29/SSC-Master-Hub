package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.StartupSplashScreen
import com.example.ui.theme.MyApplicationTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class StartupSplashScreenTest {

  @get:Rule val composeTestRule = createComposeRule()

  @Test
  fun `startup splash screen displays branded title and custom loading status`() {
    composeTestRule.setContent {
      MyApplicationTheme {
        StartupSplashScreen(
          statusText = "Checking your Google session…",
          subText = "Opening your SSC Master Hub workspace",
        )
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("startup_splash_screen").assertIsDisplayed()
    composeTestRule.onNodeWithText("SSC Master Hub").assertIsDisplayed()
    composeTestRule.onNodeWithText("Checking your Google session…").assertIsDisplayed()
    composeTestRule.onNodeWithText("Opening your SSC Master Hub workspace").assertIsDisplayed()
  }
}
