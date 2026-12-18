package com.example

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.remote.ads.AdMobAnchoredBanner
import com.example.remote.ads.AdMobConfig
import com.example.remote.ads.AdMobController
import com.example.remote.ads.LocalAdMobTestPlaceholderHeight
import com.example.remote.ads.computeAnchoredBannerLayoutMetrics
import com.example.remote.ads.createAnchoredBannerAdViewSafe
import com.example.remote.ads.destroyBannerAdViewSafely
import com.example.remote.ads.postBannerSlotStateUpdate
import com.example.remote.data.AppSettings
import com.example.remote.data.PairedTvSslCredential
import com.example.remote.data.RemotePreferencesStore
import com.example.remote.data.RemoteUiPreferences
import com.example.remote.data.SavedTvConnection
import com.example.remote.data.SslCredentialsDataStore
import com.example.remote.data.UserProfile
import com.example.remote.discovery.DiscoveredTv
import com.example.remote.discovery.TvDiscoveryManager
import com.example.remote.feedback.FeedbackCue
import com.example.remote.feedback.FeedbackManager
import com.example.remote.protocol.CertificateManager
import com.example.remote.ui.ConnectionHubView
import com.example.remote.ui.RemoteUiState
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YvTvRemoteTheme
import com.google.android.gms.ads.AdSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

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

  @Test
  fun adMobBannerLayoutMetricsClampUnboundedZeroAndTightConstraintsSafely() {
    val unbounded =
      computeAnchoredBannerLayoutMetrics(
        constraints = Constraints(minWidth = 0, maxWidth = Constraints.Infinity, minHeight = 0, maxHeight = Constraints.Infinity),
        requestedWidthPx = 960,
        requestedHeightPx = 150,
        verticalPadPx = 6,
        showExpandedBanner = true,
      )
    assertEquals(960, unbounded.layoutWidthPx)
    assertEquals(960, unbounded.targetWidthPx)
    assertEquals(150, unbounded.targetHeightPx)
    assertEquals(162, unbounded.visibleHeightPx)

    val zeroBounded =
      computeAnchoredBannerLayoutMetrics(
        constraints = Constraints(minWidth = 0, maxWidth = 0, minHeight = 0, maxHeight = 0),
        requestedWidthPx = 960,
        requestedHeightPx = 150,
        verticalPadPx = 6,
        showExpandedBanner = true,
      )
    assertEquals(1, zeroBounded.layoutWidthPx)
    assertEquals(1, zeroBounded.targetWidthPx)
    assertEquals(1, zeroBounded.targetHeightPx)
    assertEquals(0, zeroBounded.visibleHeightPx)

    val wideMin =
      computeAnchoredBannerLayoutMetrics(
        constraints = Constraints(minWidth = 800, maxWidth = 1000, minHeight = 0, maxHeight = 300),
        requestedWidthPx = 640,
        requestedHeightPx = 120,
        verticalPadPx = 6,
        showExpandedBanner = false,
      )
    assertEquals(1000, wideMin.layoutWidthPx)
    assertEquals(640, wideMin.targetWidthPx)
    assertEquals(0, wideMin.visibleHeightPx)
    assertEquals(180, wideMin.placeX)
  }

  @Test
  fun adMobBannerHandlesUnboundedHorizontalScrollParentWithoutCrash() {
    composeTestRule.setContent {
      YvTvRemoteTheme {
        CompositionLocalProvider(LocalAdMobTestPlaceholderHeight provides 50.dp) {
          Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
            AdMobAnchoredBanner(visible = true)
          }
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("admob_banner_container").assertExists()
  }

  @Test
  fun destroyBannerAdViewSafelyDetachesWithoutStrippingChildrenAndDeduplicatesDestroy() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val adView =
      createAnchoredBannerAdViewSafe(
        context = app,
        adUnitId = AdMobConfig.TEST_BANNER_AD_UNIT_ID,
        adSize = AdSize.BANNER,
        onAdLoadedCallback = {},
        onAdFailedCallback = {},
        autoLoad = false,
      )!!
    val parent = FrameLayout(app)
    val dummyInternalChild = View(app)
    adView.addView(dummyInternalChild)
    parent.addView(adView)
    val destroyedFlag = AtomicBoolean(false)

    destroyBannerAdViewSafely(adView = adView, destroyedFlag = destroyedFlag)
    // Parent detachment is immediate, internal child views are preserved before destroy() runs.
    assertNull(adView.parent)
    assertEquals(1, adView.childCount)
    assertFalse(destroyedFlag.get())

    // Repeated disposal calls before looper drains still result in only a single deferred destroy.
    destroyBannerAdViewSafely(adView = adView, destroyedFlag = destroyedFlag)
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    assertTrue(destroyedFlag.get())
  }

  @Test
  fun postBannerSlotStateUpdateMarshalsBackgroundCallbacksToMainThread() {
    val latch = CountDownLatch(1)
    val executedOnMain = AtomicBoolean(false)
    val calls = AtomicInteger(0)

    Thread {
      postBannerSlotStateUpdate {
        executedOnMain.set(Looper.myLooper() == Looper.getMainLooper())
        calls.incrementAndGet()
        latch.countDown()
      }
    }.start()

    Thread.sleep(50)
    Shadows.shadowOf(Looper.getMainLooper()).idle()
    assertTrue(latch.await(2, TimeUnit.SECONDS))
    assertTrue(executedOnMain.get())
    assertEquals(1, calls.get())
  }

  @Test
  fun tvDiscoveryManagerConcurrentStartAndStopScanDoesNotThrowOrDeadlock() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val manager = TvDiscoveryManager(app)
    val jobs =
      (0 until 10).map { idx ->
        async(Dispatchers.Default) {
          repeat(8) {
            if (idx % 2 == 0) manager.startScan() else manager.stopScan()
          }
        }
      }
    jobs.awaitAll()
    manager.stopScan()
    assertFalse(manager.isScanning.value)
  }

  @Test
  fun sslCredentialsDataStoreOffloadsFlowReadsAndRoundTripsEncryptedRecord() = runTest {
    val app = ApplicationProvider.getApplicationContext<Application>()
    val store = SslCredentialsDataStore(app)
    store.clearAll()

    val sample =
      PairedTvSslCredential(
        tvKey = "living-room-tv",
        ipAddress = "192.168.1.77",
        controlPort = 6466,
        serverName = "Living Room TV",
        serverCertFingerprintSha256 = "AA:BB:CC:DD",
        clientDeviceTag = "phone-1",
        clientCertFingerprintSha256 = "11:22:33:44",
        pairingTokenHash = "tok",
        pkcs12Bytes = byteArrayOf(1, 2, 3, 4),
        pairedAtMs = 1_000L,
        lastConnectedAtMs = 2_000L,
      )
    store.savePairedCredential(sample)

    val loaded = store.pairedCredentialsFlow.first()
    assertEquals(1, loaded.size)
    assertEquals("192.168.1.77", loaded.first().ipAddress)
    assertEquals("AABBCCDD", loaded.first().serverCertFingerprintSha256)
    assertEquals(loaded, store.getAllPairedCredentials())
    store.clearAll()
  }

  @Test
  fun sslCredentialRecoveryRegeneratesBrokenKeystoreOnceBeforeLocalFallback() {
    val payload = "sensitive-pairing-secret".toByteArray(Charsets.UTF_8)

    // 1) Healthy keystore succeeds on primary attempt without alias reset
    var resets1 = 0
    val okPrimary =
      SslCredentialsDataStore.encryptPayloadWithRecovery(
        plaintextBytes = payload,
        encryptWithKeystore = { "ks-ok" },
        resetKeystoreAlias = { resets1 += 1 },
        encryptWithFallback = { "fallback-unused" },
      )
    assertEquals("ks-ok", okPrimary)
    assertEquals(0, resets1)

    // 2) Invalidated keystore throws on first attempt, recovers after alias reset
    var attempts2 = 0
    var resets2 = 0
    val recoveredAfterReset =
      SslCredentialsDataStore.encryptPayloadWithRecovery(
        plaintextBytes = payload,
        encryptWithKeystore = {
          attempts2 += 1
          if (attempts2 == 1) throw RuntimeException("KeyPermanentlyInvalidatedException")
          "ks-regenerated"
        },
        resetKeystoreAlias = { resets2 += 1 },
        encryptWithFallback = { "fallback-unused" },
      )
    assertEquals("ks-regenerated", recoveredAfterReset)
    assertEquals(2, attempts2)
    assertEquals(1, resets2)

    // 3) Permanently broken hardware TEE falls back to local key without crashing
    var resets3 = 0
    val fallbackResult =
      SslCredentialsDataStore.encryptPayloadWithRecovery(
        plaintextBytes = payload,
        encryptWithKeystore = { throw SecurityException("Broken OEM Keystore TEE") },
        resetKeystoreAlias = { resets3 += 1 },
        encryptWithFallback = { "fallback-ok" },
      )
    assertEquals("fallback-ok", fallbackResult)
    assertEquals(2, resets3)
  }

  @Test
  fun adMobAnchoredBannerAdaptsNarrowWidthsBelow320dpWithoutOverflow() {
    assertEquals(240, com.example.remote.ads.resolveAnchoredBannerAdWidthDp(240.dp))
    assertEquals(320, com.example.remote.ads.resolveAnchoredBannerAdWidthDp(320.dp))
    assertEquals(412, com.example.remote.ads.resolveAnchoredBannerAdWidthDp(412.dp))
    assertEquals(728, com.example.remote.ads.resolveAnchoredBannerAdWidthDp(960.dp))
    assertEquals(320, com.example.remote.ads.resolveAnchoredBannerAdWidthDp(120.dp))

    val narrowSize = com.example.remote.ads.resolveFallbackAnchoredBannerAdSize(240)
    assertEquals(240, narrowSize.width)
    assertEquals(50, narrowSize.height)

    val standardSize = com.example.remote.ads.resolveFallbackAnchoredBannerAdSize(360)
    assertEquals(AdSize.BANNER, standardSize)
  }

  @Test
  fun wifiNetworkBinderFindsLanMulticastInterfacesSafely() {
    val app = ApplicationProvider.getApplicationContext<Application>()
    // Must never throw on dual-interface, VPN, or offline devices
    com.example.remote.protocol.WifiNetworkBinder.findActiveWifiNetworkInterface(app)
    val interfaces = com.example.remote.protocol.WifiNetworkBinder.findMulticastLanInterfaces()
    assertTrue(interfaces.all { !it.isLoopback })
  }
}
