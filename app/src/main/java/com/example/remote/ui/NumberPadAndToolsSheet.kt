package com.example.remote.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Input
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ClosedCaption
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.proto.remote.RemoteKeyCode
import com.example.remote.feedback.FeedbackCue

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NumberPadAndToolsSheet(
  onDismiss: () -> Unit,
  onSendKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onLaunchUrlOnTv: (String) -> Unit,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val context = LocalContext.current
  var urlInput by remember { mutableStateOf("") }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.onSurface,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .imePadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp)
          .testTag("numpad_sheet"),
      verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          modifier = Modifier.weight(1f),
        ) {
          Icon(
            imageVector = Icons.Rounded.Dialpad,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
          Column {
            Text(
              text = "Keypad & TV Tools",
              style = MaterialTheme.typography.headlineSmall,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text = "Direct channels, captions, TV settings & web links",
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(48.dp).testTag("numpad_close_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close Keypad",
          )
        }
      }

      // 0–9 Numeric Pad + CC & Guide
      val rows =
        listOf(
          listOf("1" to RemoteKeyCode.KEYCODE_1, "2" to RemoteKeyCode.KEYCODE_2, "3" to RemoteKeyCode.KEYCODE_3),
          listOf("4" to RemoteKeyCode.KEYCODE_4, "5" to RemoteKeyCode.KEYCODE_5, "6" to RemoteKeyCode.KEYCODE_6),
          listOf("7" to RemoteKeyCode.KEYCODE_7, "8" to RemoteKeyCode.KEYCODE_8, "9" to RemoteKeyCode.KEYCODE_9),
        )
      Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        rows.forEach { rowDigits ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            rowDigits.forEach { (digit, code) ->
              TactileKeyButton(
                onClick = { onSendKey(code, FeedbackCue.NAV_TICK) },
                contentDescription = "Number $digit",
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.weight(1f).height(54.dp).testTag("numpad_key_$digit"),
              ) {
                Text(
                  text = digit,
                  style = MaterialTheme.typography.titleLarge,
                  fontWeight = FontWeight.Bold,
                  color = MaterialTheme.colorScheme.onSurface,
                )
              }
            }
          }
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          TactileKeyButton(
            onClick = { onSendKey(RemoteKeyCode.KEYCODE_CAPTIONS, FeedbackCue.NAV_TICK) },
            contentDescription = "Subtitles and Captions",
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            borderColor = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.weight(1f).height(54.dp).testTag("numpad_key_captions"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.ClosedCaption,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = "CC",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }

          TactileKeyButton(
            onClick = { onSendKey(RemoteKeyCode.KEYCODE_0, FeedbackCue.NAV_TICK) },
            contentDescription = "Number 0",
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.weight(1f).height(54.dp).testTag("numpad_key_0"),
          ) {
            Text(
              text = "0",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }

          TactileKeyButton(
            onClick = { onSendKey(RemoteKeyCode.KEYCODE_GUIDE, FeedbackCue.NAV_TICK) },
            contentDescription = "TV Channel Guide",
            shape = RoundedCornerShape(16.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            borderColor = MaterialTheme.colorScheme.outlineVariant,
            modifier = Modifier.weight(1f).height(54.dp).testTag("numpad_key_guide"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
              Icon(
                imageVector = Icons.Rounded.LiveTv,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
              )
              Text(
                text = "Guide",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
              )
            }
          }
        }
      }

      // Quick TV System Shortcuts
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        TactileKeyButton(
          onClick = { onSendKey(RemoteKeyCode.KEYCODE_SETTINGS, FeedbackCue.NAV_TICK) },
          contentDescription = "TV Settings",
          shape = RoundedCornerShape(14.dp),
          containerColor = MaterialTheme.colorScheme.surfaceVariant,
          borderColor = MaterialTheme.colorScheme.outlineVariant,
          modifier = Modifier.weight(1f).height(50.dp).testTag("numpad_tool_settings"),
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.Settings, contentDescription = null, modifier = Modifier.size(17.dp))
            Text("TV Gear", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
          }
        }
        TactileKeyButton(
          onClick = { onSendKey(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.NAV_TICK) },
          contentDescription = "HDMI Input Source",
          shape = RoundedCornerShape(14.dp),
          containerColor = MaterialTheme.colorScheme.surfaceVariant,
          borderColor = MaterialTheme.colorScheme.outlineVariant,
          modifier = Modifier.weight(1f).height(50.dp).testTag("numpad_tool_input"),
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.AutoMirrored.Rounded.Input, contentDescription = null, modifier = Modifier.size(17.dp))
            Text("HDMI", style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
          }
        }
        TactileKeyButton(
          onClick = { onSendKey(RemoteKeyCode.KEYCODE_TV_POWER, FeedbackCue.POWER_OR_APP) },
          contentDescription = "TV Screen Power",
          shape = RoundedCornerShape(14.dp),
          containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.5f),
          borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
          modifier = Modifier.weight(1f).height(50.dp).testTag("numpad_tool_sleep"),
        ) {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
              Icons.Rounded.PowerSettingsNew,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.error,
              modifier = Modifier.size(17.dp),
            )
            Text(
              "TV Power",
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.error,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }

      // Open Any Link or Website Directly on TV
      Surface(
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Column(
          modifier = Modifier.padding(14.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Text(
            text = "OPEN WEBSITE OR LINK ON TV",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
          )
          OutlinedTextField(
            value = urlInput,
            onValueChange = { urlInput = it },
            label = { Text("Paste link or domain") },
            placeholder = { Text("https://youtube.com/... or imdb.com") },
            singleLine = true,
            trailingIcon = {
              IconButton(
                onClick = {
                  runCatching {
                    val clipboard =
                      context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    val pasted = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim()
                    if (!pasted.isNullOrEmpty()) {
                      urlInput = pasted
                    }
                  }
                },
                modifier = Modifier.testTag("numpad_paste_url_button"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.ContentPaste,
                  contentDescription = "Paste Link",
                )
              }
            },
            keyboardOptions =
              KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go,
              ),
            keyboardActions =
              KeyboardActions(
                onGo = {
                  if (urlInput.isNotBlank()) {
                    onLaunchUrlOnTv(urlInput)
                  }
                },
              ),
            colors =
              OutlinedTextFieldDefaults.colors(
                focusedBorderColor = MaterialTheme.colorScheme.primary,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
              ),
            modifier = Modifier.fillMaxWidth().testTag("numpad_open_url_input"),
          )
          Button(
            onClick = {
              if (urlInput.isNotBlank()) {
                onLaunchUrlOnTv(urlInput)
              }
            },
            enabled = urlInput.isNotBlank(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            colors =
              ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
              ),
            modifier = Modifier.fillMaxWidth().height(48.dp).testTag("numpad_open_url_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.OpenInBrowser,
              contentDescription = null,
              modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("Open on TV", fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }
  }
}
