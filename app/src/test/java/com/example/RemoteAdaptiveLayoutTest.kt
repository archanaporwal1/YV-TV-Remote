package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.remote.ui.ConnectionStatus
import com.example.remote.ui.RemoteControlScreen
import com.example.remote.ui.RemoteInputMode
import com.example.remote.ui.RemoteUiState
import com.example.ui.theme.YvTvRemoteTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RemoteAdaptiveLayoutTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  @Config(sdk = [36], qualifiers = "w300dp-h580dp-port")
  fun ultraNarrowCoverScreenAutoFitsAllRemoteButtons() {
    assertViewportFitsCleanly(label = "ultra_narrow_cover", widthDp = 300.dp, heightDp = 580.dp)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun compactPhoneAutoFitsAllRemoteButtons() {
    assertViewportFitsCleanly(label = "compact_phone", widthDp = 360.dp, heightDp = 640.dp)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w412dp-h915dp-port")
  fun tallPhoneAutoFitsAndDistributesAllRemoteButtons() {
    assertViewportFitsCleanly(label = "tall_phone", widthDp = 412.dp, heightDp = 915.dp)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w640dp-h360dp-land")
  fun landscapePhoneAutoFitsTwoColumnRemoteButtons() {
    assertViewportFitsCleanly(label = "landscape_phone", widthDp = 640.dp, heightDp = 360.dp)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w900dp-h800dp-land")
  fun tabletExpandedAutoFitsAndCentersRemoteButtons() {
    assertViewportFitsCleanly(label = "tablet_expanded", widthDp = 900.dp, heightDp = 800.dp)
  }

  private fun assertViewportFitsCleanly(
    label: String,
    widthDp: Dp,
    heightDp: Dp,
  ) {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          RemoteControlScreen(
            uiState =
              RemoteUiState(
                showConnectionHub = false,
                connectionStatus =
                  ConnectionStatus.Connected(
                    displayName = "Living Room Google TV OLED",
                    deviceName = "Living Room Google TV",
                    ipAddress = "192.168.1.42",
                    port = 6466,
                  ),
                connectionLatencyMs = 8,
                inputMode = RemoteInputMode.DPAD,
              ),
            onOpenConnectionHub = {},
            onOpenCustomizeUi = {},
            onOpenSettings = {},
            onSwitchInputMode = {},
            onSendKey = { _, _ -> },
            onLaunchShortcut = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    val criticalTags =
      listOf(
        "remote_tv_selector_chip",
        "btn_power",
        "mode_dpad_button",
        "mode_touchpad_button",
        "btn_open_ott_apps",
        "dpad_center",
        "btn_back",
        "btn_input",
        "btn_vol_up",
        "btn_mute",
        "btn_ch_down",
        "media_keycode_media_play_pause",
      )

    criticalTags.forEach { tag ->
      val node = composeTestRule.onNodeWithTag(tag)
      try {
        node.assertIsDisplayed()
      } catch (e: AssertionError) {
        val bounds = runCatching { node.getUnclippedBoundsInRoot() }.getOrNull()
        throw AssertionError("[$label] Tag '$tag' is not displayed! bounds=$bounds", e)
      }
      val bounds = node.getUnclippedBoundsInRoot()
      val headerB = runCatching { composeTestRule.onNodeWithTag("remote_tv_selector_chip").getUnclippedBoundsInRoot() }.getOrNull()
      val modeB = runCatching { composeTestRule.onNodeWithTag("mode_dpad_button").getUnclippedBoundsInRoot() }.getOrNull()
      val dpadB = runCatching { composeTestRule.onNodeWithTag("dpad_center").getUnclippedBoundsInRoot() }.getOrNull()
      val backB = runCatching { composeTestRule.onNodeWithTag("btn_back").getUnclippedBoundsInRoot() }.getOrNull()
      val volB = runCatching { composeTestRule.onNodeWithTag("btn_vol_up").getUnclippedBoundsInRoot() }.getOrNull()
      assertTrue(
        "[$label] $tag right (${bounds.right}) exceeded viewport width ($widthDp)",
        bounds.right <= widthDp + 1.dp,
      )
      assertTrue(
        "[$label] $tag left (${bounds.left}) was negative",
        bounds.left >= (-1).dp,
      )
      assertTrue(
        "[$label] $tag bottom (${bounds.bottom}) exceeded viewport height ($heightDp) | header=$headerB mode=$modeB dpad=$dpadB back=$backB vol=$volB",
        bounds.bottom <= heightDp + 2.dp,
      )
      assertTrue(
        "[$label] $tag width (${bounds.right - bounds.left}) collapsed below 40.dp",
        (bounds.right - bounds.left) >= 40.dp,
      )
    }

    val dpadUpBounds = composeTestRule.onNodeWithTag("dpad_up").getUnclippedBoundsInRoot()
    val dpadDownBounds = composeTestRule.onNodeWithTag("dpad_down").getUnclippedBoundsInRoot()
    val dpadLeftBounds = composeTestRule.onNodeWithTag("dpad_left").getUnclippedBoundsInRoot()
    val dpadRightBounds = composeTestRule.onNodeWithTag("dpad_right").getUnclippedBoundsInRoot()
    val dpadBounds = composeTestRule.onNodeWithTag("dpad_center").getUnclippedBoundsInRoot()
    val backBounds = composeTestRule.onNodeWithTag("btn_back").getUnclippedBoundsInRoot()

    // Verify all 5 D-Pad zones are strictly non-overlapping across every screen dimension
    assertTrue(
      "[$label] D-Pad Up (${dpadUpBounds.bottom}) overlapped OK center (${dpadBounds.top})",
      dpadUpBounds.bottom <= dpadBounds.top + 1.dp,
    )
    assertTrue(
      "[$label] D-Pad Down (${dpadDownBounds.top}) overlapped OK center (${dpadBounds.bottom})",
      dpadBounds.bottom <= dpadDownBounds.top + 1.dp,
    )
    assertTrue(
      "[$label] D-Pad Left (${dpadLeftBounds.right}) overlapped OK center (${dpadBounds.left})",
      dpadLeftBounds.right <= dpadBounds.left + 1.dp,
    )
    assertTrue(
      "[$label] D-Pad Right (${dpadRightBounds.left}) overlapped OK center (${dpadBounds.right})",
      dpadBounds.right <= dpadRightBounds.left + 1.dp,
    )
    assertTrue(
      "[$label] D-Pad Left (${dpadLeftBounds.right}) overlapped Up (${dpadUpBounds.left})",
      dpadLeftBounds.right <= dpadUpBounds.left + 1.dp,
    )
    assertTrue(
      "[$label] D-Pad Right (${dpadRightBounds.left}) overlapped Up (${dpadUpBounds.right})",
      dpadUpBounds.right <= dpadRightBounds.left + 1.dp,
    )
    assertTrue(
      "[$label] D-Pad down (${dpadDownBounds.bottom}) overlapped Back button (${backBounds.top})",
      dpadDownBounds.bottom <= backBounds.top + 1.dp,
    )
    if (widthDp >= 360.dp && heightDp >= 640.dp) {
      listOf(dpadUpBounds, dpadDownBounds, dpadLeftBounds, dpadRightBounds, dpadBounds).forEach { zone ->
        assertTrue(
          "[$label] D-Pad zone width ${zone.right - zone.left} below 48.dp touch target",
          (zone.right - zone.left) >= 47.dp,
        )
        assertTrue(
          "[$label] D-Pad zone height ${zone.bottom - zone.top} below 48.dp touch target",
          (zone.bottom - zone.top) >= 47.dp,
        )
      }
    }
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun compactPhoneConnectionHubDeduplicatesSavedTvAndAlignsHeaderCleanly() {
    val savedTv =
      com.example.remote.data.SavedTvConnection(
        id = "saved_porwal",
        profileId = "prof_living",
        customName = "Porwal's",
        deviceName = "Porwal's",
        ipAddress = "192.168.1.5",
        port = 6466,
      )
    val discoveredSameTv =
      com.example.remote.discovery.DiscoveredTv(
        serviceName = "Porwal's",
        displayName = "Porwal's",
        ipAddress = "192.168.1.5",
        port = 6466,
      )
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          com.example.remote.ui.ConnectionHubView(
            uiState =
              RemoteUiState(
                showConnectionHub = true,
                profiles = listOf(com.example.remote.data.UserProfile(id = "prof_living", name = "Living Room")),
                activeProfileId = "prof_living",
                savedConnections = listOf(savedTv),
                discoveredTvs = listOf(discoveredSameTv),
                connectionStatus =
                  ConnectionStatus.Connected(
                    displayName = "Porwal's",
                    deviceName = "Porwal's",
                    ipAddress = "192.168.1.5",
                    port = 6466,
                  ),
                connectionLatencyMs = 8,
              ),
            hasWifiScanPermission = true,
            onRequestScanPermission = {},
            onStartScan = {},
            onStopScan = {},
            onOpenManualIp = {},
            onOpenSettings = {},
            onOpenRemote = {},
            onSelectProfile = {},
            onCreateProfileClick = {},
            onConnectSavedTv = {},
            onEditSavedTv = {},
            onDeleteSavedTv = {},
            onConnectDiscoveredTv = {},
            onSaveDiscoveredTv = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    // Duplicate discovered card is suppressed and replaced with compact strip
    composeTestRule.onNodeWithTag("saved_tv_card_saved_porwal").assertIsDisplayed()
    composeTestRule.onNodeWithTag("discovered_already_saved_strip").assertIsDisplayed()
    assertTrue(
      composeTestRule.onAllNodes(androidx.compose.ui.test.hasTestTag("discovered_tv_card_192.168.1.5"))
        .fetchSemanticsNodes()
        .isEmpty()
    )

    // Header title & buttons fit cleanly without overlapping each other or right screen edge
    composeTestRule.onNodeWithText("Smart TV Remote").assertIsDisplayed()
    val themeBtn = composeTestRule.onNodeWithTag("hub_theme_toggle_button").getUnclippedBoundsInRoot()
    val remoteBtn = composeTestRule.onNodeWithTag("open_remote_surface_button").getUnclippedBoundsInRoot()
    val settingsBtn = composeTestRule.onNodeWithTag("hub_settings_button").getUnclippedBoundsInRoot()
    assertTrue("Theme button overlapped remote button", themeBtn.right <= remoteBtn.left + 1.dp)
    assertTrue("Remote button overlapped settings button", remoteBtn.right <= settingsBtn.left + 1.dp)
    assertTrue("Settings button clipped past 360.dp", settingsBtn.right <= 361.dp)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun emptyConnectionHubHidesRedundantEmptyAndIdleRadarCards() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          com.example.remote.ui.ConnectionHubView(
            uiState =
              RemoteUiState(
                showConnectionHub = true,
                profiles = listOf(com.example.remote.data.UserProfile(id = "prof_living", name = "Living Room")),
                activeProfileId = "prof_living",
              ),
            hasWifiScanPermission = false,
            onRequestScanPermission = {},
            onStartScan = {},
            onStopScan = {},
            onOpenManualIp = {},
            onOpenSettings = {},
            onOpenRemote = {},
            onSelectProfile = {},
            onCreateProfileClick = {},
            onConnectSavedTv = {},
            onEditSavedTv = {},
            onDeleteSavedTv = {},
            onConnectDiscoveredTv = {},
            onSaveDiscoveredTv = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithText("Smart TV Remote").assertIsDisplayed()
    composeTestRule.onNodeWithTag("manual_ip_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("scan_tvs_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("grant_wifi_permission_button").assertIsDisplayed()
    // Redundant clutter cards must stay hidden
    assertTrue(composeTestRule.onAllNodes(androidx.compose.ui.test.hasText("No saved TVs yet")).fetchSemanticsNodes().isEmpty())
    assertTrue(composeTestRule.onAllNodes(androidx.compose.ui.test.hasTestTag("discovery_radar_animation")).fetchSemanticsNodes().isEmpty())
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun tvInputSourceSheetAndInputButtonsTriggerSourceSwitcherAndEmitDirectHdmiKeycodes() {
    val sentKeys = mutableListOf<com.example.proto.remote.RemoteKeyCode>()
    var openSourcesCount = 0
    var showSheet by androidx.compose.runtime.mutableStateOf(false)
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          RemoteControlScreen(
            uiState =
              RemoteUiState(
                showConnectionHub = false,
                connectionStatus =
                  ConnectionStatus.Connected(
                    displayName = "Living Room TV",
                    deviceName = "Living Room TV",
                    ipAddress = "192.168.1.5",
                    port = 6466,
                  ),
                inputMode = RemoteInputMode.DPAD,
              ),
            onOpenConnectionHub = {},
            onOpenCustomizeUi = {},
            onOpenSettings = {},
            onOpenInputSources = {
              openSourcesCount++
              showSheet = true
            },
            onSwitchInputMode = {},
            onSendKey = { key, _ -> sentKeys.add(key) },
            onLaunchShortcut = {},
          )
          if (showSheet) {
            com.example.remote.ui.TvInputSourceSheet(
              onSendKey = { key, _ -> sentKeys.add(key) },
              onDismiss = { showSheet = false },
            )
          }
        }
      }
    }
    composeTestRule.waitForIdle()

    // Tap primary Input button -> opens source sheet
    composeTestRule.onNodeWithTag("btn_input").performClick()
    composeTestRule.waitForIdle()
    assertEquals(1, openSourcesCount)
    composeTestRule.onNodeWithTag("tv_input_source_sheet").assertIsDisplayed()

    // Tap HDMI 2 inside source sheet -> emits KEYCODE_TV_INPUT_HDMI_2 and closes sheet
    composeTestRule.onNodeWithTag("input_source_hdmi_2").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertTrue(sentKeys.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_2))
    composeTestRule.onNodeWithTag("tv_input_source_sheet").assertDoesNotExist()

    // Swipe to Number/TV-AV pad and tap TV / AV button -> also opens source sheet
    composeTestRule.onNodeWithTag("pad_horizontal_pager").performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("num_btn_tv_input").performClick()
    composeTestRule.waitForIdle()
    assertEquals(2, openSourcesCount)
    composeTestRule.onNodeWithTag("tv_input_source_sheet").assertIsDisplayed()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun compactPhoneVoiceSheetAlignsManualInputAndSendButtonWithoutOverlap() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          com.example.remote.ui.VoiceCommandSheet(
            voiceState =
              com.example.remote.ui.VoiceInputUiState(
                lastTranscript = "open Netflix",
                executedActionLabel = "Launching Netflix",
              ),
            hasMicPermission = true,
            isSpeechRecognizerAvailable = true,
            onDismiss = {},
            onStartListening = {},
            onStopListening = {},
            onRequestMicPermission = {},
            onRunVoiceCommandText = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    val inputBounds = composeTestRule.onNodeWithTag("voice_manual_command_input").getUnclippedBoundsInRoot()
    val sendBounds = composeTestRule.onNodeWithTag("voice_manual_send_button").getUnclippedBoundsInRoot()
    assertTrue(
      "Voice manual input (${inputBounds.right}) overlapped Send button (${sendBounds.left})",
      inputBounds.right <= sendBounds.left + 1.dp,
    )
    assertTrue("Voice send button clipped past 360.dp (${sendBounds.right})", sendBounds.right <= 361.dp)
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun slidingDpadRevealsNumberPadWithTvAvHdmiAndMenuAndEmitsKeycodesCleanly() {
    val sentKeys = mutableListOf<com.example.proto.remote.RemoteKeyCode>()
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Box(modifier = Modifier.fillMaxSize()) {
          RemoteControlScreen(
            uiState =
              RemoteUiState(
                showConnectionHub = false,
                connectionStatus =
                  ConnectionStatus.Connected(
                    displayName = "Living Room TV",
                    deviceName = "Living Room TV",
                    ipAddress = "192.168.1.5",
                    port = 6466,
                  ),
                inputMode = RemoteInputMode.DPAD,
              ),
            onOpenConnectionHub = {},
            onOpenCustomizeUi = {},
            onOpenSettings = {},
            onSwitchInputMode = {},
            onSendKey = { key, _ -> sentKeys.add(key) },
            onLaunchShortcut = {},
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    // Starts on D-Pad with page indicator dots visible beneath
    composeTestRule.onNodeWithTag("dpad_center").assertIsDisplayed()
    composeTestRule.onNodeWithTag("pad_pager_dots").assertIsDisplayed()

    // Slide horizontally to switch from D-Pad to Number + TV/AV/HDMI + Menu pad
    composeTestRule.onNodeWithTag("pad_horizontal_pager").performTouchInput { swipeLeft() }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("number_tv_pad").assertIsDisplayed()
    listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "tv_input", "menu").forEach { keyTag ->
      composeTestRule.onNodeWithTag("num_btn_$keyTag").assertIsDisplayed()
    }

    // Verify zero overlap between adjacent buttons in bottom row (TV/AV/HDMI | 0 | Menu)
    val tvBounds = composeTestRule.onNodeWithTag("num_btn_tv_input").getUnclippedBoundsInRoot()
    val zeroBounds = composeTestRule.onNodeWithTag("num_btn_0").getUnclippedBoundsInRoot()
    val menuBounds = composeTestRule.onNodeWithTag("num_btn_menu").getUnclippedBoundsInRoot()
    val keySevenBounds = composeTestRule.onNodeWithTag("num_btn_7").getUnclippedBoundsInRoot()
    assertTrue("TV/AV/HDMI overlapped 0", tvBounds.right <= zeroBounds.left + 1.dp)
    assertTrue("0 overlapped Menu", zeroBounds.right <= menuBounds.left + 1.dp)
    assertTrue("Row 3 (7) overlapped Row 4 (TV/AV/HDMI)", keySevenBounds.bottom <= tvBounds.top + 1.dp)

    // Verify taps send exact Android TV keycodes
    composeTestRule.onNodeWithTag("num_btn_1").performClick()
    composeTestRule.onNodeWithTag("num_btn_5").performClick()
    composeTestRule.onNodeWithTag("num_btn_0").performClick()
    composeTestRule.onNodeWithTag("num_btn_tv_input").performClick()
    composeTestRule.onNodeWithTag("num_btn_menu").performClick()
    composeTestRule.waitForIdle()

    org.junit.Assert.assertEquals(
      listOf(
        com.example.proto.remote.RemoteKeyCode.KEYCODE_1,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_5,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_0,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_MENU,
      ),
      sentKeys,
    )

    // Slide back right returns to D-Pad
    composeTestRule.onNodeWithTag("pad_horizontal_pager").performTouchInput { swipeRight() }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("dpad_center").assertIsDisplayed()
  }
}
