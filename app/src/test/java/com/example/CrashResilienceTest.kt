package com.example

import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.remote.ads.AdMobAnchoredBanner
import com.example.remote.ads.AdMobController
import com.example.remote.ads.LocalAdMobTestPlaceholderHeight
import com.example.remote.data.AppSettings
import com.example.remote.data.RemotePreferencesStore
import com.example.remote.data.RemoteUiPreferences
import com.example.remote.data.SavedTvConnection
import com.example.remote.data.SslCredentialsDataStore
import com.example.remote.data.UserProfile
import com.example.remote.discovery.DiscoveredTv
import com.example.remote.feedback.FeedbackCue
import com.example.remote.feedback.FeedbackManager
import com.example.remote.protocol.CertificateManager
import com.example.remote.ui.ConnectionHubView
import com.example.remote.ui.RemoteUiState
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YvTvRemoteTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CrashResilienceTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun adMobBannerHandlesRapidWidthAndVisibilityRecompositionWithoutStateMutationCrash() {
    var containerWidthDp by mutableIntStateOf(360)
    var visible by mutableStateOf(true)

    composeTestRule.setContent {
      YvTvRemoteTheme {
        CompositionLocalProvider(LocalAdMobTestPlaceholderHeight provides 56.dp) {
          Column(modifier = Modifier.fillMaxSize()) {
            Box(modifier = Modifier.width(containerWidthDp.dp)) {
              AdMobAnchoredBanner(visible = visible)
            }
          }
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()

    // Simulate transient 0dp/narrow IME animation pass, tablet expansion, hide, and re-show
    containerWidthDp = 120
    composeTestRule.waitForIdle()
    containerWidthDp = 700
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    visible = false
    composeTestRule.waitForIdle()
    visible = true
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
  }

  @Test
  fun connectionHubHandlesDuplicateProfileSavedTvAndDiscoveredTvKeysGracefully() {
    val duplicateProfile = UserProfile(id = "prof_dup", name = "Living Room")
    val duplicateSaved =
      SavedTvConnection(
        id = "tv_dup",
        profileId = "prof_dup",
        customName = "OLED TV",
        deviceName = "OLED TV",
        ipAddress = "192.168.1.55",
      )
    val duplicateDiscovered =
      DiscoveredTv(
        serviceName = "AndroidTV",
        displayName = "Bedroom TV",
        ipAddress = "192.168.1.88",
        port = 6466,
      )

    composeTestRule.setContent {
      YvTvRemoteTheme {
        ConnectionHubView(
          uiState =
            RemoteUiState(
              profiles = listOf(duplicateProfile, duplicateProfile),
              activeProfileId = "prof_dup",
              savedConnections = listOf(duplicateSaved, duplicateSaved),
              discoveredTvs = listOf(duplicateDiscovered, duplicateDiscovered),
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
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("hub_list").assertIsDisplayed()
    composeTestRule.onNodeWithTag("profile_chip_prof_dup").assertIsDisplayed()
  }

  @Test
  fun feedbackManagerConcurrentTriggerAndReleaseDoesNotThrow() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = FeedbackManager(app)
    val settings = AppSettings(hapticsEnabled = true, soundEnabled = true, soundVolume = 0.8f)

    val jobs =
      (0 until 12).map { idx ->
        async(Dispatchers.Default) {
          repeat(10) { step ->
            manager.trigger(
              FeedbackCue.entries[(idx + step) % FeedbackCue.entries.size],
              settings,
            )
          }
        }
      }
    manager.release()
    // Repeated release must stay idempotent
    manager.release()
    jobs.awaitAll()
    manager.trigger(FeedbackCue.CONFIRM_CHIME, settings)
  }

  @Test
  fun sslCredentialsStoreAndCertificateManagerRecoverSafelyFromEmptyOrUnknownHost() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val store = SslCredentialsDataStore(app)
    store.clearAll()

    val certs = CertificateManager(app, store)
    assertFalse(certs.hasStoredCredentialForHostAsync("192.168.1.240"))
    assertFalse(certs.hasStoredCredentialForHostAsync(""))
    assertEquals(emptyList<Any>(), store.pairedCredentialsFlow.first())
  }

  @Test
  fun adMobControllerIgnoresFinishingActivityAndRepeatedInitGracefully() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).create()
    val activity = controller.get()

    activity.finish()
    AdMobController.initialize(activity)
    assertFalse(AdMobController.maybeShowOnNaturalTransition(activity))
    controller.destroy()
  }

  @Test
  fun mainActivityColdStartsCleanlyInLightAndDarkThemesAndMalformedShareIntent() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val prefsStore = RemotePreferencesStore(app)
    prefsStore.saveUiPreferences(RemoteUiPreferences(themeMode = AppThemeMode.LIGHT))

    val lightIntent =
      Intent(app, MainActivity::class.java).apply {
        action = Intent.ACTION_SEND
        type = "text/plain"
      }
    val lightController = Robolectric.buildActivity(MainActivity::class.java, lightIntent).setup()
    assertFalse(lightController.get().isFinishing)
    lightController.pause().stop().destroy()

    prefsStore.saveUiPreferences(RemoteUiPreferences(themeMode = AppThemeMode.DARK))
    val darkController = Robolectric.buildActivity(MainActivity::class.java).setup()
    assertFalse(darkController.get().isFinishing)
    darkController.pause().stop().destroy()
  }
}
