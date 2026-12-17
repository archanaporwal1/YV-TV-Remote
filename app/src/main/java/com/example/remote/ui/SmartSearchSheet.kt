package com.example.remote.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayCircleOutline
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.proto.remote.RemoteKeyCode
import com.example.remote.ads.AdMobAnchoredBanner

data class QuickTvSearchTarget(
  val id: String,
  val label: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SmartSearchSheet(
  draft: String,
  isTvKeyboardOpen: Boolean,
  activeTvAppLabel: String,
  quickSearchTargets: List<QuickTvSearchTarget> =
    listOf(
      QuickTvSearchTarget("youtube", "YouTube"),
      QuickTvSearchTarget("play_store", "Play Store"),
      QuickTvSearchTarget("web_search", "TV Browser"),
    ),
  onDraftChange: (String) -> Unit,
  onPasteFromClipboard: (String) -> Unit,
  onSubmitSearch: () -> Unit,
  onSendTvSearchKey: () -> Unit,
  onGlobalSearchWithQuery: () -> Unit = onSendTvSearchKey,
  onSearchInYouTube: () -> Unit = onSubmitSearch,
  onSearchInTargetApp: (String) -> Unit = { id ->
    if (id == "youtube") onSearchInYouTube() else onGlobalSearchWithQuery()
  },
  onSendTunnelKey: (RemoteKeyCode) -> Unit = {},
  onDismiss: () -> Unit,
  showBannerAd: Boolean = true,
) {
  val context = LocalContext.current
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  val focusRequester = remember { FocusRequester() }
  val keyboardController = LocalSoftwareKeyboardController.current
  var clipboardNotice by remember { mutableStateOf<String?>(null) }

  LaunchedEffect(Unit) {
    runCatching {
      focusRequester.requestFocus()
      keyboardController?.show()
    }
  }

  fun pasteDirectlyToTv() {
    val clipText = readClipboardText(context)
    if (clipText.isNullOrBlank()) {
      clipboardNotice = "Clipboard is empty. Copy text or a link on your phone first."
    } else {
      clipboardNotice = null
      onPasteFromClipboard(clipText)
    }
  }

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
          .testTag("tv_search_sheet"),
    ) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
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
            imageVector = if (isTvKeyboardOpen) Icons.Rounded.Keyboard else Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
          Column {
            Text(
              text = "TV Keyboard & Search",
              style = MaterialTheme.typography.titleLarge,
              fontWeight = FontWeight.Bold,
            )
            Text(
              text =
                when {
                  isTvKeyboardOpen && activeTvAppLabel.isNotBlank() ->
                    "Typing live into $activeTvAppLabel on TV"
                  isTvKeyboardOpen ->
                    "Live TV keyboard active • Typing straight to TV"
                  activeTvAppLabel.isNotBlank() ->
                    "Search $activeTvAppLabel or any TV app directly"
                  else ->
                    "Type directly to TV • Works across TV apps & browser"
                },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(48.dp).testTag("search_sheet_close_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close TV Keyboard",
          )
        }
      }

      OutlinedTextField(
        value = draft,
        onValueChange = { updated ->
          clipboardNotice = null
          onDraftChange(updated)
        },
        placeholder = { Text("Type to search on TV or tap Paste…") },
        leadingIcon = {
          Icon(
            imageVector = if (isTvKeyboardOpen) Icons.Rounded.Keyboard else Icons.Rounded.Search,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
          )
        },
        trailingIcon = {
          Row(verticalAlignment = Alignment.CenterVertically) {
            if (draft.isNotEmpty()) {
              IconButton(
                onClick = {
                  clipboardNotice = null
                  onDraftChange("")
                },
                modifier = Modifier.size(48.dp).testTag("tv_search_clear_button"),
              ) {
                Icon(
                  imageVector = Icons.Rounded.Clear,
                  contentDescription = "Clear TV text",
                )
              }
            }
            IconButton(
              onClick = { pasteDirectlyToTv() },
              modifier = Modifier.size(48.dp).testTag("tv_search_paste_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.ContentPaste,
                contentDescription = "Paste directly to TV",
                tint = MaterialTheme.colorScheme.primary,
              )
            }
          }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions =
          KeyboardActions(
            onSearch = {
              if (draft.isBlank()) onSendTvSearchKey() else onSubmitSearch()
            },
          ),
        colors =
          OutlinedTextFieldDefaults.colors(
            focusedBorderColor = MaterialTheme.colorScheme.primary,
            unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
          ),
        modifier =
          Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onPreviewKeyEvent { keyEvent ->
              if (keyEvent.type == KeyEventType.KeyDown &&
                keyEvent.key == Key.Backspace &&
                draft.isEmpty()
              ) {
                onSendTunnelKey(RemoteKeyCode.KEYCODE_DEL)
                true
              } else {
                false
              }
            }
            .testTag("tv_search_input"),
      )

      if (clipboardNotice != null) {
        Text(
          text = clipboardNotice.orEmpty(),
          style = MaterialTheme.typography.labelSmall,
          color = MaterialTheme.colorScheme.error,
          modifier = Modifier.testTag("tv_search_clipboard_notice"),
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        FilledTonalButton(
          onClick = { pasteDirectlyToTv() },
          shape = RoundedCornerShape(14.dp),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("tv_search_paste_chip"),
        ) {
          Icon(
            imageVector = Icons.Rounded.ContentPaste,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Paste to TV", maxLines = 1, softWrap = false)
        }
        Button(
          onClick = {
            if (draft.isBlank()) onSendTvSearchKey() else onSubmitSearch()
          },
          shape = RoundedCornerShape(14.dp),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("tv_search_global_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text =
              when {
                draft.isNotBlank() -> "Send & Search"
                isTvKeyboardOpen -> "Submit"
                else -> "TV Search"
              },
            maxLines = 1,
            softWrap = false,
          )
        }
      }

      AnimatedVisibility(visible = draft.isNotBlank()) {
        LazyRow(
          modifier = Modifier.fillMaxWidth().testTag("tv_search_direct_targets_row"),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          item(key = "global_search") {
            OutlinedButton(
              onClick = onGlobalSearchWithQuery,
              shape = RoundedCornerShape(14.dp),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.height(48.dp).testTag("tv_search_global_launch_button"),
            ) {
              Icon(
                imageVector = Icons.Rounded.Public,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text("Global Search", maxLines = 1, softWrap = false)
            }
          }
          items(quickSearchTargets.distinctBy { it.id }, key = { it.id }) { target ->
            val tag =
              if (target.id == "youtube") "tv_search_youtube_button"
              else "tv_search_target_${target.id}"
            OutlinedButton(
              onClick = {
                if (target.id == "youtube") onSearchInYouTube() else onSearchInTargetApp(target.id)
              },
              shape = RoundedCornerShape(14.dp),
              contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
              modifier = Modifier.height(48.dp).testTag(tag),
            ) {
              Icon(
                imageVector =
                  if (target.id == "web_search") Icons.Rounded.Public
                  else Icons.Rounded.PlayCircleOutline,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
              )
              Spacer(Modifier.width(6.dp))
              Text(target.label, maxLines = 1, softWrap = false)
            }
          }
        }
      }
      }
      AdMobAnchoredBanner(visible = showBannerAd)
    }
  }
}

private fun readClipboardText(context: Context): String? {
  val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return null
  val clip = cm.primaryClip ?: return null
  if (clip.itemCount == 0) return null
  return clip.getItemAt(0)?.coerceToText(context)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
}
