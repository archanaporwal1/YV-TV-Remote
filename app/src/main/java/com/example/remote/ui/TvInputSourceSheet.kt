package com.example.remote.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SettingsInputHdmi
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.proto.remote.RemoteKeyCode
import com.example.remote.ads.AdMobAnchoredBanner
import com.example.remote.feedback.FeedbackCue

private data class TvInputOption(
  val label: String,
  val keyCode: RemoteKeyCode,
  val testTag: String,
  val icon: ImageVector = Icons.Rounded.SettingsInputHdmi,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TvInputSourceSheet(
  onSendKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onDismiss: () -> Unit,
  showBannerAd: Boolean = true,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val hdmiOptions =
    listOf(
      TvInputOption("HDMI 1", RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_1, "input_source_hdmi_1"),
      TvInputOption("HDMI 2", RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_2, "input_source_hdmi_2"),
      TvInputOption("HDMI 3", RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_3, "input_source_hdmi_3"),
      TvInputOption("HDMI 4", RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_4, "input_source_hdmi_4"),
    )
  val avOptions =
    listOf(
      TvInputOption("AV 1", RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_1, "input_source_av_1", Icons.Rounded.Tv),
      TvInputOption("AV 2", RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_2, "input_source_av_2", Icons.Rounded.Tv),
      TvInputOption("Component", RemoteKeyCode.KEYCODE_TV_INPUT_COMPONENT_1, "input_source_component", Icons.Rounded.Tv),
      TvInputOption("VGA / PC", RemoteKeyCode.KEYCODE_TV_INPUT_VGA_1, "input_source_vga", Icons.Rounded.Tv),
    )
  val extraTuners =
    listOf(
      TvInputOption("Set-Top", RemoteKeyCode.KEYCODE_STB_INPUT, "input_source_stb", Icons.Rounded.LiveTv),
      TvInputOption("AVR / Audio", RemoteKeyCode.KEYCODE_AVR_INPUT, "input_source_avr", Icons.Rounded.Tv),
      TvInputOption("Antenna", RemoteKeyCode.KEYCODE_TV_ANTENNA_CABLE, "input_source_antenna", Icons.Rounded.LiveTv),
      TvInputOption("Info", RemoteKeyCode.KEYCODE_INFO, "input_source_info", Icons.Rounded.Tv),
    )

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
    modifier = Modifier.testTag("tv_input_source_sheet"),
  ) {
    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "TV Input & Sources",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = "Pick an HDMI / AV port directly or navigate your TV's on-screen input menu.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(48.dp).testTag("input_sheet_close_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close TV Input Sources",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      }

      // Primary actions: Input Toggle | Live TV | All Apps
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = { onSendKey(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.CONFIRM_CHIME) },
          shape = RoundedCornerShape(14.dp),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("input_source_toggle_button"),
        ) {
          TvInputSourceGlyph(
            tint = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.size(6.dp))
          Text("Input Menu", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        FilledTonalButton(
          onClick = {
            onSendKey(RemoteKeyCode.KEYCODE_TV, FeedbackCue.CONFIRM_CHIME)
            onDismiss()
          },
          shape = RoundedCornerShape(14.dp),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("input_source_live_tv_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.LiveTv,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.size(6.dp))
          Text("Live TV", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(
          onClick = {
            onSendKey(RemoteKeyCode.KEYCODE_ALL_APPS, FeedbackCue.NAV_TICK)
            onDismiss()
          },
          shape = RoundedCornerShape(14.dp),
          contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
          modifier = Modifier.weight(0.9f).height(48.dp).testTag("input_source_all_apps_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Apps,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.size(6.dp))
          Text("Apps", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
      }

      // Quick D-Pad for TVs whose Input button opens an on-screen source list
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(12.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          Text(
            text = "SELECT ON TV MENU",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            QuickNavTile(
              icon = Icons.AutoMirrored.Rounded.ArrowBack,
              description = "Back",
              testTag = "input_nav_back",
              onClick = { onSendKey(RemoteKeyCode.KEYCODE_BACK, FeedbackCue.BACK_HOME) },
              modifier = Modifier.weight(1f),
            )
            QuickNavTile(
              icon = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
              description = "Left",
              testTag = "input_nav_left",
              onClick = { onSendKey(RemoteKeyCode.KEYCODE_DPAD_LEFT, FeedbackCue.NAV_TICK) },
              modifier = Modifier.weight(1f),
            )
            QuickNavTile(
              icon = Icons.Rounded.KeyboardArrowUp,
              description = "Up",
              testTag = "input_nav_up",
              onClick = { onSendKey(RemoteKeyCode.KEYCODE_DPAD_UP, FeedbackCue.NAV_TICK) },
              modifier = Modifier.weight(1f),
            )
            QuickNavTile(
              icon = Icons.Rounded.KeyboardArrowDown,
              description = "Down",
              testTag = "input_nav_down",
              onClick = { onSendKey(RemoteKeyCode.KEYCODE_DPAD_DOWN, FeedbackCue.NAV_TICK) },
              modifier = Modifier.weight(1f),
            )
            QuickNavTile(
              icon = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
              description = "Right",
              testTag = "input_nav_right",
              onClick = { onSendKey(RemoteKeyCode.KEYCODE_DPAD_RIGHT, FeedbackCue.NAV_TICK) },
              modifier = Modifier.weight(1f),
            )
            Button(
              onClick = {
                onSendKey(RemoteKeyCode.KEYCODE_DPAD_CENTER, FeedbackCue.CONFIRM_CHIME)
                onDismiss()
              },
              shape = RoundedCornerShape(12.dp),
              contentPadding = PaddingValues(0.dp),
              colors =
                ButtonDefaults.buttonColors(
                  containerColor = MaterialTheme.colorScheme.primary,
                  contentColor = MaterialTheme.colorScheme.onPrimary,
                ),
              modifier = Modifier.weight(1.15f).height(48.dp).testTag("input_nav_ok"),
            ) {
              Text("OK", fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
            }
          }
        }
      }

      InputSectionGrid(
        title = "DIRECT HDMI PORTS",
        options = hdmiOptions,
        onSelect = { option ->
          onSendKey(option.keyCode, FeedbackCue.CONFIRM_CHIME)
          onDismiss()
        },
      )

      InputSectionGrid(
        title = "AV & EXTERNAL INPUTS",
        options = avOptions,
        onSelect = { option ->
          onSendKey(option.keyCode, FeedbackCue.CONFIRM_CHIME)
          onDismiss()
        },
      )

      InputSectionGrid(
        title = "TUNERS & TOOLS",
        options = extraTuners,
        onSelect = { option ->
          onSendKey(option.keyCode, FeedbackCue.CONFIRM_CHIME)
          onDismiss()
        },
      )

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      OutlinedButton(
        onClick = {
          onSendKey(RemoteKeyCode.KEYCODE_SETTINGS, FeedbackCue.NAV_TICK)
          onDismiss()
        },
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("input_source_tv_settings_button"),
      ) {
        Icon(
          imageVector = Icons.Rounded.Settings,
          contentDescription = null,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.size(8.dp))
        Text("Open TV Settings / Inputs", maxLines = 1, softWrap = false)
      }
      }
      AdMobAnchoredBanner(visible = showBannerAd)
    }
  }
}

@Composable
private fun QuickNavTile(
  icon: ImageVector,
  description: String,
  testTag: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  OutlinedButton(
    onClick = onClick,
    shape = RoundedCornerShape(12.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
    contentPadding = PaddingValues(0.dp),
    modifier = modifier.height(48.dp).testTag(testTag),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = description,
      tint = MaterialTheme.colorScheme.onSurface,
      modifier = Modifier.size(20.dp),
    )
  }
}

@Composable
private fun InputSectionGrid(
  title: String,
  options: List<TvInputOption>,
  onSelect: (TvInputOption) -> Unit,
) {
  Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    Text(
      text = title,
      style = MaterialTheme.typography.labelSmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      options.forEach { option ->
        OutlinedButton(
          onClick = { onSelect(option) },
          shape = RoundedCornerShape(12.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
          modifier = Modifier.weight(1f).height(50.dp).testTag(option.testTag),
        ) {
          Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
          ) {
            Icon(
              imageVector = option.icon,
              contentDescription = option.label,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(15.dp),
            )
            Text(
              text = option.label,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              softWrap = false,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
      }
    }
  }
}
