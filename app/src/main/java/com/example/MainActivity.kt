package com.example

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.remote.ads.AdMobController
import com.example.remote.ui.RemoteViewModel
import com.example.remote.ui.YvTvRemoteApp
import com.example.ui.theme.YvTvRemoteTheme
import com.example.ui.theme.isThemeDark
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
  private val remoteViewModel: RemoteViewModel by viewModels()

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    dispatchShareIntentIfPresent(intent)
    setContent {
      val initialThemeSelection =
        remember(remoteViewModel) {
          val prefs = remoteViewModel.uiState.value.uiPreferences
          prefs.themeMode to prefs.accentTheme
        }
      val themeSelectionFlow =
        remember(remoteViewModel) {
          remoteViewModel.uiState
            .map { it.uiPreferences.themeMode to it.uiPreferences.accentTheme }
            .distinctUntilChanged()
        }
      val themeSelection by
        themeSelectionFlow.collectAsStateWithLifecycle(initialValue = initialThemeSelection)
      val (themeMode, accentTheme) = themeSelection
      val useDark = isThemeDark(themeMode)

      LaunchedEffect(useDark) {
        val barStyle =
          if (useDark) {
            SystemBarStyle.dark(AndroidColor.TRANSPARENT)
          } else {
            SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
          }
        enableEdgeToEdge(
          statusBarStyle = barStyle,
          navigationBarStyle = barStyle,
        )
      }

      YvTvRemoteTheme(
        themeMode = themeMode,
        accentTheme = accentTheme,
      ) {
        YvTvRemoteApp(viewModel = remoteViewModel)
      }
    }
    window?.decorView?.post {
      if (!isFinishing && !isDestroyed) {
        runCatching { AdMobController.initialize(this@MainActivity) }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    dispatchShareIntentIfPresent(intent)
  }

  override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
    when (keyCode) {
      KeyEvent.KEYCODE_VOLUME_UP -> {
        if (remoteViewModel.handleHardwareVolumeKey(isVolumeUp = true)) return true
      }
      KeyEvent.KEYCODE_VOLUME_DOWN -> {
        if (remoteViewModel.handleHardwareVolumeKey(isVolumeUp = false)) return true
      }
    }
    return super.onKeyDown(keyCode, event)
  }

  private fun dispatchShareIntentIfPresent(intent: Intent?) {
    if (intent?.action != Intent.ACTION_SEND) return
    val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
    if (sharedText.isNotEmpty()) {
      remoteViewModel.handleIncomingShareText(sharedText)
      intent.removeExtra(Intent.EXTRA_TEXT)
    }
  }
}
