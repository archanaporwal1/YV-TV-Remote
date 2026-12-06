package com.example

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.remote.ui.ConnectionStatus
import com.example.remote.ui.RemoteControlScreen
import com.example.remote.ui.RemoteInputMode
import com.example.remote.ui.RemoteUiState
import com.example.ui.theme.YvTvRemoteTheme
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
            onOpenAddOttDialog = {},
            onDownloadUpdate = {},
            onOpenUpdateDetails = {},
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

    val dpadBounds = composeTestRule.onNodeWithTag("dpad_center").getUnclippedBoundsInRoot()
    val backBounds = composeTestRule.onNodeWithTag("btn_back").getUnclippedBoundsInRoot()
    assertTrue(
      "[$label] D-Pad center (${dpadBounds.bottom}) overlapped Back button (${backBounds.top})",
      dpadBounds.bottom <= backBounds.top + 1.dp,
    )
  }
}
