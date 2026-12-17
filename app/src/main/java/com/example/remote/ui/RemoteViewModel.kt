package com.example.remote.ui

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.proto.remote.RemoteDirection
import com.example.proto.remote.RemoteKeyCode
import androidx.compose.ui.graphics.Color
import com.example.remote.data.AppSettings
import com.example.remote.data.CustomOttIconStyle
import com.example.remote.data.DetectedTvApp
import com.example.remote.data.OttBrandResolver
import com.example.remote.data.PreferredPadMode
import com.example.remote.data.RemotePreferencesStore
import com.example.remote.data.RemoteUiPreferences
import com.example.remote.data.SavedTvConnection
import com.example.remote.data.SslCredentialsDataStore
import com.example.remote.data.TvAppShortcut
import com.example.remote.data.TvAppShortcuts
import com.example.remote.data.TvDetectedAppSync
import com.example.remote.data.UiLayoutPreset
import com.example.remote.data.UserProfile
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.RemoteAccentTheme
import com.example.remote.discovery.DiscoveredTv
import com.example.remote.discovery.TvDiscoveryManager
import com.example.remote.feedback.FeedbackCue
import com.example.remote.feedback.FeedbackManager
import com.example.remote.protocol.CertificateManager
import com.example.remote.protocol.OttLaunchOutcome
import com.example.remote.protocol.PairingClient
import com.example.remote.protocol.RemoteControlClient
import com.example.remote.protocol.TvVolumeState
import com.example.remote.protocol.WifiNetworkBinder
import com.example.remote.voice.ParsedVoiceCommand
import com.example.remote.voice.VoiceCommandParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

enum class RemoteInputMode {
  DPAD,
  TOUCHPAD,
}

sealed class ConnectionStatus {
  data object Disconnected : ConnectionStatus()
  data class Connecting(
    val targetName: String,
    val ipAddress: String,
    val port: Int,
    val isSilentAutoHeal: Boolean = false,
  ) : ConnectionStatus()

  data class Pairing(
    val targetIp: String,
    val controlPort: Int,
    val defaultName: String,
    val customName: String,
    val serverName: String,
    val errorMessage: String? = null,
    val isSubmitting: Boolean = false,
  ) : ConnectionStatus()

  data class Connected(
    val displayName: String,
    val deviceName: String,
    val ipAddress: String,
    val port: Int,
  ) : ConnectionStatus()

  data class Error(
    val message: String,
    val targetIp: String? = null,
    val targetPort: Int = RemoteControlClient.DEFAULT_REMOTE_PORT,
    val targetName: String? = null,
    val isRapidDropLoop: Boolean = false,
    val diagnosticDetail: String? = null,
  ) : ConnectionStatus()
}

data class PendingConnectionTarget(
  val ipAddress: String,
  val controlPort: Int,
  val deviceName: String,
  val customName: String,
  val profileId: String,
)

data class VoiceInputUiState(
  val showVoiceSheet: Boolean = false,
  val isListening: Boolean = false,
  val isExecuting: Boolean = false,
  val rmsLevel: Float = 0f,
  val partialTranscript: String = "",
  val lastTranscript: String = "",
  val pendingActionLabel: String? = null,
  val executedActionLabel: String? = null,
  val errorMessage: String? = null,
)

data class RemoteUiState(
  val connectionStatus: ConnectionStatus = ConnectionStatus.Disconnected,
  val discoveredTvs: List<DiscoveredTv> = emptyList(),
  val isScanning: Boolean = false,
  val scanError: String? = null,
  val profiles: List<UserProfile> = emptyList(),
  val activeProfileId: String = RemotePreferencesStore.DEFAULT_PROFILE_ID,
  val savedConnections: List<SavedTvConnection> = emptyList(),
  val settings: AppSettings = AppSettings(),
  val uiPreferences: RemoteUiPreferences = RemoteUiPreferences(),
  val inputMode: RemoteInputMode = RemoteInputMode.DPAD,
  val showWelcomeScreen: Boolean = true,
  val showConnectionHub: Boolean = true,
  val showSettingsSheet: Boolean = false,
  val showCustomizeUiSheet: Boolean = false,
  val showOttAppsSheet: Boolean = false,
  val showSearchSheet: Boolean = false,
  val showInputSourceSheet: Boolean = false,
  val isTvKeyboardOpen: Boolean = false,
  val tvSearchDraft: String = "",
  val activeTvAppLabel: String = "",
  val activeTvPackage: String = "",
  val tvVolumeState: TvVolumeState = TvVolumeState(),
  val voiceState: VoiceInputUiState = VoiceInputUiState(),
  val statusBannerMessage: String? = null,
  val detectedTvShortcuts: List<TvAppShortcut> = emptyList(),
  val verifiedOnTvShortcutIds: Set<String> = emptySet(),
  val connectionLatencyMs: Int? = null,
  val onlineSavedTvIds: Set<String> = emptySet(),
  val isWifiConnected: Boolean = true,
)

class RemoteViewModel(application: Application) : AndroidViewModel(application) {

  private val sslCredentialsStore = SslCredentialsDataStore(application)
  private val certificateManager = CertificateManager(application, sslCredentialsStore)
  private val discoveryManager = TvDiscoveryManager(application)
  private val pairingClient = PairingClient(certificateManager, application)
  private val remoteClient = RemoteControlClient(certificateManager, application)
  private val prefsStore = RemotePreferencesStore(application)
  private val feedbackManager = FeedbackManager(application)

  private val _uiState = MutableStateFlow(RemoteUiState())
  val uiState: StateFlow<RemoteUiState> = _uiState.asStateFlow()

  private val _adTransitionEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
  val adTransitionEvents: SharedFlow<Unit> = _adTransitionEvents.asSharedFlow()

  private var activePairingSession: PairingClient.ActivePairingSession? = null
  private var pendingTarget: PendingConnectionTarget? = null
  private var lastActiveTarget: PendingConnectionTarget? = null
  private var isAppInForeground = true
  private var backgroundedAtMs = 0L
  private var wasBackgroundedSinceLastForeground = false
  private var silentAutoHealInProgress = false
  private var inFlightReconnect: CompletableDeferred<Boolean>? = null
  private var userManuallyDisconnected = false
  private var navigateToRemoteOnConnect = true
  private var autoConnectAttempted = false
  private var postPairingReconnectRetryAvailable = false
  private var pairedTvTlsRetryCount = 0
  private var unexpectedDisconnectRetryCount = 0
  private var rapidDropCount = 0
  private var lastConnectedAtMs = 0L
  private var autoReconnectPaused = false
  private var activeHeldKey: RemoteKeyCode? = null
  private var hubRequestedDiscovery = false
  private var autoReconnectJob: Job? = null
  private var connectionStabilityJob: Job? = null
  private var reachabilityProbeJob: Job? = null
  private var discoveryBurstJob: Job? = null
  private var wifiPresenceMonitorJob: Job? = null
  private var ottLaunchJob: Job? = null
  private var liveSearchSyncJob: Job? = null
  private val searchSyncMutex = Mutex()
  @Volatile private var activeVoiceCommandSeq: Long = 0L
  @Volatile private var liveSearchOpenedAtMs: Long = 0L
  @Volatile private var latestDesiredSearchDraft: String = ""
  @Volatile private var liveKeycodeInjectedDraft: String = ""
  @Volatile private var autoOpenedByTvIme: Boolean = false
  @Volatile private var dismissedImeFieldCounter: Int? = null
  private val isViewModelCleared = AtomicBoolean(false)
  private var networkCallback: ConnectivityManager.NetworkCallback? = null
  private var hasSeenInitialNetworkCallback = false
  private var sawWifiLost = false
  private var lastWifiLinkSignature = ""
  private var detectedTvAppsCache: List<DetectedTvApp> = emptyList()
  private var dismissedAutoSyncIds: Set<String> = emptySet()
  private var pairedCredentialHosts: Set<String> = emptySet()
  private val reconnectMutex = Mutex()
  private val orderedKeyDispatchChannel = Channel<suspend () -> Unit>(Channel.UNLIMITED)
  @Volatile private var pendingSharedContent: String? = null
  private val safeCoroutineHandler =
    CoroutineExceptionHandler { _, throwable ->
      if (throwable is VirtualMachineError) throw throwable
      _uiState.update { state ->
        state.copy(
          statusBannerMessage = throwable.message?.takeIf { it.isNotBlank() }
            ?: "Recovered from an unexpected remote operation error.",
        )
      }
    }

  init {
    runCatching { WifiNetworkBinder.ensureInitialized(application) }
    runCatching { loadStoredState() }
    startOrderedKeyDispatcher()
    observeSslCredentials()
    observeDiscovery()
    observeRemoteSession()
    observeKeyRejectionEvents()
    observeConnectionLatency()
    observeActiveTvAppLabel()
    observeTvVolumeState()
    observeTvKeyboardState()
    observeImeShowEvents()
    observeDetectedTvApps()
    registerNetworkCallback()
    probeSavedTvsReachability()
    attemptAutoReconnectIfEnabled()
    startWifiPresenceMonitor()
  }

  private fun startOrderedKeyDispatcher() {
    viewModelScope.launch(safeCoroutineHandler) {
      for (task in orderedKeyDispatchChannel) {
        runCatching { task() }.onFailure { err ->
          if (err is CancellationException) throw err
          if (err is VirtualMachineError) throw err
        }
      }
    }
  }

  private fun observeKeyRejectionEvents() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.keyRejectionEvents.collect { rejectedKey ->
        when (rejectedKey) {
          RemoteKeyCode.KEYCODE_TV_INPUT -> {
            _uiState.update {
              it.copy(
                showInputSourceSheet = true,
                statusBannerMessage = "TV rejected Input toggle — choose HDMI / AV source below",
              )
            }
          }
          RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_1,
          RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_2,
          RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_3,
          RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_4,
          RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_1,
          RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_2,
          RemoteKeyCode.KEYCODE_TV_INPUT_COMPONENT_1,
          RemoteKeyCode.KEYCODE_TV_INPUT_COMPONENT_2,
          RemoteKeyCode.KEYCODE_TV_INPUT_VGA_1,
          RemoteKeyCode.KEYCODE_STB_INPUT,
          RemoteKeyCode.KEYCODE_AVR_INPUT, -> {
            _uiState.update {
              it.copy(
                statusBannerMessage = "Direct port key wasn't supported by this TV — try Input Menu + D-Pad.",
              )
            }
          }
          else -> Unit
        }
      }
    }
  }

  private fun observeConnectionLatency() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.connectionLatencyMs.collect { latencyMs ->
        _uiState.update { it.copy(connectionLatencyMs = latencyMs) }
      }
    }
  }

  private fun observeSslCredentials() {
    viewModelScope.launch(safeCoroutineHandler) {
      sslCredentialsStore.pairedCredentialsFlow.collect { credentials ->
        pairedCredentialHosts =
          credentials
            .flatMap { listOf(SslCredentialsDataStore.normalizeHost(it.ipAddress), SslCredentialsDataStore.normalizeHost(it.tvKey)) }
            .filter { it.isNotEmpty() }
            .toSet()
      }
    }
  }

  private fun observeActiveTvAppLabel() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.activeTvAppLabel.collect { appLabel ->
        _uiState.update { it.copy(activeTvAppLabel = appLabel) }
      }
    }
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.activeTvPackage.collect { pkg ->
        _uiState.update { it.copy(activeTvPackage = pkg) }
      }
    }
  }

  private fun observeTvVolumeState() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.volumeState.collect { volume ->
        _uiState.update { it.copy(tvVolumeState = volume) }
      }
    }
  }

  private fun observeTvKeyboardState() {
    viewModelScope.launch(safeCoroutineHandler) {
      var wasOpen = false
      remoteClient.isTvKeyboardOpen.collect { open ->
        _uiState.update { it.copy(isTvKeyboardOpen = open) }
        val state = _uiState.value
        if (
          !wasOpen &&
          open &&
          state.showSearchSheet &&
          latestDesiredSearchDraft.isNotEmpty() &&
          remoteClient.tvImeFieldText.value != latestDesiredSearchDraft
        ) {
          enqueueLiveSearchSync()
        } else if (wasOpen && !open) {
          dismissedImeFieldCounter = null
          if (autoOpenedByTvIme && state.showSearchSheet && state.tvSearchDraft.isBlank()) {
            autoOpenedByTvIme = false
            _uiState.update { it.copy(showSearchSheet = false, tvSearchDraft = "") }
          }
        }
        wasOpen = open
      }
    }
  }

  private fun observeImeShowEvents() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.imeShowEvents.collect { signal ->
        if (signal.isExplicitShowRequest) {
          dismissedImeFieldCounter = null
        }
        val state = _uiState.value
        val canAutoPopout =
          isAppInForeground &&
            state.connectionStatus is ConnectionStatus.Connected &&
            !state.showWelcomeScreen &&
            !state.showConnectionHub &&
            !state.showSettingsSheet &&
            !state.showCustomizeUiSheet &&
            !state.showOttAppsSheet &&
            !state.voiceState.showVoiceSheet &&
            !state.showSearchSheet
        if (
          canAutoPopout &&
          (signal.isExplicitShowRequest || dismissedImeFieldCounter != signal.fieldCounter)
        ) {
          liveSearchSyncJob?.cancel()
          latestDesiredSearchDraft = ""
          liveKeycodeInjectedDraft = ""
          autoOpenedByTvIme = true
          liveSearchOpenedAtMs = System.currentTimeMillis()
          _uiState.update { it.copy(showSearchSheet = true, tvSearchDraft = "") }
        }
      }
    }
  }

  private fun observeDetectedTvApps() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.detectedTvApp.collect { signal ->
        handleDetectedTvApp(packageName = signal.packageName, label = signal.label)
      }
    }
  }

  private fun activeTvKey(): String {
    val status = _uiState.value.connectionStatus
    return when (status) {
      is ConnectionStatus.Connected -> status.ipAddress.trim().ifEmpty { "default_tv" }
      else -> lastActiveTarget?.ipAddress?.trim()?.ifEmpty { "default_tv" } ?: "default_tv"
    }
  }

  private fun publishDetectedAppsForActiveTv(tvKey: String = activeTvKey()) {
    val scoped =
      detectedTvAppsCache
        .filter { it.tvKey == tvKey }
        .sortedByDescending { it.lastSeenAt }
    val shortcuts =
      scoped
        .map { TvDetectedAppSync.toShortcut(it.packageName, it.label) }
        .distinctBy { it.id }
    val verifiedIds = shortcuts.map { it.id }.toSet()
    _uiState.update {
      it.copy(
        detectedTvShortcuts = shortcuts,
        verifiedOnTvShortcutIds = verifiedIds,
      )
    }
  }

  internal fun handleDetectedTvApp(
    packageName: String,
    label: String,
    tvKeyOverride: String? = null,
    allowAutoAdd: Boolean = true,
  ) {
    val cleanPkg = packageName.trim()
    if (!TvDetectedAppSync.isSyncableUserApp(cleanPkg)) return

    val tvKey = tvKeyOverride?.trim()?.ifEmpty { null } ?: activeTvKey()
    val cleanLabel = label.trim()
    val now = System.currentTimeMillis()
    val updatedCache =
      (detectedTvAppsCache.filterNot {
        it.tvKey == tvKey && it.packageName.equals(cleanPkg, ignoreCase = true)
      } + DetectedTvApp(tvKey = tvKey, packageName = cleanPkg, label = cleanLabel, lastSeenAt = now))
        .sortedByDescending { it.lastSeenAt }
        .take(64)
    detectedTvAppsCache = updatedCache
    prefsStore.saveDetectedTvApps(updatedCache)

    val resolvedShortcut = TvDetectedAppSync.toShortcut(cleanPkg, cleanLabel)
    val builtInIds = TvAppShortcuts.all.map { it.id }.toSet()
    val uiPrefs = _uiState.value.uiPreferences

    var autoSyncedNow = false
    if (
      allowAutoAdd &&
      uiPrefs.autoSyncTvApps &&
      resolvedShortcut.id !in dismissedAutoSyncIds &&
      resolvedShortcut.id !in uiPrefs.enabledShortcutIds
    ) {
      updateUiPreferences { current ->
        val isBuiltIn = resolvedShortcut.id in builtInIds
        val alreadyInCustom = current.customShortcuts.any { it.id == resolvedShortcut.id }
        val nextCustom =
          if (isBuiltIn || alreadyInCustom) current.customShortcuts
          else current.customShortcuts + resolvedShortcut.copy(isCustom = true)
        current.copy(
          customShortcuts = nextCustom,
          enabledShortcutIds = current.enabledShortcutIds + resolvedShortcut.id,
        )
      }
      autoSyncedNow = true
    }

    publishDetectedAppsForActiveTv(tvKey)
    if (autoSyncedNow) {
      _uiState.update {
        it.copy(statusBannerMessage = "Auto-synced ${resolvedShortcut.name} from your TV")
      }
    }
  }

  private fun loadStoredState() {
    val profiles = prefsStore.loadProfiles()
    val activeProfileId =
      prefsStore.getActiveProfileId().let { storedId ->
        if (profiles.any { it.id == storedId }) storedId else profiles.first().id
      }
    val saved = prefsStore.loadSavedConnections()
    val settings = prefsStore.loadSettings()
    val uiPrefs = prefsStore.loadUiPreferences()
    detectedTvAppsCache = prefsStore.loadDetectedTvApps()
    dismissedAutoSyncIds = prefsStore.loadDismissedAutoSyncIds()
    val initialMode =
      if (uiPrefs.defaultPadMode == PreferredPadMode.TOUCHPAD) RemoteInputMode.TOUCHPAD
      else RemoteInputMode.DPAD

    _uiState.update {
      it.copy(
        profiles = profiles,
        activeProfileId = activeProfileId,
        savedConnections = saved,
        settings = settings,
        uiPreferences = uiPrefs,
        inputMode = initialMode,
      )
    }
  }

  private fun observeDiscovery() {
    viewModelScope.launch(safeCoroutineHandler) {
      discoveryManager.discoveredTvs.collect { list ->
        _uiState.update { it.copy(discoveredTvs = list) }
        refreshOnlineSavedTvIds(list)
        if (list.isNotEmpty()) {
          refreshSavedTvIpsFromDiscovery(list)
        }
      }
    }
    viewModelScope.launch(safeCoroutineHandler) {
      discoveryManager.isScanning.collect { scanning ->
        _uiState.update { it.copy(isScanning = scanning) }
      }
    }
    viewModelScope.launch(safeCoroutineHandler) {
      discoveryManager.scanError.collect { err ->
        _uiState.update { it.copy(scanError = err) }
      }
    }
  }

  internal fun refreshSavedTvIpsFromDiscovery(discovered: List<DiscoveredTv>) {
    val currentSaved = _uiState.value.savedConnections
    if (currentSaved.isEmpty()) return
    var anyChanged = false
    var activeTargetMigrated = false
    val ipMigrations = mutableListOf<Triple<String, String, Int>>()
    val updatedSaved =
      currentSaved.map { saved ->
        val match =
          discovered.firstOrNull { tv ->
            tv.ipAddress.isNotBlank() &&
              (tv.displayName.equals(saved.deviceName, ignoreCase = true) ||
                tv.ipAddress == saved.ipAddress)
          }
        if (match != null && (match.ipAddress != saved.ipAddress || match.port != saved.port)) {
          anyChanged = true
          ipMigrations.add(Triple(saved.ipAddress, match.ipAddress, match.port))
          if (lastActiveTarget?.deviceName?.equals(saved.deviceName, ignoreCase = true) == true ||
            lastActiveTarget?.ipAddress == saved.ipAddress
          ) {
            lastActiveTarget =
              lastActiveTarget?.copy(ipAddress = match.ipAddress, controlPort = match.port)
            activeTargetMigrated = true
          }
          if (pendingTarget?.deviceName?.equals(saved.deviceName, ignoreCase = true) == true ||
            pendingTarget?.ipAddress == saved.ipAddress
          ) {
            pendingTarget =
              pendingTarget?.copy(ipAddress = match.ipAddress, controlPort = match.port)
            activeTargetMigrated = true
          }
          saved.copy(ipAddress = match.ipAddress, port = match.port)
        } else {
          saved
        }
      }
    if (anyChanged) {
      _uiState.update { it.copy(savedConnections = updatedSaved) }
      viewModelScope.launch(Dispatchers.IO) {
        runCatching { prefsStore.saveConnections(updatedSaved) }
        ipMigrations.forEach { (oldIp, newIp, newPort) ->
          runCatching { sslCredentialsStore.updatePairedHostAddress(oldIp, newIp, newPort) }
        }
      }
      refreshOnlineSavedTvIds(discovered)
    }

    val state = _uiState.value
    if (userManuallyDisconnected || !isAppInForeground || !state.settings.autoReconnectEnabled) return
    if (state.connectionStatus is ConnectionStatus.Connected || state.connectionStatus is ConnectionStatus.Pairing) {
      return
    }

    if (activeTargetMigrated) {
      val migratedTarget = lastActiveTarget ?: pendingTarget ?: return
      autoReconnectPaused = false
      unexpectedDisconnectRetryCount = 0
      rapidDropCount = 0
      scheduleSilentReconnect(
        target = migratedTarget,
        delayMs = 0L,
        forceRestart = true,
        forceReconnectEvenIfOpen = true,
      )
      return
    }

    // Even when a sleeping TV wakes up on the exact same IP & port, its fresh mDNS advertisement
    // signals that it is ready on Wi-Fi -> auto-connect cleanly without waiting for a button tap.
    if (state.connectionStatus is ConnectionStatus.Connecting) return
    val currentTarget = lastActiveTarget ?: pendingTarget
    val matchedSaved =
      if (currentTarget != null) {
        updatedSaved.firstOrNull { saved ->
          (saved.deviceName.equals(currentTarget.deviceName, ignoreCase = true) ||
            saved.ipAddress == currentTarget.ipAddress) &&
            discovered.any { tv ->
              tv.displayName.equals(saved.deviceName, ignoreCase = true) ||
                tv.ipAddress == saved.ipAddress
            }
        }
      } else {
        null
      } ?: updatedSaved.firstOrNull { saved ->
        discovered.any { tv ->
          tv.displayName.equals(saved.deviceName, ignoreCase = true) ||
            tv.ipAddress == saved.ipAddress
        }
      }

    if (matchedSaved != null) {
      autoReconnectPaused = false
      unexpectedDisconnectRetryCount = 0
      rapidDropCount = 0
      scheduleSilentReconnect(
        target = matchedSaved.toPendingTarget(),
        delayMs = 0L,
        forceRestart = true,
        forceReconnectEvenIfOpen = true,
      )
    }
  }

  private fun observeRemoteSession() {
    viewModelScope.launch(safeCoroutineHandler) {
      remoteClient.sessionTransitions.collect { event ->
        when (event) {
          is RemoteControlClient.SessionEvent.Disconnected -> {
            connectionStabilityJob?.cancel()
            connectionStabilityJob = null
            activeHeldKey = null
            silentAutoHealInProgress = false
            inFlightReconnect?.complete(false)
            inFlightReconnect = null
            unexpectedDisconnectRetryCount = 0
            rapidDropCount = 0
            lastConnectedAtMs = 0L
            _uiState.update { state ->
              if (state.connectionStatus is ConnectionStatus.Pairing) {
                state
              } else {
                state.copy(connectionStatus = ConnectionStatus.Disconnected)
              }
            }
          }

          is RemoteControlClient.SessionEvent.Connecting -> {
            connectionStabilityJob?.cancel()
            connectionStabilityJob = null
            val target = pendingTarget ?: lastActiveTarget
            _uiState.update {
              it.copy(
                connectionStatus =
                  ConnectionStatus.Connecting(
                    targetName = target?.customName ?: target?.deviceName ?: "Android TV",
                    ipAddress = target?.ipAddress ?: "",
                    port = target?.controlPort ?: RemoteControlClient.DEFAULT_REMOTE_PORT,
                    isSilentAutoHeal = silentAutoHealInProgress,
                  )
              )
            }
          }

          is RemoteControlClient.SessionEvent.Connected -> {
            postPairingReconnectRetryAvailable = false
            pairedTvTlsRetryCount = 0
            autoReconnectPaused = false
            silentAutoHealInProgress = false
            discoveryBurstJob?.cancel()
            discoveryBurstJob = null
            if (!hubRequestedDiscovery) {
              discoveryManager.stopScan()
            }
            inFlightReconnect?.complete(true)
            inFlightReconnect = null
            lastConnectedAtMs = System.currentTimeMillis()
            scheduleConnectionStabilityReset()
            val target = pendingTarget ?: lastActiveTarget
            if (target != null) {
              lastActiveTarget = target
              _uiState.update {
                it.copy(
                  connectionStatus =
                    ConnectionStatus.Connected(
                      displayName = target.customName,
                      deviceName = target.deviceName,
                      ipAddress = target.ipAddress,
                      port = target.controlPort,
                    ),
                  showConnectionHub = if (navigateToRemoteOnConnect) false else it.showConnectionHub,
                  statusBannerMessage = null,
                )
              }
              publishDetectedAppsForActiveTv(target.ipAddress)
              viewModelScope.launch(safeCoroutineHandler) {
                val serverFp = remoteClient.lastServerCertFingerprintSha256
                val (saved, allSaved) =
                  withContext(Dispatchers.IO) {
                    val upserted =
                      prefsStore.upsertConnection(
                        profileId = target.profileId,
                        customName = target.customName,
                        deviceName = target.deviceName,
                        ipAddress = target.ipAddress,
                        port = target.controlPort,
                      )
                    prefsStore.setLastConnectedTvId(upserted.id)
                    runCatching {
                      if (sslCredentialsStore.hasPairedCredential(target.ipAddress, serverFp)) {
                        sslCredentialsStore.updateLastConnected(
                          ipAddress = target.ipAddress,
                          controlPort = target.controlPort,
                          serverName = target.deviceName,
                          serverFingerprintSha256 = serverFp,
                        )
                      } else {
                        certificateManager.savePairedTvCredential(
                          ipAddress = target.ipAddress,
                          controlPort = target.controlPort,
                          serverName = target.deviceName,
                          serverCertFingerprintSha256 = serverFp.orEmpty(),
                          pairingTokenHash = "",
                        )
                      }
                    }
                    upserted to prefsStore.loadSavedConnections()
                  }
                _uiState.update { state ->
                  val currentStatus = state.connectionStatus
                  state.copy(
                    savedConnections = allSaved,
                    connectionStatus =
                      if (currentStatus is ConnectionStatus.Connected &&
                        currentStatus.ipAddress == saved.ipAddress &&
                        currentStatus.port == saved.port
                      ) {
                        currentStatus.copy(displayName = saved.customName, deviceName = saved.deviceName)
                      } else {
                        currentStatus
                      },
                  )
                }
              }
              pendingSharedContent?.let { queued ->
                pendingSharedContent = null
                handleIncomingShareText(queued)
              }
            }
          }

          is RemoteControlClient.SessionEvent.PairingRequired -> {
            connectionStabilityJob?.cancel()
            connectionStabilityJob = null
            activeHeldKey = null
            silentAutoHealInProgress = false
            inFlightReconnect?.complete(false)
            inFlightReconnect = null
            val target = pendingTarget ?: lastActiveTarget
            if (target != null) {
              val normalizedTargetHost = SslCredentialsDataStore.normalizeHost(target.ipAddress)
              val isPreviouslyPaired =
                _uiState.value.savedConnections.any { it.ipAddress == target.ipAddress } ||
                  normalizedTargetHost in pairedCredentialHosts ||
                  withContext(Dispatchers.IO) {
                    certificateManager.hasStoredCredentialForHostAsync(target.ipAddress)
                  }
              if (postPairingReconnectRetryAvailable) {
                postPairingReconnectRetryAvailable = false
                autoReconnectJob?.cancel()
                autoReconnectJob =
                  viewModelScope.launch(safeCoroutineHandler) {
                    delay(500L)
                    reconnectMutex.withLock {
                      remoteClient.connect(target.ipAddress, target.controlPort)
                    }
                  }
              } else if (isPreviouslyPaired && !event.isExplicitTlsRejection) {
                // Already-paired TV closed the control channel early (typical during
                // multi-device handoff when another phone briefly held the TV session).
                // Never ask for a pairing code again — recover as a transient disconnect.
                handleUnexpectedSessionInterruption(event.reason)
              } else if (isPreviouslyPaired && event.isExplicitTlsRejection && pairedTvTlsRetryCount < 1) {
                // Give already-paired TVs one silent reconnect retry before concluding the TV
                // genuinely evicted our certificate.
                pairedTvTlsRetryCount++
                autoReconnectJob?.cancel()
                autoReconnectJob =
                  viewModelScope.launch(safeCoroutineHandler) {
                    delay(450L)
                    reconnectMutex.withLock {
                      remoteClient.connect(target.ipAddress, target.controlPort)
                    }
                  }
              } else {
                unexpectedDisconnectRetryCount = 0
                rapidDropCount = 0
                lastConnectedAtMs = 0L
                autoReconnectPaused = false
                pairedTvTlsRetryCount = 0
                initiatePairing(target)
              }
            }
          }

          is RemoteControlClient.SessionEvent.ConnectionLost -> {
            connectionStabilityJob?.cancel()
            connectionStabilityJob = null
            activeHeldKey = null
            postPairingReconnectRetryAvailable = false
            inFlightReconnect?.complete(false)
            inFlightReconnect = null
            handleUnexpectedSessionInterruption(event.message)
          }

          is RemoteControlClient.SessionEvent.Error -> {
            connectionStabilityJob?.cancel()
            connectionStabilityJob = null
            activeHeldKey = null
            postPairingReconnectRetryAvailable = false
            inFlightReconnect?.complete(false)
            inFlightReconnect = null
            handleUnexpectedSessionInterruption(event.message)
          }
        }
      }
    }
  }

  private fun scheduleConnectionStabilityReset() {
    connectionStabilityJob?.cancel()
    connectionStabilityJob =
      viewModelScope.launch {
        delay(STABLE_CONNECTION_WINDOW_MS)
        if (remoteClient.isConnectionHealthy()) {
          unexpectedDisconnectRetryCount = 0
          rapidDropCount = 0
          autoReconnectPaused = false
        }
      }
  }

  private fun handleUnexpectedSessionInterruption(errorMessage: String) {
    val state = _uiState.value
    if (state.connectionStatus is ConnectionStatus.Pairing) {
      return
    }
    val connectedDurationMs =
      if (lastConnectedAtMs > 0L) (System.currentTimeMillis() - lastConnectedAtMs).coerceAtLeast(0L)
      else -1L
    if (connectedDurationMs in 0L until STABLE_CONNECTION_WINDOW_MS) {
      rapidDropCount++
    }
    lastConnectedAtMs = 0L

    val target = pendingTarget ?: lastActiveTarget
    if (userManuallyDisconnected || target == null || !state.settings.autoReconnectEnabled) {
      silentAutoHealInProgress = false
      _uiState.update {
        it.copy(
          connectionStatus =
            if (userManuallyDisconnected || target == null) {
              ConnectionStatus.Disconnected
            } else {
              ConnectionStatus.Error(
                message = errorMessage,
                targetIp = target.ipAddress,
                targetPort = target.controlPort,
                targetName = target.customName,
              )
            }
        )
      }
      return
    }
    if (!isAppInForeground) {
      // Hold quietly while backgrounded; onAppForegrounded() will immediately resume.
      silentAutoHealInProgress = false
      _uiState.update {
        it.copy(connectionStatus = ConnectionStatus.Disconnected)
      }
      return
    }
    val hitRapidDropCap = rapidDropCount >= MAX_RAPID_DROP_CYCLES
    val hitAttemptCap = unexpectedDisconnectRetryCount >= MAX_AUTO_RECONNECT_ATTEMPTS
    if (autoReconnectPaused || hitRapidDropCap || hitAttemptCap) {
      autoReconnectPaused = true
      silentAutoHealInProgress = false
      autoReconnectJob?.cancel()
      autoReconnectJob = null
      val displayMsg =
        if (hitRapidDropCap) {
          "Background sync paused (TV busy or another remote active). Press any key to reconnect."
        } else {
          errorMessage
        }
      val detail =
        if (hitRapidDropCap) {
          "Last cause: $errorMessage. Press any remote key to reconnect automatically, or tap Re-pair TV if the TV reset pairing."
        } else {
          errorMessage
        }
      _uiState.update {
        it.copy(
          connectionStatus =
            ConnectionStatus.Error(
              message = displayMsg,
              targetIp = target.ipAddress,
              targetPort = target.controlPort,
              targetName = target.customName,
              isRapidDropLoop = hitRapidDropCap,
              diagnosticDetail = detail,
            )
        )
      }
      return
    }
    val backoffIndex = unexpectedDisconnectRetryCount.coerceAtMost(AUTO_RECONNECT_BACKOFF_MS.lastIndex)
    val backoffMs = AUTO_RECONNECT_BACKOFF_MS[backoffIndex]
    unexpectedDisconnectRetryCount++
    scheduleSilentReconnect(target, delayMs = backoffMs)
  }

  private fun registerNetworkCallback() {
    try {
      val cm =
        getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE)
          as? ConnectivityManager ?: return
      WifiNetworkBinder.findActiveWifiNetwork(getApplication())?.let { initialNet ->
        lastWifiLinkSignature = WifiNetworkBinder.buildLinkSignature(cm.getLinkProperties(initialNet))
      }
      val request =
        NetworkRequest.Builder()
          .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
          .build()
      val callback =
        object : ConnectivityManager.NetworkCallback() {
          override fun onAvailable(network: Network) {
            val newSig = runCatching { WifiNetworkBinder.buildLinkSignature(cm.getLinkProperties(network)) }.getOrDefault("")
            viewModelScope.launch(Dispatchers.Main.immediate + safeCoroutineHandler) {
              if (isViewModelCleared.get()) return@launch
              val recoveredFromLoss = sawWifiLost
              sawWifiLost = false
              val linkChanged =
                newSig.isNotEmpty() && lastWifiLinkSignature.isNotEmpty() && newSig != lastWifiLinkSignature
              if (newSig.isNotEmpty()) {
                lastWifiLinkSignature = newSig
              }
              _uiState.update { it.copy(isWifiConnected = true) }
              probeSavedTvsReachability()
              if (!hasSeenInitialNetworkCallback) {
                hasSeenInitialNetworkCallback = true
                return@launch
              }
              onWifiNetworkReadyOrChanged(resetPauseAndCounters = recoveredFromLoss || linkChanged)
            }
          }

          override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
            if (!networkCapabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return
            val newSig = runCatching { WifiNetworkBinder.buildLinkSignature(cm.getLinkProperties(network)) }.getOrDefault("")
            viewModelScope.launch(Dispatchers.Main.immediate + safeCoroutineHandler) {
              if (isViewModelCleared.get()) return@launch
              val recoveredFromLoss = sawWifiLost || !_uiState.value.isWifiConnected
              sawWifiLost = false
              val linkChanged =
                newSig.isNotEmpty() && lastWifiLinkSignature.isNotEmpty() && newSig != lastWifiLinkSignature
              if (newSig.isNotEmpty()) {
                lastWifiLinkSignature = newSig
              }
              _uiState.update { it.copy(isWifiConnected = true) }
              if (recoveredFromLoss || linkChanged) {
                probeSavedTvsReachability()
                if (hasSeenInitialNetworkCallback) {
                  onWifiNetworkReadyOrChanged(resetPauseAndCounters = true)
                }
              }
            }
          }

          override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
            val newSig = runCatching { WifiNetworkBinder.buildLinkSignature(linkProperties) }.getOrDefault("")
            if (newSig.isEmpty()) return
            viewModelScope.launch(Dispatchers.Main.immediate + safeCoroutineHandler) {
              if (isViewModelCleared.get()) return@launch
              if (newSig == lastWifiLinkSignature) return@launch
              val hadPrevious = lastWifiLinkSignature.isNotEmpty()
              lastWifiLinkSignature = newSig
              _uiState.update { it.copy(isWifiConnected = true) }
              probeSavedTvsReachability()
              if (hadPrevious) {
                onWifiNetworkReadyOrChanged(resetPauseAndCounters = true)
              }
            }
          }

          override fun onLost(network: Network) {
            val stillHasWifi = runCatching { WifiNetworkBinder.findActiveWifiNetwork(getApplication()) != null }.getOrDefault(false)
            viewModelScope.launch(Dispatchers.Main.immediate + safeCoroutineHandler) {
              if (isViewModelCleared.get()) return@launch
              if (!stillHasWifi) {
                sawWifiLost = true
                lastWifiLinkSignature = ""
              }
              _uiState.update { state ->
                state.copy(
                  isWifiConnected = stillHasWifi,
                  onlineSavedTvIds = if (stillHasWifi) state.onlineSavedTvIds else emptySet(),
                )
              }
            }
          }
        }
      cm.registerNetworkCallback(request, callback)
      networkCallback = callback
    } catch (_: Throwable) {
      // Safe fallback in restricted/test environments
    }
  }

  private fun onWifiNetworkReadyOrChanged(resetPauseAndCounters: Boolean) {
    viewModelScope.launch(safeCoroutineHandler) {
      if (!isAppInForeground || userManuallyDisconnected) return@launch
      val state = _uiState.value
      if (!state.settings.autoReconnectEnabled) return@launch
      if (state.connectionStatus is ConnectionStatus.Pairing) return@launch
      if (resetPauseAndCounters) {
        autoReconnectPaused = false
        unexpectedDisconnectRetryCount = 0
        rapidDropCount = 0
      } else if (autoReconnectPaused) {
        return@launch
      }
      triggerDiscoveryBurstIfNeeded()
      val target = resolveFresherTarget(lastActiveTarget ?: pendingTarget ?: resolveLastSavedTarget(state))
        ?: return@launch
      if (!remoteClient.isConnectionHealthy() || resetPauseAndCounters) {
        scheduleSilentReconnect(
          target = target,
          delayMs = 120L,
          forceRestart = resetPauseAndCounters,
          forceReconnectEvenIfOpen = resetPauseAndCounters,
        )
      }
    }
  }

  private fun refreshOnlineSavedTvIds(discovered: List<DiscoveredTv> = _uiState.value.discoveredTvs) {
    val state = _uiState.value
    val connectedIp = (state.connectionStatus as? ConnectionStatus.Connected)?.ipAddress
    val erroredIp = (state.connectionStatus as? ConnectionStatus.Error)?.targetIp
    val validSavedIds = state.savedConnections.map { it.id }.toSet()
    val discoveredIps = discovered.map { it.ipAddress }.toSet()
    val discoveredNames = discovered.map { it.displayName.lowercase() }.toSet()
    val onlineIds =
      state.savedConnections
        .filter { saved ->
          (connectedIp != null && saved.ipAddress == connectedIp && remoteClient.isConnectionHealthy()) ||
            saved.ipAddress in discoveredIps ||
            saved.deviceName.lowercase() in discoveredNames
        }
        .map { it.id }
        .toSet()
    val erroredIds =
      if (erroredIp != null && erroredIp !in discoveredIps && !remoteClient.isConnectionHealthy()) {
        state.savedConnections.filter { it.ipAddress == erroredIp }.map { it.id }.toSet()
      } else {
        emptySet()
      }
    _uiState.update { current ->
      current.copy(
        onlineSavedTvIds = ((current.onlineSavedTvIds intersect validSavedIds) - erroredIds) + onlineIds
      )
    }
  }

  fun probeSavedTvsReachability() {
    val savedSnapshot = _uiState.value.savedConnections
    if (savedSnapshot.isEmpty()) {
      _uiState.update { it.copy(onlineSavedTvIds = emptySet()) }
      return
    }
    reachabilityProbeJob?.cancel()
    reachabilityProbeJob =
      viewModelScope.launch(safeCoroutineHandler) {
        val state = _uiState.value
        val connectedIp = (state.connectionStatus as? ConnectionStatus.Connected)?.ipAddress
        val discoveredIps = state.discoveredTvs.map { it.ipAddress }.toSet()
        val reachableIds =
          withContext(Dispatchers.IO) {
            coroutineScope {
              savedSnapshot
                .map { saved ->
                  async {
                    val host = saved.ipAddress.trim()
                    val reachable =
                      (connectedIp != null && connectedIp == saved.ipAddress && remoteClient.isConnectionHealthy()) ||
                        saved.ipAddress in discoveredIps ||
                        (host.isNotEmpty() &&
                          host != "127.0.0.1" &&
                          host != "localhost" &&
                          WifiNetworkBinder.isHostTcpReachable(
                            context = getApplication(),
                            host = host,
                            port = saved.port,
                            timeoutMs = LAN_REACHABILITY_PROBE_TIMEOUT_MS,
                          ))
                    if (reachable) saved.id else null
                  }
                }
                .awaitAll()
                .filterNotNull()
                .toSet()
            }
          }
        _uiState.update { it.copy(onlineSavedTvIds = reachableIds) }

        val currentState = _uiState.value
        val err = currentState.connectionStatus as? ConnectionStatus.Error
        val currentTargetIp =
          (currentState.connectionStatus as? ConnectionStatus.Connecting)?.ipAddress
            ?: lastActiveTarget?.ipAddress
        val hasReachableAlternativeWhileHealing =
          currentState.connectionStatus is ConnectionStatus.Connecting &&
            silentAutoHealInProgress &&
            reachableIds.isNotEmpty() &&
            currentState.savedConnections.none { it.id in reachableIds && it.ipAddress == currentTargetIp }
        if (
          reachableIds.isNotEmpty() &&
          isAppInForeground &&
          !userManuallyDisconnected &&
          err?.isRapidDropLoop != true &&
          currentState.settings.autoReconnectEnabled &&
          (currentState.connectionStatus is ConnectionStatus.Disconnected ||
            currentState.connectionStatus is ConnectionStatus.Error ||
            hasReachableAlternativeWhileHealing)
        ) {
          val lastId = prefsStore.getLastConnectedTvId()
          val onlineSaved =
            currentState.savedConnections.firstOrNull { it.id == lastId && it.id in reachableIds }
              ?: currentState.savedConnections
                .filter { it.id in reachableIds }
                .maxByOrNull { it.lastConnectedAt }
          if (onlineSaved != null) {
            autoReconnectPaused = false
            unexpectedDisconnectRetryCount = 0
            scheduleSilentReconnect(
              target = resolveFresherTarget(onlineSaved.toPendingTarget()) ?: onlineSaved.toPendingTarget(),
              delayMs = 0L,
              forceRestart = hasReachableAlternativeWhileHealing,
            )
          }
        }
      }
  }

  private fun attemptAutoReconnectIfEnabled() {
    if (autoConnectAttempted) return
    autoConnectAttempted = true
    val state = _uiState.value
    if (!state.settings.autoReconnectEnabled) return
    val preferred = resolveLastSavedTv(state) ?: return
    val target = resolveFresherTarget(preferred.toPendingTarget()) ?: preferred.toPendingTarget()
    navigateToRemoteOnConnect = true
    scheduleSilentReconnect(target = target, delayMs = 0L)
  }

  fun onAppBackgrounded() {
    isAppInForeground = false
    wasBackgroundedSinceLastForeground = true
    backgroundedAtMs = System.currentTimeMillis()
    releaseHeldKeyIfNeeded()
    wifiPresenceMonitorJob?.cancel()
    wifiPresenceMonitorJob = null
    discoveryBurstJob?.cancel()
    discoveryBurstJob = null
    if (!hubRequestedDiscovery) {
      discoveryManager.stopScan()
    }
    autoReconnectJob?.cancel()
    autoReconnectJob = null
  }

  internal fun markBackgroundedAtForTest(timestampMs: Long) {
    backgroundedAtMs = timestampMs
  }

  internal fun simulateSocketSilenceForTest(ageMs: Long = WAKE_STALE_SILENCE_MS + 500L) {
    remoteClient.forceLastInboundAgeForTest(ageMs)
  }

  fun onAppForegrounded() {
    isAppInForeground = true
    val elapsedBgMs =
      if (backgroundedAtMs > 0L) (System.currentTimeMillis() - backgroundedAtMs).coerceAtLeast(0L)
      else 0L
    val wasActuallyBackgrounded = wasBackgroundedSinceLastForeground || elapsedBgMs > 0L
    wasBackgroundedSinceLastForeground = false
    backgroundedAtMs = 0L
    startWifiPresenceMonitor()
    probeSavedTvsReachability()

    val state = _uiState.value
    if (userManuallyDisconnected) return
    if (!state.settings.autoReconnectEnabled) return
    if (state.connectionStatus is ConnectionStatus.Pairing) return

    val errStatus = state.connectionStatus as? ConnectionStatus.Error
    if (autoReconnectPaused && errStatus?.isRapidDropLoop == true && !wasActuallyBackgrounded) {
      return
    }
    if (autoReconnectPaused) {
      autoReconnectPaused = false
      unexpectedDisconnectRetryCount = 0
      rapidDropCount = 0
    }
    if (state.connectionStatus is ConnectionStatus.Connecting && !wasActuallyBackgrounded) return

    val rawTarget = lastActiveTarget ?: pendingTarget ?: resolveLastSavedTarget(state)
    if (rawTarget == null) {
      if (WifiNetworkBinder.isWifiTransportAvailable(getApplication())) {
        triggerDiscoveryBurstIfNeeded()
      }
      return
    }
    val target = resolveFresherTarget(rawTarget) ?: rawTarget

    val needsWakeHeal =
      !remoteClient.isConnectionHealthy() ||
        state.connectionStatus !is ConnectionStatus.Connected ||
        elapsedBgMs >= BACKGROUND_PROACTIVE_RECONNECT_MS ||
        remoteClient.isStale(WAKE_STALE_SILENCE_MS)

    if (needsWakeHeal) {
      unexpectedDisconnectRetryCount = 0
      rapidDropCount = 0
      if (WifiNetworkBinder.isWifiTransportAvailable(getApplication())) {
        triggerDiscoveryBurstIfNeeded()
      }
      scheduleSilentReconnect(
        target = target,
        delayMs = 0L,
        forceRestart = true,
        forceReconnectEvenIfOpen = true,
      )
    } else if (wasActuallyBackgrounded && remoteClient.supportsActivePingCheck()) {
      viewModelScope.launch(safeCoroutineHandler) {
        if (!remoteClient.verifyLivenessWithPing()) {
          unexpectedDisconnectRetryCount = 0
          rapidDropCount = 0
          scheduleSilentReconnect(
            target = resolveFresherTarget(target) ?: target,
            delayMs = 0L,
            forceRestart = true,
            forceReconnectEvenIfOpen = true,
          )
        }
      }
    }
  }

  private fun startWifiPresenceMonitor() {
    if (wifiPresenceMonitorJob?.isActive == true) return
    wifiPresenceMonitorJob =
      viewModelScope.launch(safeCoroutineHandler) {
        while (isAppInForeground) {
          delay(WIFI_PRESENCE_POLL_INTERVAL_MS)
          if (!isAppInForeground) break
          val state = _uiState.value
          if (userManuallyDisconnected || !state.settings.autoReconnectEnabled) continue
          if (state.savedConnections.isEmpty()) continue
          val status = state.connectionStatus
          if (
            status is ConnectionStatus.Connected ||
            status is ConnectionStatus.Connecting ||
            status is ConnectionStatus.Pairing
          ) {
            continue
          }
          if ((status as? ConnectionStatus.Error)?.isRapidDropLoop == true) continue
          if (WifiNetworkBinder.isWifiTransportAvailable(getApplication())) {
            probeSavedTvsReachability()
            if (discoveryBurstJob?.isActive != true && !hubRequestedDiscovery) {
              triggerDiscoveryBurstIfNeeded(durationMs = 8_000L)
            }
          }
        }
      }
  }

  private fun resolveLastSavedTv(state: RemoteUiState): SavedTvConnection? {
    val lastId = prefsStore.getLastConnectedTvId()
    if (lastId != null) {
      state.savedConnections.firstOrNull { it.id == lastId }?.let { return it }
    }
    return state.savedConnections.maxByOrNull { it.lastConnectedAt }
  }

  private fun resolveLastSavedTarget(state: RemoteUiState): PendingConnectionTarget? =
    resolveLastSavedTv(state)?.toPendingTarget()

  private fun SavedTvConnection.toPendingTarget(): PendingConnectionTarget =
    PendingConnectionTarget(
      ipAddress = ipAddress,
      controlPort = port,
      deviceName = deviceName,
      customName = customName,
      profileId = profileId,
    )

  private fun resolveFresherTarget(target: PendingConnectionTarget?): PendingConnectionTarget? {
    if (target == null) return null
    val match =
      _uiState.value.discoveredTvs.firstOrNull { tv ->
        tv.ipAddress.isNotBlank() &&
          (tv.displayName.equals(target.deviceName, ignoreCase = true) ||
            tv.ipAddress == target.ipAddress)
      } ?: return target
    return if (match.ipAddress != target.ipAddress || match.port != target.controlPort) {
      target.copy(ipAddress = match.ipAddress, controlPort = match.port)
    } else {
      target
    }
  }

  private fun isReconnectingSilently(): Boolean =
    silentAutoHealInProgress || _uiState.value.connectionStatus is ConnectionStatus.Connecting

  private fun scheduleSilentReconnect(
    target: PendingConnectionTarget,
    delayMs: Long,
    forceRestart: Boolean = false,
    forceReconnectEvenIfOpen: Boolean = false,
  ) {
    if (autoReconnectPaused) return
    if (autoReconnectJob?.isActive == true) {
      if (!forceRestart) return
      autoReconnectJob?.cancel()
    }
    val resolvedTarget = resolveFresherTarget(target) ?: target
    silentAutoHealInProgress = true
    _uiState.update { state ->
      if (state.connectionStatus is ConnectionStatus.Pairing) {
        state
      } else {
        state.copy(
          connectionStatus =
            ConnectionStatus.Connecting(
              targetName = resolvedTarget.customName,
              ipAddress = resolvedTarget.ipAddress,
              port = resolvedTarget.controlPort,
              isSilentAutoHeal = true,
            ),
        )
      }
    }
    autoReconnectJob =
      viewModelScope.launch(safeCoroutineHandler) {
        if (delayMs > 0L) {
          delay(delayMs)
        }
        if (!isAppInForeground || userManuallyDisconnected || autoReconnectPaused) {
          silentAutoHealInProgress = false
          return@launch
        }
        if (!_uiState.value.settings.autoReconnectEnabled) {
          silentAutoHealInProgress = false
          return@launch
        }
        if (_uiState.value.connectionStatus is ConnectionStatus.Pairing) {
          silentAutoHealInProgress = false
          return@launch
        }

        reconnectMutex.withLock {
          if (autoReconnectPaused) {
            silentAutoHealInProgress = false
            return@withLock
          }
          if (!forceReconnectEvenIfOpen && remoteClient.isConnectionHealthy()) {
            silentAutoHealInProgress = false
            return@withLock
          }
          val latestTarget = resolveFresherTarget(resolvedTarget) ?: resolvedTarget
          val deferred = CompletableDeferred<Boolean>()
          inFlightReconnect?.complete(false)
          inFlightReconnect = deferred
          pendingTarget = latestTarget
          lastActiveTarget = latestTarget
          navigateToRemoteOnConnect = !_uiState.value.showConnectionHub
          remoteClient.connect(latestTarget.ipAddress, latestTarget.controlPort)
        }
      }
  }

  private fun triggerDiscoveryBurstIfNeeded(durationMs: Long = WAKE_DISCOVERY_BURST_MS) {
    if (!isAppInForeground || userManuallyDisconnected) return
    if (!_uiState.value.settings.autoReconnectEnabled) return
    if (_uiState.value.connectionStatus is ConnectionStatus.Connected) return
    discoveryManager.startScan()
    discoveryBurstJob?.cancel()
    discoveryBurstJob =
      viewModelScope.launch(safeCoroutineHandler) {
        delay(durationMs)
        if (!hubRequestedDiscovery) {
          discoveryManager.stopScan()
        }
      }
  }

  fun onHubVisibilityChanged(showHub: Boolean, hasWifiPermission: Boolean) {
    hubRequestedDiscovery = showHub && hasWifiPermission
    if (showHub && hasWifiPermission) {
      discoveryBurstJob?.cancel()
      discoveryBurstJob = null
      startDiscoveryScan()
    } else if (!showHub && discoveryBurstJob?.isActive != true) {
      discoveryManager.stopScan()
    }
  }

  fun startDiscoveryScan() {
    discoveryManager.startScan()
    probeSavedTvsReachability()
  }

  fun stopDiscoveryScan() {
    hubRequestedDiscovery = false
    discoveryBurstJob?.cancel()
    discoveryBurstJob = null
    discoveryManager.stopScan()
  }

  fun connectToDiscoveredTv(tv: DiscoveredTv, customName: String? = null) {
    val profileId = _uiState.value.activeProfileId
    val existing =
      _uiState.value.savedConnections.firstOrNull {
        it.ipAddress == tv.ipAddress && it.profileId == profileId
      }
    val chosenName = customName?.trim()?.takeIf { it.isNotEmpty() } ?: existing?.customName ?: tv.displayName
    val currentConnected = _uiState.value.connectionStatus as? ConnectionStatus.Connected
    if (
      currentConnected != null &&
      currentConnected.ipAddress == tv.ipAddress &&
      currentConnected.port == tv.port &&
      remoteClient.isConnectionHealthy()
    ) {
      openRemoteScreen()
      return
    }
    val target =
      PendingConnectionTarget(
        ipAddress = tv.ipAddress,
        controlPort = tv.port,
        deviceName = tv.displayName,
        customName = chosenName,
        profileId = profileId,
      )
    connectWithAutoPair(target)
  }

  fun connectManualIp(ipAddress: String, port: Int, customName: String) {
    val cleanIp = ipAddress.trim()
    if (cleanIp.isEmpty()) return
    val profileId = _uiState.value.activeProfileId
    val chosenName = customName.trim().ifEmpty { cleanIp }
    val target =
      PendingConnectionTarget(
        ipAddress = cleanIp,
        controlPort = port.takeIf { it in 1..65535 } ?: RemoteControlClient.DEFAULT_REMOTE_PORT,
        deviceName = chosenName,
        customName = chosenName,
        profileId = profileId,
      )
    connectWithAutoPair(target)
  }

  fun connectToSavedTv(savedTv: SavedTvConnection) {
    if (savedTv.profileId != _uiState.value.activeProfileId &&
      _uiState.value.profiles.any { it.id == savedTv.profileId }
    ) {
      selectProfile(savedTv.profileId)
    }
    val baseTarget =
      PendingConnectionTarget(
        ipAddress = savedTv.ipAddress,
        controlPort = savedTv.port,
        deviceName = savedTv.deviceName,
        customName = savedTv.customName,
        profileId = savedTv.profileId,
      )
    val target = resolveFresherTarget(baseTarget) ?: baseTarget
    val currentConnected = _uiState.value.connectionStatus as? ConnectionStatus.Connected
    if (
      currentConnected != null &&
      currentConnected.ipAddress == target.ipAddress &&
      currentConnected.port == target.controlPort &&
      remoteClient.isConnectionHealthy()
    ) {
      openRemoteScreen()
      return
    }
    connectWithAutoPair(target)
  }

  fun forcePairWithTarget(ipAddress: String, controlPort: Int, deviceName: String, customName: String) {
    autoReconnectJob?.cancel()
    autoReconnectJob = null
    connectionStabilityJob?.cancel()
    connectionStabilityJob = null
    val target =
      PendingConnectionTarget(
        ipAddress = ipAddress.trim(),
        controlPort = controlPort,
        deviceName = deviceName,
        customName = customName.trim().ifEmpty { deviceName },
        profileId = _uiState.value.activeProfileId,
      )
    userManuallyDisconnected = false
    autoReconnectPaused = false
    rapidDropCount = 0
    unexpectedDisconnectRetryCount = 0
    pairedTvTlsRetryCount = 0
    lastConnectedAtMs = 0L
    navigateToRemoteOnConnect = true
    pendingTarget = target
    lastActiveTarget = target
    certificateManager.clearCachedHostCredential(target.ipAddress)
    viewModelScope.launch(Dispatchers.IO) {
      runCatching { sslCredentialsStore.removePairedCredential(target.ipAddress) }
    }
    remoteClient.disconnect()
    initiatePairing(target)
  }

  fun retryCurrentTarget() {
    val state = _uiState.value
    val err = state.connectionStatus as? ConnectionStatus.Error
    val base = lastActiveTarget ?: pendingTarget ?: resolveLastSavedTarget(state)
    val rawTarget =
      if (err?.targetIp != null) {
        val matchingBase =
          base?.takeIf { it.ipAddress == err.targetIp && it.controlPort == err.targetPort }
            ?: state.savedConnections
              .firstOrNull { it.ipAddress == err.targetIp && it.port == err.targetPort }
              ?.let { saved ->
                PendingConnectionTarget(
                  ipAddress = saved.ipAddress,
                  controlPort = saved.port,
                  deviceName = saved.deviceName,
                  customName = saved.customName,
                  profileId = saved.profileId,
                )
              }
        matchingBase
          ?: PendingConnectionTarget(
            ipAddress = err.targetIp,
            controlPort = err.targetPort,
            deviceName = base?.deviceName ?: err.targetName ?: err.targetIp,
            customName = base?.customName ?: err.targetName ?: err.targetIp,
            profileId = base?.profileId ?: state.activeProfileId,
          )
      } else {
        base
      } ?: return
    val target = resolveFresherTarget(rawTarget) ?: rawTarget
    connectWithAutoPair(target, keepCurrentScreen = !state.showConnectionHub)
  }

  fun repairCurrentTarget() {
    val err = _uiState.value.connectionStatus as? ConnectionStatus.Error
    val base = lastActiveTarget ?: pendingTarget ?: resolveLastSavedTarget(_uiState.value)
    val ip = err?.targetIp ?: base?.ipAddress ?: return
    val port = err?.targetPort ?: base?.controlPort ?: RemoteControlClient.DEFAULT_REMOTE_PORT
    val deviceName = err?.targetName ?: base?.deviceName ?: ip
    val customName = base?.customName ?: deviceName
    forcePairWithTarget(
      ipAddress = ip,
      controlPort = port,
      deviceName = deviceName,
      customName = customName,
    )
  }

  private fun connectWithAutoPair(
    target: PendingConnectionTarget,
    keepCurrentScreen: Boolean = false,
  ) {
    autoReconnectJob?.cancel()
    autoReconnectJob = null
    connectionStabilityJob?.cancel()
    connectionStabilityJob = null
    cancelPairingInternal()
    userManuallyDisconnected = false
    autoReconnectPaused = false
    silentAutoHealInProgress = false
    inFlightReconnect?.complete(false)
    inFlightReconnect = null
    navigateToRemoteOnConnect = if (keepCurrentScreen) !_uiState.value.showConnectionHub else true
    unexpectedDisconnectRetryCount = 0
    rapidDropCount = 0
    lastConnectedAtMs = 0L
    postPairingReconnectRetryAvailable = false
    pairedTvTlsRetryCount = 0
    pendingTarget = target
    lastActiveTarget = target
    discoveryManager.stopScan()
    _uiState.update {
      it.copy(
        connectionStatus =
          ConnectionStatus.Connecting(
            targetName = target.customName,
            ipAddress = target.ipAddress,
            port = target.controlPort,
            isSilentAutoHeal = false,
          )
      )
    }
    viewModelScope.launch(safeCoroutineHandler) {
      reconnectMutex.withLock {
        remoteClient.connect(target.ipAddress, target.controlPort)
      }
    }
  }

  private fun initiatePairing(target: PendingConnectionTarget) {
    cancelPairingInternal()
    viewModelScope.launch(safeCoroutineHandler) {
      _uiState.update {
        it.copy(
          connectionStatus =
            ConnectionStatus.Connecting(
              targetName = target.customName,
              ipAddress = target.ipAddress,
              port = PairingClient.DEFAULT_PAIRING_PORT,
            )
        )
      }
      when (val result = pairingClient.startPairing(target.ipAddress, PairingClient.DEFAULT_PAIRING_PORT)) {
        is PairingClient.PairingStartResult.AwaitingPin -> {
          activePairingSession = result.session
          _uiState.update {
            it.copy(
              connectionStatus =
                ConnectionStatus.Pairing(
                  targetIp = target.ipAddress,
                  controlPort = target.controlPort,
                  defaultName = target.deviceName,
                  customName = target.customName,
                  serverName = result.serverName,
                )
            )
          }
        }

        is PairingClient.PairingStartResult.Failed -> {
          _uiState.update {
            it.copy(
              connectionStatus =
                ConnectionStatus.Error(
                  message = result.reason,
                  targetIp = target.ipAddress,
                  targetPort = target.controlPort,
                  targetName = target.customName,
                )
            )
          }
        }
      }
    }
  }

  fun submitPairingPin(pin: String, customTvName: String) {
    val session = activePairingSession ?: return
    val currentPairing = _uiState.value.connectionStatus as? ConnectionStatus.Pairing ?: return
    val finalName = customTvName.trim().ifEmpty { currentPairing.customName }

    pendingTarget =
      pendingTarget?.copy(customName = finalName)
        ?: PendingConnectionTarget(
          ipAddress = currentPairing.targetIp,
          controlPort = currentPairing.controlPort,
          deviceName = currentPairing.defaultName,
          customName = finalName,
          profileId = _uiState.value.activeProfileId,
        )

    _uiState.update {
      it.copy(
        connectionStatus =
          currentPairing.copy(
            customName = finalName,
            errorMessage = null,
            isSubmitting = true,
          )
      )
    }

    viewModelScope.launch(safeCoroutineHandler) {
      when (val result = session.submitPin(pin)) {
        is PairingClient.PinSubmitResult.Success -> {
          activePairingSession = null
          val target =
            pendingTarget
              ?: PendingConnectionTarget(
                ipAddress = currentPairing.targetIp,
                controlPort = currentPairing.controlPort,
                deviceName = currentPairing.defaultName,
                customName = finalName,
                profileId = _uiState.value.activeProfileId,
              )
          withContext(Dispatchers.IO) {
            runCatching {
              certificateManager.savePairedTvCredential(
                ipAddress = target.ipAddress,
                controlPort = target.controlPort,
                serverName = result.serverName.ifBlank { target.deviceName },
                serverCertFingerprintSha256 = result.serverCertFingerprintSha256,
                pairingTokenHash = result.pairingTokenHash,
              )
            }
          }
          val saved =
            prefsStore.upsertConnection(
              profileId = target.profileId,
              customName = finalName,
              deviceName = target.deviceName,
              ipAddress = target.ipAddress,
              port = target.controlPort,
            )
          prefsStore.setLastConnectedTvId(saved.id)
          _uiState.update { it.copy(savedConnections = prefsStore.loadSavedConnections()) }
          autoReconnectPaused = false
          rapidDropCount = 0
          unexpectedDisconnectRetryCount = 0
          postPairingReconnectRetryAvailable = true
          delay(450L)
          reconnectMutex.withLock {
            remoteClient.connect(target.ipAddress, target.controlPort)
          }
        }

        is PairingClient.PinSubmitResult.InvalidPinFormatOrCheck -> {
          _uiState.update {
            it.copy(
              connectionStatus =
                currentPairing.copy(
                  customName = finalName,
                  errorMessage = result.reason,
                  isSubmitting = false,
                )
            )
          }
        }

        is PairingClient.PinSubmitResult.RejectedByTv,
        is PairingClient.PinSubmitResult.ConnectionLost -> {
          activePairingSession = null
          val msg =
            when (result) {
              is PairingClient.PinSubmitResult.RejectedByTv -> result.reason
              is PairingClient.PinSubmitResult.ConnectionLost -> result.reason
              else -> "Pairing failed."
            }
          _uiState.update {
            it.copy(
              connectionStatus =
                ConnectionStatus.Error(
                  message = msg,
                  targetIp = currentPairing.targetIp,
                  targetPort = currentPairing.controlPort,
                  targetName = finalName,
                )
            )
          }
        }
      }
    }
  }

  fun cancelPairing() {
    cancelPairingInternal()
    _uiState.update { it.copy(connectionStatus = ConnectionStatus.Disconnected) }
  }

  private fun cancelPairingInternal() {
    activePairingSession?.close()
    activePairingSession = null
  }

  fun disconnect() {
    userManuallyDisconnected = true
    autoReconnectPaused = false
    silentAutoHealInProgress = false
    inFlightReconnect?.complete(false)
    inFlightReconnect = null
    rapidDropCount = 0
    lastConnectedAtMs = 0L
    unexpectedDisconnectRetryCount = 0
    pairedTvTlsRetryCount = 0
    releaseHeldKeyIfNeeded()
    connectionStabilityJob?.cancel()
    connectionStabilityJob = null
    autoReconnectJob?.cancel()
    autoReconnectJob = null
    pendingTarget = null
    lastActiveTarget = null
    cancelPairingInternal()
    remoteClient.disconnect()
    _uiState.update {
      it.copy(
        connectionStatus = ConnectionStatus.Disconnected,
        showConnectionHub = true,
        voiceState = VoiceInputUiState(),
      )
    }
  }

  fun dismissWelcomeScreen() {
    _uiState.update { it.copy(showWelcomeScreen = false) }
  }

  fun openConnectionHub() {
    val wasHub = _uiState.value.showConnectionHub
    val wasWelcome = _uiState.value.showWelcomeScreen
    _uiState.update { it.copy(showWelcomeScreen = false, showConnectionHub = true) }
    if (!wasWelcome && !wasHub) {
      _adTransitionEvents.tryEmit(Unit)
    }
  }

  fun openRemoteScreen() {
    val wasHub = _uiState.value.showConnectionHub
    val wasWelcome = _uiState.value.showWelcomeScreen
    val isPairing = _uiState.value.connectionStatus is ConnectionStatus.Pairing
    _uiState.update { it.copy(showWelcomeScreen = false, showConnectionHub = false) }
    if (!wasWelcome && wasHub && !isPairing) {
      _adTransitionEvents.tryEmit(Unit)
    }
  }

  fun openSettingsSheet(show: Boolean) {
    _uiState.update { it.copy(showSettingsSheet = show) }
  }

  fun openOttAppsSheet(show: Boolean) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    _uiState.update { it.copy(showOttAppsSheet = show) }
  }

  fun openInputSourceSheet(show: Boolean) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    _uiState.update { it.copy(showInputSourceSheet = show) }
  }

  fun onInputSourcePressed() {
    sendKey(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.NAV_TICK)
    _uiState.update { it.copy(showInputSourceSheet = true) }
  }

  fun openSearchSheet(show: Boolean) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    liveSearchSyncJob?.cancel()
    latestDesiredSearchDraft = ""
    liveKeycodeInjectedDraft = ""
    if (show) {
      autoOpenedByTvIme = false
      dismissedImeFieldCounter = null
      liveSearchOpenedAtMs = System.currentTimeMillis()
      _uiState.update { it.copy(showSearchSheet = true, tvSearchDraft = "") }
    } else {
      dismissedImeFieldCounter = remoteClient.currentImeFieldCounter()
      autoOpenedByTvIme = false
      _uiState.update { it.copy(showSearchSheet = false, tvSearchDraft = "") }
    }
  }

  fun onSearchDraftChanged(newDraft: String) {
    val previousDraft = _uiState.value.tvSearchDraft
    if (newDraft.contains('\n')) {
      val cleaned = newDraft.replace("\n", "")
      _uiState.update { it.copy(tvSearchDraft = cleaned) }
      submitTvSearch(cleaned)
      return
    }

    // If user pasted a URL directly into the input via system keyboard menu,
    // inject/open it directly on TV immediately instead of showing the URL in our app.
    val burstDelta = newDraft.length - previousDraft.length
    val trimmedNew = newDraft.trim()
    if (burstDelta >= 6 && TvAppShortcuts.extractFirstUrlOrLink(trimmedNew) != null) {
      injectClipboardContentToTv(trimmedNew, closeSheet = true)
      return
    }

    latestDesiredSearchDraft = newDraft
    _uiState.update { it.copy(tvSearchDraft = newDraft) }
    enqueueLiveSearchSync()
  }

  private fun enqueueLiveSearchSync() {
    if (liveSearchSyncJob?.isActive == true) return
    liveSearchSyncJob =
      viewModelScope.launch(safeCoroutineHandler) {
        searchSyncMutex.withLock {
          while (_uiState.value.showSearchSheet && liveKeycodeInjectedDraft != latestDesiredSearchDraft) {
            if (remoteClient.isTvKeyboardOpen.value) {
              delay(18L)
            }
            val target = latestDesiredSearchDraft
            val isIme = remoteClient.isTvKeyboardOpen.value
            val directSent =
              if (remoteClient.isConnectionHealthy()) {
                if (isIme) remoteClient.syncLiveTextInput(target)
                else remoteClient.injectDeltaKeycodes(liveKeycodeInjectedDraft, target)
              } else {
                false
              }
            val ok =
              if (directSent) {
                true
              } else {
                sendWithAutoRecovery(userInitiated = true) {
                  if (remoteClient.isTvKeyboardOpen.value) {
                    remoteClient.syncLiveTextInput(target)
                  } else {
                    remoteClient.injectDeltaKeycodes(liveKeycodeInjectedDraft, target)
                  }
                }
              }
            if (ok) {
              liveKeycodeInjectedDraft = target
            } else {
              break
            }
          }
        }
      }
  }

  fun injectClipboardContentToTv(rawClipboardText: String, closeSheet: Boolean = true) {
    val clean = rawClipboardText.trim()
    if (clean.isEmpty()) return
    liveSearchSyncJob?.cancel()
    latestDesiredSearchDraft = ""
    liveKeycodeInjectedDraft = ""
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    _uiState.update {
      it.copy(
        tvSearchDraft = "",
        showSearchSheet = if (closeSheet) false else it.showSearchSheet,
      )
    }

    val extractedUrl = TvAppShortcuts.extractFirstUrlOrLink(clean)
    viewModelScope.launch(safeCoroutineHandler) {
      if (extractedUrl != null) {
        var linkOpened: Boolean? = null
        val sent =
          sendWithAutoRecovery(userInitiated = true) {
            val outcome = injectUrlOnTvInternal(extractedUrl)
            linkOpened = outcome
            outcome != null
          }
        _uiState.update {
          it.copy(
            statusBannerMessage =
              when {
                !sent -> "Connect to your TV to send links on screen."
                linkOpened == false -> "Couldn't open link — TV has no browser or matching app."
                else -> "Sent link to TV"
              },
          )
        }
      } else {
        val sent = injectTextDirectToTvInternal(clean, submitEnter = true)
        _uiState.update {
          it.copy(
            statusBannerMessage =
              if (sent) "Sent text to TV"
              else "Connect to your TV to type text on screen.",
          )
        }
      }
    }
  }

  fun submitTvSearch(rawDraft: String = _uiState.value.tvSearchDraft) {
    val clean = rawDraft.trim()
    val extractedUrl = TvAppShortcuts.extractFirstUrlOrLink(clean)
    if (extractedUrl != null) {
      injectClipboardContentToTv(extractedUrl, closeSheet = true)
      return
    }

    if (clean.isNotEmpty() && !remoteClient.isTvKeyboardOpen.value) {
      val state = _uiState.value
      val activeBrand =
        OttBrandResolver.resolveBrandKey(
          packageNames = listOfNotNull(state.activeTvPackage.takeIf { it.isNotBlank() }),
          name = state.activeTvAppLabel,
        )
      if (activeBrand != null && activeBrand in TvAppShortcuts.customKeyboardOnlyBrands) {
        searchInQuickTvApp(activeBrand, clean)
        return
      }
    }

    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    autoOpenedByTvIme = false
    latestDesiredSearchDraft = ""
    val alreadyTypedViaKeycodes = liveKeycodeInjectedDraft.trim() == clean
    liveKeycodeInjectedDraft = ""
    _uiState.update { it.copy(showSearchSheet = false, tvSearchDraft = "") }

    if (clean.isEmpty()) {
      val key =
        if (remoteClient.isTvKeyboardOpen.value) RemoteKeyCode.KEYCODE_ENTER
        else RemoteKeyCode.KEYCODE_SEARCH
      sendKey(key, FeedbackCue.NAV_TICK)
      return
    }

    viewModelScope.launch(safeCoroutineHandler) {
      liveSearchSyncJob?.join()
      val ready =
        searchSyncMutex.withLock {
          sendWithAutoRecovery(userInitiated = true) {
            when {
              remoteClient.isTvKeyboardOpen.value && remoteClient.tvImeFieldText.value.trim() == clean ->
                remoteClient.sendKey(RemoteKeyCode.KEYCODE_ENTER, RemoteDirection.SHORT)
              remoteClient.isTvKeyboardOpen.value ->
                remoteClient.sendTextInput(clean, submitEnter = true)
              alreadyTypedViaKeycodes ->
                remoteClient.sendKey(RemoteKeyCode.KEYCODE_ENTER, RemoteDirection.SHORT)
              else ->
                injectTextDirectToTvInternalWithoutRecovery(clean, submitEnter = true)
            }
          }
        }
      _uiState.update {
        it.copy(
          statusBannerMessage =
            if (ready) "Searching on TV..."
            else "Connect to your TV to search on screen.",
        )
      }
    }
  }

  fun sendTvText(rawText: String, submitEnter: Boolean = true) {
    val clean = rawText.trim()
    if (clean.isEmpty()) return
    liveSearchSyncJob?.cancel()
    latestDesiredSearchDraft = ""
    liveKeycodeInjectedDraft = ""
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    _uiState.update { it.copy(showSearchSheet = false, tvSearchDraft = "") }
    viewModelScope.launch(safeCoroutineHandler) {
      val sent = sendWithAutoRecovery { remoteClient.sendTextInput(clean, submitEnter) }
      _uiState.update {
        it.copy(
          statusBannerMessage =
            if (sent) "Sent text to TV"
            else "Connect to your TV to type text on screen.",
        )
      }
    }
  }

  fun sendSearchTunnelKey(keyCode: RemoteKeyCode) {
    sendKey(keyCode, FeedbackCue.NAV_TICK)
  }

  fun triggerGlobalTvSearch(rawQuery: String = _uiState.value.tvSearchDraft) {
    val clean = rawQuery.trim()
    val detectedUrl = TvAppShortcuts.extractFirstUrlOrLink(clean)
    if (detectedUrl != null) {
      injectClipboardContentToTv(detectedUrl, closeSheet = true)
      return
    }
    liveSearchSyncJob?.cancel()
    latestDesiredSearchDraft = ""
    liveKeycodeInjectedDraft = ""
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    _uiState.update { it.copy(showSearchSheet = false, tvSearchDraft = "") }
    if (clean.isEmpty()) {
      sendKey(RemoteKeyCode.KEYCODE_SEARCH, FeedbackCue.NAV_TICK)
      return
    }
    viewModelScope.launch(safeCoroutineHandler) {
      val ready = executeGlobalTvSearch(clean)
      _uiState.update {
        it.copy(
          statusBannerMessage =
            if (ready) "Sent TV search: \"$clean\""
            else "Connect to your TV to search on screen.",
        )
      }
    }
  }

  private suspend fun executeGlobalTvSearch(clean: String): Boolean =
    searchSyncMutex.withLock {
      sendWithAutoRecovery(userInitiated = true) {
        val opened = remoteClient.sendKey(RemoteKeyCode.KEYCODE_SEARCH, RemoteDirection.SHORT)
        if (!opened) return@sendWithAutoRecovery false
        withTimeoutOrNull(650L) {
          remoteClient.isTvKeyboardOpen.first { it }
        }
        remoteClient.sendDirectImeOrKeycodeText(clean, submitEnter = true)
      }
    }

  fun searchInQuickTvApp(shortcutId: String, rawQuery: String = _uiState.value.tvSearchDraft) {
    val clean = rawQuery.trim()
    if (clean.isEmpty()) return
    val detectedUrl = TvAppShortcuts.extractFirstUrlOrLink(clean)
    if (detectedUrl != null) {
      injectClipboardContentToTv(detectedUrl, closeSheet = true)
      return
    }
    val shortcut =
      _uiState.value.uiPreferences.enabledShortcuts().firstOrNull { it.id == shortcutId }
        ?: TvAppShortcuts.findMetadataPreset(shortcutId)
        ?: return
    liveSearchSyncJob?.cancel()
    latestDesiredSearchDraft = ""
    liveKeycodeInjectedDraft = ""
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    _uiState.update { it.copy(showSearchSheet = false, tvSearchDraft = "") }
    viewModelScope.launch(safeCoroutineHandler) {
      val (handledByPlan, outcome) = executeSearchInQuickTvApp(shortcut, clean)
      if (!handledByPlan) return@launch
      _uiState.update {
        it.copy(
          statusBannerMessage =
            when (outcome) {
              OttLaunchOutcome.LAUNCHED_NATIVE_APP -> "Searched ${shortcut.name} for \"$clean\""
              OttLaunchOutcome.OPENED_IN_BROWSER -> "Opened ${shortcut.name} search in TV browser"
              OttLaunchOutcome.FAILED ->
                if (remoteClient.isConnectionHealthy()) "Couldn't open ${shortcut.name} search on TV."
                else "Connect to your TV to search in ${shortcut.name}."
            },
        )
      }
    }
  }

  private suspend fun executeSearchInQuickTvApp(
    shortcut: TvAppShortcut,
    cleanQuery: String,
  ): Pair<Boolean, OttLaunchOutcome> {
    val ready = ensureTvReadyForCommand()
    if (!ready) {
      return true to OttLaunchOutcome.FAILED
    }
    val detectedPackages = findDetectedPackagesForShortcut(shortcut)
    val plan = TvAppShortcuts.buildSearchLaunchPlan(shortcut, cleanQuery, detectedPackages)
    if (plan == null) {
      val searched = executeGlobalTvSearch(cleanQuery)
      return false to if (searched) OttLaunchOutcome.LAUNCHED_NATIVE_APP else OttLaunchOutcome.FAILED
    }
    var outcome = remoteClient.launchAppWithPlan(plan)
    if (
      outcome == OttLaunchOutcome.FAILED &&
      !remoteClient.isConnectionHealthy() &&
      _uiState.value.connectionStatus !is ConnectionStatus.Pairing &&
      ensureConnectedForCommand(forceReconnect = true, userInitiated = true)
    ) {
      outcome = remoteClient.launchAppWithPlan(plan)
    }
    return true to outcome
  }

  fun searchOnGlobalTv(rawQuery: String) {
    triggerGlobalTvSearch(rawQuery)
  }

  private suspend fun injectTextDirectToTvInternal(text: String, submitEnter: Boolean): Boolean =
    sendWithAutoRecovery(userInitiated = true) {
      injectTextDirectToTvInternalWithoutRecovery(text, submitEnter)
    }

  private suspend fun injectTextDirectToTvInternalWithoutRecovery(
    text: String,
    submitEnter: Boolean,
  ): Boolean = remoteClient.sendDirectImeOrKeycodeText(text, submitEnter = submitEnter)

  private suspend fun injectUrlOnTvInternal(normalizedUrl: String): Boolean? {
    val verified = remoteClient.launchAppVerified(normalizedUrl)
    if (verified == null) return null
    if (verified) return true

    val brandKey = OttBrandResolver.resolveBrandKey(appLink = normalizedUrl)
    val brandShortcut = brandKey?.let { TvAppShortcuts.findMetadataPreset(it) }
    val detectedPackages =
      if (brandShortcut != null) findDetectedPackagesForShortcut(brandShortcut) else emptyList()
    val plan = TvAppShortcuts.buildUrlInjectionPlan(normalizedUrl, detectedPackages)
    if (plan.nativeCandidates.isNotEmpty() || (plan.browserFallback != null && plan.browserFallback != normalizedUrl)) {
      val outcome = remoteClient.launchAppWithPlan(plan)
      if (outcome != OttLaunchOutcome.FAILED) return true
      if (!remoteClient.isConnectionHealthy()) return null
    }
    if (remoteClient.isTvKeyboardOpen.value) {
      return remoteClient.sendTextInput(normalizedUrl, submitEnter = true)
    }
    return false
  }

  fun handleHardwareVolumeKey(isVolumeUp: Boolean): Boolean {
    val state = _uiState.value
    if (!state.settings.hardwareVolumeKeysEnabled) return false
    if (
      state.showWelcomeScreen ||
      state.showConnectionHub ||
      state.showSettingsSheet ||
      state.showCustomizeUiSheet ||
      state.showOttAppsSheet ||
      state.showSearchSheet ||
      state.voiceState.showVoiceSheet
    ) {
      return false
    }
    val hasTarget =
      state.connectionStatus is ConnectionStatus.Connected ||
        lastActiveTarget != null ||
        pendingTarget != null ||
        resolveLastSavedTarget(state) != null
    if (!hasTarget) return false
    sendKey(
      keyCode = if (isVolumeUp) RemoteKeyCode.KEYCODE_VOLUME_UP else RemoteKeyCode.KEYCODE_VOLUME_DOWN,
      cue = FeedbackCue.VOLUME_STEP,
    )
    return true
  }

  fun launchUrlOnTv(rawInput: String) {
    val clean = rawInput.trim()
    if (clean.isEmpty()) return
    val normalized = TvAppShortcuts.normalizeAppLink(clean)
    feedbackManager.trigger(FeedbackCue.POWER_OR_APP, _uiState.value.settings)
    viewModelScope.launch(safeCoroutineHandler) {
      var launchAccepted: Boolean? = null
      val sent =
        sendWithAutoRecovery(userInitiated = true) {
          val verified = injectUrlOnTvInternal(normalized)
          launchAccepted = verified
          verified != null
        }
      _uiState.update {
        it.copy(
          statusBannerMessage =
            when {
              !sent -> "Connect to your TV to open links on screen."
              launchAccepted == false -> "Couldn't open link — TV has no browser or matching app."
              else -> "Opened link on TV"
            },
        )
      }
    }
  }

  fun handleIncomingShareText(sharedText: String) {
    val clean = sharedText.trim()
    if (clean.isEmpty()) return
    val extractedUrl = TvAppShortcuts.extractFirstUrlOrLink(clean)

    if (extractedUrl == null) {
      _uiState.update {
        it.copy(statusBannerMessage = "Only web or video links can be opened on your TV.")
      }
      return
    }

    val state = _uiState.value
    val hasTarget =
      state.connectionStatus is ConnectionStatus.Connected ||
        lastActiveTarget != null ||
        pendingTarget != null ||
        resolveLastSavedTarget(state) != null
    if (!hasTarget) {
      pendingSharedContent = extractedUrl
      _uiState.update {
        it.copy(statusBannerMessage = "Link queued — connect to a TV to open it.")
      }
      return
    }

    _uiState.update { it.copy(showWelcomeScreen = false, showConnectionHub = false) }
    launchUrlOnTv(extractedUrl)
  }

  // --- Voice Input & Commands ---

  fun openVoiceSheet(show: Boolean) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    _uiState.update { state ->
      state.copy(
        voiceState =
          if (show) {
            state.voiceState.copy(
              showVoiceSheet = true,
              errorMessage = null,
            )
          } else {
            state.voiceState.copy(
              showVoiceSheet = false,
              isListening = false,
              isExecuting = false,
              rmsLevel = 0f,
              partialTranscript = "",
              pendingActionLabel = null,
            )
          }
      )
    }
  }

  fun onVoiceListeningStarted() {
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    _uiState.update { state ->
      state.copy(
        voiceState =
          state.voiceState.copy(
            showVoiceSheet = true,
            isListening = true,
            isExecuting = false,
            rmsLevel = 0f,
            partialTranscript = "",
            pendingActionLabel = null,
            errorMessage = null,
          )
      )
    }
  }

  fun onVoiceListeningStopped() {
    _uiState.update { state ->
      state.copy(
        voiceState =
          state.voiceState.copy(
            isListening = false,
            rmsLevel = 0f,
          )
      )
    }
  }

  fun onVoiceRmsChanged(normalizedLevel: Float) {
    _uiState.update { state ->
      if (!state.voiceState.isListening) state
      else state.copy(voiceState = state.voiceState.copy(rmsLevel = normalizedLevel.coerceIn(0f, 1f)))
    }
  }

  fun onVoicePartialResult(partialText: String) {
    _uiState.update { state ->
      state.copy(
        voiceState =
          state.voiceState.copy(
            partialTranscript = partialText,
            errorMessage = null,
          )
      )
    }
  }

  fun onVoiceError(message: String) {
    _uiState.update { state ->
      state.copy(
        voiceState =
          state.voiceState.copy(
            isListening = false,
            isExecuting = false,
            rmsLevel = 0f,
            pendingActionLabel = null,
            errorMessage = message,
          )
      )
    }
  }

  fun onVoiceFinalResult(transcript: String) {
    val clean = transcript.trim()
    if (clean.isEmpty()) return

    val uiPrefs = _uiState.value.uiPreferences
    val allShortcuts =
      (
        uiPrefs.customShortcuts +
          TvAppShortcuts.all +
          TvAppShortcuts.popularAddableCatalog +
          listOfNotNull(
            TvAppShortcuts.findMetadataPreset("play_store"),
            TvAppShortcuts.findMetadataPreset("web_search"),
          )
        ).distinctBy { it.id }

    val parsed = runCatching { VoiceCommandParser.parse(clean, allShortcuts) }.getOrNull()
    val seq = ++activeVoiceCommandSeq
    if (parsed == null) {
      _uiState.update { state ->
        state.copy(
          voiceState =
            state.voiceState.copy(
              isListening = false,
              isExecuting = false,
              rmsLevel = 0f,
              partialTranscript = "",
              lastTranscript = clean,
              pendingActionLabel = null,
              executedActionLabel = null,
              errorMessage = "Command not recognized. Try \"Open Netflix\", \"Volume up\", \"Mute\", or \"Pause\".",
            ),
        )
      }
      return
    }

    val pendingLabel =
      when (parsed) {
        is ParsedVoiceCommand.SendKey -> "Sending ${parsed.label}..."
        is ParsedVoiceCommand.SendKeySequence -> "Sending ${parsed.label}..."
        is ParsedVoiceCommand.OpenOttApp -> "Launching ${parsed.shortcut.name} on TV..."
        is ParsedVoiceCommand.SearchInOttApp -> "Searching ${parsed.shortcut.name}..."
        is ParsedVoiceCommand.SearchTv -> "Searching TV for \"${parsed.query}\"..."
      }

    _uiState.update { state ->
      state.copy(
        voiceState =
          state.voiceState.copy(
            isListening = false,
            isExecuting = true,
            rmsLevel = 0f,
            partialTranscript = "",
            lastTranscript = clean,
            pendingActionLabel = pendingLabel,
            executedActionLabel = null,
            errorMessage = null,
          ),
      )
    }

    viewModelScope.launch(safeCoroutineHandler) {
      var successLabel: String? = null
      var failureMessage: String? = null

      when (parsed) {
        is ParsedVoiceCommand.SendKey -> {
          feedbackManager.trigger(parsed.cue, _uiState.value.settings)
          val sent = sendWithAutoRecovery { remoteClient.sendKey(parsed.keyCode, RemoteDirection.SHORT) }
          if (sent) {
            successLabel = "Sent: ${parsed.label}"
          } else {
            failureMessage = disconnectedCommandMessage()
          }
        }
        is ParsedVoiceCommand.SendKeySequence -> {
          feedbackManager.trigger(parsed.cue, _uiState.value.settings)
          var allSent = true
          parsed.keys.forEachIndexed { index, key ->
            val sent = sendWithAutoRecovery { remoteClient.sendKey(key, RemoteDirection.SHORT) }
            if (!sent) {
              allSent = false
              return@forEachIndexed
            }
            if (index < parsed.keys.lastIndex) {
              delay(60L)
            }
          }
          if (allSent) {
            successLabel = "Sent: ${parsed.label}"
          } else {
            failureMessage = disconnectedCommandMessage()
          }
        }
        is ParsedVoiceCommand.OpenOttApp -> {
          feedbackManager.trigger(FeedbackCue.POWER_OR_APP, _uiState.value.settings)
          val outcome = executeShortcutLaunchInternal(parsed.shortcut)
          when (outcome) {
            OttLaunchOutcome.LAUNCHED_NATIVE_APP -> {
              successLabel = "Launched ${parsed.shortcut.name} on TV"
            }
            OttLaunchOutcome.OPENED_IN_BROWSER -> {
              successLabel = "Opened ${parsed.shortcut.name} in TV browser"
            }
            OttLaunchOutcome.FAILED -> {
              failureMessage =
                if (remoteClient.isConnectionHealthy()) {
                  "Couldn't open ${parsed.shortcut.name} — app isn't installed on your TV."
                } else {
                  "Connect to your TV to launch ${parsed.shortcut.name}."
                }
            }
          }
        }
        is ParsedVoiceCommand.SearchInOttApp -> {
          feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
          val (usedPlan, outcome) = executeSearchInQuickTvApp(parsed.shortcut, parsed.query)
          when (outcome) {
            OttLaunchOutcome.LAUNCHED_NATIVE_APP -> {
              successLabel =
                if (usedPlan) "Searched ${parsed.shortcut.name} for \"${parsed.query}\""
                else "Sent TV search: \"${parsed.query}\""
            }
            OttLaunchOutcome.OPENED_IN_BROWSER -> {
              successLabel = "Opened ${parsed.shortcut.name} search in TV browser"
            }
            OttLaunchOutcome.FAILED -> {
              failureMessage =
                if (remoteClient.isConnectionHealthy()) {
                  "Couldn't search ${parsed.shortcut.name} on your TV."
                } else {
                  "Connect to your TV to search in ${parsed.shortcut.name}."
                }
            }
          }
        }
        is ParsedVoiceCommand.SearchTv -> {
          feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
          val ready = executeGlobalTvSearch(parsed.query)
          if (ready) {
            successLabel = "Sent TV search: \"${parsed.query}\""
          } else {
            failureMessage = "Connect to your TV to search on screen."
          }
        }
      }

      _uiState.update { state ->
        val updatedBanner = successLabel ?: failureMessage ?: state.statusBannerMessage
        if (activeVoiceCommandSeq != seq) {
          state.copy(statusBannerMessage = updatedBanner)
        } else {
          state.copy(
            voiceState =
              state.voiceState.copy(
                isExecuting = false,
                pendingActionLabel = null,
                executedActionLabel = successLabel,
                errorMessage = failureMessage,
              ),
            statusBannerMessage = updatedBanner,
          )
        }
      }
    }
  }

  fun setInputMode(mode: RemoteInputMode) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    _uiState.update { it.copy(inputMode = mode) }
  }

  fun sendKey(
    keyCode: RemoteKeyCode,
    cue: FeedbackCue = FeedbackCue.NAV_TICK,
    direction: RemoteDirection = RemoteDirection.SHORT,
  ) {
    feedbackManager.trigger(cue, _uiState.value.settings)
    orderedKeyDispatchChannel.trySend {
      val sent = sendWithAutoRecovery { remoteClient.sendKey(keyCode, direction) }
      if (!sent && _uiState.value.connectionStatus !is ConnectionStatus.Connected && !isReconnectingSilently()) {
        _uiState.update {
          it.copy(
            statusBannerMessage =
              if (autoReconnectPaused) "Auto-retry paused after repeated drops. Tap Re-pair TV or Retry."
              else "Not connected to a TV. Connect or pair a device first."
          )
        }
      }
    }
  }

  fun sendKeySequence(
    keys: List<RemoteKeyCode>,
    cue: FeedbackCue = FeedbackCue.NAV_TICK,
  ) {
    if (keys.isEmpty()) return
    feedbackManager.trigger(cue, _uiState.value.settings)
    orderedKeyDispatchChannel.trySend {
      var anyFailed = false
      keys.forEachIndexed { index, key ->
        val sent = sendWithAutoRecovery { remoteClient.sendKey(key, RemoteDirection.SHORT) }
        if (!sent) {
          anyFailed = true
          return@forEachIndexed
        }
        if (index < keys.lastIndex) {
          delay(50L)
        }
      }
      if (anyFailed && _uiState.value.connectionStatus !is ConnectionStatus.Connected && !isReconnectingSilently()) {
        _uiState.update {
          it.copy(
            statusBannerMessage =
              if (autoReconnectPaused) "Auto-retry paused after repeated drops. Tap Re-pair TV or Retry."
              else "Not connected to a TV. Connect or pair a device first."
          )
        }
      }
    }
  }

  fun onKeyHoldStart(keyCode: RemoteKeyCode, cue: FeedbackCue = FeedbackCue.NAV_TICK) {
    feedbackManager.trigger(cue, _uiState.value.settings)
    activeHeldKey = keyCode
    orderedKeyDispatchChannel.trySend {
      val sent = sendWithAutoRecovery { remoteClient.sendKey(keyCode, RemoteDirection.START_LONG) }
      if (!sent) {
        if (activeHeldKey == keyCode) activeHeldKey = null
        if (_uiState.value.connectionStatus !is ConnectionStatus.Connected && !isReconnectingSilently()) {
          _uiState.update {
            it.copy(
              statusBannerMessage =
                if (autoReconnectPaused) "Auto-retry paused after repeated drops. Tap Re-pair TV or Retry."
                else "Not connected to a TV. Connect or pair a device first."
            )
          }
        }
      }
    }
  }

  fun onKeyHoldEnd(keyCode: RemoteKeyCode) {
    if (activeHeldKey == keyCode) {
      activeHeldKey = null
    }
    orderedKeyDispatchChannel.trySend {
      if (remoteClient.isConnectionHealthy()) {
        remoteClient.sendKey(keyCode, RemoteDirection.END_LONG)
      }
    }
  }

  private fun releaseHeldKeyIfNeeded() {
    val held = activeHeldKey ?: return
    activeHeldKey = null
    orderedKeyDispatchChannel.trySend {
      if (remoteClient.isConnectionHealthy()) {
        remoteClient.sendKey(held, RemoteDirection.END_LONG)
      }
    }
  }

  private fun findDetectedPackagesForShortcut(shortcut: TvAppShortcut): List<String> {
    val tvKey = activeTvKey()
    val shortcutBrand = OttBrandResolver.resolveBrandKey(shortcut)
    val knownLower = shortcut.packageNames.map { it.trim().lowercase() }.toSet()
    return detectedTvAppsCache
      .asSequence()
      .filter { it.tvKey == tvKey }
      .sortedByDescending { it.lastSeenAt }
      .map { it.packageName.trim() }
      .filter { pkg ->
        if (pkg.isEmpty()) return@filter false
        if (pkg.lowercase() in knownLower) return@filter true
        shortcutBrand != null && OttBrandResolver.resolveBrandKey(packageNames = listOf(pkg)) == shortcutBrand
      }
      .distinct()
      .toList()
  }

  private fun disconnectedCommandMessage(): String =
    if (autoReconnectPaused) "Auto-retry paused after repeated drops. Tap Re-pair TV or Retry."
    else "Not connected to a TV. Connect or pair a device first."

  private suspend fun ensureTvReadyForCommand(): Boolean {
    val genBeforeCheck = remoteClient.currentSessionGeneration()
    val wasHealthy = remoteClient.isConnectionHealthy()
    val aliveOrUnneeded =
      if (wasHealthy) {
        remoteClient.ensureAliveIfStale(WAKE_STALE_SILENCE_MS, PRE_SEND_PING_TIMEOUT_MS)
      } else {
        false
      }
    return if (wasHealthy && aliveOrUnneeded) {
      true
    } else {
      val stillSameGen = remoteClient.currentSessionGeneration() == genBeforeCheck
      ensureConnectedForCommand(
        staleSessionGeneration = if (wasHealthy) genBeforeCheck else null,
        forceReconnect = wasHealthy && stillSameGen,
        userInitiated = true,
      )
    }
  }

  private suspend fun executeShortcutLaunchInternal(shortcut: TvAppShortcut): OttLaunchOutcome {
    val ready = ensureTvReadyForCommand()
    if (!ready) {
      return OttLaunchOutcome.FAILED
    }
    val detectedPackages = findDetectedPackagesForShortcut(shortcut)
    val plan = TvAppShortcuts.buildLaunchPlan(shortcut, detectedPackages)
    var outcome = remoteClient.launchAppWithPlan(plan)
    if (
      outcome == OttLaunchOutcome.FAILED &&
      !remoteClient.isConnectionHealthy() &&
      _uiState.value.connectionStatus !is ConnectionStatus.Pairing &&
      ensureConnectedForCommand(forceReconnect = true, userInitiated = true)
    ) {
      outcome = remoteClient.launchAppWithPlan(plan)
    }
    if (outcome == OttLaunchOutcome.LAUNCHED_NATIVE_APP) {
      val confirmedPkg =
        remoteClient.lastLaunchedPackage
          ?: detectedPackages.firstOrNull()
          ?: if (shortcut.packageNames.size == 1) shortcut.packageNames.firstOrNull().orEmpty() else ""
      if (confirmedPkg.isNotEmpty()) {
        handleDetectedTvApp(
          packageName = confirmedPkg,
          label = shortcut.name,
          allowAutoAdd = false,
        )
      }
    }
    return outcome
  }

  fun launchShortcut(shortcut: TvAppShortcut) {
    feedbackManager.trigger(FeedbackCue.POWER_OR_APP, _uiState.value.settings)
    _uiState.update {
      it.copy(
        showOttAppsSheet = false,
        statusBannerMessage = "Launching ${shortcut.name}...",
      )
    }
    ottLaunchJob?.cancel()
    ottLaunchJob =
      viewModelScope.launch(safeCoroutineHandler) {
        val outcome = executeShortcutLaunchInternal(shortcut)
        val banner =
          when (outcome) {
            OttLaunchOutcome.LAUNCHED_NATIVE_APP -> "Launched ${shortcut.name} on TV"
            OttLaunchOutcome.OPENED_IN_BROWSER -> "${shortcut.name} app not on TV — opened in TV browser"
            OttLaunchOutcome.FAILED ->
              if (remoteClient.isConnectionHealthy()) {
                "Couldn't open ${shortcut.name} — app isn't installed on your TV."
              } else {
                "Connect to your TV to launch ${shortcut.name}."
              }
          }
        _uiState.update { it.copy(statusBannerMessage = banner) }
      }
  }

  private suspend fun ensureConnectedForCommand(
    staleSessionGeneration: Long? = null,
    forceReconnect: Boolean = false,
    userInitiated: Boolean = true,
  ): Boolean {
    val initialHealthy = remoteClient.isConnectionHealthy()
    val canReuseInitial =
      initialHealthy &&
        if (staleSessionGeneration != null) {
          remoteClient.currentSessionGeneration() != staleSessionGeneration
        } else {
          !forceReconnect
        }
    if (canReuseInitial) {
      return true
    }
    if (userInitiated) {
      // Any explicit user key press or OTT tap immediately clears background
      // reconnect pause (e.g. after sleep or multi-device handoff) and silently reconnects.
      if (autoReconnectPaused) {
        autoReconnectPaused = false
        rapidDropCount = 0
        unexpectedDisconnectRetryCount = 0
      }
      userManuallyDisconnected = false
    } else if (autoReconnectPaused) {
      return false
    }
    val rawTarget = lastActiveTarget ?: pendingTarget ?: resolveLastSavedTarget(_uiState.value) ?: return false
    val target = resolveFresherTarget(rawTarget) ?: rawTarget
    if (!userInitiated && (userManuallyDisconnected || !_uiState.value.settings.autoReconnectEnabled)) return false
    if (_uiState.value.connectionStatus is ConnectionStatus.Pairing) return false

    // Single-flight coalescing: if a silent auto-heal or command reconnect is already running,
    // await it cleanly instead of tearing down or fighting the active handshake.
    val existing = inFlightReconnect
    if (existing != null && !existing.isCompleted) {
      val joinedResult =
        withTimeoutOrNull(RECONNECT_BEFORE_RETRY_TIMEOUT_MS) { existing.await() }
      val refreshedAfterJoin =
        staleSessionGeneration == null || remoteClient.currentSessionGeneration() != staleSessionGeneration
      if (joinedResult == true && remoteClient.isConnectionHealthy() && refreshedAfterJoin) {
        return true
      }
    }

    autoReconnectJob?.cancel()
    autoReconnectJob = null
    return reconnectMutex.withLock {
      if (!userInitiated && autoReconnectPaused) {
        false
      } else {
        val currentHealthy = remoteClient.isConnectionHealthy()
        val canReuseInsideLock =
          currentHealthy &&
            if (staleSessionGeneration != null) {
              remoteClient.currentSessionGeneration() != staleSessionGeneration
            } else {
              !forceReconnect
            }
        if (canReuseInsideLock) {
          true
        } else {
          if (userInitiated) {
            autoReconnectPaused = false
            rapidDropCount = 0
            unexpectedDisconnectRetryCount = 0
          }
          val latestTarget = resolveFresherTarget(target) ?: target
          val deferred = CompletableDeferred<Boolean>()
          inFlightReconnect?.complete(false)
          inFlightReconnect = deferred
          silentAutoHealInProgress = true
          pendingTarget = latestTarget
          lastActiveTarget = latestTarget
          navigateToRemoteOnConnect = !_uiState.value.showConnectionHub
          remoteClient.connect(latestTarget.ipAddress, latestTarget.controlPort)
          val event =
            withTimeoutOrNull(RECONNECT_BEFORE_RETRY_TIMEOUT_MS) {
              remoteClient.sessionEvent.first {
                it is RemoteControlClient.SessionEvent.Connected ||
                  it is RemoteControlClient.SessionEvent.PairingRequired ||
                  it is RemoteControlClient.SessionEvent.ConnectionLost ||
                  it is RemoteControlClient.SessionEvent.Error
              }
            }
          val connected = event is RemoteControlClient.SessionEvent.Connected
          deferred.complete(connected)
          if (inFlightReconnect === deferred) {
            inFlightReconnect = null
          }
          if (connected) {
            silentAutoHealInProgress = false
          }
          connected
        }
      }
    }
  }

  private suspend fun sendWithAutoRecovery(
    userInitiated: Boolean = true,
    action: suspend () -> Boolean,
  ): Boolean {
    val wasHealthyBeforeAction = remoteClient.isConnectionHealthy()
    val generationBeforeAction = remoteClient.currentSessionGeneration()
    if (wasHealthyBeforeAction) {
      val alive = remoteClient.ensureAliveIfStale(WAKE_STALE_SILENCE_MS, PRE_SEND_PING_TIMEOUT_MS)
      if (!alive) {
        if (!userInitiated && autoReconnectPaused) return false
        val stillSameGen = remoteClient.currentSessionGeneration() == generationBeforeAction
        return if (
          ensureConnectedForCommand(
            staleSessionGeneration = generationBeforeAction,
            forceReconnect = stillSameGen,
            userInitiated = userInitiated,
          )
        ) {
          action()
        } else {
          false
        }
      }
    }
    if (action()) return true
    if (!userInitiated && autoReconnectPaused) return false
    val staleGen = if (wasHealthyBeforeAction) generationBeforeAction else null
    return if (ensureConnectedForCommand(staleSessionGeneration = staleGen, userInitiated = userInitiated)) {
      action()
    } else {
      false
    }
  }

  fun showBannerMessage(message: String) {
    _uiState.update { it.copy(statusBannerMessage = message) }
  }

  fun clearBannerMessage() {
    _uiState.update { it.copy(statusBannerMessage = null) }
  }

  // --- User Profiles Management ---

  fun selectProfile(profileId: String) {
    prefsStore.setActiveProfileId(profileId)
    _uiState.update { it.copy(activeProfileId = profileId) }
  }

  fun createProfile(name: String, badgeIcon: String = "person") {
    val clean = name.trim()
    if (clean.isEmpty()) return
    val newProfile =
      UserProfile(
        id = UUID.randomUUID().toString(),
        name = clean,
        badgeIcon = badgeIcon,
      )
    val updated = _uiState.value.profiles + newProfile
    prefsStore.saveProfiles(updated)
    prefsStore.setActiveProfileId(newProfile.id)
    _uiState.update {
      it.copy(
        profiles = updated,
        activeProfileId = newProfile.id,
        statusBannerMessage = "Switched to profile \"$clean\"",
      )
    }
  }

  fun renameProfile(profileId: String, newName: String) {
    val clean = newName.trim()
    if (clean.isEmpty()) return
    val updated =
      _uiState.value.profiles.map {
        if (it.id == profileId) it.copy(name = clean) else it
      }
    prefsStore.saveProfiles(updated)
    _uiState.update { it.copy(profiles = updated) }
  }

  fun deleteProfile(profileId: String) {
    val currentProfiles = _uiState.value.profiles
    if (currentProfiles.size <= 1) return

    val updatedProfiles = currentProfiles.filterNot { it.id == profileId }
    val fallbackProfileId = updatedProfiles.first().id
    val updatedConnections =
      _uiState.value.savedConnections.map { tv ->
        if (tv.profileId == profileId) tv.copy(profileId = fallbackProfileId) else tv
      }

    prefsStore.saveProfiles(updatedProfiles)
    prefsStore.saveConnections(updatedConnections)
    val nextActive =
      if (_uiState.value.activeProfileId == profileId) fallbackProfileId
      else _uiState.value.activeProfileId
    prefsStore.setActiveProfileId(nextActive)

    _uiState.update {
      it.copy(
        profiles = updatedProfiles,
        activeProfileId = nextActive,
        savedConnections = updatedConnections,
      )
    }
  }

  // --- Saved TV Connections CRUD ---

  fun saveDiscoveredTv(tv: DiscoveredTv, customName: String, profileId: String) {
    val saved =
      prefsStore.upsertConnection(
        profileId = profileId,
        customName = customName,
        deviceName = tv.displayName,
        ipAddress = tv.ipAddress,
        port = tv.port,
      )
    _uiState.update {
      it.copy(
        savedConnections = prefsStore.loadSavedConnections(),
        statusBannerMessage = "Saved \"${saved.customName}\"",
      )
    }
  }

  fun updateSavedTv(
    id: String,
    customName: String,
    ipAddress: String,
    port: Int,
    profileId: String,
  ) {
    val previous = _uiState.value.savedConnections.firstOrNull { it.id == id }
    var updatedTv: SavedTvConnection? = null
    val updated =
      _uiState.value.savedConnections.map { tv ->
        if (tv.id == id) {
          tv.copy(
            customName = customName.trim().ifEmpty { tv.deviceName },
            ipAddress = ipAddress.trim().ifEmpty { tv.ipAddress },
            port = port.takeIf { it in 1..65535 } ?: tv.port,
            profileId = profileId,
          ).also { updatedTv = it }
        } else {
          tv
        }
      }
    prefsStore.saveConnections(updated)
    val saved = updatedTv
    if (previous == null || saved == null) {
      _uiState.update {
        it.copy(
          savedConnections = updated,
          statusBannerMessage = "Updated saved TV connection",
        )
      }
      return
    }
    val addressChanged = previous.ipAddress != saved.ipAddress || previous.port != saved.port
    if (lastActiveTarget?.ipAddress == previous.ipAddress && lastActiveTarget?.controlPort == previous.port) {
      lastActiveTarget =
        lastActiveTarget?.copy(
          ipAddress = saved.ipAddress,
          controlPort = saved.port,
          customName = saved.customName,
          profileId = saved.profileId,
        )
    }
    if (pendingTarget?.ipAddress == previous.ipAddress && pendingTarget?.controlPort == previous.port) {
      pendingTarget =
        pendingTarget?.copy(
          ipAddress = saved.ipAddress,
          controlPort = saved.port,
          customName = saved.customName,
          profileId = saved.profileId,
        )
    }
    val currentStatus = _uiState.value.connectionStatus
    val nextStatus =
      if (
        !addressChanged &&
          currentStatus is ConnectionStatus.Connected &&
          currentStatus.ipAddress == previous.ipAddress &&
          currentStatus.port == previous.port
      ) {
        currentStatus.copy(displayName = saved.customName)
      } else {
        currentStatus
      }
    _uiState.update {
      it.copy(
        savedConnections = updated,
        connectionStatus = nextStatus,
        statusBannerMessage = "Updated saved TV connection",
      )
    }
    if (
      addressChanged &&
        ((currentStatus is ConnectionStatus.Connected && currentStatus.ipAddress == previous.ipAddress) ||
          (currentStatus is ConnectionStatus.Connecting && currentStatus.ipAddress == previous.ipAddress))
    ) {
      connectToSavedTv(saved)
    }
  }

  fun deleteSavedTv(id: String) {
    val removed = _uiState.value.savedConnections.firstOrNull { it.id == id }
    val updated = _uiState.value.savedConnections.filterNot { it.id == id }
    prefsStore.saveConnections(updated)
    if (prefsStore.getLastConnectedTvId() == id) {
      prefsStore.setLastConnectedTvId(null)
    }
    if (removed != null && updated.none { it.ipAddress == removed.ipAddress }) {
      certificateManager.clearCachedHostCredential(removed.ipAddress)
      viewModelScope.launch(Dispatchers.IO) {
        runCatching { sslCredentialsStore.removePairedCredential(removed.ipAddress) }
      }
    }
    _uiState.update {
      it.copy(
        savedConnections = updated,
        statusBannerMessage = "Removed saved TV",
      )
    }
  }

  // --- Feedback & App Settings ---

  fun updateHapticsEnabled(enabled: Boolean) {
    val updated = _uiState.value.settings.copy(hapticsEnabled = enabled)
    prefsStore.saveSettings(updated)
    _uiState.update { it.copy(settings = updated) }
    if (enabled) {
      feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, updated.copy(soundEnabled = false))
    }
  }

  fun updateSoundEnabled(enabled: Boolean) {
    val updated = _uiState.value.settings.copy(soundEnabled = enabled)
    prefsStore.saveSettings(updated)
    _uiState.update { it.copy(settings = updated) }
    if (enabled) {
      feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, updated.copy(hapticsEnabled = false))
    }
  }

  fun updateSoundVolume(volume: Float) {
    val updated = _uiState.value.settings.copy(soundVolume = volume.coerceIn(0f, 1f))
    prefsStore.saveSettings(updated)
    _uiState.update { it.copy(settings = updated) }
  }

  fun updateHardwareVolumeKeysEnabled(enabled: Boolean) {
    val updated = _uiState.value.settings.copy(hardwareVolumeKeysEnabled = enabled)
    prefsStore.saveSettings(updated)
    _uiState.update { it.copy(settings = updated) }
  }

  fun updateAutoReconnect(enabled: Boolean) {
    val updated = _uiState.value.settings.copy(autoReconnectEnabled = enabled)
    prefsStore.saveSettings(updated)
    _uiState.update { it.copy(settings = updated) }
  }

  fun previewFeedback() {
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
  }

  // --- UI & Layout Customization ---

  fun openCustomizeUiSheet(show: Boolean) {
    _uiState.update { it.copy(showCustomizeUiSheet = show) }
  }

  fun updateUiPreferences(transform: (RemoteUiPreferences) -> RemoteUiPreferences) {
    val updated = transform(_uiState.value.uiPreferences)
    prefsStore.saveUiPreferences(updated)
    _uiState.update { it.copy(uiPreferences = updated) }
  }

  fun setPreferredPadMode(mode: PreferredPadMode) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    val updated = _uiState.value.uiPreferences.copy(defaultPadMode = mode)
    prefsStore.saveUiPreferences(updated)
    _uiState.update {
      it.copy(
        uiPreferences = updated,
        inputMode =
          if (mode == PreferredPadMode.TOUCHPAD) RemoteInputMode.TOUCHPAD
          else RemoteInputMode.DPAD,
      )
    }
  }

  fun setThemeMode(mode: AppThemeMode) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    updateUiPreferences { it.copy(themeMode = mode) }
  }

  fun setAccentTheme(theme: RemoteAccentTheme) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    updateUiPreferences { it.copy(accentTheme = theme) }
  }

  fun applyUiPreset(preset: UiLayoutPreset) {
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    updateUiPreferences { current ->
      when (preset) {
        UiLayoutPreset.FULL ->
          current.copy(
            compactMode = false,
            showNavigationRow = true,
            showVolumeAndChannel = true,
            showMediaTransport = true,
            showStreamingShortcuts = false,
            shortcutColumns = 3,
          )
        UiLayoutPreset.MINIMAL ->
          current.copy(
            compactMode = true,
            showNavigationRow = true,
            showVolumeAndChannel = true,
            showMediaTransport = false,
            showStreamingShortcuts = false,
          )
        UiLayoutPreset.STREAMING ->
          current.copy(
            compactMode = true,
            showNavigationRow = true,
            showVolumeAndChannel = true,
            showMediaTransport = true,
            showStreamingShortcuts = true,
            shortcutColumns = 3,
          )
      }
    }
  }

  fun toggleShortcutEnabled(shortcutId: String) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    val disabling = shortcutId in _uiState.value.uiPreferences.enabledShortcutIds
    dismissedAutoSyncIds =
      if (disabling) dismissedAutoSyncIds + shortcutId else dismissedAutoSyncIds - shortcutId
    prefsStore.saveDismissedAutoSyncIds(dismissedAutoSyncIds)
    updateUiPreferences { current ->
      val nextIds =
        if (shortcutId in current.enabledShortcutIds) {
          current.enabledShortcutIds - shortcutId
        } else {
          current.enabledShortcutIds + shortcutId
        }
      current.copy(enabledShortcutIds = nextIds)
    }
  }

  fun selectAllShortcuts() {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    dismissedAutoSyncIds = emptySet()
    prefsStore.saveDismissedAutoSyncIds(dismissedAutoSyncIds)
    updateUiPreferences { current ->
      current.copy(enabledShortcutIds = current.allAvailableShortcuts().map { it.id }.toSet())
    }
  }

  fun addPopularOttShortcut(preset: TvAppShortcut) {
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    dismissedAutoSyncIds = dismissedAutoSyncIds - preset.id
    prefsStore.saveDismissedAutoSyncIds(dismissedAutoSyncIds)
    val builtInIds = TvAppShortcuts.all.map { it.id }.toSet()
    updateUiPreferences { current ->
      val isBuiltIn = preset.id in builtInIds
      val existing = current.customShortcuts.any { it.id == preset.id }
      val nextCustom =
        if (isBuiltIn || existing) current.customShortcuts
        else current.customShortcuts + preset.copy(isCustom = true)
      current.copy(
        customShortcuts = nextCustom,
        enabledShortcutIds = current.enabledShortcutIds + preset.id,
      )
    }
    _uiState.update { it.copy(statusBannerMessage = "Added ${preset.name} to OTT Apps") }
  }

  private fun extractPackagesFromInputs(
    cleanPkg: String,
    rawLink: String,
    normalizedLink: String,
  ): List<String> =
    buildList {
      if (cleanPkg.isNotEmpty()) {
        val pkgFromUrl =
          Regex("""[?&]id=([a-zA-Z0-9_.]+)""").find(cleanPkg)?.groupValues?.getOrNull(1)
        add(pkgFromUrl ?: cleanPkg)
      }
      if (TvAppShortcuts.isPackageIdentifier(rawLink)) add(rawLink)
      val linkIdParam =
        if (normalizedLink.startsWith("market:", ignoreCase = true) ||
          normalizedLink.contains("play.google.com/store/apps/details", ignoreCase = true)
        ) {
          Regex("""[?&]id=([a-zA-Z0-9_.]+)""").find(normalizedLink)?.groupValues?.getOrNull(1)
        } else {
          null
        }
      if (!linkIdParam.isNullOrBlank()) add(linkIdParam)
    }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

  fun addCustomOttShortcut(
    name: String,
    appLink: String,
    packageName: String = "",
    badge: String,
    accentColor: Color,
    iconStyle: CustomOttIconStyle,
  ) {
    val cleanName = name.trim()
    val cleanPkg = packageName.trim()
    val rawLink = appLink.trim().ifEmpty { cleanPkg }
    val normalizedLink = TvAppShortcuts.normalizeAppLink(rawLink)
    if (cleanName.isEmpty() || (normalizedLink.isEmpty() && cleanPkg.isEmpty())) return

    val resolvedPackages = extractPackagesFromInputs(cleanPkg, rawLink, normalizedLink)

    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    val newShortcut =
      TvAppShortcut(
        id = "custom_${UUID.randomUUID().toString().take(8)}",
        name = cleanName,
        badge = badge.trim().ifEmpty { TvAppShortcuts.suggestBadge(cleanName) }.take(3),
        appLink = normalizedLink,
        accentColor = accentColor,
        isCustom = true,
        iconStyle = iconStyle,
        packageNames = resolvedPackages,
      )
    updateUiPreferences { current ->
      current.copy(
        customShortcuts = current.customShortcuts + newShortcut,
        enabledShortcutIds = current.enabledShortcutIds + newShortcut.id,
      )
    }
    _uiState.update { it.copy(statusBannerMessage = "Added \"$cleanName\" to OTT Apps") }
  }

  fun updateCustomOttShortcut(
    id: String,
    name: String,
    appLink: String,
    packageName: String = "",
    badge: String,
    accentColor: Color,
    iconStyle: CustomOttIconStyle,
  ) {
    val cleanName = name.trim()
    val cleanPkg = packageName.trim()
    val rawLink = appLink.trim().ifEmpty { cleanPkg }
    val normalizedLink = TvAppShortcuts.normalizeAppLink(rawLink)
    if (cleanName.isEmpty() || (normalizedLink.isEmpty() && cleanPkg.isEmpty())) return

    val resolvedPackages = extractPackagesFromInputs(cleanPkg, rawLink, normalizedLink)

    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    updateUiPreferences { current ->
      val updatedCustom =
        current.customShortcuts.map { shortcut ->
          if (shortcut.id == id) {
            shortcut.copy(
              name = cleanName,
              badge = badge.trim().ifEmpty { TvAppShortcuts.suggestBadge(cleanName) }.take(3),
              appLink = normalizedLink,
              accentColor = accentColor,
              iconStyle = iconStyle,
              packageNames = resolvedPackages,
            )
          } else {
            shortcut
          }
        }
      current.copy(customShortcuts = updatedCustom)
    }
    _uiState.update { it.copy(statusBannerMessage = "Updated \"$cleanName\"") }
  }

  fun deleteCustomOttShortcut(id: String) {
    feedbackManager.trigger(FeedbackCue.NAV_TICK, _uiState.value.settings)
    val removedName = _uiState.value.uiPreferences.customShortcuts.firstOrNull { it.id == id }?.name
    dismissedAutoSyncIds = dismissedAutoSyncIds + id
    prefsStore.saveDismissedAutoSyncIds(dismissedAutoSyncIds)
    updateUiPreferences { current ->
      current.copy(
        customShortcuts = current.customShortcuts.filterNot { it.id == id },
        enabledShortcutIds = current.enabledShortcutIds - id,
      )
    }
    if (!removedName.isNullOrBlank()) {
      _uiState.update { it.copy(statusBannerMessage = "Removed \"$removedName\"") }
    }
  }

  fun resetUiPreferences() {
    feedbackManager.trigger(FeedbackCue.CONFIRM_CHIME, _uiState.value.settings)
    val preservedCustom = _uiState.value.uiPreferences.customShortcuts
    val defaults =
      RemoteUiPreferences(
        customShortcuts = preservedCustom,
        enabledShortcutIds = TvAppShortcuts.defaultEnabledIds + preservedCustom.map { it.id },
      )
    prefsStore.saveUiPreferences(defaults)
    _uiState.update {
      it.copy(
        uiPreferences = defaults,
        inputMode = RemoteInputMode.DPAD,
        statusBannerMessage = "UI customization reset to defaults",
      )
    }
  }

  override fun onCleared() {
    isViewModelCleared.set(true)
    super.onCleared()
    releaseHeldKeyIfNeeded()
    ottLaunchJob?.cancel()
    wifiPresenceMonitorJob?.cancel()
    reachabilityProbeJob?.cancel()
    discoveryBurstJob?.cancel()
    connectionStabilityJob?.cancel()
    autoReconnectJob?.cancel()
    try {
      val cb = networkCallback
      if (cb != null) {
        val cm =
          getApplication<Application>().getSystemService(Context.CONNECTIVITY_SERVICE)
            as? ConnectivityManager
        cm?.unregisterNetworkCallback(cb)
      }
    } catch (_: Throwable) {
    }
    networkCallback = null
    discoveryManager.stopScan()
    cancelPairingInternal()
    remoteClient.disconnect()
    feedbackManager.release()
  }

  companion object {
    private const val STABLE_CONNECTION_WINDOW_MS = 8_000L
    private const val MAX_RAPID_DROP_CYCLES = 3
    private const val MAX_AUTO_RECONNECT_ATTEMPTS = 6
    private val AUTO_RECONNECT_BACKOFF_MS = longArrayOf(500L, 1_000L, 2_000L, 4_000L, 8_000L, 10_000L)
    private const val RECONNECT_BEFORE_RETRY_TIMEOUT_MS = 8_500L
    private const val PRE_SEND_PING_TIMEOUT_MS = 650L
    private const val LAN_REACHABILITY_PROBE_TIMEOUT_MS = 450
    private const val WIFI_PRESENCE_POLL_INTERVAL_MS = 8_000L
    private const val WAKE_DISCOVERY_BURST_MS = 18_000L
    internal const val BACKGROUND_PROACTIVE_RECONNECT_MS = 2_000L
    internal const val WAKE_STALE_SILENCE_MS = 18_000L
  }
}
