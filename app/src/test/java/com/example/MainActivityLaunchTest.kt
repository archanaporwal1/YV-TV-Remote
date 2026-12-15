package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MainActivityLaunchTest {

  @get:Rule
  val composeTestRule = createAndroidComposeRule<MainActivity>()

  @Test
  fun launchMainActivityAndNavigateAllPrimaryScreensWithoutCrash() {
    composeTestRule.waitForIdle()

    // Welcome landing screen renders cleanly with brand logo, theme toggle, legal links, and continue CTA
    composeTestRule.onNodeWithTag("welcome_screen").assertIsDisplayed()
    composeTestRule.onNodeWithTag("welcome_logo_image").assertIsDisplayed()
    composeTestRule.onNodeWithTag("welcome_theme_toggle_button").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("welcome_privacy_link").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("legal_help_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("legal_help_content_list")
      .performScrollToNode(hasTestTag("support_email_text"))
    composeTestRule.onNodeWithText("yourview.in@gmail.com").assertIsDisplayed()
    composeTestRule.onNodeWithTag("legal_tab_terms").performClick()
    composeTestRule.onNodeWithTag("legal_tab_help").performClick()
    composeTestRule.onNodeWithTag("legal_help_close_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("welcome_continue_button").performClick()
    composeTestRule.waitForIdle()

    // Hub screen renders cleanly with theme toggle, single Open Remote button, and profile actions
    composeTestRule.onNodeWithTag("hub_theme_toggle_button").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("open_remote_surface_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("hub_settings_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("hero_open_remote_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("edit_active_profile_button").assertIsDisplayed()

    // Scroll to Hub footer legal links and Manual IP button, open dialog, and dismiss cleanly
    composeTestRule.onNodeWithTag("hub_list")
      .performScrollToNode(hasTestTag("hub_privacy_link"))
    composeTestRule.onNodeWithTag("hub_privacy_link").assertIsDisplayed()
    composeTestRule.onNodeWithTag("hub_list")
      .performScrollToNode(hasTestTag("manual_ip_button"))
    composeTestRule.onNodeWithTag("manual_ip_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("manual_ip_input").assertIsDisplayed()
    composeTestRule.onNodeWithTag("manual_cancel_button").performClick()
    composeTestRule.waitForIdle()

    // Scroll back to header and open Settings Modal Sheet, verify Legal/Help section and no duplicated Customize controls
    composeTestRule.onNodeWithTag("hub_list")
      .performScrollToNode(hasTestTag("hub_settings_button"))
    composeTestRule.onNodeWithTag("hub_settings_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_list")
      .performScrollToNode(hasTestTag("settings_hardware_volume_switch"))
    composeTestRule.onNodeWithTag("settings_hardware_volume_switch").assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_customize_ui_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_theme_mode_dark").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_add_profile_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_autoupdate_switch").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_release_repo_input").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_check_updates_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_list")
      .performScrollToNode(hasTestTag("settings_help_button"))
    composeTestRule.onNodeWithTag("settings_help_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_privacy_button").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("legal_help_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("legal_help_close_button").performClick()
    composeTestRule.waitForIdle()

    // Close Settings Modal Sheet cleanly
    composeTestRule.onNodeWithTag("settings_list")
      .performScrollToNode(hasTestTag("settings_close_button"))
    composeTestRule.onNodeWithTag("settings_close_button").performClick()
    composeTestRule.waitForIdle()

    // Switch to Remote Control surface
    composeTestRule.onNodeWithTag("open_remote_surface_button").performClick()
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("btn_power").assertIsDisplayed()
    composeTestRule.onNodeWithTag("dpad_center").assertIsDisplayed()

    // OTT apps stay hidden on the clean main remote screen until requested by user
    composeTestRule.onNodeWithTag("shortcut_youtube").assertDoesNotExist()
    composeTestRule.onNodeWithTag("btn_open_ott_apps").assertIsDisplayed()

    // Request OTT Apps on demand via Apps button
    composeTestRule.onNodeWithTag("btn_open_ott_apps").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ott_apps_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("ott_apps_customize_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("shortcut_youtube").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("shortcut_jiotv").performScrollTo().assertIsDisplayed()

    // Open Add OTT App dialog from OTT Apps drawer -> 1-tap add Spotify
    composeTestRule.onNodeWithTag("remote_add_ott_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("quick_add_ott_spotify").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("shortcut_spotify").performScrollTo().assertIsDisplayed()

    // Add a custom OTT app via form
    composeTestRule.onNodeWithTag("remote_add_ott_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ott_name_input").performTextInput("Tubi TV")
    composeTestRule.onNodeWithTag("ott_link_input").performTextInput("tubitv.com")
    composeTestRule.onNodeWithTag("ott_save_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Tubi TV").performScrollTo().assertIsDisplayed()

    // Close OTT Apps drawer -> main remote remains uncluttered
    composeTestRule.onNodeWithTag("ott_apps_close_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ott_apps_sheet").assertDoesNotExist()
    composeTestRule.onNodeWithTag("shortcut_youtube").assertDoesNotExist()

    // Native TV Search & Keyboard opens cleanly without displaying in-app lists or URL preview cards
    composeTestRule.onNodeWithTag("btn_tv_search").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("tv_search_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("search_url_ready_card").assertDoesNotExist()
    composeTestRule.onNodeWithTag("search_smart_tv_section").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_input").performTextInput("stranger")
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("tv_search_clear_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("tv_search_paste_chip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("tv_search_global_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("tv_search_backspace_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_space_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("tv_search_enter_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("search_sheet_close_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("tv_search_sheet").assertDoesNotExist()

    // Unused legacy Type and 123 Number Pad buttons remain removed from the Remote UI
    composeTestRule.onNodeWithTag("btn_open_keyboard").assertDoesNotExist()
    composeTestRule.onNodeWithTag("btn_open_numpad").assertDoesNotExist()

    // Switch to Touchpad and back to D-Pad
    composeTestRule.onNodeWithTag("mode_touchpad_button").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("touchpad_surface").assertIsDisplayed()

    composeTestRule.onNodeWithTag("mode_dpad_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dpad_center").assertIsDisplayed()

    // Verify Microphone Voice Command inside sculpted rocker console (no TV Assistant button)
    composeTestRule.onNodeWithTag("btn_voice_mic").performScrollTo().assertIsDisplayed()
    composeTestRule.onNodeWithTag("btn_tv_voice_assist").assertDoesNotExist()
    composeTestRule.onNodeWithTag("btn_voice_mic").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("voice_command_sheet").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_orb_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_mic_toggle_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("voice_tv_assistant_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("voice_grant_permission_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("voice_command_sheet")
      .performScrollToNode(hasTestTag("voice_quick_prompts_row"))
    composeTestRule.onNodeWithTag("voice_chip_volume_up").performScrollTo().performClick()
    composeTestRule.waitUntil(timeoutMillis = 3_000L) {
      runCatching {
        composeTestRule.onNodeWithTag("voice_error_text").assertIsDisplayed()
        true
      }.getOrDefault(false)
    }
    composeTestRule.onNodeWithTag("voice_command_sheet")
      .performScrollToNode(hasTestTag("voice_transcript_card"))
    composeTestRule.onNodeWithTag("voice_transcript_text").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_executed_label").assertDoesNotExist()
    composeTestRule.onNodeWithTag("voice_error_text").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_command_sheet")
      .performScrollToNode(hasTestTag("voice_manual_command_input"))
    composeTestRule.onNodeWithTag("voice_manual_command_input").performTextInput("Volume down")
    composeTestRule.onNodeWithTag("voice_manual_send_button").performClick()
    composeTestRule.waitUntil(timeoutMillis = 3_000L) {
      runCatching {
        composeTestRule.onNodeWithTag("voice_error_text").assertIsDisplayed()
        true
      }.getOrDefault(false)
    }
    composeTestRule.onNodeWithTag("voice_executed_label").assertDoesNotExist()
    composeTestRule.onNodeWithTag("voice_error_text").assertIsDisplayed()
    composeTestRule.onNodeWithTag("voice_command_sheet")
      .performScrollToNode(hasTestTag("voice_sheet_close_button"))
    composeTestRule.onNodeWithTag("voice_sheet_close_button").performClick()
    composeTestRule.waitForIdle()

    // Open Customize UI sheet from Remote top bar, test Light/Dark theme, Minimalist preset & reset
    composeTestRule.onNodeWithTag("remote_customize_ui_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("pref_add_ott_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("pref_ott_cols_2").assertDoesNotExist()
    composeTestRule.onNodeWithTag("pref_ott_cols_3").assertDoesNotExist()
    composeTestRule.onNodeWithTag("pref_ott_cols_4").assertDoesNotExist()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("pref_theme_mode_light"))
    composeTestRule.onNodeWithTag("pref_theme_mode_light").performClick()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("preset_minimal"))
    composeTestRule.onNodeWithTag("preset_minimal").performClick()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("accent_theme_emerald"))
    composeTestRule.onNodeWithTag("accent_theme_emerald").performClick()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("customize_ui_close_button"))
    composeTestRule.onNodeWithTag("customize_ui_close_button").performClick()
    composeTestRule.waitForIdle()

    // Minimalist hides OTT shortcuts while keeping D-Pad
    composeTestRule.onNodeWithTag("dpad_center").assertIsDisplayed()
    composeTestRule.onNodeWithTag("shortcut_youtube").assertDoesNotExist()

    // Re-open Customize UI, reset defaults cleanly, and delete Spotify custom OTT shortcut
    composeTestRule.onNodeWithTag("remote_customize_ui_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("pref_reset_ui_button"))
    composeTestRule.onNodeWithTag("pref_reset_ui_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("delete_custom_ott_spotify"))
    composeTestRule.onNodeWithTag("delete_custom_ott_spotify").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("delete_custom_ott_spotify").assertDoesNotExist()
    composeTestRule.onNodeWithTag("customize_ui_list")
      .performScrollToNode(hasTestTag("customize_ui_close_button"))
    composeTestRule.onNodeWithTag("customize_ui_close_button").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("shortcut_spotify").assertDoesNotExist()
  }
}
