package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.remote.data.AppSettings
import com.example.remote.data.RemotePreferencesStore
import com.example.remote.data.UserProfile
import com.example.remote.protocol.CertificateManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("Smart TV Remote", appName)
    assertEquals(
      com.example.ui.theme.AppThemeMode.LIGHT,
      RemotePreferencesStore(context).loadUiPreferences().themeMode,
    )
  }

  @Test
  fun `preferences store manages profiles saved tvs and feedback settings`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = RemotePreferencesStore(context)

    val profiles = store.loadProfiles()
    assertTrue(profiles.isNotEmpty())

    val bedroom = UserProfile(id = "prof_bedroom", name = "Bedroom")
    store.saveProfiles(profiles + bedroom)
    store.setActiveProfileId(bedroom.id)
    assertEquals("prof_bedroom", store.getActiveProfileId())

    val saved =
      store.upsertConnection(
        profileId = bedroom.id,
        customName = "Bedroom OLED",
        deviceName = "BRAVIA XR",
        ipAddress = "192.168.1.55",
        port = 6466,
      )
    assertEquals("Bedroom OLED", saved.customName)
    assertEquals(1, store.loadSavedConnections().size)

    val updatedSettings =
      AppSettings(
        hapticsEnabled = false,
        soundEnabled = true,
        soundVolume = 0.45f,
        autoReconnectEnabled = false,
      )
    store.saveSettings(updatedSettings)
    val loadedSettings = store.loadSettings()
    assertEquals(false, loadedSettings.hapticsEnabled)
    assertEquals(true, loadedSettings.soundEnabled)
    assertEquals(0.45f, loadedSettings.soundVolume, 0.01f)
    assertEquals(false, loadedSettings.autoReconnectEnabled)
  }

  @Test
  fun `certificate manager creates and persists 2048 bit RSA identity`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val firstManager = CertificateManager(context)
    val firstTls = firstManager.createTlsSessionContext()
    assertNotNull(firstTls.sslContext)
    assertTrue(firstTls.keyManagers.isNotEmpty())
    assertTrue(firstManager.keystoreFile.exists())
    assertEquals(2048, firstTls.clientPublicKey.modulus.bitLength())

    // Second instance must reuse the exact same persisted .p12 file in filesDir
    val secondManager = CertificateManager(context)
    val secondTls = secondManager.createTlsSessionContext()
    assertEquals(firstTls.clientPublicKey.modulus, secondTls.clientPublicKey.modulus)
    assertEquals(firstTls.clientPublicKey.publicExponent, secondTls.clientPublicKey.publicExponent)

    // KeyManager must still select our client cert even when server requests specific issuers
    val x509Km = secondTls.keyManagers.filterIsInstance<javax.net.ssl.X509KeyManager>().first()
    val alias =
      x509Km.chooseClientAlias(
        arrayOf("RSA"),
        arrayOf(javax.security.auth.x500.X500Principal("CN=Android TV")),
        null,
      )
    assertEquals(CertificateManager.KEY_ALIAS, alias)
    assertNotNull(x509Km.getCertificateChain(alias))
    assertNotNull(x509Km.getPrivateKey(alias))
  }

  @Test
  fun `remote control client falls back to PairingRequired when TV rejects unknown client cert`() {
    kotlinx.coroutines.runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      val certManager = CertificateManager(context)

      // Build a local TLS server with an empty truststore so it rejects any unknown client cert
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val emptyTrustManager =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {
            throw java.security.cert.CertificateException("CERTIFICATE_UNKNOWN")
          }

          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(emptyTrustManager), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply {
            needClientAuth = true
          }

      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            client.inputStream.read()
            client.close()
          } catch (_: Exception) {
          } finally {
            try {
              serverSocket.close()
            } catch (_: Exception) {
            }
          }
        }.apply { start() }

      val remoteClient = com.example.remote.protocol.RemoteControlClient(certManager)
      remoteClient.connect("127.0.0.1", serverSocket.localPort)

      var sawPairingRequired = false
      val deadline = System.currentTimeMillis() + 5_000L
      while (System.currentTimeMillis() < deadline) {
        if (remoteClient.sessionEvent.value is com.example.remote.protocol.RemoteControlClient.SessionEvent.PairingRequired) {
          sawPairingRequired = true
          break
        }
        kotlinx.coroutines.delay(25L)
      }

      remoteClient.disconnect()
      serverThread.join(1_000L)
      assertTrue(
        "Expected PairingRequired event, got ${remoteClient.sessionEvent.value}",
        sawPairingRequired,
      )
    }
  }

  @Test
  fun `certificate manager caches TLS context for session resumption and invalidates on clear`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val manager = CertificateManager(context)
    val first = manager.createTlsSessionContext(tvHost = "192.168.1.40", enableSessionReuse = true)
    val second = manager.createTlsSessionContext(tvHost = "192.168.1.40", enableSessionReuse = true)
    org.junit.Assert.assertSame(first.sslContext, second.sslContext)
    assertEquals(16, first.sslContext.clientSessionContext.sessionCacheSize)

    val uncached = manager.createTlsSessionContext(tvHost = "192.168.1.40", enableSessionReuse = false)
    org.junit.Assert.assertNotSame(first.sslContext, uncached.sslContext)

    manager.clearCachedHostCredential("192.168.1.40")
    val afterClear = manager.createTlsSessionContext(tvHost = "192.168.1.40", enableSessionReuse = true)
    org.junit.Assert.assertNotSame(first.sslContext, afterClear.sslContext)
  }

  @Test
  fun `ui preferences store saves and restores theme mode layout customization and OTT filters`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = RemotePreferencesStore(context)

    val customPrefs =
      com.example.remote.data.RemoteUiPreferences(
        themeMode = com.example.ui.theme.AppThemeMode.LIGHT,
        defaultPadMode = com.example.remote.data.PreferredPadMode.TOUCHPAD,
        accentTheme = com.example.ui.theme.RemoteAccentTheme.ROYAL_AMBER,
        compactMode = true,
        showNavigationRow = true,
        showVolumeAndChannel = true,
        showMediaTransport = false,
        showStreamingShortcuts = true,
        shortcutColumns = 4,
        enabledShortcutIds = setOf("youtube", "netflix"),
      )

    store.saveUiPreferences(customPrefs)
    val loaded = store.loadUiPreferences()
    assertEquals(com.example.ui.theme.AppThemeMode.LIGHT, loaded.themeMode)
    assertEquals(com.example.remote.data.PreferredPadMode.TOUCHPAD, loaded.defaultPadMode)
    assertEquals(com.example.ui.theme.RemoteAccentTheme.ROYAL_AMBER, loaded.accentTheme)
    assertEquals(true, loaded.compactMode)
    assertEquals(true, loaded.showNavigationRow)
    assertEquals(false, loaded.showMediaTransport)
    assertEquals(4, loaded.shortcutColumns)
    assertEquals(setOf("youtube", "netflix"), loaded.enabledShortcutIds)
  }

  @Test
  fun `custom OTT shortcuts normalize links, suggest badges, and persist across store reloads`() {
    assertEquals(
      "https://tubitv.com",
      com.example.remote.data.TvAppShortcuts.normalizeAppLink("tubitv.com"),
    )
    assertEquals(
      "https://tv.apple.com",
      com.example.remote.data.TvAppShortcuts.normalizeAppLink("https://tv.apple.com"),
    )
    assertEquals(
      "market://details?id=com.spotify.tv.android",
      com.example.remote.data.TvAppShortcuts.normalizeAppLink("com.spotify.tv.android"),
    )
    assertEquals("AT", com.example.remote.data.TvAppShortcuts.suggestBadge("Apple TV+"))
    assertEquals("SP", com.example.remote.data.TvAppShortcuts.suggestBadge("Spotify"))

    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = RemotePreferencesStore(context)
    val customTubi =
      com.example.remote.data.TvAppShortcut(
        id = "custom_tubi",
        name = "Tubi",
        badge = "TB",
        appLink = "https://tubitv.com",
        accentColor = androidx.compose.ui.graphics.Color(0xFFFA382F),
        isCustom = true,
        iconStyle = com.example.remote.data.CustomOttIconStyle.MOVIE,
        packageNames = listOf("com.tubitv"),
        nativeSchemes = listOf("tubitv://"),
      )
    val spotifyPreset =
      com.example.remote.data.TvAppShortcuts.popularAddableCatalog.first { it.id == "spotify" }

    val savedPrefs =
      com.example.remote.data.RemoteUiPreferences(
        customShortcuts = listOf(spotifyPreset, customTubi),
        enabledShortcutIds = com.example.remote.data.TvAppShortcuts.defaultEnabledIds + setOf("spotify", "custom_tubi"),
      )
    store.saveUiPreferences(savedPrefs)

    val loaded = store.loadUiPreferences()
    assertEquals(2, loaded.customShortcuts.size)
    assertTrue(loaded.enabledShortcutIds.contains("custom_tubi"))
    assertTrue(loaded.enabledShortcutIds.contains("spotify"))
    val reloadedTubi = loaded.customShortcuts.first { it.id == "custom_tubi" }
    assertEquals("Tubi", reloadedTubi.name)
    assertEquals("TB", reloadedTubi.badge)
    assertEquals("https://tubitv.com", reloadedTubi.appLink)
    assertEquals(listOf("com.tubitv"), reloadedTubi.packageNames)
    assertEquals(listOf("tubitv://"), reloadedTubi.nativeSchemes)
    assertEquals(com.example.remote.data.CustomOttIconStyle.MOVIE, reloadedTubi.iconStyle)
    assertTrue(loaded.enabledShortcuts().any { it.id == "custom_tubi" })
  }

  @Test
  fun `built-in and custom OTT launch plans prioritize real Android TV App Links, valid schemes, and market launch`() {
    com.example.remote.data.TvAppShortcuts.all.forEach { shortcut ->
      val plan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(shortcut)
      assertTrue(
        "Expected native launch candidates for ${shortcut.name}",
        plan.nativeCandidates.isNotEmpty(),
      )
      assertTrue(
        "Expected verified scheme or package intent for ${shortcut.name}",
        plan.nativeCandidates.any { it.contains("LEANBACK_LAUNCHER") } &&
          plan.nativeCandidates.any { it.startsWith("market://launch?id=${shortcut.packageNames.first()}") },
      )
      assertTrue(
        "Native candidates must never trigger Play Store details pages for ${shortcut.name}",
        plan.nativeCandidates.none { it.startsWith("market://details") },
      )
      assertTrue(
        "Dead mobile scheme guesses must not appear in ${shortcut.name}",
        plan.nativeCandidates.none {
          it == "vnd.youtube.launch://www.youtube.com" ||
            it == "nflx://www.netflix.com/" ||
            it == "hotstar://home" ||
            it == "jiocinema://home" ||
            it == "sonyliv://home" ||
            it == "zee5://home"
        },
      )
      assertEquals(shortcut.appLink, plan.browserFallback)
    }

    val youtubePlan =
      com.example.remote.data.TvAppShortcuts.buildLaunchPlan(
        com.example.remote.data.TvAppShortcuts.all.first { it.id == "youtube" }
      )
    assertEquals("https://www.youtube.com", youtubePlan.nativeCandidates.first())

    val primePlan =
      com.example.remote.data.TvAppShortcuts.buildLaunchPlan(
        com.example.remote.data.TvAppShortcuts.all.first { it.id == "prime_video" }
      )
    assertEquals("https://app.primevideo.com", primePlan.nativeCandidates.first())

    val hotstarPlan =
      com.example.remote.data.TvAppShortcuts.buildLaunchPlan(
        com.example.remote.data.TvAppShortcuts.all.first { it.id == "hotstar" }
      )
    assertEquals("https://www.hotstar.com", hotstarPlan.nativeCandidates.first())
    assertTrue(hotstarPlan.nativeCandidates.contains("market://launch?id=in.startv.hotstar"))

    val customNoBrowserOnlyPkg =
      com.example.remote.data.TvAppShortcut(
        id = "custom_app",
        name = "VLC",
        badge = "VLC",
        appLink = "market://details?id=org.videolan.vlc",
        accentColor = androidx.compose.ui.graphics.Color(0xFFFF8800),
        isCustom = true,
        packageNames = listOf("org.videolan.vlc"),
      )
    val customPlan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(customNoBrowserOnlyPkg)
    assertTrue(customPlan.nativeCandidates.any { it.contains("package=org.videolan.vlc") })
    assertTrue(customPlan.nativeCandidates.contains("market://launch?id=org.videolan.vlc"))
    assertEquals("https://play.google.com/store/apps/details?id=org.videolan.vlc", customPlan.browserFallback)
  }

  @Test
  fun `launchAppWithPlan opens installed native app without browser fallback, and falls back to browser only on RemoteError`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply {
            needClientAuth = false
          }

      val installedReceivedLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
      val missingReceivedLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
      val browserFallbackReceivedLatch = java.util.concurrent.CountDownLatch(1)
      val acceptIndex = java.util.concurrent.atomic.AtomicInteger(0)

      val youtube = com.example.remote.data.TvAppShortcuts.all.first { it.id == "youtube" }
      val youtubePlan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(youtube)
      val netflix = com.example.remote.data.TvAppShortcuts.all.first { it.id == "netflix" }
      val netflixPlan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(netflix)

      val serverThread =
        Thread {
          try {
            while (!serverSocket.isClosed && acceptIndex.get() < 2) {
              val client = serverSocket.accept() as javax.net.ssl.SSLSocket
              val connectionNum = acceptIndex.incrementAndGet()
              client.startHandshake()
              val configureMsg =
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteConfigure(
                    com.example.proto.remote.RemoteConfigure.newBuilder()
                      .setCode1(622)
                      .build()
                  )
                  .build()
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

              val input = client.inputStream
              while (!client.isClosed) {
                val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
                val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
                if (msg.hasRemoteAppLinkLaunchRequest()) {
                  val requestedLink = msg.remoteAppLinkLaunchRequest.appLink
                  if (connectionNum == 1) {
                    // Simulate app installed: TV accepts primary candidate silently
                    installedReceivedLinks.add(requestedLink)
                  } else {
                    // Simulate app missing: reject every non-http native candidate with RemoteError
                    missingReceivedLinks.add(requestedLink)
                    if (!requestedLink.startsWith("https://")) {
                      val errorReply =
                        com.example.proto.remote.RemoteMessage.newBuilder()
                          .setRemoteError(
                            com.example.proto.remote.RemoteError.newBuilder()
                              .setValue(true)
                              .setMessage(msg)
                              .build()
                          )
                          .build()
                      com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, errorReply)
                    } else {
                      browserFallbackReceivedLatch.countDown()
                    }
                  }
                }
              }
              client.close()
            }
          } catch (_: Throwable) {
          } finally {
            try {
              serverSocket.close()
            } catch (_: Exception) {
            }
          }
        }.apply { start() }

      val client = com.example.remote.protocol.RemoteControlClient(certManager)

      // Connection 1: YouTube IS installed -> sends App Link once cleanly and keeps session healthy
      client.connect("127.0.0.1", serverSocket.localPort)
      var deadline = System.currentTimeMillis() + 5_000L
      while (System.currentTimeMillis() < deadline && !client.isConnectionHealthy()) {
        kotlinx.coroutines.delay(20L)
      }
      assertTrue("Expected first connection to be healthy", client.isConnectionHealthy())

      val installedOutcome = client.launchAppWithPlan(youtubePlan, errorWaitMs = 150L)
      assertEquals(com.example.remote.protocol.OttLaunchOutcome.LAUNCHED_NATIVE_APP, installedOutcome)
      assertEquals(1, installedReceivedLinks.size)
      assertEquals("https://www.youtube.com", installedReceivedLinks.first())
      assertTrue("Session must stay healthy after native launch", client.isConnectionHealthy())
      client.disconnect()

      // Connection 2: app is NOT installed -> must survive RemoteErrors and fall back to TV browser
      client.connect("127.0.0.1", serverSocket.localPort)
      deadline = System.currentTimeMillis() + 5_000L
      while (System.currentTimeMillis() < deadline && !client.isConnectionHealthy()) {
        kotlinx.coroutines.delay(20L)
      }
      assertTrue("Expected second connection to be healthy", client.isConnectionHealthy())

      val fallbackOutcome = client.launchAppWithPlan(netflixPlan, errorWaitMs = 150L)
      assertEquals(com.example.remote.protocol.OttLaunchOutcome.OPENED_IN_BROWSER, fallbackOutcome)
      assertTrue(
        "Expected server to receive browser fallback URL",
        browserFallbackReceivedLatch.await(2, java.util.concurrent.TimeUnit.SECONDS),
      )
      assertEquals(netflixPlan.nativeCandidates.size + 1, missingReceivedLinks.size)
      assertEquals(netflixPlan.browserFallback, missingReceivedLinks.last())
      assertTrue("Non-fatal RemoteError for missing app must keep session connected", client.isConnectionHealthy())

      client.disconnect()
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `viewModel auto reconnects on foreground return after background socket drop unless manually disconnected`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply {
          needClientAuth = false
        }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val firstSocketClosedLatch = java.util.concurrent.CountDownLatch(1)
    val secondConnectedLatch = java.util.concurrent.CountDownLatch(1)
    val releaseFirstSocketLatch = java.util.concurrent.CountDownLatch(1)

    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 2) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val idx = acceptCount.incrementAndGet()
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder()
                    .setCode1(622)
                    .build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
            if (idx == 1) {
              releaseFirstSocketLatch.await(3, java.util.concurrent.TimeUnit.SECONDS)
              client.close()
              firstSocketClosedLatch.countDown()
            } else {
              secondConnectedLatch.countDown()
              Thread.sleep(800L)
              client.close()
            }
          }
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")

    assertTrue(
      "Expected initial Connected state, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )

    // Simulate switching to another app, then socket drops while backgrounded
    viewModel.onAppBackgrounded()
    releaseFirstSocketLatch.countDown()
    assertTrue(firstSocketClosedLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
    pumpMainLooperUntil(timeoutMs = 250L) {
      viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Disconnected
    }
    assertTrue(
      "Background drop must not surface ConnectionStatus.Error",
      viewModel.uiState.value.connectionStatus !is com.example.remote.ui.ConnectionStatus.Error,
    )

    // Return to app -> should automatically reconnect cleanly
    viewModel.onAppForegrounded()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    assertTrue(secondConnectedLatch.await(5, java.util.concurrent.TimeUnit.SECONDS))

    assertTrue(
      "Expected automatic reconnection on foreground return, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )

    // Explicit disconnect must prevent further foreground auto-reconnects
    viewModel.disconnect()
    viewModel.onAppBackgrounded()
    viewModel.onAppForegrounded()
    Thread.sleep(100L)
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    assertEquals(
      com.example.remote.ui.ConnectionStatus.Disconnected,
      viewModel.uiState.value.connectionStatus,
    )

    serverThread.join(1_500L)
  }

  @Test
  fun `keepalive ping keeps live connection healthy past stale threshold and detects unresponsive half-open TV`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply {
            needClientAuth = false
          }

      val pingCount = java.util.concurrent.atomic.AtomicInteger(0)
      val stopAnsweringPings = java.util.concurrent.atomic.AtomicBoolean(false)

      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder()
                    .setCode1(622)
                    .build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

            val input = client.inputStream
            while (!client.isClosed) {
              val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
              if (msg.hasRemotePingRequest()) {
                pingCount.incrementAndGet()
                if (!stopAnsweringPings.get()) {
                  val pong =
                    com.example.proto.remote.RemoteMessage.newBuilder()
                      .setRemotePingResponse(
                        com.example.proto.remote.RemotePingResponse.newBuilder()
                          .setVal1(msg.remotePingRequest.val1)
                          .build()
                      )
                      .build()
                  com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, pong)
                }
              }
            }
            client.close()
          } catch (_: Throwable) {
          } finally {
            try {
              serverSocket.close()
            } catch (_: Exception) {
            }
          }
        }.apply { start() }

      val client =
        com.example.remote.protocol.RemoteControlClient(
          certificateManager = certManager,
          keepaliveIntervalMs = 80L,
          socketReadTimeoutMs = 180,
          staleConnectionTimeoutMs = 350L,
        )

      client.connect("127.0.0.1", serverSocket.localPort)
      val connectDeadline = System.currentTimeMillis() + 5_000L
      while (System.currentTimeMillis() < connectDeadline && !client.isConnectionHealthy()) {
        kotlinx.coroutines.delay(20L)
      }
      assertTrue("Expected Connected state", client.isConnectionHealthy())

      // Wait longer than staleConnectionTimeoutMs (350ms) while pings are answered -> must stay healthy
      kotlinx.coroutines.delay(550L)
      assertTrue("Ping-pong keepalive should keep connection alive", client.isConnectionHealthy())
      assertTrue("Expected multiple keepalive pings sent, got ${pingCount.get()}", pingCount.get() >= 3)

      // Now simulate a silent half-open TV that stops responding -> client must detect ConnectionLost
      stopAnsweringPings.set(true)
      val staleDeadline = System.currentTimeMillis() + 3_000L
      var detectedConnectionLost = false
      while (System.currentTimeMillis() < staleDeadline) {
        if (client.sessionEvent.value is com.example.remote.protocol.RemoteControlClient.SessionEvent.ConnectionLost) {
          detectedConnectionLost = true
          break
        }
        kotlinx.coroutines.delay(25L)
      }
      assertTrue(
        "Expected ConnectionLost when TV stops answering heartbeats, got ${client.sessionEvent.value}",
        detectedConnectionLost,
      )

      client.disconnect()
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `viewModel automatically retries and recovers after foreground connection loss without stalling on Error`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply {
          needClientAuth = false
        }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val recoveredLatch = java.util.concurrent.CountDownLatch(1)

    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 3) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val attempt = acceptCount.incrementAndGet()
            client.startHandshake()
            if (attempt == 1) {
              // Initial connect succeeds then drops unexpectedly while user is still in foreground
              val configureMsg =
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteConfigure(
                    com.example.proto.remote.RemoteConfigure.newBuilder()
                      .setCode1(622)
                      .build()
                  )
                  .build()
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
              Thread.sleep(250L)
              client.close()
            } else if (attempt == 2) {
              // First reconnect attempt fails with a transient RemoteError -> verifies Error retry path
              val errMsg =
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteError(
                    com.example.proto.remote.RemoteError.newBuilder()
                      .setValue(true)
                      .build()
                  )
                  .build()
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, errMsg)
              Thread.sleep(50L)
              client.close()
            } else {
              // Subsequent reconnect attempt succeeds
              val configureMsg =
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteConfigure(
                    com.example.proto.remote.RemoteConfigure.newBuilder()
                      .setCode1(622)
                      .build()
                  )
                  .build()
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
              recoveredLatch.countDown()
              Thread.sleep(600L)
              client.close()
            }
          }
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 8_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")

    assertTrue(
      "Expected recovery after foreground disconnect & transient failure (attempts=${acceptCount.get()}, status=${viewModel.uiState.value.connectionStatus})",
      pumpMainLooperUntil {
        recoveredLatch.count == 0L &&
          viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `handshake sends RemoteConfigure once on TV configure and RemoteSetActive once on TV setActive`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply {
            needClientAuth = false
          }

      val configureCount = java.util.concurrent.atomic.AtomicInteger(0)
      val configureFeatureCode = java.util.concurrent.atomic.AtomicInteger(0)
      val setActiveBeforeServerSetActive = java.util.concurrent.atomic.AtomicInteger(0)
      val totalSetActiveCount = java.util.concurrent.atomic.AtomicInteger(0)
      val firstConfigureLatch = java.util.concurrent.CountDownLatch(1)
      val setActiveLatch = java.util.concurrent.CountDownLatch(1)

      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder()
                    .setCode1(622)
                    .build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

            val input = client.inputStream
            var sentServerSetActive = false
            while (!client.isClosed) {
              val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
              when {
                msg.hasRemoteConfigure() -> {
                  configureCount.incrementAndGet()
                  configureFeatureCode.set(msg.remoteConfigure.code1)
                  firstConfigureLatch.countDown()
                  if (!sentServerSetActive) {
                    sentServerSetActive = true
                    Thread.sleep(60L)
                    val setActiveMsg =
                      com.example.proto.remote.RemoteMessage.newBuilder()
                        .setRemoteSetActive(
                          com.example.proto.remote.RemoteSetActive.newBuilder()
                            .setActive(622)
                            .build()
                        )
                        .build()
                    com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, setActiveMsg)
                  }
                }
                msg.hasRemoteSetActive() -> {
                  if (!sentServerSetActive) {
                    setActiveBeforeServerSetActive.incrementAndGet()
                  }
                  totalSetActiveCount.incrementAndGet()
                  setActiveLatch.countDown()
                }
              }
            }
            client.close()
          } catch (_: Throwable) {
          } finally {
            try {
              serverSocket.close()
            } catch (_: Exception) {
            }
          }
        }.apply { start() }

      val client = com.example.remote.protocol.RemoteControlClient(certManager)
      client.connect("127.0.0.1", serverSocket.localPort)

      assertTrue(firstConfigureLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
      assertTrue(setActiveLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
      kotlinx.coroutines.delay(100L)

      assertEquals(1, configureCount.get())
      assertEquals(622, configureFeatureCode.get())
      assertEquals(0, setActiveBeforeServerSetActive.get())
      assertEquals(1, totalSetActiveCount.get())
      assertTrue(client.isConnectionHealthy())

      client.disconnect()
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `session stays connected with server-initiated pings and un-echoed RemoteError during OTT launch`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}

          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply {
            needClientAuth = false
          }

      val serverPongsReceived = java.util.concurrent.atomic.AtomicInteger(0)
      val unsolicitedClientPings = java.util.concurrent.atomic.AtomicInteger(0)
      val receivedAppLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
      val browserFallbackReceivedLatch = java.util.concurrent.CountDownLatch(1)
      val netflix = com.example.remote.data.TvAppShortcuts.all.first { it.id == "netflix" }
      val netflixPlan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(netflix)

      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder()
                    .setCode1(622)
                    .build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

            val pinger =
              Thread {
                try {
                  var seq = 1
                  while (!client.isClosed) {
                    Thread.sleep(60L)
                    val serverPing =
                      com.example.proto.remote.RemoteMessage.newBuilder()
                        .setRemotePingRequest(
                          com.example.proto.remote.RemotePingRequest.newBuilder()
                            .setVal1(seq++)
                            .build()
                        )
                        .build()
                    com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, serverPing)
                  }
                } catch (_: Throwable) {
                }
              }.apply { start() }

            val input = client.inputStream
            while (!client.isClosed) {
              val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
              when {
                msg.hasRemotePingResponse() -> {
                  serverPongsReceived.incrementAndGet()
                }
                msg.hasRemotePingRequest() -> {
                  unsolicitedClientPings.incrementAndGet()
                }
                msg.hasRemoteAppLinkLaunchRequest() -> {
                  val link = msg.remoteAppLinkLaunchRequest.appLink
                  receivedAppLinks.add(link)
                  if (!link.startsWith("https://")) {
                    // Reject without echoing remoteAppLinkLaunchRequest in error.message
                    val unEchoedErr =
                      com.example.proto.remote.RemoteMessage.newBuilder()
                        .setRemoteError(
                          com.example.proto.remote.RemoteError.newBuilder()
                            .setValue(true)
                            .build()
                        )
                        .build()
                    com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, unEchoedErr)
                  } else {
                    browserFallbackReceivedLatch.countDown()
                  }
                }
              }
            }
            client.close()
            pinger.join(500L)
          } catch (_: Throwable) {
          } finally {
            try {
              serverSocket.close()
            } catch (_: Exception) {
            }
          }
        }.apply { start() }

      val client =
        com.example.remote.protocol.RemoteControlClient(
          certificateManager = certManager,
          keepaliveIntervalMs = 180L,
          socketReadTimeoutMs = 150,
          staleConnectionTimeoutMs = 300L,
        )
      client.connect("127.0.0.1", serverSocket.localPort)
      val deadline = System.currentTimeMillis() + 5_000L
      while (System.currentTimeMillis() < deadline && !client.isConnectionHealthy()) {
        kotlinx.coroutines.delay(20L)
      }
      assertTrue(client.isConnectionHealthy())

      // Wait past staleConnectionTimeoutMs while TV drives pings; client must echo pongs and send 0 unsolicited pings
      kotlinx.coroutines.delay(500L)
      assertTrue(
        "Server-initiated ping TVs must stay connected without unsolicited client pings",
        client.isConnectionHealthy(),
      )
      assertTrue("Expected server ping responses, got ${serverPongsReceived.get()}", serverPongsReceived.get() >= 2)
      assertEquals(
        "Client must not send unsolicited RemotePingRequest after TV initiates pings",
        0,
        unsolicitedClientPings.get(),
      )

      // Now simulate clicking Netflix when TV rejects every native probe with an UN-ECHOED RemoteError
      val outcome = client.launchAppWithPlan(netflixPlan, errorWaitMs = 120L)
      assertEquals(com.example.remote.protocol.OttLaunchOutcome.OPENED_IN_BROWSER, outcome)
      assertTrue(
        "Expected server to receive browser fallback URL",
        browserFallbackReceivedLatch.await(2, java.util.concurrent.TimeUnit.SECONDS),
      )
      assertEquals(netflixPlan.nativeCandidates.size + 1, receivedAppLinks.size)
      assertEquals(netflixPlan.browserFallback, receivedAppLinks.last())
      assertTrue("Un-echoed RemoteError must NOT tear down TLS session", client.isConnectionHealthy())

      client.disconnect()
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `viewModel pauses auto-reconnect after 3 rapid drops and recovers when user taps retry`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply {
          needClientAuth = false
        }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val keepFourthAlive = java.util.concurrent.CountDownLatch(1)

    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 4) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val num = acceptCount.incrementAndGet()
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder()
                    .setCode1(622)
                    .build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
            if (num <= 3) {
              // Simulate rapid drop immediately after connecting
              Thread.sleep(70L)
              client.close()
            } else {
              // Manual Retry succeeds and stays open
              keepFourthAlive.await(4, java.util.concurrent.TimeUnit.SECONDS)
              client.close()
            }
          }
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 8_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Bedroom TV")

    assertTrue(
      "Expected rapid-drop circuit breaker Error after 3 drops, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        val status = viewModel.uiState.value.connectionStatus
        status is com.example.remote.ui.ConnectionStatus.Error && status.isRapidDropLoop
      },
    )
    assertEquals(3, acceptCount.get())

    // Foreground event must respect paused state until user acts
    viewModel.onAppForegrounded()
    Thread.sleep(150L)
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    assertEquals(3, acceptCount.get())

    // Explicit Retry clears the circuit breaker and reconnects cleanly
    viewModel.retryCurrentTarget()
    assertTrue(
      "Expected Connected after retryCurrentTarget(), got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )
    assertEquals(4, acceptCount.get())

    keepFourthAlive.countDown()
    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `viewModel onKeyHoldStart and onKeyHoldEnd emit START_LONG and END_LONG key events`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply {
          needClientAuth = false
        }

    val receivedKeys =
      java.util.Collections.synchronizedList(
        mutableListOf<Pair<com.example.proto.remote.RemoteKeyCode, com.example.proto.remote.RemoteDirection>>()
      )
    val bothReceivedLatch = java.util.concurrent.CountDownLatch(2)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          val configureMsg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder()
                  .setCode1(622)
                  .build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteKeyInject()) {
              val inject = msg.remoteKeyInject
              receivedKeys.add(inject.keyCode to inject.direction)
              bothReceivedLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    viewModel.onKeyHoldStart(com.example.proto.remote.RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD)
    Thread.sleep(60L)
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    viewModel.onKeyHoldEnd(com.example.proto.remote.RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD)

    assertTrue(
      "Expected START_LONG and END_LONG key events received, got $receivedKeys",
      bothReceivedLatch.await(3, java.util.concurrent.TimeUnit.SECONDS),
    )
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD to com.example.proto.remote.RemoteDirection.START_LONG,
      receivedKeys[0],
    )
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD to com.example.proto.remote.RemoteDirection.END_LONG,
      receivedKeys[1],
    )

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `viewModel executes spoken TV key and OTT launch commands and rejects search phrases`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply {
          needClientAuth = false
        }

    val receivedKeyCodes =
      java.util.Collections.synchronizedList(mutableListOf<com.example.proto.remote.RemoteKeyCode>())
    val receivedAppLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
    val commandsLatch = java.util.concurrent.CountDownLatch(3)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          val configureMsg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder()
                  .setCode1(622)
                  .build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteKeyInject()) {
              receivedKeyCodes.add(msg.remoteKeyInject.keyCode)
              commandsLatch.countDown()
            } else if (msg.hasRemoteAppLinkLaunchRequest()) {
              receivedAppLinks.add(msg.remoteAppLinkLaunchRequest.appLink)
              commandsLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    viewModel.onVoiceFinalResult("volume up")
    viewModel.onVoiceFinalResult("open netflix")
    viewModel.onVoiceFinalResult("search stranger things")
    viewModel.onVoiceFinalResult("search lofi beats on youtube")
    assertTrue(
      "Expected voice keys and OTT app launch to arrive, got keys=$receivedKeyCodes links=$receivedAppLinks",
      commandsLatch.await(4, java.util.concurrent.TimeUnit.SECONDS),
    )
    assertTrue(
      pumpMainLooperUntil {
        !viewModel.uiState.value.voiceState.isExecuting &&
          viewModel.uiState.value.voiceState.executedActionLabel != null
      }
    )
    assertTrue(receivedKeyCodes.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_VOLUME_UP))
    assertTrue(receivedKeyCodes.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_SEARCH))
    assertTrue(receivedAppLinks.any { it.contains("netflix", ignoreCase = true) })
    assertTrue(receivedAppLinks.any { it.contains("youtube.com/results", ignoreCase = true) && it.contains("lofi", ignoreCase = true) })

    viewModel.onVoiceFinalResult("blablabla invalid command")
    assertEquals("blablabla invalid command", viewModel.uiState.value.voiceState.lastTranscript)
    assertNotNull(viewModel.uiState.value.voiceState.errorMessage)
    assertNull(viewModel.uiState.value.voiceState.executedActionLabel)

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `voice commands while disconnected show honest connection error instead of dummy Opening text`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())

    viewModel.onVoiceFinalResult("Open Netflix")
    mainLooperShadow.idle()
    val deadline = System.currentTimeMillis() + 3_000L
    while (System.currentTimeMillis() < deadline && viewModel.uiState.value.voiceState.isExecuting) {
      mainLooperShadow.idle()
      Thread.sleep(20L)
      mainLooperShadow.idleFor(java.time.Duration.ofMillis(20))
    }
    mainLooperShadow.idle()

    val voice = viewModel.uiState.value.voiceState
    assertFalse(voice.isExecuting)
    assertNull("Disconnected voice launch must NEVER show fake executedActionLabel", voice.executedActionLabel)
    assertNotNull("Disconnected voice launch must explain TV isn't connected", voice.errorMessage)
    assertFalse(
      "Status banner must never show dummy Opening text when disconnected",
      viewModel.uiState.value.statusBannerMessage.orEmpty().startsWith("Opening "),
    )

    viewModel.onVoiceFinalResult("Volume up")
    val deadline2 = System.currentTimeMillis() + 3_000L
    while (System.currentTimeMillis() < deadline2 && viewModel.uiState.value.voiceState.isExecuting) {
      mainLooperShadow.idle()
      Thread.sleep(20L)
      mainLooperShadow.idleFor(java.time.Duration.ofMillis(20))
    }
    mainLooperShadow.idle()
    assertNull("Disconnected key command must NEVER show fake executedActionLabel", viewModel.uiState.value.voiceState.executedActionLabel)
    assertNotNull(viewModel.uiState.value.voiceState.errorMessage)
  }

  @Test
  fun `voice error state, speech controller, and feedback manager never throw`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val viewModel = com.example.remote.ui.RemoteViewModel(app)

    viewModel.onVoiceError("Speech recognition service unavailable")
    assertEquals(false, viewModel.uiState.value.voiceState.isListening)
    assertEquals(
      "Speech recognition service unavailable",
      viewModel.uiState.value.voiceState.errorMessage,
    )

    // FeedbackManager rapid triggers + release + post-release trigger must never crash
    val feedback = com.example.remote.feedback.FeedbackManager(app)
    val feedbackSettings = AppSettings(hapticsEnabled = true, soundEnabled = true, soundVolume = 0.8f)
    repeat(10) {
      feedback.trigger(com.example.remote.feedback.FeedbackCue.NAV_TICK, feedbackSettings)
    }
    feedback.release()
    feedback.trigger(com.example.remote.feedback.FeedbackCue.CONFIRM_CHIME, feedbackSettings)

    // AndroidSpeechRecognizerController safely reports error without crashing when unavailable
    var reportedError: String? = null
    val controller =
      com.example.remote.voice.AndroidSpeechRecognizerController(
        context = app,
        onReady = {},
        onRmsChanged = {},
        onPartialResult = {},
        onFinalResult = {},
        onError = { reportedError = it },
      )
    controller.startListening()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    controller.stopListening()
    controller.destroy()
    assertTrue("Expected safe error message or unavailable notice", reportedError == null || reportedError!!.isNotBlank())
  }

  @Test
  fun `viewModel proactively heals stale background socket on foreground wake without showing error`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}

        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply {
          needClientAuth = false
        }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val secondSessionLatch = java.util.concurrent.CountDownLatch(1)
    val shutdownLatch = java.util.concurrent.CountDownLatch(1)
    val acceptedSockets = java.util.Collections.synchronizedList(mutableListOf<javax.net.ssl.SSLSocket>())

    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 2) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            acceptedSockets.add(client)
            val num = acceptCount.incrementAndGet()
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder()
                    .setCode1(622)
                    .build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
            if (num == 2) {
              secondSessionLatch.countDown()
            }
          }
          shutdownLatch.await(4, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: Throwable) {
        } finally {
          acceptedSockets.forEach { sock ->
            try {
              sock.close()
            } catch (_: Exception) {
            }
          }
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )
    assertEquals(1, acceptCount.get())

    // Simulate switching apps / screen lock while first socket stays silently open (half-open zombie)
    viewModel.onAppBackgrounded()
    viewModel.markBackgroundedAtForTest(
      System.currentTimeMillis() - com.example.remote.ui.RemoteViewModel.BACKGROUND_PROACTIVE_RECONNECT_MS - 1_000L
    )

    // Returning to foreground must proactively heal into a fresh TLS session cleanly without Error state
    viewModel.onAppForegrounded()
    assertTrue(
      "Expected proactive foreground wake heal to establish a fresh session (status=${viewModel.uiState.value.connectionStatus}, accepts=${acceptCount.get()})",
      pumpMainLooperUntil { secondSessionLatch.count == 0L },
    )
    assertTrue(
      "Expected Connected after proactive wake heal, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )
    assertEquals(2, acceptCount.get())

    shutdownLatch.countDown()
    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `OttBrandResolver resolves all default and Indian plus global catalog OTT apps and auto-matches custom entries`() {
    val allCatalogShortcuts =
      com.example.remote.data.TvAppShortcuts.all + com.example.remote.data.TvAppShortcuts.popularAddableCatalog

    // All 9 default apps + all 22 catalog apps must resolve to a known official brand key
    assertEquals(9, com.example.remote.data.TvAppShortcuts.all.size)
    assertTrue(com.example.remote.data.TvAppShortcuts.popularAddableCatalog.size >= 22)

    allCatalogShortcuts.forEach { shortcut ->
      val resolved = com.example.remote.data.OttBrandResolver.resolveBrandKey(shortcut)
      assertTrue(
        "Expected official brand key for ${shortcut.name} (${shortcut.id}), got null",
        resolved != null && resolved in com.example.remote.data.OttBrandResolver.allKnownBrandKeys,
      )
      val plan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(shortcut)
      assertTrue("Expected native launch candidates for ${shortcut.name}", plan.nativeCandidates.isNotEmpty())
      assertTrue(
        "Expected market://launch for ${shortcut.name}",
        plan.nativeCandidates.any { it.startsWith("market://launch?id=${shortcut.packageNames.first()}") },
      )
    }

    // Updated JioHotstar default keeps backward-compatible id="hotstar"
    val hotstar = com.example.remote.data.TvAppShortcuts.all.first { it.id == "hotstar" }
    assertEquals("JioHotstar", hotstar.name)
    assertEquals("hotstar", com.example.remote.data.OttBrandResolver.resolveBrandKey(hotstar))

    // Auto-match by URL domain for custom shortcuts
    assertEquals(
      "hotstar",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(
        id = "custom_1",
        appLink = "https://www.jiohotstar.com/in",
        name = "My Cricket App",
      ),
    )
    assertEquals(
      "airtel_xstream",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(
        id = "custom_2",
        appLink = "https://airtelxstream.in",
        name = "Custom Stream",
      ),
    )
    assertEquals(
      "tata_play_binge",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(
        id = "custom_3",
        appLink = "https://www.tataskybinge.com",
        name = "Binge Box",
      ),
    )

    // Auto-match by Android TV package ID (explicit list and market://details link)
    assertEquals(
      "sonyliv",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(
        id = "custom_4",
        packageNames = listOf("com.sonyliv"),
        name = "Sports TV",
      ),
    )
    assertEquals(
      "tata_play_binge",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(
        id = "custom_5",
        appLink = "market://details?id=com.tatasky.binge",
        name = "Binge",
      ),
    )

    // Auto-match by normalized display name aliases
    assertEquals(
      "hotstar",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(id = "custom_6", name = "Disney+ Hotstar"),
    )
    assertEquals(
      "prime_video",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(id = "custom_7", name = "Amazon Prime Video"),
    )
    assertEquals(
      "max",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(id = "custom_8", name = "HBO Max"),
    )
    assertEquals(
      "manoramamax",
      com.example.remote.data.OttBrandResolver.resolveBrandKey(id = "custom_9", name = "Manorama Max"),
    )

    // Unknown custom app gracefully falls back to null (uses custom monogram/symbol)
    assertEquals(
      null,
      com.example.remote.data.OttBrandResolver.resolveBrandKey(
        id = "custom_local_media",
        appLink = "https://my-local-cinema.example",
        packageNames = listOf("com.example.unknownplayer"),
        name = "Living Room Cinema",
      ),
    )
  }

  @Test
  fun `VoiceCommandParser resolves JioHotstar and expanded Indian OTT commands`() {
    val jioHotstarCmd = com.example.remote.voice.VoiceCommandParser.parse("open jiohotstar")
    assertTrue(jioHotstarCmd is com.example.remote.voice.ParsedVoiceCommand.OpenOttApp)
    assertEquals("hotstar", (jioHotstarCmd as com.example.remote.voice.ParsedVoiceCommand.OpenOttApp).shortcut.id)

    val legacyHotstarCmd = com.example.remote.voice.VoiceCommandParser.parse("open disney+ hotstar")
    assertTrue(legacyHotstarCmd is com.example.remote.voice.ParsedVoiceCommand.OpenOttApp)
    assertEquals("hotstar", (legacyHotstarCmd as com.example.remote.voice.ParsedVoiceCommand.OpenOttApp).shortcut.id)

    val airtelCmd = com.example.remote.voice.VoiceCommandParser.parse("launch airtel xstream")
    assertTrue(airtelCmd is com.example.remote.voice.ParsedVoiceCommand.OpenOttApp)
    assertEquals("airtel_xstream", (airtelCmd as com.example.remote.voice.ParsedVoiceCommand.OpenOttApp).shortcut.id)

    val tataBingeCmd = com.example.remote.voice.VoiceCommandParser.parse("open tata play binge")
    assertTrue(tataBingeCmd is com.example.remote.voice.ParsedVoiceCommand.OpenOttApp)
    assertEquals("tata_play_binge", (tataBingeCmd as com.example.remote.voice.ParsedVoiceCommand.OpenOttApp).shortcut.id)
  }

  @Test
  fun `zero-setup TV app auto-sync filters system apps, promotes known OTT brands, and respects user removal`() {
    // System / launcher / keyboard packages must never pollute the remote
    assertFalse(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("com.google.android.tvlauncher"))
    assertFalse(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("com.google.android.apps.tv.launcherx"))
    assertFalse(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("com.android.tv.settings"))
    assertFalse(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("com.google.android.inputmethod.latin"))
    assertFalse(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("com.google.android.katniss"))

    // Known OTT packages and third-party TV apps must be allowed
    assertTrue(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("com.google.android.youtube.tv"))
    assertTrue(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("tv.accedo.airtel.wynk"))
    assertTrue(com.example.remote.data.TvDetectedAppSync.isSyncableUserApp("org.videolan.vlc"))

    // Catalog promotion: Airtel Xstream package becomes full official preset
    val airtel = com.example.remote.data.TvDetectedAppSync.toShortcut("tv.accedo.airtel.wynk", "Airtel Xstream")
    assertEquals("airtel_xstream", airtel.id)
    assertEquals("Airtel Xstream", airtel.name)
    assertEquals("airtel_xstream", com.example.remote.data.OttBrandResolver.resolveBrandKey(airtel))

    // Unknown third-party TV app gets clean launchable shortcut
    val vlc = com.example.remote.data.TvDetectedAppSync.toShortcut("org.videolan.vlc", "VLC")
    assertEquals("VLC", vlc.name)
    assertEquals("market://details?id=org.videolan.vlc", vlc.appLink)
    assertEquals(listOf("org.videolan.vlc"), vlc.packageNames)

    // End-to-end ViewModel zero-setup auto-sync & dismissal respect
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val viewModel = com.example.remote.ui.RemoteViewModel(app)

    // Detecting Airtel Xstream on TV automatically adds it and marks it verified on TV
    viewModel.handleDetectedTvApp("tv.accedo.airtel.wynk", "Airtel Xstream", tvKeyOverride = "192.168.1.50")
    assertTrue(viewModel.uiState.value.uiPreferences.enabledShortcutIds.contains("airtel_xstream"))
    assertTrue(viewModel.uiState.value.verifiedOnTvShortcutIds.contains("airtel_xstream"))
    assertTrue(viewModel.uiState.value.detectedTvShortcuts.any { it.id == "airtel_xstream" })

    // System launcher event is silently ignored
    val countBefore = viewModel.uiState.value.detectedTvShortcuts.size
    viewModel.handleDetectedTvApp("com.google.android.tvlauncher", "Android TV Home", tvKeyOverride = "192.168.1.50")
    assertEquals(countBefore, viewModel.uiState.value.detectedTvShortcuts.size)

    // If user removes an auto-synced app, re-detecting it must NOT forcefully re-add it
    viewModel.deleteCustomOttShortcut("airtel_xstream")
    assertFalse(viewModel.uiState.value.uiPreferences.enabledShortcutIds.contains("airtel_xstream"))
    viewModel.handleDetectedTvApp("tv.accedo.airtel.wynk", "Airtel Xstream", tvKeyOverride = "192.168.1.50")
    assertFalse(viewModel.uiState.value.uiPreferences.enabledShortcutIds.contains("airtel_xstream"))
    // Still remains available in detectedTvShortcuts for 1-tap re-add in Add OTT dialog
    assertTrue(viewModel.uiState.value.detectedTvShortcuts.any { it.id == "airtel_xstream" })
  }

  @Test
  fun `multiple devices generate unique client certificate CNs so TV never overwrites paired certs`() {
    val baseApp = ApplicationProvider.getApplicationContext<android.app.Application>()
    val dirA = java.io.File(baseApp.cacheDir, "device_a_${System.nanoTime()}").apply { mkdirs() }
    val dirB = java.io.File(baseApp.cacheDir, "device_b_${System.nanoTime()}").apply { mkdirs() }
    val ctxA = object : android.content.ContextWrapper(baseApp) {
      override fun getFilesDir(): java.io.File = dirA
    }
    val ctxB = object : android.content.ContextWrapper(baseApp) {
      override fun getFilesDir(): java.io.File = dirB
    }
    try {
      val mgrA = CertificateManager(ctxA)
      val mgrB = CertificateManager(ctxB)
      val certA = mgrA.ensureUniqueIdentityForPairing().getCertificate(CertificateManager.KEY_ALIAS) as java.security.cert.X509Certificate
      val certB = mgrB.ensureUniqueIdentityForPairing().getCertificate(CertificateManager.KEY_ALIAS) as java.security.cert.X509Certificate

      val tagA = mgrA.getClientDeviceTag()
      val tagB = mgrB.getClientDeviceTag()
      assertEquals(8, tagA.length)
      assertEquals(8, tagB.length)
      assertTrue("Expected distinct per-device certificate tags, got $tagA vs $tagB", tagA != tagB)
      assertTrue(certA.subjectX500Principal.name.contains("Smart TV Remote-$tagA"))
      assertTrue(certB.subjectX500Principal.name.contains("Smart TV Remote-$tagB"))
      assertTrue(certA.subjectX500Principal.name != certB.subjectX500Principal.name)

      // Calling ensureUniqueIdentityForPairing again must keep the same identity (no forced re-pair)
      val certA2 = mgrA.ensureUniqueIdentityForPairing().getCertificate(CertificateManager.KEY_ALIAS) as java.security.cert.X509Certificate
      assertEquals(certA.serialNumber, certA2.serialNumber)
    } finally {
      dirA.deleteRecursively()
      dirB.deleteRecursively()
    }
  }

  @Test
  fun `pressing any remote key after multi-device pause auto-reconnects silently without pairing prompt and delivers command`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val keyReceivedLatch = java.util.concurrent.CountDownLatch(1)
    val receivedKey = java.util.concurrent.atomic.AtomicReference<com.example.proto.remote.RemoteKeyCode?>()

    val serverThread =
      Thread {
        try {
          // Simulate 3 rapid multi-device evictions to trigger background auto-reconnect pause
          repeat(3) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            acceptCount.incrementAndGet()
            client.startHandshake()
            val configureMsg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
            Thread.sleep(60L)
            client.close()
          }
          // 4th connection stays alive and expects the key press command immediately
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          acceptCount.incrementAndGet()
          client.startHandshake()
          val configureMsg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteKeyInject()) {
              receivedKey.set(msg.remoteKeyInject.keyCode)
              keyReceivedLatch.countDown()
              break
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 10_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Shared Family TV")

    assertTrue(
      "Expected background pause after 3 rapid drops, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        val status = viewModel.uiState.value.connectionStatus
        status is com.example.remote.ui.ConnectionStatus.Error && status.isRapidDropLoop
      },
    )

    // User presses Volume Up directly while paused — must silently reconnect & execute key WITHOUT pairing!
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_VOLUME_UP)

    assertTrue(
      "Expected Connected after pressing key from paused state, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )
    assertFalse(
      "Must never ask for pairing code again on an already-paired TV",
      viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Pairing,
    )
    assertTrue(
      "Expected KEYCODE_VOLUME_UP delivered to TV after auto-reconnect",
      keyReceivedLatch.await(3, java.util.concurrent.TimeUnit.SECONDS),
    )
    assertEquals(com.example.proto.remote.RemoteKeyCode.KEYCODE_VOLUME_UP, receivedKey.get())
    assertEquals(4, acceptCount.get())

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `TV RemoteImeKeyInject updates activeTvAppLabel and auto-syncs OTT shortcuts`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val keepAliveLatch = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          val configureMsg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, configureMsg)

          val imeAppMsg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteImeKeyInject(
                com.example.proto.remote.RemoteImeKeyInject.newBuilder()
                  .setAppInfo(
                    com.example.proto.remote.RemoteAppInfo.newBuilder()
                      .setCounter(1)
                      .setAppPackage("com.google.android.youtube.tv")
                      .setLabel("YouTube")
                      .build()
                  )
                  .setTextFieldStatus(
                    com.example.proto.remote.RemoteTextFieldStatus.newBuilder()
                      .setCounterField(1)
                      .setValue("")
                      .setLabel("YouTube")
                      .build()
                  )
                  .build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, imeAppMsg)

          keepAliveLatch.await(3, java.util.concurrent.TimeUnit.SECONDS)
          client.close()
        } catch (_: Throwable) {
        } finally {
          try {
            serverSocket.close()
          } catch (_: Exception) {
          }
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected &&
          viewModel.uiState.value.activeTvAppLabel == "YouTube"
      },
    )
    assertEquals("YouTube", viewModel.uiState.value.activeTvAppLabel)
    assertTrue(viewModel.uiState.value.verifiedOnTvShortcutIds.contains("youtube"))

    keepAliveLatch.countDown()
    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `ssl credentials DataStore encrypts payloads at rest, persists paired TV credentials across reloads, and updates DHCP IP`() {
    kotlinx.coroutines.runBlocking {
      val context = ApplicationProvider.getApplicationContext<Context>()
      val store1 = com.example.remote.data.SslCredentialsDataStore(context)
      store1.clearAll()

      val fakePkcs12 = "PRIVATE_KEY_MATERIAL_BYTES_0123456789".toByteArray()
      val identity =
        com.example.remote.data.StoredDeviceSslIdentity(
          deviceTag = "A1B2C3D4",
          subjectCn = "CN=YV-TV Remote-A1B2C3D4, O=YourView, OU=yourview.in",
          clientCertFingerprintSha256 = "11223344556677889900AABBCCDDEEFF11223344556677889900AABBCCDDEEFF",
          pkcs12Bytes = fakePkcs12,
          createdAtMs = 1_700_000_000_000L,
        )
      store1.saveDeviceIdentity(identity)

      val pairedCred =
        com.example.remote.data.PairedTvSslCredential(
          tvKey = "192.168.1.42",
          ipAddress = "192.168.1.42",
          controlPort = 6466,
          serverName = "Living Room OLED TV",
          serverCertFingerprintSha256 = "AABBCCDDEEFF00112233445566778899AABBCCDDEEFF00112233445566778899",
          clientDeviceTag = "A1B2C3D4",
          clientCertFingerprintSha256 = identity.clientCertFingerprintSha256,
          pairingTokenHash = "SECRET_PAIRING_TOKEN_HASH_XYZ987",
          pkcs12Bytes = fakePkcs12,
          pairedAtMs = 1_700_000_001_000L,
          lastConnectedAtMs = 1_700_000_001_000L,
        )
      store1.savePairedCredential(pairedCred)

      // Raw DataStore file on disk MUST be AES-GCM encrypted (no plaintext secrets or IP/names)
      assertTrue("Expected DataStore file to exist on disk", store1.dataStoreFile.exists())
      val rawDiskText = store1.dataStoreFile.readBytes().toString(Charsets.ISO_8859_1)
      assertFalse("Raw DataStore must NOT contain plaintext private key bytes", rawDiskText.contains("PRIVATE_KEY_MATERIAL"))
      assertFalse("Raw DataStore must NOT contain plaintext pairing token", rawDiskText.contains("SECRET_PAIRING_TOKEN_HASH_XYZ987"))
      assertFalse("Raw DataStore must NOT contain plaintext TV name", rawDiskText.contains("Living Room OLED TV"))

      // Fresh instance reloads exact encrypted identity & paired TV credentials
      val store2 = com.example.remote.data.SslCredentialsDataStore(context)
      val loadedIdentity = store2.getDeviceIdentity()
      assertNotNull(loadedIdentity)
      assertEquals("A1B2C3D4", loadedIdentity!!.deviceTag)
      assertTrue(fakePkcs12.contentEquals(loadedIdentity.pkcs12Bytes))

      val byHost = store2.getPairedCredentialByHost("192.168.1.42")
      assertNotNull(byHost)
      assertEquals("Living Room OLED TV", byHost!!.serverName)
      assertEquals("SECRET_PAIRING_TOKEN_HASH_XYZ987", byHost.pairingTokenHash)
      assertTrue(fakePkcs12.contentEquals(byHost.pkcs12Bytes))

      val byFingerprint =
        store2.getPairedCredentialByServerFingerprint(pairedCred.serverCertFingerprintSha256)
      assertNotNull(byFingerprint)
      assertEquals("192.168.1.42", byFingerprint!!.ipAddress)

      // DHCP IP migration preserves paired credentials under the TV's new IP
      store2.updatePairedHostAddress("192.168.1.42", "192.168.1.99", 6466)
      org.junit.Assert.assertNull(store2.getPairedCredentialByHost("192.168.1.42"))
      val migrated = store2.getPairedCredentialByHost("192.168.1.99")
      assertNotNull(migrated)
      assertEquals("SECRET_PAIRING_TOKEN_HASH_XYZ987", migrated!!.pairingTokenHash)
      assertTrue(store2.hasPairedCredential("192.168.1.99", pairedCred.serverCertFingerprintSha256))
    }
  }

  @Test
  fun `certificate manager migrates legacy pkcs12 file into encrypted DataStore without losing identity`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val store = com.example.remote.data.SslCredentialsDataStore(context)
    kotlinx.coroutines.runBlocking { store.clearAll() }

    // Create a valid identity, export it to the legacy .p12 path, then clear DataStore
    val seedManager = CertificateManager(context, store)
    val seedKeyStore = seedManager.ensureClientIdentity()
    val expectedPubKey = seedManager.getClientRsaPublicKey()
    val legacyFile = java.io.File(context.filesDir, CertificateManager.KEYSTORE_FILE_NAME)
    java.io.FileOutputStream(legacyFile).use { out ->
      seedKeyStore.store(out, "yvtv_remote_keystore_pass".toCharArray())
    }
    assertTrue(legacyFile.exists())
    kotlinx.coroutines.runBlocking { store.clearAll() }

    // Fresh CertificateManager must migrate legacy .p12 into encrypted DataStore and delete legacy file
    val migratedManager = CertificateManager(context, store)
    val migratedPubKey = migratedManager.getClientRsaPublicKey()
    assertEquals(expectedPubKey.modulus, migratedPubKey.modulus)
    assertEquals(expectedPubKey.publicExponent, migratedPubKey.publicExponent)
    assertFalse("Legacy plaintext .p12 file should be deleted after migration", legacyFile.exists())
    assertNotNull(
      "Migrated identity must now live in encrypted DataStore",
      kotlinx.coroutines.runBlocking { store.getDeviceIdentity() },
    )
  }

  @Test
  fun `previously paired TV with stored DataStore SSL credential reconnects automatically without asking for pairing code`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val store = com.example.remote.data.SslCredentialsDataStore(app)
    kotlinx.coroutines.runBlocking { store.clearAll() }

    // Pre-populate encrypted DataStore as if this TV was paired in a previous session
    val certManager = CertificateManager(app, store)
    val serverKeyStore = certManager.ensureClientIdentity()
    val serverCert = serverKeyStore.getCertificate(CertificateManager.KEY_ALIAS) as java.security.cert.X509Certificate
    val serverFingerprint = CertificateManager.computeCertFingerprintSha256(serverCert)
    val savedCred =
      certManager.savePairedTvCredential(
        ipAddress = "127.0.0.1",
        controlPort = 6466,
        serverName = "Bedroom Android TV",
        serverCertFingerprintSha256 = serverFingerprint,
        pairingTokenHash = "PAIRED_SESSION_TOKEN_HASH",
      )
    assertTrue(certManager.hasStoredCredentialForHost("127.0.0.1"))
    assertEquals("PAIRED_SESSION_TOKEN_HASH", savedCred.pairingTokenHash)

    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val attemptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val keepAliveLatch = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && attemptCount.get() < 2) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val idx = attemptCount.incrementAndGet()
            client.startHandshake()
            if (idx == 1) {
              // Simulate transient early drop (e.g. TV busy or another device briefly active)
              client.close()
            } else {
              val cfg =
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteConfigure(
                    com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                  )
                  .build()
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
              keepAliveLatch.await(3, java.util.concurrent.TimeUnit.SECONDS)
              client.close()
            }
          }
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 6_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    // Notice: SavedConnections SharedPreferences is EMPTY, ONLY encrypted DataStore has the TV credential!
    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Bedroom Android TV")

    assertTrue(
      "Expected previously paired TV (from DataStore) to auto-reconnect without pairing prompt, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        assertFalse(
          "Must NEVER show pairing prompt for TV with stored DataStore SSL credentials",
          viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Pairing,
        )
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )

    keepAliveLatch.countDown()
    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `hardware volume keys, live TV volume telemetry, URL casting, and Share to TV intent work end to end`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedMessages = java.util.concurrent.CopyOnWriteArrayList<com.example.proto.remote.RemoteMessage>()
    val keepAliveLatch = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          val cfg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)

          // Push TV volume state telemetry (level 18 / 50, muted = true)
          val volTelemetry =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteSetVolumeLevel(
                com.example.proto.remote.RemoteSetVolumeLevel.newBuilder()
                  .setVolumeLevel(18)
                  .setVolumeMax(50)
                  .setVolumeMuted(true)
                  .setPlayerModel("LivingRoomAudio")
                  .build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, volTelemetry)

          val reader =
            Thread {
              try {
                while (true) {
                  val bytes = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(client.inputStream) ?: break
                  val msg = com.example.proto.remote.RemoteMessage.parseFrom(bytes)
                  receivedMessages.add(msg)
                }
              } catch (_: Throwable) {
              }
            }.apply { start() }

          keepAliveLatch.await(5, java.util.concurrent.TimeUnit.SECONDS)
          client.close()
          reader.join(500L)
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 6_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected &&
          viewModel.uiState.value.tvVolumeState.isAvailable
      },
    )

    // Verify live TV volume telemetry
    val volState = viewModel.uiState.value.tvVolumeState
    assertEquals(18, volState.level)
    assertEquals(50, volState.max)
    assertTrue(volState.isMuted)

    // On Hub screen, hardware volume buttons stay with Android system
    viewModel.openConnectionHub()
    assertFalse(viewModel.handleHardwareVolumeKey(isVolumeUp = true))

    // On Remote screen, hardware volume buttons control TV volume
    viewModel.openRemoteScreen()
    assertTrue(viewModel.handleHardwareVolumeKey(isVolumeUp = true))
    assertTrue(
      pumpMainLooperUntil {
        receivedMessages.any {
          it.hasRemoteKeyInject() &&
            it.remoteKeyInject.keyCode == com.example.proto.remote.RemoteKeyCode.KEYCODE_VOLUME_UP
        }
      },
    )

    // Turning off hardware volume toggle yields back to Android system
    viewModel.updateHardwareVolumeKeysEnabled(false)
    assertFalse(viewModel.handleHardwareVolumeKey(isVolumeUp = false))

    // Launch custom website/URL on TV (normalized to https://)
    viewModel.launchUrlOnTv("imdb.com")
    assertTrue(
      pumpMainLooperUntil {
        receivedMessages.any {
          it.hasRemoteAppLinkLaunchRequest() &&
            it.remoteAppLinkLaunchRequest.appLink == "https://imdb.com"
        }
      },
    )

    // Share-to-TV intent extracts link from shared text and sends it directly to TV
    viewModel.handleIncomingShareText("Watch this awesome trailer https://youtu.be/dQw4w9WgXcQ right now")
    assertTrue(
      pumpMainLooperUntil {
        receivedMessages.any {
          it.hasRemoteAppLinkLaunchRequest() &&
            it.remoteAppLinkLaunchRequest.appLink == "https://youtu.be/dQw4w9WgXcQ"
        }
      },
    )

    keepAliveLatch.countDown()
    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `remote client measures RTT latency telemetry, TCP reachability probe detects open ports, and mDNS PTR query builds valid DNS packet`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()

      // 1. Verify active mDNS PTR query packet structure (RFC 6762)
      val packet =
        com.example.remote.discovery.TvDiscoveryManager.buildMdnsPtrQueryPacket(
          "_androidtvremote2._tcp.local"
        )
      assertTrue("mDNS query packet too short", packet.size >= 38)
      assertEquals(0, packet[4].toInt())
      assertEquals(1, packet[5].toInt()) // QDCOUNT = 1
      val len = packet.size
      assertEquals(0x00, packet[len - 4].toInt() and 0xFF)
      assertEquals(0x0C, packet[len - 3].toInt() and 0xFF) // QTYPE PTR (12)
      assertEquals(0x00, packet[len - 2].toInt() and 0xFF)
      assertEquals(0x01, packet[len - 1].toInt() and 0xFF) // QCLASS IN (1)

      // 2. Verify WifiNetworkBinder fast TCP reachability probe on open vs closed ports
      val probeServer = java.net.ServerSocket(0)
      val probePort = probeServer.localPort
      assertTrue(
        com.example.remote.protocol.WifiNetworkBinder.isHostTcpReachable(
          context = app,
          host = "127.0.0.1",
          port = probePort,
          timeoutMs = 300,
        )
      )
      probeServer.close()
      assertFalse(
        com.example.remote.protocol.WifiNetworkBinder.isHostTcpReachable(
          context = app,
          host = "127.0.0.1",
          port = probePort,
          timeoutMs = 200,
        )
      )

      // 3. Verify RemoteControlClient populates connectionLatencyMs on handshake + ping/pong and clears on disconnect
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}
          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}
          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply { needClientAuth = false }

      val pongSentLatch = java.util.concurrent.CountDownLatch(1)
      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)

            val input = client.inputStream
            while (!client.isClosed) {
              val bytes = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(bytes)
              if (msg.hasRemotePingRequest()) {
                Thread.sleep(15L)
                val pong =
                  com.example.proto.remote.RemoteMessage.newBuilder()
                    .setRemotePingResponse(
                      com.example.proto.remote.RemotePingResponse.newBuilder()
                        .setVal1(msg.remotePingRequest.val1)
                        .build()
                    )
                    .build()
                com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, pong)
                pongSentLatch.countDown()
              }
            }
            client.close()
          } catch (_: Throwable) {
          } finally {
            try { serverSocket.close() } catch (_: Exception) {}
          }
        }.apply { start() }

      val client =
        com.example.remote.protocol.RemoteControlClient(
          certificateManager = certManager,
          appContext = app,
          keepaliveIntervalMs = 70L,
          socketReadTimeoutMs = 150,
          staleConnectionTimeoutMs = 2_000L,
        )
      client.connect("127.0.0.1", serverSocket.localPort)

      assertTrue(pongSentLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
      val deadline = System.currentTimeMillis() + 2_000L
      while (System.currentTimeMillis() < deadline && client.connectionLatencyMs.value == null) {
        kotlinx.coroutines.delay(15L)
      }
      val measuredLatency = client.connectionLatencyMs.value
      assertNotNull("Expected live latency telemetry", measuredLatency)
      assertTrue("Expected positive latency, got $measuredLatency", (measuredLatency ?: 0) >= 1)

      client.disconnect()
      assertEquals(null, client.connectionLatencyMs.value)
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `viewModel auto-heals connection immediately when mDNS discovery reveals a new DHCP IP for the active TV`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val newServerSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val migratedConnectLatch = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          val client = newServerSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          val cfg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
          migratedConnectLatch.countDown()
          Thread.sleep(600L)
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { newServerSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    // Seed a saved TV pointing at a dead local port so initial connect drops cleanly, then simulate DHCP discovery moving it to newServerSocket.localPort
    val deadPortSocket = java.net.ServerSocket(0)
    val oldDeadPort = deadPortSocket.localPort
    deadPortSocket.close()

    val store = RemotePreferencesStore(app)
    val saved =
      store.upsertConnection(
        profileId = RemotePreferencesStore.DEFAULT_PROFILE_ID,
        customName = "OLED Living Room",
        deviceName = "BRAVIA OLED",
        ipAddress = "127.0.0.1",
        port = oldDeadPort,
      )
    store.setLastConnectedTvId(saved.id)

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    assertTrue(
      "Expected initial connect attempt to closed port to enter auto-heal Connecting or Error, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        val status = viewModel.uiState.value.connectionStatus
        (status is com.example.remote.ui.ConnectionStatus.Connecting && status.isSilentAutoHeal) ||
          status is com.example.remote.ui.ConnectionStatus.Error
      },
    )

    // Discovery reports the same TV name on its new DHCP port
    viewModel.refreshSavedTvIpsFromDiscovery(
      listOf(
        com.example.remote.discovery.DiscoveredTv(
          serviceName = "BRAVIA OLED",
          displayName = "BRAVIA OLED",
          ipAddress = "127.0.0.1",
          port = newServerSocket.localPort,
        )
      )
    )

    assertTrue(
      "Expected ViewModel Connected on migrated TV endpoint (latch=${migratedConnectLatch.count}, status=${viewModel.uiState.value.connectionStatus})",
      pumpMainLooperUntil {
        migratedConnectLatch.count == 0L &&
          (viewModel.uiState.value.connectionStatus as? com.example.remote.ui.ConnectionStatus.Connected)?.port ==
            newServerSocket.localPort
      },
    )

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `viewModel coalesces rapid multi-key wake clicks into a single TLS reconnect and delivers all keys`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val receivedKeys =
      java.util.Collections.synchronizedList(mutableListOf<com.example.proto.remote.RemoteKeyCode>())
    val threeKeysLatch = java.util.concurrent.CountDownLatch(3)

    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 4) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val num = acceptCount.incrementAndGet()
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
            if (num <= 3) {
              Thread.sleep(60L)
              client.close()
            } else {
              val input = client.inputStream
              while (!client.isClosed) {
                val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
                val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
                if (msg.hasRemoteKeyInject()) {
                  receivedKeys.add(msg.remoteKeyInject.keyCode)
                  threeKeysLatch.countDown()
                }
              }
              client.close()
            }
          }
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 8_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        val status = viewModel.uiState.value.connectionStatus
        status is com.example.remote.ui.ConnectionStatus.Error && status.isRapidDropLoop
      }
    )
    assertEquals(3, acceptCount.get())

    // Tap 3 keys rapidly while paused/disconnected — all 3 must share 1 coalesced reconnect and all arrive.
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_UP)
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_DOWN)
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_CENTER)

    assertTrue(
      "Expected all 3 rapid wake keys delivered, got $receivedKeys",
      pumpMainLooperUntil {
        threeKeysLatch.count == 0L &&
          viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )
    assertEquals(4, acceptCount.get())
    assertTrue(receivedKeys.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_UP))
    assertTrue(receivedKeys.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_DOWN))
    assertTrue(receivedKeys.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_CENTER))

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `viewModel auto-reconnects when sleeping TV re-advertises mDNS on exact same IP and port`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val fourthAlive = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 4) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val num = acceptCount.incrementAndGet()
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
            if (num <= 3) {
              Thread.sleep(60L)
              client.close()
            } else {
              fourthAlive.await(4, java.util.concurrent.TimeUnit.SECONDS)
              client.close()
            }
          }
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 8_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Sony Bravia")
    assertTrue(
      pumpMainLooperUntil {
        val status = viewModel.uiState.value.connectionStatus
        status is com.example.remote.ui.ConnectionStatus.Error && status.isRapidDropLoop
      }
    )

    // TV wakes from sleep and re-advertises mDNS on the exact same IP & port
    viewModel.refreshSavedTvIpsFromDiscovery(
      listOf(
        com.example.remote.discovery.DiscoveredTv(
          serviceName = "Sony Bravia",
          displayName = "Sony Bravia",
          ipAddress = "127.0.0.1",
          port = serverSocket.localPort,
        )
      )
    )
    assertTrue(
      "Expected automatic reconnect on same-IP TV mDNS wake, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )
    assertEquals(4, acceptCount.get())

    fourthAlive.countDown()
    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `viewModel clears pause on phone sleep-wake cycle and hardware volume key wakes and sends volume up`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val volumeUpLatch = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 7) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val num = acceptCount.incrementAndGet()
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
            when {
              num <= 3 -> {
                Thread.sleep(80L)
                client.close()
              }
              num == 4 -> {
                // Keep phone-wake connection alive briefly, then drop 3 more times to test hardware volume wake
                Thread.sleep(160L)
                client.close()
              }
              num <= 6 -> {
                Thread.sleep(80L)
                client.close()
              }
              else -> {
                val input = client.inputStream
                while (!client.isClosed) {
                  val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
                  val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
                  if (msg.hasRemoteKeyInject() &&
                    msg.remoteKeyInject.keyCode == com.example.proto.remote.RemoteKeyCode.KEYCODE_VOLUME_UP
                  ) {
                    volumeUpLatch.countDown()
                  }
                }
                client.close()
              }
            }
          }
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 8_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Bedroom TV")
    assertTrue(
      pumpMainLooperUntil {
        val status = viewModel.uiState.value.connectionStatus
        status is com.example.remote.ui.ConnectionStatus.Error && status.isRapidDropLoop
      }
    )

    // Real phone sleep/wake cycle clears pause and auto-reconnects
    viewModel.onAppBackgrounded()
    viewModel.onAppForegrounded()
    assertTrue(
      "Expected phone sleep/wake cycle to recover to Connected",
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )

    // Wait for server drops 4..6 to hit rapid-drop pause again, then wake & send via hardware Volume Up
    assertTrue(
      "Expected second rapid-drop pause after wake, got ${viewModel.uiState.value.connectionStatus}",
      pumpMainLooperUntil(timeoutMs = 10_000L) {
        val status = viewModel.uiState.value.connectionStatus
        status is com.example.remote.ui.ConnectionStatus.Error && status.isRapidDropLoop
      }
    )
    viewModel.openRemoteScreen()
    assertTrue(viewModel.handleHardwareVolumeKey(isVolumeUp = true))
    assertTrue(
      "Expected hardware volume key to wake connection and deliver KEYCODE_VOLUME_UP",
      pumpMainLooperUntil {
        volumeUpLatch.count == 0L &&
          viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `session detects silent TV sleep after server-initiated pings stop via proactive keepalive ping`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}
          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}
          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply { needClientAuth = false }

      val proactiveClientPingsReceived = java.util.concurrent.atomic.AtomicInteger(0)
      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
            // Send 1 server ping so serverSendsPings becomes true, then go silent (sleep without TCP FIN)
            val ping =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemotePingRequest(
                  com.example.proto.remote.RemotePingRequest.newBuilder().setVal1(1).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, ping)

            val input = client.inputStream
            while (!client.isClosed) {
              val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
              if (msg.hasRemotePingRequest()) {
                proactiveClientPingsReceived.incrementAndGet()
                // Intentionally do NOT respond to simulate sleeping/frozen TV
              }
            }
            client.close()
          } catch (_: Throwable) {
          } finally {
            try { serverSocket.close() } catch (_: Exception) {}
          }
        }.apply { start() }

      val client =
        com.example.remote.protocol.RemoteControlClient(
          certificateManager = certManager,
          keepaliveIntervalMs = 120L,
          socketReadTimeoutMs = 100,
          staleConnectionTimeoutMs = 5_000L, // Long stale timeout; unanswered keepalives (2 * 120ms) must trigger first
        )
      client.connect("127.0.0.1", serverSocket.localPort)
      val deadline = System.currentTimeMillis() + 3_000L
      while (System.currentTimeMillis() < deadline && !client.isConnectionHealthy()) {
        kotlinx.coroutines.delay(20L)
      }
      assertTrue(client.isConnectionHealthy())

      // Wait until keepalive detects the silent sleeping TV via unanswered proactive pings
      val dropDeadline = System.currentTimeMillis() + 3_000L
      while (
        System.currentTimeMillis() < dropDeadline &&
        client.sessionEvent.value !is com.example.remote.protocol.RemoteControlClient.SessionEvent.ConnectionLost
      ) {
        kotlinx.coroutines.delay(25L)
      }
      assertTrue(
        "Expected ConnectionLost after silent TV sleep, got ${client.sessionEvent.value}",
        client.sessionEvent.value is com.example.remote.protocol.RemoteControlClient.SessionEvent.ConnectionLost,
      )
      assertTrue(
        "Expected proactive keepalive pings to be sent once TV went silent, got ${proactiveClientPingsReceived.get()}",
        proactiveClientPingsReceived.get() >= 2,
      )

      client.disconnect()
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `viewModel detects half-open sleeping TV socket on key click and reconnects cleanly to deliver command`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun checkServerTrusted(
          chain: Array<out java.security.cert.X509Certificate>?,
          authType: String?,
        ) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val deliveredOnSecondSocketLatch = java.util.concurrent.CountDownLatch(1)
    val droppedOnDeadFirstSocket = java.util.concurrent.atomic.AtomicBoolean(false)
    val serverThread =
      Thread {
        try {
          while (!serverSocket.isClosed && acceptCount.get() < 2) {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            val num = acceptCount.incrementAndGet()
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
            val ping =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemotePingRequest(
                  com.example.proto.remote.RemotePingRequest.newBuilder().setVal1(1).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, ping)

            val input = client.inputStream
            while (!client.isClosed) {
              val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
              if (num == 1) {
                // First socket simulates silent half-open TV sleep: ignore pings and never expect keys here
                if (msg.hasRemoteKeyInject()) {
                  droppedOnDeadFirstSocket.set(true)
                }
              } else if (msg.hasRemoteKeyInject() &&
                msg.remoteKeyInject.keyCode == com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_CENTER
              ) {
                deliveredOnSecondSocketLatch.countDown()
              }
            }
            client.close()
          }
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 6_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    // Give reader loop a brief moment to process server ping request, then simulate silent TV sleep (> 6s silence)
    Thread.sleep(100L)
    viewModel.simulateSocketSilenceForTest()

    // Click DPAD_CENTER while first socket looks "Connected" but is silently dead -> must fail fast via ping,
    // reconnect cleanly (socket #2), and deliver DPAD_CENTER to socket #2 instead of dropping on socket #1!
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_CENTER)
    assertTrue(
      "Expected key click to detect half-open stale socket, reconnect to socket #2, and deliver DPAD_CENTER",
      pumpMainLooperUntil {
        deliveredOnSecondSocketLatch.count == 0L &&
          acceptCount.get() == 2 &&
          viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      },
    )
    assertFalse("Key must not be silently written to the dead half-open socket", droppedOnDeadFirstSocket.get())

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `tv app shortcuts accurately distinguish android tv packages from web domains`() {
    assertTrue(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("com.google.android.youtube.tv"))
    assertTrue(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("com.jio.jioplay.tv"))
    assertTrue(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("tv.twitch.android.app"))
    assertTrue(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("in.stage.tv"))
    assertTrue(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("com.discovery.discoveryplus.in"))

    assertFalse(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("tubitv.com"))
    assertFalse(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("tv.apple.com"))
    assertFalse(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("aha.video"))
    assertFalse(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("app.plex.tv"))
    assertFalse(com.example.remote.data.TvAppShortcuts.isPackageIdentifier("hoichoi.tv"))
  }

  @Test
  fun `buildLaunchPlan prioritizes detected packages verified app links and market launch over leanback intents`() {
    val hotstar = com.example.remote.data.TvAppShortcuts.all.first { it.id == "hotstar" }
    val defaultPlan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(hotstar)
    val firstAppLinkIdx = defaultPlan.nativeCandidates.indexOfFirst { it == "https://www.hotstar.com" }
    val firstMarketIdx = defaultPlan.nativeCandidates.indexOfFirst { it.startsWith("market://launch?id=") }
    val firstLeanbackIdx = defaultPlan.nativeCandidates.indexOfFirst { it.contains("LEANBACK_LAUNCHER") }
    assertTrue("Expected verified Hotstar App Link candidate", firstAppLinkIdx >= 0)
    assertTrue("Expected market://launch fallback candidate", firstMarketIdx >= 0)
    assertTrue("Expected LEANBACK_LAUNCHER intent candidate", firstLeanbackIdx >= 0)
    assertTrue(
      "Expected App Link ($firstAppLinkIdx) and market://launch ($firstMarketIdx) to precede LEANBACK_LAUNCHER ($firstLeanbackIdx)",
      firstAppLinkIdx < firstLeanbackIdx && firstMarketIdx < firstLeanbackIdx,
    )
    assertTrue(
      "Expected corrected in.startv.hotstaronly package variant in hotstar candidates",
      defaultPlan.nativeCandidates.any { it.contains("in.startv.hotstaronly") },
    )

    val detectedPlan =
      com.example.remote.data.TvAppShortcuts.buildLaunchPlan(
        hotstar,
        detectedPackages = listOf("in.startv.hotstaronly"),
      )
    assertTrue(
      "Expected detected TV package to be placed first in launch candidates",
      detectedPlan.nativeCandidates.first().contains("in.startv.hotstaronly"),
    )

    val playUrlShortcut =
      com.example.remote.data.TvAppShortcut(
        id = "custom_play",
        name = "SonyLIV",
        badge = "SL",
        appLink = "https://play.google.com/store/apps/details?id=com.sonyliv.tv",
        accentColor = androidx.compose.ui.graphics.Color(0xFF0066FF),
        packageNames = emptyList(),
        isCustom = true,
      )
    val playPlan = com.example.remote.data.TvAppShortcuts.buildLaunchPlan(playUrlShortcut)
    assertTrue(playPlan.nativeCandidates.any { it.contains("package=com.sonyliv.tv") })
    assertTrue(playPlan.nativeCandidates.any { it.contains("package=com.sonyliv") })
    assertEquals(
      "https://play.google.com/store/apps/details?id=com.sonyliv.tv",
      playPlan.browserFallback,
    )
  }

  @Test
  fun `remote control client returns FAILED when TV rejects browser fallback and matches normalized error URIs`() {
    kotlinx.coroutines.runBlocking {
      val app = ApplicationProvider.getApplicationContext<android.app.Application>()
      val certManager = CertificateManager(app)
      val serverKeyStore = certManager.ensureClientIdentity()
      val kmf =
        javax.net.ssl.KeyManagerFactory.getInstance(
          javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
        ).apply {
          init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
        }
      val trustAll =
        object : javax.net.ssl.X509TrustManager {
          override fun checkClientTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}
          override fun checkServerTrusted(
            chain: Array<out java.security.cert.X509Certificate>?,
            authType: String?,
          ) {}
          override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
        }
      val serverSslContext =
        javax.net.ssl.SSLContext.getInstance("TLS").apply {
          init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
        }
      val serverSocket =
        (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
          .apply { needClientAuth = false }

      val serverThread =
        Thread {
          try {
            val client = serverSocket.accept() as javax.net.ssl.SSLSocket
            client.startHandshake()
            val cfg =
              com.example.proto.remote.RemoteMessage.newBuilder()
                .setRemoteConfigure(
                  com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
                )
                .build()
            com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)

            val input = client.inputStream
            while (!client.isClosed) {
              val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
              val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
              if (msg.hasRemoteAppLinkLaunchRequest()) {
                val requested = msg.remoteAppLinkLaunchRequest.appLink
                // Simulate TV having no browser and echoing URI with a trailing slash difference
                val echoedUri = if (requested.startsWith("https://")) "${requested.trimEnd('/')}/" else requested
                val errMsg =
                  com.example.proto.remote.RemoteMessage.newBuilder()
                    .setRemoteError(
                      com.example.proto.remote.RemoteError.newBuilder()
                        .setValue(true)
                        .setMessage(
                          com.example.proto.remote.RemoteMessage.newBuilder()
                            .setRemoteAppLinkLaunchRequest(
                              com.example.proto.remote.RemoteAppLinkLaunchRequest.newBuilder()
                                .setAppLink(echoedUri)
                                .build()
                            )
                            .build()
                        )
                        .build()
                    )
                    .build()
                com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, errMsg)
              }
            }
            client.close()
          } catch (_: Throwable) {
          } finally {
            try { serverSocket.close() } catch (_: Exception) {}
          }
        }.apply { start() }

      val client = com.example.remote.protocol.RemoteControlClient(certificateManager = certManager)
      client.connect("127.0.0.1", serverSocket.localPort)
      val deadline = System.currentTimeMillis() + 3_000L
      while (System.currentTimeMillis() < deadline && !client.isConnectionHealthy()) {
        kotlinx.coroutines.delay(20L)
      }
      assertTrue(client.isConnectionHealthy())

      val plan =
        com.example.remote.data.OttLaunchPlan(
          nativeCandidates = listOf("intent:#Intent;action=android.intent.action.MAIN;package=com.missing.app;end"),
          browserFallback = "https://missing-app.example.com",
        )
      val outcome = client.launchAppWithPlan(plan)
      assertEquals(
        "Browser fallback rejected by TV must return FAILED instead of OPENED_IN_BROWSER",
        com.example.remote.protocol.OttLaunchOutcome.FAILED,
        outcome,
      )

      client.disconnect()
      serverThread.join(1_500L)
    }
  }

  @Test
  fun `preferences store filters invalid saved connections and clamps invalid ports`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val prefs = context.getSharedPreferences("yvtv_remote_prefs", Context.MODE_PRIVATE)
    prefs.edit().putString(
      "saved_tv_connections_json",
      """
      [
        {"id":"","profileId":"prof_home","customName":"Bad","deviceName":"Bad","ipAddress":"192.168.1.2","port":6466,"lastConnectedAt":1},
        {"id":"tv_no_ip","profileId":"prof_home","customName":"NoIP","deviceName":"NoIP","ipAddress":"   ","port":6466,"lastConnectedAt":2},
        {"id":"tv_bad_port","profileId":"prof_home","customName":"Living","deviceName":"Living","ipAddress":"192.168.1.99","port":-5,"lastConnectedAt":3}
      ]
      """.trimIndent(),
    ).commit()

    val store = RemotePreferencesStore(context)
    val loaded = store.loadSavedConnections()
    assertEquals(1, loaded.size)
    assertEquals("tv_bad_port", loaded.first().id)
    assertEquals(6466, loaded.first().port)
  }

  @Test
  fun `host port validation and Play Store package extraction handle valid and malformed inputs`() {
    assertTrue(com.example.remote.ui.isValidTvHostInput("192.168.1.42"))
    assertTrue(com.example.remote.ui.isValidTvHostInput("127.0.0.1"))
    assertTrue(com.example.remote.ui.isValidTvHostInput("bravia-living.local"))
    assertFalse(com.example.remote.ui.isValidTvHostInput(""))
    assertFalse(com.example.remote.ui.isValidTvHostInput("192.168."))
    assertFalse(com.example.remote.ui.isValidTvHostInput("192.168.1"))
    assertFalse(com.example.remote.ui.isValidTvHostInput("999.168.1.1"))
    assertFalse(com.example.remote.ui.isValidTvHostInput("192.168.1.1:6466"))

    assertTrue(com.example.remote.ui.isValidPortInput("6466"))
    assertTrue(com.example.remote.ui.isValidPortInput("1"))
    assertTrue(com.example.remote.ui.isValidPortInput("65535"))
    assertFalse(com.example.remote.ui.isValidPortInput("0"))
    assertFalse(com.example.remote.ui.isValidPortInput("70000"))
    assertFalse(com.example.remote.ui.isValidPortInput(""))

    assertEquals(
      "com.tubitv",
      com.example.remote.ui.extractPackageIdFromInput("https://play.google.com/store/apps/details?id=com.tubitv"),
    )
    assertEquals(
      "com.sonyliv.tv",
      com.example.remote.ui.extractPackageIdFromInput("market://details?id=com.sonyliv.tv"),
    )
    assertEquals(
      "com.plexapp.android",
      com.example.remote.ui.extractPackageIdFromInput("com.plexapp.android"),
    )
    assertEquals("", com.example.remote.ui.extractPackageIdFromInput("https://www.netflix.com"))
  }

  @Test
  fun `voice command parser supports channel numbers, watch verb, subtitles, and rejects search`() {
    val channelCmd = com.example.remote.voice.VoiceCommandParser.parse("Channel 24")
    assertTrue(channelCmd is com.example.remote.voice.ParsedVoiceCommand.SendKeySequence)
    val seq = channelCmd as com.example.remote.voice.ParsedVoiceCommand.SendKeySequence
    assertEquals(
      listOf(
        com.example.proto.remote.RemoteKeyCode.KEYCODE_2,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_4,
      ),
      seq.keys,
    )
    assertEquals("Channel 24", seq.label)

    val watchCmd = com.example.remote.voice.VoiceCommandParser.parse("Watch Netflix")
    assertTrue(watchCmd is com.example.remote.voice.ParsedVoiceCommand.OpenOttApp)
    assertEquals("netflix", (watchCmd as com.example.remote.voice.ParsedVoiceCommand.OpenOttApp).shortcut.id)

    val subsCmd = com.example.remote.voice.VoiceCommandParser.parse("Subtitles on")
    assertTrue(subsCmd is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_CAPTIONS,
      (subsCmd as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val exitCmd = com.example.remote.voice.VoiceCommandParser.parse("exit")
    assertTrue(exitCmd is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_BACK,
      (exitCmd as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val globalSearchCmd = com.example.remote.voice.VoiceCommandParser.parse("search on tv")
    assertTrue(globalSearchCmd is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_SEARCH,
      (globalSearchCmd as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val querySearchCmd = com.example.remote.voice.VoiceCommandParser.parse("search comedy movies")
    assertTrue(querySearchCmd is com.example.remote.voice.ParsedVoiceCommand.SearchTv)
    assertEquals(
      "comedy movies",
      (querySearchCmd as com.example.remote.voice.ParsedVoiceCommand.SearchTv).query,
    )

    val searchInYouTubeCmd = com.example.remote.voice.VoiceCommandParser.parse("play lofi beats on YouTube")
    assertTrue(searchInYouTubeCmd is com.example.remote.voice.ParsedVoiceCommand.SearchInOttApp)
    assertEquals("youtube", (searchInYouTubeCmd as com.example.remote.voice.ParsedVoiceCommand.SearchInOttApp).shortcut.id)
    assertEquals("lofi beats", searchInYouTubeCmd.query)

    val playStoreCmd = com.example.remote.voice.VoiceCommandParser.parse("open play store")
    assertTrue(playStoreCmd is com.example.remote.voice.ParsedVoiceCommand.OpenOttApp)
    assertEquals("play_store", (playStoreCmd as com.example.remote.voice.ParsedVoiceCommand.OpenOttApp).shortcut.id)
  }

  @Test
  fun `retryCurrentTarget preserves saved deviceName and migrates to fresher mDNS IP`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val keepAlive = java.util.concurrent.CountDownLatch(1)
    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          val cfg =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(
                com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, cfg)
          val start =
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteStart(
                com.example.proto.remote.RemoteStart.newBuilder().setStarted(true).build()
              )
              .build()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, start)
          keepAlive.await(5, java.util.concurrent.TimeUnit.SECONDS)
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    val prefsStore = RemotePreferencesStore(app)
    val saved =
      prefsStore.upsertConnection(
        profileId = "prof_home",
        customName = "Living Room OLED",
        deviceName = "BRAVIA-4K-Living",
        ipAddress = "10.0.0.77",
        port = serverSocket.localPort,
      )

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    val uiStateField = com.example.remote.ui.RemoteViewModel::class.java.getDeclaredField("_uiState")
    uiStateField.isAccessible = true
    @Suppress("UNCHECKED_CAST")
    val stateFlow = uiStateField.get(viewModel) as kotlinx.coroutines.flow.MutableStateFlow<com.example.remote.ui.RemoteUiState>
    stateFlow.value =
      stateFlow.value.copy(
        discoveredTvs =
          listOf(
            com.example.remote.discovery.DiscoveredTv(
              serviceName = "BRAVIA-4K-Living",
              displayName = "BRAVIA-4K-Living",
              ipAddress = "127.0.0.1",
              port = serverSocket.localPort,
            )
          ),
        connectionStatus =
          com.example.remote.ui.ConnectionStatus.Error(
            message = "Unreachable",
            targetIp = saved.ipAddress,
            targetPort = saved.port,
            targetName = saved.customName,
          ),
      )

    viewModel.retryCurrentTarget()

    val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
    val deadline = System.currentTimeMillis() + 5_000L
    while (System.currentTimeMillis() < deadline &&
      viewModel.uiState.value.connectionStatus !is com.example.remote.ui.ConnectionStatus.Connected
    ) {
      mainLooperShadow.idle()
      Thread.sleep(25L)
      mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
    }

    val status = viewModel.uiState.value.connectionStatus
    assertTrue("Expected Connected after mDNS IP migration on retry, got $status", status is com.example.remote.ui.ConnectionStatus.Connected)
    assertEquals("127.0.0.1", (status as com.example.remote.ui.ConnectionStatus.Connected).ipAddress)

    keepAlive.countDown()
    viewModel.disconnect()
    mainLooperShadow.idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `extractFirstUrlOrLink and looksLikeUrlOrLink handle copied links, bare domains, packages, and plain queries`() {
    assertEquals(
      "https://youtu.be/dQw4w9WgXcQ",
      com.example.remote.data.TvAppShortcuts.extractFirstUrlOrLink("Check out https://youtu.be/dQw4w9WgXcQ!"),
    )
    assertEquals(
      "https://www.netflix.com/title/80057281",
      com.example.remote.data.TvAppShortcuts.extractFirstUrlOrLink("www.netflix.com/title/80057281"),
    )
    assertEquals(
      "https://youtube.com/watch?v=abc123",
      com.example.remote.data.TvAppShortcuts.extractFirstUrlOrLink("youtube.com/watch?v=abc123"),
    )
    assertEquals(
      "market://details?id=com.netflix.ninja",
      com.example.remote.data.TvAppShortcuts.extractFirstUrlOrLink("com.netflix.ninja"),
    )
    org.junit.Assert.assertNull(com.example.remote.data.TvAppShortcuts.extractFirstUrlOrLink("Dune Part 2"))
    assertTrue(com.example.remote.data.TvAppShortcuts.looksLikeUrlOrLink("imdb.com/title/tt15239678"))
    assertFalse(com.example.remote.data.TvAppShortcuts.looksLikeUrlOrLink("action movies 2025"))
  }

  @Test
  fun `buildSearchLaunchPlan generates app deep links and web search fallbacks across Smart TV apps`() {
    val yt = com.example.remote.data.TvAppShortcuts.findMetadataPreset("youtube")!!
    val ytPlan = com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(yt, "lofi beats")!!
    assertTrue(ytPlan.nativeCandidates.any { it.contains("vnd.youtube://results?search_query=lofi%20beats") })
    assertTrue(ytPlan.nativeCandidates.any { it.contains("com.google.android.youtube.tv") && it.contains("search_query=lofi%20beats") })
    assertEquals("https://www.youtube.com/results?search_query=lofi%20beats", ytPlan.browserFallback)

    val netflix = com.example.remote.data.TvAppShortcuts.findMetadataPreset("netflix")!!
    val netflixPlan = com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(netflix, "Stranger Things")!!
    assertTrue(netflixPlan.nativeCandidates.any { it.contains("com.netflix.ninja") && it.contains("Stranger%20Things") })
    assertEquals("https://www.netflix.com/search?q=Stranger%20Things", netflixPlan.browserFallback)

    val hotstar = com.example.remote.data.TvAppShortcuts.findMetadataPreset("hotstar")!!
    val hotstarPlan = com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(hotstar, "IPL")!!
    assertTrue(hotstarPlan.nativeCandidates.any { it.contains("in.startv.hotstar") && it.contains("search_query=IPL") })
    assertEquals("https://www.jiohotstar.com/in/explore?search_query=IPL", hotstarPlan.browserFallback)

    val spotify = com.example.remote.data.TvAppShortcuts.findMetadataPreset("spotify")!!
    val spotifyPlan = com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(spotify, "Arijit Singh")!!
    assertTrue(spotifyPlan.nativeCandidates.any { it == "spotify:search:Arijit%20Singh" })
    assertEquals("https://open.spotify.com/search/Arijit%20Singh", spotifyPlan.browserFallback)

    val custom =
      com.example.remote.data.TvAppShortcut(
        id = "custom_tubi",
        name = "Tubi",
        badge = "TB",
        appLink = "https://tubitv.com",
        accentColor = androidx.compose.ui.graphics.Color.Yellow,
        isCustom = true,
      )
    val customPlan = com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(custom, "comedy")!!
    assertEquals("https://tubitv.com/search?q=comedy", customPlan.browserFallback)
  }

  @Test
  fun `remoteClient sendTextInput tracks IME counters and emits RemoteImeBatchEdit with Enter`() = kotlinx.coroutines.runBlocking {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedText = java.util.concurrent.atomic.AtomicReference<String?>(null)
    val receivedImeCounter = java.util.concurrent.atomic.AtomicInteger(-1)
    val receivedFieldCounter = java.util.concurrent.atomic.AtomicInteger(-1)
    val sawEnterKey = java.util.concurrent.atomic.AtomicBoolean(false)
    val imeReceivedLatch = java.util.concurrent.CountDownLatch(2)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build())
              .build(),
          )
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteImeKeyInject(
                com.example.proto.remote.RemoteImeKeyInject.newBuilder()
                  .setTextFieldStatus(
                    com.example.proto.remote.RemoteTextFieldStatus.newBuilder()
                      .setCounterField(7)
                      .setStart(0)
                      .setEnd(0)
                      .setValue("")
                      .build()
                  )
                  .build()
              )
              .build(),
          )
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteImeShowRequest(
                com.example.proto.remote.RemoteImeShowRequest.newBuilder()
                  .setRemoteTextFieldStatus(
                    com.example.proto.remote.RemoteTextFieldStatus.newBuilder()
                      .setCounterField(7)
                      .setStart(0)
                      .setEnd(0)
                      .setValue("")
                      .build()
                  )
                  .build()
              )
              .build(),
          )
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteImeBatchEdit()) {
              val batch = msg.remoteImeBatchEdit
              receivedImeCounter.set(batch.imeCounter)
              receivedFieldCounter.set(batch.fieldCounter)
              if (batch.editInfoCount > 0) {
                receivedText.set(batch.getEditInfo(0).textFieldStatus.value)
              }
              imeReceivedLatch.countDown()
            } else if (msg.hasRemoteKeyInject() &&
              msg.remoteKeyInject.keyCode == com.example.proto.remote.RemoteKeyCode.KEYCODE_ENTER
            ) {
              sawEnterKey.set(true)
              imeReceivedLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    val client = com.example.remote.protocol.RemoteControlClient(certManager)
    client.connect("127.0.0.1", serverSocket.localPort)

    val deadline = System.currentTimeMillis() + 2_000L
    while (System.currentTimeMillis() < deadline && !client.isTvKeyboardOpen.value) {
      kotlinx.coroutines.delay(20L)
    }
    assertTrue(client.isConnectionHealthy())
    assertTrue("Expected isTvKeyboardOpen to become true", client.isTvKeyboardOpen.value)

    val sent = client.sendTextInput("interstellar", submitEnter = true)
    assertTrue(sent)
    assertTrue(imeReceivedLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
    assertEquals("interstellar", receivedText.get())
    assertEquals(7, receivedFieldCounter.get())
    assertTrue(receivedImeCounter.get() >= 0)
    assertTrue(sawEnterKey.get())

    client.disconnect()
    serverThread.join(1_500L)
  }

  @Test
  fun `RemoteViewModel openSearchSheet live draft and injectClipboardContentToTv inject directly onto TV`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedKeyCodes = java.util.Collections.synchronizedList(mutableListOf<com.example.proto.remote.RemoteKeyCode>())
    val receivedBatchTexts = java.util.Collections.synchronizedList(mutableListOf<String>())
    val receivedAppLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
    val doneLatch = java.util.concurrent.CountDownLatch(3)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build())
              .build(),
          )
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteStart(com.example.proto.remote.RemoteStart.newBuilder().setStarted(true).build())
              .build(),
          )
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteKeyInject()) {
              val key = msg.remoteKeyInject.keyCode
              receivedKeyCodes.add(key)
              if (key == com.example.proto.remote.RemoteKeyCode.KEYCODE_SEARCH) {
                com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                  client.outputStream,
                  com.example.proto.remote.RemoteMessage.newBuilder()
                    .setRemoteImeShowRequest(
                      com.example.proto.remote.RemoteImeShowRequest.newBuilder()
                        .setRemoteTextFieldStatus(
                          com.example.proto.remote.RemoteTextFieldStatus.newBuilder()
                            .setCounterField(2)
                            .setValue("")
                            .build()
                        )
                        .build()
                    )
                    .build(),
                )
                doneLatch.countDown()
              }
            } else if (msg.hasRemoteImeBatchEdit()) {
              val text = msg.remoteImeBatchEdit.getEditInfo(0).textFieldStatus.value
              receivedBatchTexts.add(text)
              doneLatch.countDown()
            } else if (msg.hasRemoteAppLinkLaunchRequest()) {
              receivedAppLinks.add(msg.remoteAppLinkLaunchRequest.appLink)
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                client.outputStream,
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteError(
                    com.example.proto.remote.RemoteError.newBuilder().setValue(false).build()
                  )
                  .build(),
              )
              doneLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    // Opening textpad does NOT hijack active TV app with KEYCODE_SEARCH;
    // explicit triggerGlobalTvSearch opens TV Search and activates TV IME.
    viewModel.openSearchSheet(true)
    pumpMainLooperUntil(150L) { false }
    assertFalse(receivedKeyCodes.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_SEARCH))
    viewModel.triggerGlobalTvSearch("")
    assertTrue(
      pumpMainLooperUntil {
        receivedKeyCodes.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_SEARCH) &&
          viewModel.uiState.value.isTvKeyboardOpen
      }
    )
    viewModel.openSearchSheet(true)

    // Typing updates the TV text field live via RemoteImeBatchEdit
    viewModel.onSearchDraftChanged("interstellar")
    assertTrue(
      pumpMainLooperUntil {
        receivedBatchTexts.contains("interstellar")
      }
    )

    // Pasting a copied URL directly injects/launches it onto TV without showing it in app
    viewModel.injectClipboardContentToTv("Check out https://youtu.be/dQw4w9WgXcQ")
    assertTrue(
      pumpMainLooperUntil {
        receivedAppLinks.contains("https://youtu.be/dQw4w9WgXcQ")
      }
    )
    assertEquals("", viewModel.uiState.value.tvSearchDraft)
    assertFalse(viewModel.uiState.value.showSearchSheet)

    // Pasting plain text directly injects it into TV text box + Enter without keeping it in app
    viewModel.injectClipboardContentToTv("oppenheimer")
    assertTrue(doneLatch.await(4, java.util.concurrent.TimeUnit.SECONDS))
    assertTrue(
      pumpMainLooperUntil {
        receivedBatchTexts.contains("oppenheimer")
      }
    )
    assertEquals("", viewModel.uiState.value.tvSearchDraft)

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `remoteClient injectDeltaKeycodes handles additions and backspaces on non-IME TV apps`() = kotlinx.coroutines.runBlocking {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedKeys = java.util.Collections.synchronizedList(mutableListOf<com.example.proto.remote.RemoteKeyCode>())
    val keysLatch = java.util.concurrent.CountDownLatch(2)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build())
              .build(),
          )
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteKeyInject()) {
              receivedKeys.add(msg.remoteKeyInject.keyCode)
              keysLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    val client = com.example.remote.protocol.RemoteControlClient(certManager)
    client.connect("127.0.0.1", serverSocket.localPort)
    val deadline = System.currentTimeMillis() + 2_000L
    while (System.currentTimeMillis() < deadline && !client.isConnectionHealthy()) {
      kotlinx.coroutines.delay(20L)
    }
    assertTrue(client.isConnectionHealthy())

    assertTrue(client.injectDeltaKeycodes("ca", "cat"))
    assertTrue(client.injectDeltaKeycodes("cat", "ca"))
    assertTrue(keysLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
    assertEquals(
      listOf(
        com.example.proto.remote.RemoteKeyCode.KEYCODE_T,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_DEL,
      ),
      receivedKeys.toList(),
    )
    assertEquals(
      "Spider-Man's \"Home\"...",
      com.example.remote.protocol.RemoteControlClient.normalizeForTvKeycodes("Spider–Man’s “Home”…"),
    )

    client.disconnect()
    serverThread.join(1_500L)
  }

  @Test
  fun `buildUrlInjectionPlan builds native TV app intents for youtu be, shorts, and OTT URLs`() {
    val ytShortPlan =
      com.example.remote.data.TvAppShortcuts.buildUrlInjectionPlan("https://youtu.be/dQw4w9WgXcQ")
    assertTrue(ytShortPlan.nativeCandidates.contains("vnd.youtube://dQw4w9WgXcQ"))
    assertTrue(
      ytShortPlan.nativeCandidates.any {
        it.contains("com.google.android.youtube.tv") && it.contains("dQw4w9WgXcQ")
      }
    )
    assertEquals("https://www.youtube.com/watch?v=dQw4w9WgXcQ", ytShortPlan.browserFallback)

    val shortsPlan =
      com.example.remote.data.TvAppShortcuts.buildUrlInjectionPlan("https://www.youtube.com/shorts/abc987")
    assertTrue(shortsPlan.nativeCandidates.contains("vnd.youtube://abc987"))

    val netflixPlan =
      com.example.remote.data.TvAppShortcuts.buildUrlInjectionPlan("https://www.netflix.com/title/80057281")
    assertTrue(
      netflixPlan.nativeCandidates.any {
        it.contains("com.netflix.ninja") && it.contains("80057281")
      }
    )
    assertEquals("https://www.netflix.com/title/80057281", netflixPlan.browserFallback)
  }

  @Test
  fun `injectClipboardContentToTv falls back to native app deep link when TV rejects raw https URL`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
    val deepLinkLatch = java.util.concurrent.CountDownLatch(1)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build())
              .build(),
          )
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteStart(com.example.proto.remote.RemoteStart.newBuilder().setStarted(true).build())
              .build(),
          )
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteAppLinkLaunchRequest()) {
              val link = msg.remoteAppLinkLaunchRequest.appLink
              receivedLinks.add(link)
              val reject = link.startsWith("https://youtu.be/")
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                client.outputStream,
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteError(
                    com.example.proto.remote.RemoteError.newBuilder()
                      .setValue(reject)
                      .setMessage(msg)
                      .build()
                  )
                  .build(),
              )
              if (link.startsWith("vnd.youtube://")) {
                deepLinkLatch.countDown()
              }
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    viewModel.injectClipboardContentToTv("https://youtu.be/dQw4w9WgXcQ")
    assertTrue(
      pumpMainLooperUntil {
        receivedLinks.contains("https://youtu.be/dQw4w9WgXcQ") &&
          receivedLinks.contains("vnd.youtube://dQw4w9WgXcQ")
      }
    )
    assertTrue(deepLinkLatch.await(2, java.util.concurrent.TimeUnit.SECONDS))

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `TV RemoteImeShowRequest auto-opens mobile keyboard and incremental sync avoids stale echo lag`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedEdits = java.util.Collections.synchronizedList(mutableListOf<Triple<Int, Int, String>>())
    val sentAppsAndLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
    val closeKeyboardTrigger = java.util.concurrent.CountDownLatch(1)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(639).build())
              .build(),
          )
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteStart(com.example.proto.remote.RemoteStart.newBuilder().setStarted(true).build())
              .build(),
          )
          // Simulate TV user clicking Search inside TV Browser -> RemoteImeShowRequest arrives
          Thread.sleep(80L)
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteImeShowRequest(
                com.example.proto.remote.RemoteImeShowRequest.newBuilder()
                  .setRemoteTextFieldStatus(
                    com.example.proto.remote.RemoteTextFieldStatus.newBuilder()
                      .setCounterField(11)
                      .setValue("")
                      .build()
                  )
                  .build()
              )
              .build(),
          )
          // Immediately follow with an app-info-only RemoteImeKeyInject (common on Android TV);
          // must NOT close the newly opened keyboard within grace window.
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteImeKeyInject(
                com.example.proto.remote.RemoteImeKeyInject.newBuilder()
                  .setAppInfo(
                    com.example.proto.remote.RemoteAppInfo.newBuilder()
                      .setCounter(4)
                      .setAppPackage("com.tv.browser")
                      .setLabel("TV Browser")
                      .build()
                  )
                  .build()
              )
              .build(),
          )

          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteImeBatchEdit()) {
              val obj = msg.remoteImeBatchEdit.getEditInfo(0).textFieldStatus
              receivedEdits.add(Triple(obj.start, obj.end, obj.value))
              if (obj.value == "a") {
                // Send stale echo "a" slightly after client moved forward
                com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                  client.outputStream,
                  com.example.proto.remote.RemoteMessage.newBuilder()
                    .setRemoteImeKeyInject(
                      com.example.proto.remote.RemoteImeKeyInject.newBuilder()
                        .setAppInfo(
                          com.example.proto.remote.RemoteAppInfo.newBuilder()
                            .setCounter(4)
                            .setAppPackage("com.tv.browser")
                            .setLabel("TV Browser")
                            .build()
                        )
                        .setTextFieldStatus(
                          com.example.proto.remote.RemoteTextFieldStatus.newBuilder()
                            .setCounterField(11)
                            .setValue("a")
                            .build()
                        )
                        .build()
                    )
                    .build(),
                )
              }
            } else if (msg.hasRemoteKeyInject() &&
              msg.remoteKeyInject.keyCode == com.example.proto.remote.RemoteKeyCode.KEYCODE_ENTER
            ) {
              // Simulate TV switching to Netflix (custom keyboard app with no text field)
              Thread.sleep(600L)
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                client.outputStream,
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteImeKeyInject(
                    com.example.proto.remote.RemoteImeKeyInject.newBuilder()
                      .setAppInfo(
                        com.example.proto.remote.RemoteAppInfo.newBuilder()
                          .setCounter(5)
                          .setAppPackage("com.netflix.ninja")
                          .setLabel("Netflix")
                          .build()
                      )
                      .build()
                  )
                  .build(),
              )
              closeKeyboardTrigger.countDown()
            } else if (msg.hasRemoteAppLinkLaunchRequest()) {
              sentAppsAndLinks.add(msg.remoteAppLinkLaunchRequest.appLink)
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                client.outputStream,
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteError(
                    com.example.proto.remote.RemoteError.newBuilder()
                      .setValue(false)
                      .setMessage(msg)
                      .build()
                  )
                  .build(),
              )
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.dismissWelcomeScreen()
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected &&
          !viewModel.uiState.value.showConnectionHub
      }
    )

    // 1. Clicking Search on TV Browser auto-opens mobile SmartSearchSheet!
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.isTvKeyboardOpen && viewModel.uiState.value.showSearchSheet
      }
    )

    // 2. Incremental live edits send only the suffix delta without replacing from 0
    viewModel.onSearchDraftChanged("a")
    assertTrue(pumpMainLooperUntil { receivedEdits.any { it.third == "a" } })
    viewModel.onSearchDraftChanged("ab")
    assertTrue(pumpMainLooperUntil { receivedEdits.any { it == Triple(1, 1, "b") } })

    // 3. Submit switches TV to Netflix; submitting inside Netflix routes directly to Netflix Search
    viewModel.submitTvSearch("ab")
    assertTrue(closeKeyboardTrigger.await(4, java.util.concurrent.TimeUnit.SECONDS))
    assertTrue(
      pumpMainLooperUntil {
        !viewModel.uiState.value.isTvKeyboardOpen &&
          viewModel.uiState.value.activeTvPackage == "com.netflix.ninja"
      }
    )
    viewModel.openSearchSheet(true)
    viewModel.submitTvSearch("stranger things")
    assertTrue(
      pumpMainLooperUntil {
        sentAppsAndLinks.any {
          it.contains("com.netflix.ninja") && it.contains("stranger%20things")
        }
      }
    )

    // 4. Play Store and TV Browser quick search plans resolve cleanly
    val playStorePlan =
      com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(
        com.example.remote.data.TvAppShortcuts.findMetadataPreset("play_store")!!,
        "vlc player",
      )!!
    assertTrue(playStorePlan.nativeCandidates.contains("market://search?q=vlc%20player&c=apps"))
    val webPlan =
      com.example.remote.data.TvAppShortcuts.buildSearchLaunchPlan(
        com.example.remote.data.TvAppShortcuts.findMetadataPreset("web_search")!!,
        "weather today",
      )!!
    assertEquals("https://www.google.com/search?q=weather%20today", webPlan.browserFallback)

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `play console release audit verifies manifest permissions, optional hardware features, and app title`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertTrue("Play Store app title must be <= 30 chars", appName.length in 1..30)
    assertFalse("App title must not be all caps", appName == appName.uppercase())

    val pkgInfo =
      @Suppress("DEPRECATION")
      context.packageManager.getPackageInfo(
        context.packageName,
        android.content.pm.PackageManager.GET_PERMISSIONS or
          android.content.pm.PackageManager.GET_CONFIGURATIONS,
      )
    val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
    val prohibitedPermissions =
      setOf(
        android.Manifest.permission.READ_EXTERNAL_STORAGE,
        android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
        "android.permission.READ_MEDIA_IMAGES",
        "android.permission.READ_MEDIA_VIDEO",
        "android.permission.REQUEST_INSTALL_PACKAGES",
        "android.permission.QUERY_ALL_PACKAGES",
      )
    prohibitedPermissions.forEach { forbidden ->
      assertFalse("Manifest must not request $forbidden", forbidden in permissions)
    }

    val expectedOptionalFeatures =
      listOf(
        "android.hardware.microphone",
        "android.hardware.location",
        "android.hardware.location.gps",
        "android.hardware.location.network",
        "android.hardware.wifi",
      )
    val featuresByName = pkgInfo.reqFeatures?.associateBy { it.name }.orEmpty()
    expectedOptionalFeatures.forEach { featureName ->
      val info = featuresByName[featureName]
      assertNotNull("Expected optional uses-feature $featureName in manifest", info)
      assertEquals(
        "Hardware feature $featureName must have required=false",
        0,
        info!!.flags and android.content.pm.FeatureInfo.FLAG_REQUIRED,
      )
    }
  }

  @Test
  fun `ServerCapturingTrustManager enforces client rejection, RSA cert validation, and SHA-256 pinning`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val certManager = CertificateManager(context)
    val ks = certManager.ensureClientIdentity()
    val cert = ks.getCertificate(CertificateManager.KEY_ALIAS) as java.security.cert.X509Certificate
    val expectedFp = CertificateManager.computeCertFingerprintSha256(cert)

    val unpinned = CertificateManager.ServerCapturingTrustManager()
    unpinned.checkServerTrusted(arrayOf(cert), "RSA")
    assertEquals(expectedFp, unpinned.capturedServerCertFingerprintSha256)
    assertNotNull(unpinned.capturedServerPublicKey)

    var clientRejected = false
    try {
      unpinned.checkClientTrusted(arrayOf(cert), "RSA")
    } catch (_: java.security.cert.CertificateException) {
      clientRejected = true
    }
    assertTrue("checkClientTrusted must throw CertificateException", clientRejected)

    var emptyRejected = false
    try {
      unpinned.checkServerTrusted(emptyArray(), "RSA")
    } catch (_: java.security.cert.CertificateException) {
      emptyRejected = true
    }
    assertTrue("Empty certificate chain must throw CertificateException", emptyRejected)

    val matchingPin = CertificateManager.ServerCapturingTrustManager(expectedServerFingerprintSha256 = expectedFp)
    matchingPin.checkServerTrusted(arrayOf(cert), "RSA")
    assertEquals(expectedFp, matchingPin.capturedServerCertFingerprintSha256)

    val mismatchedPin =
      CertificateManager.ServerCapturingTrustManager(
        expectedServerFingerprintSha256 = "00112233445566778899AABBCCDDEEFF00112233445566778899AABBCCDDEEFF"
      )
    var mismatchRejected = false
    try {
      mismatchedPin.checkServerTrusted(arrayOf(cert), "RSA")
    } catch (_: java.security.cert.CertificateException) {
      mismatchRejected = true
    }
    assertTrue("Mismatched SHA-256 server fingerprint must throw CertificateException", mismatchRejected)
  }

  @Test
  fun `active session silent for 10s delivers voice netflix launch and ordered keys without reconnecting`() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val acceptCount = java.util.concurrent.atomic.AtomicInteger(0)
    val receivedAppLinks = java.util.Collections.synchronizedList(mutableListOf<String>())
    val receivedKeys = java.util.Collections.synchronizedList(mutableListOf<com.example.proto.remote.RemoteKeyCode>())
    val allDeliveredLatch = java.util.concurrent.CountDownLatch(4)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          acceptCount.incrementAndGet()
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build())
              .build(),
          )
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteStart(com.example.proto.remote.RemoteStart.newBuilder().setStarted(true).build())
              .build(),
          )
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemotePingRequest()) {
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                client.outputStream,
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemotePingResponse(
                    com.example.proto.remote.RemotePingResponse.newBuilder()
                      .setVal1(msg.remotePingRequest.val1)
                      .build()
                  )
                  .build(),
              )
            } else if (msg.hasRemoteAppLinkLaunchRequest()) {
              receivedAppLinks.add(msg.remoteAppLinkLaunchRequest.appLink)
              com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
                client.outputStream,
                com.example.proto.remote.RemoteMessage.newBuilder()
                  .setRemoteError(
                    com.example.proto.remote.RemoteError.newBuilder()
                      .setValue(false)
                      .setMessage(msg)
                      .build()
                  )
                  .build(),
              )
              allDeliveredLatch.countDown()
            } else if (msg.hasRemoteKeyInject()) {
              receivedKeys.add(msg.remoteKeyInject.keyCode)
              allDeliveredLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    // Simulate 10s silence (normal idle between TV heartbeats, well within 18s tolerance)
    viewModel.simulateSocketSilenceForTest(10_000L)

    // Voice launch for Netflix + ordered burst of navigation keys must all succeed on the original socket
    viewModel.onVoiceFinalResult("open Netflix")
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_UP)
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_RIGHT)
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_CENTER)

    assertTrue(
      "Expected voice Netflix launch and 3 ordered keys on single socket",
      pumpMainLooperUntil {
        allDeliveredLatch.count == 0L &&
          receivedAppLinks.isNotEmpty() &&
          receivedKeys.size >= 3
      },
    )
    assertEquals(1, acceptCount.get())
    assertNull(viewModel.uiState.value.voiceState.errorMessage)
    assertTrue(
      "Expected Netflix custom scheme or leanback intent first, got $receivedAppLinks",
      receivedAppLinks.first().startsWith("nflx://") || receivedAppLinks.first().contains("com.netflix.ninja"),
    )
    assertEquals(
      listOf(
        com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_UP,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_RIGHT,
        com.example.proto.remote.RemoteKeyCode.KEYCODE_DPAD_CENTER,
      ),
      receivedKeys.toList(),
    )

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }

  @Test
  fun `TV AV and Input press plus HDMI voice commands work end-to-end and handle TV rejection fallback`() {
    val tvAvVoice = com.example.remote.voice.VoiceCommandParser.parse("TV AV")
    assertTrue(tvAvVoice is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT,
      (tvAvVoice as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val hdmi2Voice = com.example.remote.voice.VoiceCommandParser.parse("switch to HDMI 2")
    assertTrue(hdmi2Voice is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_2,
      (hdmi2Voice as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val av1Voice = com.example.remote.voice.VoiceCommandParser.parse("AV 1")
    assertTrue(av1Voice is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_1,
      (av1Voice as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val liveTvVoice = com.example.remote.voice.VoiceCommandParser.parse("Live TV")
    assertTrue(liveTvVoice is com.example.remote.voice.ParsedVoiceCommand.SendKey)
    assertEquals(
      com.example.proto.remote.RemoteKeyCode.KEYCODE_TV,
      (liveTvVoice as com.example.remote.voice.ParsedVoiceCommand.SendKey).keyCode,
    )

    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val certManager = CertificateManager(app)
    val serverKeyStore = certManager.ensureClientIdentity()
    val kmf =
      javax.net.ssl.KeyManagerFactory.getInstance(
        javax.net.ssl.KeyManagerFactory.getDefaultAlgorithm()
      ).apply {
        init(serverKeyStore, "yvtv_remote_keystore_pass".toCharArray())
      }
    val trustAll =
      object : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<out java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
      }
    val serverSslContext =
      javax.net.ssl.SSLContext.getInstance("TLS").apply {
        init(kmf.keyManagers, arrayOf<javax.net.ssl.TrustManager>(trustAll), null)
      }
    val serverSocket =
      (serverSslContext.serverSocketFactory.createServerSocket(0) as javax.net.ssl.SSLServerSocket)
        .apply { needClientAuth = false }

    val receivedKeys =
      java.util.Collections.synchronizedList(mutableListOf<com.example.proto.remote.RemoteKeyCode>())
    val keysLatch = java.util.concurrent.CountDownLatch(2)

    val serverThread =
      Thread {
        try {
          val client = serverSocket.accept() as javax.net.ssl.SSLSocket
          client.startHandshake()
          com.example.remote.protocol.DelimitedStreamHelper.writeMessage(
            client.outputStream,
            com.example.proto.remote.RemoteMessage.newBuilder()
              .setRemoteConfigure(com.example.proto.remote.RemoteConfigure.newBuilder().setCode1(622).build())
              .build(),
          )
          val input = client.inputStream
          while (!client.isClosed) {
            val frame = com.example.remote.protocol.DelimitedStreamHelper.readDelimitedBytes(input) ?: break
            val msg = com.example.proto.remote.RemoteMessage.parseFrom(frame)
            if (msg.hasRemoteKeyInject()) {
              val code = msg.remoteKeyInject.keyCode
              receivedKeys.add(code)
              if (code == com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT) {
                val rejectMsg =
                  com.example.proto.remote.RemoteMessage.newBuilder()
                    .setRemoteError(
                      com.example.proto.remote.RemoteError.newBuilder()
                        .setValue(true)
                        .setMessage(msg)
                        .build()
                    )
                    .build()
                com.example.remote.protocol.DelimitedStreamHelper.writeMessage(client.outputStream, rejectMsg)
              }
              keysLatch.countDown()
            }
          }
          client.close()
        } catch (_: Throwable) {
        } finally {
          try { serverSocket.close() } catch (_: Exception) {}
        }
      }.apply { start() }

    fun pumpMainLooperUntil(timeoutMs: Long = 5_000L, condition: () -> Boolean): Boolean {
      val mainLooperShadow = org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper())
      val deadline = System.currentTimeMillis() + timeoutMs
      while (System.currentTimeMillis() < deadline) {
        mainLooperShadow.idle()
        if (condition()) return true
        Thread.sleep(25L)
        mainLooperShadow.idleFor(java.time.Duration.ofMillis(25))
      }
      mainLooperShadow.idle()
      return condition()
    }

    val viewModel = com.example.remote.ui.RemoteViewModel(app)
    viewModel.connectManualIp("127.0.0.1", serverSocket.localPort, "Living Room TV")
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.connectionStatus is com.example.remote.ui.ConnectionStatus.Connected
      }
    )

    viewModel.onInputSourcePressed()
    assertTrue(viewModel.uiState.value.showInputSourceSheet)

    viewModel.openInputSourceSheet(false)
    assertFalse(viewModel.uiState.value.showInputSourceSheet)

    // When TV rejects KEYCODE_TV_INPUT, keyRejectionEvents re-opens source sheet automatically with guidance
    assertTrue(
      pumpMainLooperUntil {
        viewModel.uiState.value.showInputSourceSheet &&
          viewModel.uiState.value.statusBannerMessage.orEmpty().contains("HDMI", ignoreCase = true)
      }
    )

    // Selecting HDMI 1 delivers KEYCODE_TV_INPUT_HDMI_1 cleanly to the TV
    viewModel.sendKey(com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_1)
    assertTrue("Expected TV_INPUT and TV_INPUT_HDMI_1 to reach TV", keysLatch.await(3, java.util.concurrent.TimeUnit.SECONDS))
    assertTrue(receivedKeys.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT))
    assertTrue(receivedKeys.contains(com.example.proto.remote.RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_1))

    viewModel.disconnect()
    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
    serverThread.join(1_500L)
  }
}
