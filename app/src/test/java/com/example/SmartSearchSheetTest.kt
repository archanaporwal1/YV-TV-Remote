package com.example

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.remote.ui.SmartSearchSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmartSearchSheetTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun pasteButtonDirectlyInjectsCopiedUrlWithoutDisplayingUrlCardInApp() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val copied = "Watch this trailer https://youtu.be/dQw4w9WgXcQ right now"
    clipboard.setPrimaryClip(ClipData.newPlainText("Shared Video", copied))

    var pastedToTv: String? = null
    var draft by mutableStateOf("")
    composeTestRule.setContent {
      MaterialTheme {
        SmartSearchSheet(
          draft = draft,
          isTvKeyboardOpen = false,
          activeTvAppLabel = "",
          onDraftChange = { draft = it },
          onPasteFromClipboard = { pastedToTv = it },
          onSubmitSearch = {},
          onSendTvSearchKey = {},
          onDismiss = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("tv_search_paste_button").performClick()
    composeTestRule.waitForIdle()
    assertEquals(copied, pastedToTv)
    composeTestRule.onNodeWithTag("search_url_ready_card").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_open_url_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_backspace_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_space_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_enter_button").assertDoesNotExist()
    assertEquals("", draft)
  }

  @Test
  fun liveTypingAndSubmitForwardDirectlyWithoutRedundantKeyRowOrInAppLists() {
    var draft by mutableStateOf("")
    var submitted = false
    var globalSearched = false
    var youtubeSearched = false

    composeTestRule.setContent {
      MaterialTheme {
        SmartSearchSheet(
          draft = draft,
          isTvKeyboardOpen = true,
          activeTvAppLabel = "YouTube",
          onDraftChange = { draft = it },
          onPasteFromClipboard = {},
          onSubmitSearch = { submitted = true },
          onSendTvSearchKey = {},
          onGlobalSearchWithQuery = { globalSearched = true },
          onSearchInYouTube = { youtubeSearched = true },
          onDismiss = {},
        )
      }
    }

    composeTestRule.onNodeWithTag("search_smart_tv_section").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_backspace_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_space_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_enter_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_direct_targets_row").assertDoesNotExist()

    composeTestRule.onNodeWithTag("tv_search_input").performTextInput("dune")
    composeTestRule.waitForIdle()
    assertEquals("dune", draft)

    composeTestRule.onNodeWithTag("tv_search_global_launch_button").performClick()
    assertTrue(globalSearched)

    composeTestRule.onNodeWithTag("tv_search_youtube_button").performClick()
    assertTrue(youtubeSearched)

    composeTestRule.onNodeWithTag("tv_search_global_button").performClick()
    assertTrue(submitted)

    composeTestRule.onNodeWithTag("tv_search_clear_button").performClick()
    composeTestRule.waitForIdle()
    assertEquals("", draft)
  }
}
