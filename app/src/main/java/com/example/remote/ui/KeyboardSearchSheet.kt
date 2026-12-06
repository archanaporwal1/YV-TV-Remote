package com.example.remote.ui

import android.content.ClipboardManager
import android.content.Context
import android.view.inputmethod.InputMethodManager
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.proto.remote.RemoteKeyCode
import com.example.remote.feedback.FeedbackCue
import com.example.remote.protocol.RemoteControlClient
import com.example.remote.protocol.TvImeState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeyboardSearchSheet(
  imeState: TvImeState,
  onDismiss: () -> Unit,
  onLiveTextChange: (newText: String, previousText: String, mode: KeyboardInputMode) -> Unit,
  onSubmitSearch: (text: String, mode: KeyboardInputMode) -> Unit,
  onSendKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  onOpenVoiceInput: () -> Unit = {},
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val focusRequester = remember { FocusRequester() }
  val keyboardController = LocalSoftwareKeyboardController.current
  val context = LocalContext.current
  val view = LocalView.current
  var inputMode by remember { mutableStateOf(KeyboardInputMode.AUTO) }
  var query by remember { mutableStateOf(if (imeState.isImeRequested) imeState.currentText else "") }
  var lastSyncedFieldCounter by remember { mutableStateOf(imeState.fieldCounter) }

  val showSoftKeyboardNow: () -> Unit = {
    runCatching {
      focusRequester.requestFocus()
      keyboardController?.show()
      val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
      view.post {
        runCatching {
          keyboardController?.show()
          imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }
      }
    }
  }

  LaunchedEffect(imeState.fieldCounter, imeState.isImeRequested) {
    if (inputMode != KeyboardInputMode.DIRECT_KEYS && imeState.isImeRequested) {
      if (lastSyncedFieldCounter != imeState.fieldCounter || (query.isEmpty() && imeState.currentText.isNotEmpty())) {
        lastSyncedFieldCounter = imeState.fieldCounter
        query = imeState.currentText
      }
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.onSurface,
  ) {
    LaunchedEffect(Unit) {
      kotlinx.coroutines.delay(90L)
      showSoftKeyboardNow()
      kotlinx.coroutines.delay(180L)
      showSoftKeyboardNow()
    }
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .navigationBarsPadding()
          .imePadding()
          .verticalScroll(rememberScrollState())
          .padding(horizontal = 20.dp)
          .padding(bottom = 28.dp),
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
            imageVector = Icons.Rounded.Keyboard,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
          Column {
            Text(
              text = "TV Keyboard & Search",
              style = MaterialTheme.typography.headlineSmall,
            )
            val appContextLabel =
              listOf(imeState.appLabel, imeState.fieldLabel)
                .filter { it.isNotBlank() }
                .joinToString(" • ")
            val isDirectActive =
              inputMode == KeyboardInputMode.DIRECT_KEYS ||
                (inputMode == KeyboardInputMode.AUTO &&
                  (!imeState.isImeRequested ||
                    RemoteControlClient.isKeystrokePreferredApp(imeState.appPackage) ||
                    (imeState.imeCounter == 0 && imeState.fieldCounter == 0)))
            val contextText =
              when {
                inputMode == KeyboardInputMode.DIRECT_KEYS ->
                  "${appContextLabel.ifBlank { "All OTT Apps & Websites" }} • Direct Keys"
                appContextLabel.isNotBlank() && isDirectActive ->
                  "$appContextLabel • Live Keystrokes"
                appContextLabel.isNotBlank() ->
                  "$appContextLabel • IME Sync"
                else ->
                  "Works across Netflix, Prime, YouTube & TV Browsers"
              }
            Text(
              text = contextText,
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(48.dp).testTag("keyboard_close_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close Keyboard",
          )
        }
      }

      // Input Mode Selector: Auto (All Apps & Websites), Direct Keystrokes, or TV IME Sync
      Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        FilterChip(
          selected = inputMode == KeyboardInputMode.AUTO,
          onClick = { inputMode = KeyboardInputMode.AUTO },
          label = { Text("Auto (All Apps)", maxLines = 1, softWrap = false) },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
              selectedLabelColor = MaterialTheme.colorScheme.primary,
            ),
          modifier = Modifier.testTag("keyboard_mode_auto"),
        )
        FilterChip(
          selected = inputMode == KeyboardInputMode.DIRECT_KEYS,
          onClick = { inputMode = KeyboardInputMode.DIRECT_KEYS },
          label = { Text("Direct Keys", maxLines = 1, softWrap = false) },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
              selectedLabelColor = MaterialTheme.colorScheme.primary,
            ),
          modifier = Modifier.testTag("keyboard_mode_direct"),
        )
        FilterChip(
          selected = inputMode == KeyboardInputMode.IME_SYNC,
          onClick = { inputMode = KeyboardInputMode.IME_SYNC },
          label = { Text("TV IME Sync", maxLines = 1, softWrap = false) },
          colors =
            FilterChipDefaults.filterChipColors(
              selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
              selectedLabelColor = MaterialTheme.colorScheme.primary,
            ),
          modifier = Modifier.testTag("keyboard_mode_ime"),
        )
      }

      OutlinedTextField(
        value = query,
        onValueChange = { updated ->
          runCatching {
            val prev = query
            query = updated
            onLiveTextChange(updated, prev, inputMode)
          }
        },
        label = { Text("Search or Type on TV") },
        placeholder = { Text("Movies, web series, URLs, search...") },
        singleLine = true,
        trailingIcon = {
          if (query.isNotEmpty()) {
            IconButton(
              onClick = {
                runCatching {
                  val prev = query
                  query = ""
                  onLiveTextChange("", prev, inputMode)
                }
              },
              modifier = Modifier.testTag("keyboard_clear_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Clear,
                contentDescription = "Clear text",
              )
            }
          }
        },
        keyboardOptions =
          KeyboardOptions(
            keyboardType = KeyboardType.Text,
            imeAction = ImeAction.Search,
          ),
        keyboardActions =
          KeyboardActions(
            onSearch = { runCatching { onSubmitSearch(query, inputMode) } },
          ),
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            focusedLabelColor = MaterialTheme.colorScheme.primary,
            cursorColor = MaterialTheme.colorScheme.primary,
          ),
        modifier =
          Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .testTag("keyboard_search_input"),
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        OutlinedButton(
          onClick = {
            onSendKey(RemoteKeyCode.KEYCODE_SEARCH, FeedbackCue.CONFIRM_CHIME)
            showSoftKeyboardNow()
          },
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
          modifier = Modifier.weight(1.1f).height(48.dp).testTag("keyboard_open_tv_search"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text("TV Search", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        OutlinedButton(
          onClick = {
            runCatching {
              val clipboard =
                context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
              val clipText = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
              if (clipText.isNotEmpty()) {
                val prev = query
                query = clipText
                onLiveTextChange(clipText, prev, inputMode)
              }
            }
          },
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
          modifier = Modifier.weight(0.85f).height(48.dp).testTag("keyboard_paste_btn"),
        ) {
          Icon(
            imageVector = Icons.Rounded.ContentPaste,
            contentDescription = "Paste clipboard text to TV",
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text("Paste", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }

        Button(
          onClick = { runCatching { onSubmitSearch(query, inputMode) } },
          contentPadding = PaddingValues(horizontal = 8.dp, vertical = 10.dp),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
          modifier = Modifier.weight(1.05f).height(48.dp).testTag("keyboard_submit_search"),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(4.dp))
          Text(
            text = if (inputMode == KeyboardInputMode.DIRECT_KEYS) "Go" else "Search",
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      // Quick Keystroke Controls
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        KeyboardQuickActionChip(
          icon = Icons.Rounded.Mic,
          label = "Voice",
          onClick = { runCatching { onOpenVoiceInput() } },
          modifier = Modifier.weight(1f).testTag("keyboard_voice_btn"),
        )
        KeyboardQuickActionChip(
          icon = Icons.Rounded.SpaceBar,
          label = "Space",
          onClick = {
            runCatching {
              if (query.isNotEmpty()) {
                val prev = query
                query = "$query "
                onLiveTextChange(query, prev, inputMode)
              } else {
                onSendKey(RemoteKeyCode.KEYCODE_SPACE, FeedbackCue.NAV_TICK)
              }
            }
          },
          modifier = Modifier.weight(1f).testTag("keyboard_space_btn"),
        )
        KeyboardQuickActionChip(
          icon = Icons.AutoMirrored.Rounded.Backspace,
          label = "Delete",
          onClick = {
            if (query.isNotEmpty()) {
              val prev = query
              query = query.dropLast(1)
              onLiveTextChange(query, prev, inputMode)
            } else {
              onSendKey(RemoteKeyCode.KEYCODE_DEL, FeedbackCue.BACK_HOME)
            }
          },
          onHoldStart = {
            if (query.isNotEmpty()) {
              val prev = query
              query = ""
              onLiveTextChange("", prev, inputMode)
            } else {
              onKeyHoldStart(RemoteKeyCode.KEYCODE_DEL, FeedbackCue.BACK_HOME)
            }
          },
          onHoldEnd = {
            if (query.isEmpty()) {
              onKeyHoldEnd(RemoteKeyCode.KEYCODE_DEL)
            }
          },
          modifier = Modifier.weight(1f).testTag("keyboard_backspace_btn"),
        )
        KeyboardQuickActionChip(
          icon = Icons.AutoMirrored.Rounded.KeyboardReturn,
          label = "Enter",
          onClick = { onSendKey(RemoteKeyCode.KEYCODE_ENTER, FeedbackCue.CONFIRM_CHIME) },
          modifier = Modifier.weight(1f).testTag("keyboard_enter_btn"),
        )
      }
    }
  }
}

@Composable
private fun KeyboardQuickActionChip(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  label: String,
  onClick: () -> Unit,
  onHoldStart: (() -> Unit)? = null,
  onHoldEnd: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val interactionSource = remember { MutableInteractionSource() }
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = RoundedCornerShape(14.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier =
      modifier
        .height(50.dp)
        .clip(RoundedCornerShape(14.dp))
        .holdableRemoteGesture(
          interactionSource = interactionSource,
          contentDescription = label,
          onClick = onClick,
          onHoldStart = onHoldStart,
          onHoldEnd = onHoldEnd,
        ),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
      modifier = Modifier.padding(horizontal = 4.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(18.dp),
      )
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}
