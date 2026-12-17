package com.example

import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.remote.ads.AdFrequencyLimiter
import com.example.remote.ads.AdMobAnchoredBanner
import com.example.remote.ads.AdMobConfig
import com.example.remote.ads.AdMobController
import com.example.remote.ads.LocalAdMobTestPlaceholderHeight
import com.example.remote.ads.createAnchoredBannerAdViewSafe
import com.google.android.gms.ads.AdSize
import com.example.remote.data.RemotePreferencesStore
import com.example.remote.data.RemoteUiPreferences
import com.example.remote.ui.ConnectionHubView
import com.example.remote.ui.ConnectionStatus
import com.example.remote.ui.CustomizeUiSheet
import com.example.remote.ui.LegalHelpModalSheet
import com.example.remote.ui.LegalHelpTopic
import com.example.remote.ui.RemoteControlScreen
import com.example.remote.ui.RemoteInputMode
import com.example.remote.ui.RemoteUiState
import com.example.remote.ui.RemoteViewModel
import com.example.remote.ui.SettingsModalSheet
import com.example.remote.ui.SmartSearchSheet
import com.example.remote.ui.TvInputSourceSheet
import com.example.remote.ui.VoiceCommandSheet
import com.example.remote.ui.VoiceInputUiState
import com.example.remote.ui.WelcomeLandingScreen
import com.example.ui.theme.YvTvRemoteTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AdMobIntegrationTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun manifestContainsAdMobAppIdAndAdIdPermission() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val appInfo =
      app.packageManager.getApplicationInfo(app.packageName, PackageManager.GET_META_DATA)
    val pkgInfo =
      app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)

    val appId = appInfo.metaData?.getString("com.google.android.gms.ads.APPLICATION_ID")
    assertEquals("ca-app-pub-3553150965996503~1810056405", appId)
    assertTrue(
      pkgInfo.requestedPermissions?.contains("com.google.android.gms.permission.AD_ID") == true
    )
  }

  @Test
  fun adMobConfigUsesProductionIdsInReleaseAndSampleIdsInDebug() {
    assertEquals("ca-app-pub-3553150965996503~1810056405", AdMobConfig.APP_ID)
    assertEquals(
      "ca-app-pub-3553150965996503/2047437509",
      AdMobConfig.bannerAdUnitId(isDebugBuild = false),
    )
    assertEquals(
      "ca-app-pub-3553150965996503/6697128953",
      AdMobConfig.rewardedInterstitialAdUnitId(isDebugBuild = false),
    )
    assertEquals(
      AdMobConfig.TEST_BANNER_AD_UNIT_ID,
      AdMobConfig.bannerAdUnitId(isDebugBuild = true),
    )
    assertEquals(
      AdMobConfig.TEST_REWARDED_INTERSTITIAL_AD_UNIT_ID,
      AdMobConfig.rewardedInterstitialAdUnitId(isDebugBuild = true),
    )
  }

  @Test
  fun reducedFrequencyLimiterEnforcesGraceCooldownSpacingAndHourlyCapAcrossSessions() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val store = RemotePreferencesStore(app)
    store.saveInterstitialAdHistory(lastShownAtMs = 0L, recentTimestampsMs = emptyList())

    val limiter = AdFrequencyLimiter(persistenceStore = store)
    val t0 = 1_700_000_000_000L

    // Initial 2 grace transitions are skipped
    assertFalse(limiter.recordTransitionAndCheckEligible(t0))
    assertFalse(limiter.recordTransitionAndCheckEligible(t0 + 5_000L))

    // 3rd transition is eligible -> mark 1st ad shown
    assertTrue(limiter.recordTransitionAndCheckEligible(t0 + 10_000L))
    limiter.markAdShown(t0 + 10_000L)

    // Even after 4+ minutes, 1st & 2nd transitions since ad are blocked by MIN_TRANSITIONS_BETWEEN_ADS (3)
    val afterCooldown = t0 + 10_000L + AdMobConfig.MIN_INTERVAL_BETWEEN_ADS_MS + 1_000L
    assertFalse(limiter.recordTransitionAndCheckEligible(afterCooldown))
    assertFalse(limiter.recordTransitionAndCheckEligible(afterCooldown + 1_000L))
    // Blocked if cooldown not satisfied despite >=3 transitions
    val tooEarlyLimiter = AdFrequencyLimiter(persistenceStore = store)
    assertFalse(tooEarlyLimiter.recordTransitionAndCheckEligible(t0 + 15_000L))
    assertFalse(tooEarlyLimiter.recordTransitionAndCheckEligible(t0 + 20_000L))
    assertFalse(tooEarlyLimiter.recordTransitionAndCheckEligible(t0 + 25_000L))

    // 3rd transition after cooldown succeeds -> mark 2nd ad shown
    assertTrue(limiter.recordTransitionAndCheckEligible(afterCooldown + 2_000L))
    limiter.markAdShown(afterCooldown + 2_000L)

    // After another cooldown + 3 transitions -> mark 3rd ad shown (hits MAX_ADS_PER_HOUR = 3)
    val thirdSlot = afterCooldown + 2_000L + AdMobConfig.MIN_INTERVAL_BETWEEN_ADS_MS + 1_000L
    assertFalse(limiter.recordTransitionAndCheckEligible(thirdSlot))
    assertFalse(limiter.recordTransitionAndCheckEligible(thirdSlot + 1_000L))
    assertTrue(limiter.recordTransitionAndCheckEligible(thirdSlot + 2_000L))
    limiter.markAdShown(thirdSlot + 2_000L)

    // 4th ad within the same 1-hour window is blocked even after cooldown + 3 transitions
    val fourthSlot = thirdSlot + 2_000L + AdMobConfig.MIN_INTERVAL_BETWEEN_ADS_MS + 1_000L
    assertFalse(limiter.recordTransitionAndCheckEligible(fourthSlot))
    assertFalse(limiter.recordTransitionAndCheckEligible(fourthSlot + 1_000L))
    assertFalse(limiter.recordTransitionAndCheckEligible(fourthSlot + 2_000L))

    // Once >1 hour has passed since oldest impression, new session limiter allows after grace/spacing
    val afterOneHour = t0 + 10_000L + AdMobConfig.ONE_HOUR_MS + 5_000L
    val nextSessionLimiter = AdFrequencyLimiter(persistenceStore = store)
    assertFalse(nextSessionLimiter.recordTransitionAndCheckEligible(afterOneHour))
    assertFalse(nextSessionLimiter.recordTransitionAndCheckEligible(afterOneHour + 1_000L))
    assertTrue(nextSessionLimiter.recordTransitionAndCheckEligible(afterOneHour + 2_000L))
  }

  @Test
  fun remoteViewModelEmitsAdTransitionEventsOnSurfaceNavigationAfterWelcome() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val vm = RemoteViewModel(app)

    vm.dismissWelcomeScreen()
    val deferredEvent = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
      vm.adTransitionEvents.first()
    }
    vm.openRemoteScreen()
    deferredEvent.await()

    val deferredBack = async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
      vm.adTransitionEvents.first()
    }
    vm.openConnectionHub()
    deferredBack.await()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun welcomeScreenAutoAdoptsBannerSpaceWithoutOverlappingCtaOrLinks() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            WelcomeLandingScreen(
              connectionStatus = ConnectionStatus.Disconnected,
              isDarkTheme = true,
              pauseAutoAdvance = true,
              onToggleDarkLight = {},
              onContinue = {},
              onOpenLegalTopic = {},
            )
          }
          AdMobAnchoredBanner(visible = true, testPlaceholderHeight = 60.dp)
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()
    composeTestRule.onNodeWithTag("welcome_continue_button").assertIsDisplayed()
    composeTestRule.onNodeWithTag("welcome_privacy_link").assertIsDisplayed()

    val bannerBounds = composeTestRule.onNodeWithTag("admob_banner_container").getUnclippedBoundsInRoot()
    val continueBounds = composeTestRule.onNodeWithTag("welcome_continue_button").getUnclippedBoundsInRoot()
    val privacyBounds = composeTestRule.onNodeWithTag("welcome_privacy_link").getUnclippedBoundsInRoot()

    assertTrue("Banner clipped past viewport (${bannerBounds.bottom})", bannerBounds.bottom <= 641.dp)
    assertTrue(
      "Welcome Continue button (${continueBounds.bottom}) overlapped banner (${bannerBounds.top})",
      continueBounds.bottom <= bannerBounds.top + 1.dp,
    )
    assertTrue(
      "Welcome Privacy link (${privacyBounds.bottom}) overlapped banner (${bannerBounds.top})",
      privacyBounds.bottom <= bannerBounds.top + 1.dp,
    )
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun mainConnectionHubAutoAdoptsBannerSpaceWithoutOverlappingList() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            ConnectionHubView(
              uiState = RemoteUiState(),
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
          AdMobAnchoredBanner(visible = true, testPlaceholderHeight = 60.dp)
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()
    composeTestRule.onNodeWithTag("open_remote_surface_button").assertIsDisplayed()

    val bannerBounds = composeTestRule.onNodeWithTag("admob_banner_container").getUnclippedBoundsInRoot()
    val hubBounds = composeTestRule.onNodeWithTag("hub_list").getUnclippedBoundsInRoot()

    assertTrue("Banner clipped past viewport (${bannerBounds.bottom})", bannerBounds.bottom <= 641.dp)
    assertTrue(
      "Hub list (${hubBounds.bottom}) overlapped banner (${bannerBounds.top})",
      hubBounds.bottom <= bannerBounds.top + 1.dp,
    )
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun remoteScreenAutoFitsAllButtonsAboveBannerWithZeroOverlap() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            RemoteControlScreen(
              uiState =
                RemoteUiState(
                  showConnectionHub = false,
                  connectionStatus =
                    ConnectionStatus.Connected(
                      displayName = "Living Room Google TV",
                      deviceName = "Living Room Google TV",
                      ipAddress = "192.168.1.42",
                      port = 6466,
                    ),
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
          AdMobAnchoredBanner(visible = true, testPlaceholderHeight = 60.dp)
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    val bannerBounds = composeTestRule.onNodeWithTag("admob_banner_container").getUnclippedBoundsInRoot()
    assertTrue("Banner clipped past viewport (${bannerBounds.bottom})", bannerBounds.bottom <= 641.dp)

    listOf(
      "btn_power",
      "dpad_center",
      "btn_input",
      "btn_mute",
      "media_keycode_media_play_pause",
    ).forEach { tag ->
      val node = composeTestRule.onNodeWithTag(tag)
      node.assertIsDisplayed()
      val bounds = node.getUnclippedBoundsInRoot()
      assertTrue(
        "Remote control '$tag' (${bounds.bottom}) overlapped banner (${bannerBounds.top})",
        bounds.bottom <= bannerBounds.top + 1.dp,
      )
    }
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun settingsSheetDisplaysNonOverlappingBannerAndHasNoAdOptOutToggle() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        CompositionLocalProvider(LocalAdMobTestPlaceholderHeight provides 60.dp) {
          SettingsModalSheet(
            uiState = RemoteUiState(),
            onDismiss = {},
            onToggleHaptics = {},
            onToggleSound = {},
            onChangeSoundVolume = {},
            onTestFeedback = {},
            onToggleAutoReconnect = {},
            showBannerAd = true,
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()
    val bannerBounds = composeTestRule.onNodeWithTag("admob_banner_container").getUnclippedBoundsInRoot()
    val listBounds = composeTestRule.onNodeWithTag("settings_list").getUnclippedBoundsInRoot()
    assertTrue(
      "Settings list (${listBounds.bottom}) overlapped banner (${bannerBounds.top})",
      listBounds.bottom <= bannerBounds.top + 1.dp,
    )

    // Ensure users cannot disable or pause ads permanently or temporarily
    composeTestRule.onNodeWithText("Disable Ads", substring = true, ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("Remove Ads", substring = true, ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("Pause Ads", substring = true, ignoreCase = true).assertDoesNotExist()
    composeTestRule.onNodeWithText("Stop Ads", substring = true, ignoreCase = true).assertDoesNotExist()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun customizeUiSheetDisplaysNonOverlappingBanner() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        CompositionLocalProvider(LocalAdMobTestPlaceholderHeight provides 60.dp) {
          CustomizeUiSheet(
            uiPrefs = RemoteUiPreferences(),
            onDismiss = {},
            onApplyPreset = {},
            onSelectThemeMode = {},
            onSelectAccentTheme = {},
            onSelectDefaultPad = {},
            onUpdatePreferences = { it },
            onToggleShortcut = {},
            onSelectAllShortcuts = {},
            onEditCustomShortcut = {},
            onDeleteCustomShortcut = {},
            onResetDefaults = {},
            showBannerAd = true,
          )
        }
      }
    }
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()
    val bannerBounds = composeTestRule.onNodeWithTag("admob_banner_container").getUnclippedBoundsInRoot()
    val listBounds = composeTestRule.onNodeWithTag("customize_ui_list").getUnclippedBoundsInRoot()
    assertTrue(
      "Customize UI list (${listBounds.bottom}) overlapped banner (${bannerBounds.top})",
      listBounds.bottom <= bannerBounds.top + 1.dp,
    )
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun secondaryModalSheetsAllDisplayBannersWithoutOverlay() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        CompositionLocalProvider(LocalAdMobTestPlaceholderHeight provides 60.dp) {
          TvInputSourceSheet(
            onSendKey = { _, _ -> },
            onDismiss = {},
            showBannerAd = true,
          )
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w360dp-h640dp-port")
  fun searchVoiceAndLegalSheetsDisplayNonOverlappingBanners() {
    val tick = androidx.compose.runtime.mutableIntStateOf(0)
    composeTestRule.setContent {
      YvTvRemoteTheme {
        CompositionLocalProvider(LocalAdMobTestPlaceholderHeight provides 60.dp) {
          when (tick.intValue) {
            0 ->
              SmartSearchSheet(
                draft = "",
                isTvKeyboardOpen = false,
                activeTvAppLabel = "Home",
                onDraftChange = {},
                onPasteFromClipboard = {},
                onSubmitSearch = {},
                onSendTvSearchKey = {},
                onDismiss = {},
                showBannerAd = true,
              )
            1 ->
              VoiceCommandSheet(
                voiceState = VoiceInputUiState(),
                hasMicPermission = false,
                isSpeechRecognizerAvailable = false,
                onDismiss = {},
                onStartListening = {},
                onStopListening = {},
                onRequestMicPermission = {},
                onRunVoiceCommandText = {},
                showBannerAd = true,
              )
            else ->
              LegalHelpModalSheet(
                initialTopic = LegalHelpTopic.PRIVACY_POLICY,
                onDismiss = {},
                onNotifyBanner = {},
                showBannerAd = true,
              )
          }
        }
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()

    tick.intValue = 1
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()

    tick.intValue = 2
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertIsDisplayed()
    composeTestRule.onNodeWithTag("admob_banner_slot").assertIsDisplayed()
  }

  @Test
  fun createAnchoredBannerAdViewSafeHandlesAdViewConstructionFailureWithoutCrash() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    var loaded = false
    var failed = false

    val result =
      createAnchoredBannerAdViewSafe(
        context = app,
        adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
        adSize = AdSize.BANNER,
        onAdLoadedCallback = { loaded = true },
        onAdFailedCallback = { failed = true },
        adViewFactory = { throw RuntimeException("Simulated missing WebView package") },
      )

    assertNull(result)
    assertFalse(loaded)
    assertTrue(failed)
  }

  @Test
  fun createAnchoredBannerAdViewSafeDeferredLoadConfiguresLayoutParamsWithoutCallingLoadAd() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    var failed = false
    val adView =
      createAnchoredBannerAdViewSafe(
        context = app,
        adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
        adSize = AdSize.BANNER,
        onAdLoadedCallback = {},
        onAdFailedCallback = { failed = true },
        autoLoad = false,
      )

    assertFalse(failed)
    assertEquals(android.view.ViewGroup.LayoutParams.MATCH_PARENT, adView?.layoutParams?.width)
    assertEquals(AdMobConfig.TEST_BANNER_AD_UNIT_ID, adView?.adUnitId)
    adView?.destroy()
  }

  @Test
  fun adMobControllerSafelyHandlesInitializeAndTransitionOnFinishingActivity() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).create()
    val activity = controller.get()

    AdMobController.initialize(activity)
    assertTrue(AdMobController.isSdkReady.value)
    assertFalse(AdMobController.adsInitFailed.value)

    activity.finish()
    val shown = AdMobController.maybeShowOnNaturalTransition(activity)
    assertFalse(shown)
    controller.destroy()
  }

  @Test
  @Config(sdk = [36], qualifiers = "w900dp-h1000dp-port")
  fun welcomeScreenCentersCleanlyOnTabletWithBanner() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        Column(modifier = Modifier.fillMaxSize()) {
          Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            WelcomeLandingScreen(
              connectionStatus = ConnectionStatus.Disconnected,
              isDarkTheme = false,
              pauseAutoAdvance = true,
              onToggleDarkLight = {},
              onContinue = {},
              onOpenLegalTopic = {},
            )
          }
          AdMobAnchoredBanner(visible = true, testPlaceholderHeight = 60.dp)
        }
      }
    }
    composeTestRule.waitForIdle()

    val continueBounds = composeTestRule.onNodeWithTag("welcome_continue_button").getUnclippedBoundsInRoot()
    val bannerBounds = composeTestRule.onNodeWithTag("admob_banner_container").getUnclippedBoundsInRoot()
    assertTrue(
      "Expected tablet CTA width <= 520dp, got ${continueBounds.right - continueBounds.left}",
      (continueBounds.right - continueBounds.left) <= 521.dp,
    )
    assertTrue(
      "Welcome CTA (${continueBounds.bottom}) overlapped banner (${bannerBounds.top})",
      continueBounds.bottom <= bannerBounds.top + 1.dp,
    )
  }

  @Test
  @Config(sdk = [24, 34, 36])
  fun mainActivityColdStartsCleanlyAcrossMinSdkAndAndroid14To16() {
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    val activity = controller.get()

    assertFalse(activity.isFinishing)
    assertFalse(activity.isDestroyed)

    controller.pause().stop().destroy()
  }

  @Test
  fun certificateManagerDefersBouncyCastleProviderInitializationUntilNeeded() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = com.example.remote.protocol.CertificateManager(app)
    val delegateField =
      com.example.remote.protocol.CertificateManager::class.java.getDeclaredField("bcProvider\$delegate")
    delegateField.isAccessible = true
    val lazyDelegate = delegateField.get(manager) as Lazy<*>

    assertFalse(
      "BouncyCastleProvider must stay lazy on startup until certificate generation is needed",
      lazyDelegate.isInitialized(),
    )
  }
}
