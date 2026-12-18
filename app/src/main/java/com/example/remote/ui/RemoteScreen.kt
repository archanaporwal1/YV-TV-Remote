package com.example.remote.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.proto.remote.RemoteKeyCode
import com.example.remote.ads.AdMobAnchoredBanner
import com.example.remote.ads.AdMobController
import com.example.remote.ads.findActivity
import com.example.remote.data.OttBrandResolver
import com.example.remote.data.SavedTvConnection
import com.example.remote.data.TvAppShortcut
import com.example.remote.data.TvAppShortcuts
import com.example.remote.data.UserProfile
import com.example.remote.discovery.DiscoveredTv
import com.example.remote.feedback.FeedbackCue
import com.example.remote.voice.AndroidSpeechRecognizerController
import com.example.ui.theme.AmberStatus
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.isThemeDark
import kotlinx.coroutines.launch

@Composable
fun YvTvRemoteApp(viewModel: RemoteViewModel) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }

  val requiredPermissions =
    remember {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
      } else {
        arrayOf(
          Manifest.permission.ACCESS_FINE_LOCATION,
          Manifest.permission.ACCESS_COARSE_LOCATION,
        )
      }
    }

  var hasWifiPermission by remember {
    mutableStateOf(hasWifiScanPermission(context))
  }

  val permissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
      hasWifiPermission =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          results.values.all { it }
        } else {
          results.values.any { it }
        }
      if (hasWifiPermission) {
        viewModel.startDiscoveryScan()
      }
    }

  var hasMicPermission by remember {
    mutableStateOf(checkPermissionSafe(context, Manifest.permission.RECORD_AUDIO))
  }
  var voiceLaunchRequestToken by remember { mutableIntStateOf(0) }

  val appContext = remember(context) { context.applicationContext ?: context }
  val speechController =
    remember(appContext) {
      AndroidSpeechRecognizerController(
        context = appContext,
        onReady = { viewModel.onVoiceListeningStarted() },
        onRmsChanged = { level -> viewModel.onVoiceRmsChanged(level) },
        onPartialResult = { partial -> viewModel.onVoicePartialResult(partial) },
        onFinalResult = { transcript -> viewModel.onVoiceFinalResult(transcript) },
        onError = { errMsg -> viewModel.onVoiceError(errMsg) },
      )
    }

  DisposableEffect(speechController) {
    onDispose { speechController.destroy() }
  }

  val fallbackSpeechLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
      if (result.resultCode == Activity.RESULT_OK) {
        val spoken =
          runCatching {
            result.data
              ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
              ?.firstOrNull()
              ?.trim()
          }.getOrNull()
        if (!spoken.isNullOrEmpty()) {
          viewModel.onVoiceFinalResult(spoken)
        } else {
          viewModel.onVoiceError("No spoken text captured. Try again or type a command.")
        }
      } else {
        viewModel.onVoiceError("Voice capture cancelled.")
      }
    }

  val launchSpeechCapture: () -> Unit = {
    if (!checkPermissionSafe(context, Manifest.permission.RECORD_AUDIO)) {
      viewModel.onVoiceError("Microphone permission is required for voice input.")
    } else if (speechController.isAvailable()) {
      speechController.startListening()
    } else {
      val fallbackIntent = AndroidSpeechRecognizerController.buildFallbackActivityIntent()
      val canResolve =
        runCatching {
          val pm = context.packageManager
          fallbackIntent.resolveActivity(pm) != null
        }.getOrDefault(false)
      if (canResolve) {
        val launched = runCatching { fallbackSpeechLauncher.launch(fallbackIntent) }
        if (launched.isFailure) {
          viewModel.onVoiceError("On-device speech service is unavailable. Type a command below.")
        }
      } else {
        viewModel.onVoiceError("Speech recognition service is unavailable. Type a command below.")
      }
    }
  }

  val micPermissionLauncher =
    rememberLauncherForActivityResult(
      contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
      hasMicPermission = granted
      if (granted) {
        launchSpeechCapture()
      } else {
        viewModel.onVoiceError("Microphone permission denied. Type a command below.")
      }
    }

  LaunchedEffect(voiceLaunchRequestToken) {
    if (voiceLaunchRequestToken <= 0) return@LaunchedEffect
    val micGrantedNow = checkPermissionSafe(context, Manifest.permission.RECORD_AUDIO)
    hasMicPermission = micGrantedNow
    if (micGrantedNow) {
      launchSpeechCapture()
    } else {
      val permissionRequestResult =
        runCatching { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
      if (permissionRequestResult.isFailure) {
        viewModel.onVoiceError("Unable to prompt for microphone access.")
      }
    }
  }

  val triggerVoiceInputFlow: () -> Unit = {
    viewModel.openVoiceSheet(true)
    voiceLaunchRequestToken++
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_START -> {
          hasMicPermission = checkPermissionSafe(context, Manifest.permission.RECORD_AUDIO)
          hasWifiPermission = hasWifiScanPermission(context)
          viewModel.onAppForegrounded()
        }
        Lifecycle.Event.ON_STOP -> {
          speechController.stopListening()
          viewModel.onVoiceListeningStopped()
          viewModel.onAppBackgrounded()
        }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
    }
  }

  LaunchedEffect(uiState.showConnectionHub, hasWifiPermission) {
    viewModel.onHubVisibilityChanged(
      showHub = uiState.showConnectionHub,
      hasWifiPermission = hasWifiPermission,
    )
  }

  LaunchedEffect(uiState.statusBannerMessage) {
    val msg = uiState.statusBannerMessage
    if (!msg.isNullOrBlank()) {
      snackbarHostState.showSnackbar(msg)
      viewModel.clearBannerMessage()
    }
  }

  // Modal Dialog States
  var showManualIpDialog by remember { mutableStateOf(false) }
  var discoveredToSave by remember { mutableStateOf<DiscoveredTv?>(null) }
  var savedTvToEdit by remember { mutableStateOf<SavedTvConnection?>(null) }
  var savedTvToDelete by remember { mutableStateOf<SavedTvConnection?>(null) }
  var showCreateProfileDialog by remember { mutableStateOf(false) }
  var profileToRename by remember { mutableStateOf<UserProfile?>(null) }
  var showAddOttDialog by remember { mutableStateOf(false) }
  var customOttToEdit by remember { mutableStateOf<TvAppShortcut?>(null) }
  var activeLegalTopic by remember { mutableStateOf<LegalHelpTopic?>(null) }
  val canShowAds by AdMobController.canShowAds.collectAsStateWithLifecycle()

  LaunchedEffect(viewModel) {
    viewModel.adTransitionEvents.collect {
      val state = viewModel.uiState.value
      val modalBusy =
        state.showWelcomeScreen ||
          state.connectionStatus is ConnectionStatus.Pairing ||
          state.voiceState.showVoiceSheet ||
          state.showSearchSheet ||
          state.showSettingsSheet ||
          state.showCustomizeUiSheet ||
          state.showOttAppsSheet ||
          state.showInputSourceSheet
      if (!modalBusy && AdMobController.canShowAds.value) {
        context.findActivity()?.let { activity ->
          AdMobController.maybeShowOnNaturalTransition(activity)
        }
      }
    }
  }

  val isDarkTheme = isThemeDark(uiState.uiPreferences.themeMode)
  val toggleDarkLight: () -> Unit = {
    viewModel.setThemeMode(if (isDarkTheme) AppThemeMode.LIGHT else AppThemeMode.DARK)
  }

  if (!uiState.showWelcomeScreen && !uiState.showConnectionHub) {
    BackHandler {
      viewModel.openConnectionHub()
    }
  }

  Scaffold(
    containerColor = MaterialTheme.colorScheme.background,
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
  ) { innerPadding ->
    Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        AnimatedContent(
          targetState = uiState.showWelcomeScreen,
          transitionSpec = {
            val fadeSpec = tween<Float>(240, easing = FastOutSlowInEasing)
            fadeIn(fadeSpec) togetherWith fadeOut(fadeSpec)
          },
          label = "welcome_gate",
        ) { showWelcome ->
          if (showWelcome) {
            WelcomeLandingScreen(
              connectionStatus = uiState.connectionStatus,
              isDarkTheme = isDarkTheme,
              pauseAutoAdvance = activeLegalTopic != null,
              onToggleDarkLight = toggleDarkLight,
              onContinue = { viewModel.dismissWelcomeScreen() },
              onOpenLegalTopic = { activeLegalTopic = it },
            )
          } else {
            AnimatedContent(
              targetState = uiState.showConnectionHub,
              transitionSpec = {
                val animSpec = tween<androidx.compose.ui.unit.IntOffset>(220, easing = FastOutSlowInEasing)
                val fadeSpec = tween<Float>(200, easing = FastOutSlowInEasing)
                if (targetState) {
                  (slideInHorizontally(animSpec) { -it / 4 } + fadeIn(fadeSpec)) togetherWith
                    (slideOutHorizontally(animSpec) { it / 4 } + fadeOut(fadeSpec))
                } else {
                  (slideInHorizontally(animSpec) { it / 4 } + fadeIn(fadeSpec)) togetherWith
                    (slideOutHorizontally(animSpec) { -it / 4 } + fadeOut(fadeSpec))
                }
              },
              label = "screen_switch",
            ) { showHub ->
              if (showHub) {
                ConnectionHubView(
                  uiState = uiState,
                  hasWifiScanPermission = hasWifiPermission,
                  onRequestScanPermission = {
                    runCatching { permissionLauncher.launch(requiredPermissions) }
                  },
                  onStartScan = { viewModel.startDiscoveryScan() },
                  onStopScan = { viewModel.stopDiscoveryScan() },
                  onOpenManualIp = { showManualIpDialog = true },
                  onOpenSettings = { viewModel.openSettingsSheet(true) },
                  onOpenRemote = { viewModel.openRemoteScreen() },
                  onSelectProfile = { viewModel.selectProfile(it) },
                  onCreateProfileClick = { showCreateProfileDialog = true },
                  onRenameProfileClick = { profileToRename = it },
                  onDeleteProfile = { viewModel.deleteProfile(it.id) },
                  onConnectSavedTv = { viewModel.connectToSavedTv(it) },
                  onEditSavedTv = { savedTvToEdit = it },
                  onDeleteSavedTv = { savedTvToDelete = it },
                  onConnectDiscoveredTv = { viewModel.connectToDiscoveredTv(it) },
                  onSaveDiscoveredTv = { discoveredToSave = it },
                  onRepairConnection = { viewModel.repairCurrentTarget() },
                  onRetryConnection = { viewModel.retryCurrentTarget() },
                  isDarkTheme = isDarkTheme,
                  onToggleDarkLight = toggleDarkLight,
                  onOpenLegalTopic = { activeLegalTopic = it },
                )
              } else {
                RemoteControlScreen(
                  uiState = uiState,
                  onOpenConnectionHub = { viewModel.openConnectionHub() },
                  onOpenCustomizeUi = { viewModel.openCustomizeUiSheet(true) },
                  onOpenSettings = { viewModel.openSettingsSheet(true) },
                  onOpenOttApps = { viewModel.openOttAppsSheet(true) },
                  onOpenSearch = { viewModel.openSearchSheet(true) },
                  onOpenVoiceInput = triggerVoiceInputFlow,
                  onOpenInputSources = { viewModel.onInputSourcePressed() },
                  onSwitchInputMode = { viewModel.setInputMode(it) },
                  onSendKey = { keyCode, cue -> viewModel.sendKey(keyCode, cue) },
                  onKeyHoldStart = { keyCode, cue -> viewModel.onKeyHoldStart(keyCode, cue) },
                  onKeyHoldEnd = { keyCode -> viewModel.onKeyHoldEnd(keyCode) },
                  onLaunchShortcut = { viewModel.launchShortcut(it) },
                  onRetryConnection = { viewModel.retryCurrentTarget() },
                  onRepairConnection = { viewModel.repairCurrentTarget() },
                )
              }
            }
          }
        }
      }

      val hasModalBannerSheetOpen =
        uiState.showSettingsSheet ||
          uiState.showCustomizeUiSheet ||
          uiState.showOttAppsSheet ||
          uiState.showSearchSheet ||
          uiState.voiceState.showVoiceSheet ||
          uiState.showInputSourceSheet ||
          activeLegalTopic != null
      AdMobAnchoredBanner(
        visible = canShowAds && !hasModalBannerSheetOpen,
      )
    }
  }

  // Pairing 6-Hex PIN Dialog
  val pairingState = uiState.connectionStatus as? ConnectionStatus.Pairing
  if (pairingState != null) {
    PairingPinDialog(
      pairingState = pairingState,
      onSubmitPin = { pin, customName -> viewModel.submitPairingPin(pin, customName) },
      onDismiss = { viewModel.cancelPairing() },
    )
  }

  if (showManualIpDialog) {
    ManualIpDialog(
      onConnect = { ip, port, customName ->
        showManualIpDialog = false
        viewModel.connectManualIp(ip, port, customName)
      },
      onDismiss = { showManualIpDialog = false },
    )
  }

  discoveredToSave?.let { tv ->
    SaveOrEditTvDialog(
      title = "Save Discovered TV",
      initialName = tv.displayName,
      initialIp = tv.ipAddress,
      initialPort = tv.port,
      initialProfileId = uiState.activeProfileId,
      profiles = uiState.profiles,
      allowEditAddress = false,
      onSave = { name, _, _, profileId ->
        viewModel.saveDiscoveredTv(tv, name, profileId)
        discoveredToSave = null
      },
      onDismiss = { discoveredToSave = null },
    )
  }

  savedTvToEdit?.let { savedTv ->
    SaveOrEditTvDialog(
      title = "Edit Saved TV",
      initialName = savedTv.customName,
      initialIp = savedTv.ipAddress,
      initialPort = savedTv.port,
      initialProfileId = savedTv.profileId,
      profiles = uiState.profiles,
      allowEditAddress = true,
      onSave = { name, ip, port, profileId ->
        viewModel.updateSavedTv(savedTv.id, name, ip, port, profileId)
        savedTvToEdit = null
      },
      onDismiss = { savedTvToEdit = null },
    )
  }

  savedTvToDelete?.let { savedTv ->
    DeleteConfirmDialog(
      tv = savedTv,
      onConfirmDelete = {
        viewModel.deleteSavedTv(savedTv.id)
        savedTvToDelete = null
      },
      onDismiss = { savedTvToDelete = null },
    )
  }

  if (showCreateProfileDialog) {
    ProfileEditorDialog(
      title = "New User Profile",
      confirmLabel = "Create",
      onConfirm = { name ->
        viewModel.createProfile(name)
        showCreateProfileDialog = false
      },
      onDismiss = { showCreateProfileDialog = false },
    )
  }

  profileToRename?.let { prof ->
    ProfileEditorDialog(
      title = "Rename Profile",
      initialName = prof.name,
      confirmLabel = "Save",
      onConfirm = { name ->
        viewModel.renameProfile(prof.id, name)
        profileToRename = null
      },
      onDismiss = { profileToRename = null },
    )
  }

  if (uiState.showSettingsSheet) {
    SettingsModalSheet(
      uiState = uiState,
      onDismiss = { viewModel.openSettingsSheet(false) },
      onToggleHaptics = { viewModel.updateHapticsEnabled(it) },
      onToggleSound = { viewModel.updateSoundEnabled(it) },
      onChangeSoundVolume = { viewModel.updateSoundVolume(it) },
      onToggleHardwareVolumeKeys = { viewModel.updateHardwareVolumeKeysEnabled(it) },
      onTestFeedback = { viewModel.previewFeedback() },
      onToggleAutoReconnect = { viewModel.updateAutoReconnect(it) },
      onOpenLegalTopic = { activeLegalTopic = it },
      showBannerAd = canShowAds,
    )
  }

  if (uiState.showCustomizeUiSheet) {
    CustomizeUiSheet(
      uiPrefs = uiState.uiPreferences,
      onDismiss = { viewModel.openCustomizeUiSheet(false) },
      onApplyPreset = { viewModel.applyUiPreset(it) },
      onSelectThemeMode = { viewModel.setThemeMode(it) },
      onSelectAccentTheme = { viewModel.setAccentTheme(it) },
      onSelectDefaultPad = { viewModel.setPreferredPadMode(it) },
      onUpdatePreferences = { transform -> viewModel.updateUiPreferences(transform) },
      onToggleShortcut = { viewModel.toggleShortcutEnabled(it) },
      onSelectAllShortcuts = { viewModel.selectAllShortcuts() },
      onEditCustomShortcut = { customOttToEdit = it },
      onDeleteCustomShortcut = { viewModel.deleteCustomOttShortcut(it) },
      onResetDefaults = { viewModel.resetUiPreferences() },
      showBannerAd = canShowAds,
    )
  }

  if (showAddOttDialog || customOttToEdit != null) {
    val editing = customOttToEdit
    AddOrEditOttShortcutDialog(
      editingShortcut = editing,
      alreadyAddedIds = uiState.uiPreferences.enabledShortcutIds,
      detectedOnTvShortcuts = uiState.detectedTvShortcuts,
      onQuickAddPopular = { preset ->
        viewModel.addPopularOttShortcut(preset)
        showAddOttDialog = false
        customOttToEdit = null
      },
      onSaveCustom = { name, appLink, packageName, badge, accentColor, iconStyle ->
        if (editing != null) {
          viewModel.updateCustomOttShortcut(
            id = editing.id,
            name = name,
            appLink = appLink,
            packageName = packageName,
            badge = badge,
            accentColor = accentColor,
            iconStyle = iconStyle,
          )
        } else {
          viewModel.addCustomOttShortcut(
            name = name,
            appLink = appLink,
            packageName = packageName,
            badge = badge,
            accentColor = accentColor,
            iconStyle = iconStyle,
          )
        }
        showAddOttDialog = false
        customOttToEdit = null
      },
      onDismiss = {
        showAddOttDialog = false
        customOttToEdit = null
      },
    )
  }

  if (uiState.showOttAppsSheet) {
    val ottShortcuts =
      remember(uiState.uiPreferences.enabledShortcutIds, uiState.uiPreferences.customShortcuts) {
        uiState.uiPreferences.enabledShortcuts()
      }
    OttAppsDrawerSheet(
      shortcuts = ottShortcuts,
      columns = uiState.uiPreferences.shortcutColumns,
      compact = uiState.uiPreferences.compactMode,
      verifiedOnTvIds = uiState.verifiedOnTvShortcutIds,
      onLaunchShortcut = { viewModel.launchShortcut(it) },
      onAddOttApp = { showAddOttDialog = true },
      onDismiss = { viewModel.openOttAppsSheet(false) },
      showBannerAd = canShowAds,
    )
  }

  if (uiState.showSearchSheet) {
    val quickSearchTargets =
      remember(
        uiState.activeTvPackage,
        uiState.activeTvAppLabel,
        uiState.uiPreferences.enabledShortcutIds,
        uiState.uiPreferences.customShortcuts,
      ) {
        val activeBrand =
          OttBrandResolver.resolveBrandKey(
            packageNames = listOfNotNull(uiState.activeTvPackage.takeIf { it.isNotBlank() }),
            name = uiState.activeTvAppLabel,
          )
        val builtList = mutableListOf<QuickTvSearchTarget>()
        val seenIds = mutableSetOf<String>()
        fun addTarget(id: String, label: String) {
          if (seenIds.add(id)) {
            builtList.add(QuickTvSearchTarget(id = id, label = label))
          }
        }
        if (activeBrand != null) {
          val activeName =
            OttBrandResolver.displayNameForBrand(activeBrand)
              ?: uiState.activeTvAppLabel.ifBlank { activeBrand }
          addTarget(activeBrand, activeName)
        }
        addTarget("youtube", "YouTube")
        uiState.uiPreferences.enabledShortcuts().forEach { shortcut ->
          addTarget(shortcut.id, shortcut.name)
        }
        addTarget("play_store", "Play Store")
        addTarget("web_search", "TV Browser")
        builtList.toList()
      }
    SmartSearchSheet(
      draft = uiState.tvSearchDraft,
      isTvKeyboardOpen = uiState.isTvKeyboardOpen,
      activeTvAppLabel = uiState.activeTvAppLabel,
      quickSearchTargets = quickSearchTargets,
      onDraftChange = { viewModel.onSearchDraftChanged(it) },
      onPasteFromClipboard = { clipText -> viewModel.injectClipboardContentToTv(clipText) },
      onSubmitSearch = { viewModel.submitTvSearch() },
      onSendTvSearchKey = { viewModel.triggerGlobalTvSearch("") },
      onGlobalSearchWithQuery = { viewModel.triggerGlobalTvSearch() },
      onSearchInYouTube = { viewModel.searchInQuickTvApp("youtube") },
      onSearchInTargetApp = { targetId -> viewModel.searchInQuickTvApp(targetId) },
      onSendTunnelKey = { keyCode -> viewModel.sendSearchTunnelKey(keyCode) },
      onDismiss = { viewModel.openSearchSheet(false) },
      showBannerAd = canShowAds,
    )
  }

  if (uiState.voiceState.showVoiceSheet) {
    VoiceCommandSheet(
      voiceState = uiState.voiceState,
      hasMicPermission = hasMicPermission,
      isSpeechRecognizerAvailable = speechController.isAvailable(),
      onDismiss = {
        speechController.stopListening()
        viewModel.openVoiceSheet(false)
      },
      onStartListening = {
        if (checkPermissionSafe(context, Manifest.permission.RECORD_AUDIO)) {
          hasMicPermission = true
          launchSpeechCapture()
        } else {
          val res = runCatching { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
          if (res.isFailure) {
            viewModel.onVoiceError("Unable to open microphone prompt. Type a command below.")
          }
        }
      },
      onStopListening = {
        speechController.stopListening()
        viewModel.onVoiceListeningStopped()
      },
      onRequestMicPermission = {
        val res = runCatching { micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        if (res.isFailure) {
          viewModel.onVoiceError("Unable to open microphone prompt. Type a command below.")
        }
      },
      onRunVoiceCommandText = { phrase ->
        speechController.stopListening()
        viewModel.onVoiceFinalResult(phrase)
      },
      availableShortcuts = uiState.uiPreferences.enabledShortcuts(),
      verifiedOnTvIds = uiState.verifiedOnTvShortcutIds,
      showBannerAd = canShowAds,
    )
  }

  if (uiState.showInputSourceSheet) {
    TvInputSourceSheet(
      onSendKey = { keyCode, cue -> viewModel.sendKey(keyCode, cue) },
      onDismiss = { viewModel.openInputSourceSheet(false) },
      showBannerAd = canShowAds,
    )
  }

  activeLegalTopic?.let { topic ->
    LegalHelpModalSheet(
      initialTopic = topic,
      onDismiss = { activeLegalTopic = null },
      onNotifyBanner = { viewModel.showBannerMessage(it) },
      showBannerAd = canShowAds,
    )
  }
}

private fun hasWifiScanPermission(context: Context): Boolean =
  if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    checkPermissionSafe(context, Manifest.permission.NEARBY_WIFI_DEVICES)
  } else {
    checkPermissionSafe(context, Manifest.permission.ACCESS_FINE_LOCATION) ||
      checkPermissionSafe(context, Manifest.permission.ACCESS_COARSE_LOCATION)
  }

private fun checkPermissionSafe(context: Context, permission: String): Boolean =
  runCatching {
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
  }.getOrDefault(false)

@Composable
fun RemoteControlScreen(
  uiState: RemoteUiState,
  onOpenConnectionHub: () -> Unit,
  onOpenCustomizeUi: () -> Unit,
  onOpenSettings: () -> Unit,
  onOpenOttApps: () -> Unit = {},
  onOpenSearch: () -> Unit = {},
  onOpenVoiceInput: () -> Unit = {},
  onOpenInputSources: (() -> Unit)? = null,
  onSwitchInputMode: (RemoteInputMode) -> Unit,
  onSendKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  onLaunchShortcut: (TvAppShortcut) -> Unit,
  onRetryConnection: () -> Unit = {},
  onRepairConnection: () -> Unit = {},
) {
  val uiPrefs = uiState.uiPreferences
  val compact = uiPrefs.compactMode
  val sectionSpacing = if (compact) 10.dp else 14.dp
  val filteredShortcuts =
    remember(uiPrefs.enabledShortcutIds, uiPrefs.customShortcuts) {
      uiPrefs.enabledShortcuts()
    }
  val activeProfileName =
    uiState.profiles.firstOrNull { it.id == uiState.activeProfileId }?.name ?: "Profile"

  Box(
    modifier = Modifier.fillMaxSize(),
    contentAlignment = Alignment.TopCenter,
  ) {
    BoxWithConstraints(
      modifier =
        Modifier
          .widthIn(max = 1040.dp)
          .fillMaxSize(),
    ) {
      val availWidth = maxWidth
      val availHeight = maxHeight
      val isWideLayout = availWidth >= 660.dp || (availWidth > availHeight && availWidth >= 520.dp)
      val isUltraNarrowWidth = availWidth < 335.dp
      val isNarrowWidth = availWidth < 365.dp
      val outerHorizontalPad =
        when {
          isUltraNarrowWidth -> 10.dp
          isNarrowWidth -> 12.dp
          availWidth >= 660.dp -> 24.dp
          else -> 16.dp
        }
      val innerAvailWidth = (availWidth - outerHorizontalPad * 2).coerceAtLeast(240.dp)

      val topSpacing = if (availHeight < 640.dp) 4.dp else 10.dp
      val bottomHeaderSpacing = if (availHeight < 640.dp) 4.dp else 8.dp
      val isCompactHeight = availHeight < 640.dp
      val hasErrorBanner = uiState.connectionStatus is ConnectionStatus.Error
      val bannerReserve = if (hasErrorBanner) 86.dp else 0.dp
      val showNav = uiPrefs.showNavigationRow
      val showVol = uiPrefs.showVolumeAndChannel
      val showMedia = uiPrefs.showMediaTransport
      val density = LocalDensity.current
      var measuredModeRowHeight by remember { mutableStateOf(48.dp) }
      val padPagerState = rememberPagerState(pageCount = { 2 })
      val padPagerScope = rememberCoroutineScope()

      Column(
        modifier = Modifier.fillMaxSize().padding(horizontal = outerHorizontalPad),
      ) {
        Spacer(Modifier.height(topSpacing))
        RemoteTopTelemetryBar(
          status = uiState.connectionStatus,
          activeProfileName = activeProfileName,
          activeTvAppLabel = uiState.activeTvAppLabel,
          latencyMs = uiState.connectionLatencyMs,
          isWifiConnected = uiState.isWifiConnected,
          narrowWidth = isNarrowWidth,
          ultraNarrowWidth = isUltraNarrowWidth,
          compactHeight = isCompactHeight,
          onOpenConnectionHub = onOpenConnectionHub,
          onOpenCustomizeUi = onOpenCustomizeUi,
          onOpenSettings = onOpenSettings,
          onPowerClick = { onSendKey(RemoteKeyCode.KEYCODE_POWER, FeedbackCue.POWER_OR_APP) },
        )
        Spacer(Modifier.height(bottomHeaderSpacing))

        BoxWithConstraints(
          modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
          val realBodyBudget = (maxHeight - bannerReserve - 4.dp).coerceAtLeast(180.dp)
          val adaptiveGap: Dp
          val adaptivePodSize: Dp
          val adaptiveNavHeight: Dp
          val adaptiveConsoleHeight: Dp
          val adaptiveMediaHeight: Dp

          if (isWideLayout) {
            val columnGap = if (availWidth >= 760.dp) 24.dp else 16.dp
            val colWidth = ((innerAvailWidth - columnGap) / 2f).coerceAtLeast(220.dp)
            adaptiveGap =
              if (compact || realBodyBudget < 320.dp) ((realBodyBudget - 240.dp) * 0.04f).coerceIn(5.dp, 12.dp)
              else ((realBodyBudget - 260.dp) * 0.065f).coerceIn(8.dp, 18.dp)

            adaptiveNavHeight =
              if (!showNav) 0.dp
              else (realBodyBudget * 0.135f).coerceIn(48.dp, if (compact) 54.dp else 62.dp)
            adaptiveConsoleHeight =
              if (!showVol) 48.dp
              else (realBodyBudget * 0.46f).coerceIn(146.dp, if (compact) 172.dp else 198.dp)
            adaptiveMediaHeight =
              if (!showMedia) 0.dp
              else (realBodyBudget * 0.135f).coerceIn(48.dp, if (compact) 52.dp else 60.dp)

            val dotsReserve = 22.dp
            val leftFixed =
              measuredModeRowHeight + dotsReserve + (if (showNav) adaptiveNavHeight + adaptiveGap else 0.dp) + adaptiveGap
            val maxPodByHeight = (realBodyBudget - leftFixed).coerceAtLeast(140.dp)
            val maxPodByColWidth = (colWidth - 16.dp).coerceAtLeast(140.dp)
            val podCap = if (compact) 256.dp else 306.dp
            adaptivePodSize = minOf(maxPodByHeight, maxPodByColWidth, podCap).coerceAtLeast(140.dp)
          } else {
            val headerRowHeight = measuredModeRowHeight
            val dotsReserve = 22.dp
            val activeSections =
              2 + (if (showNav) 1 else 0) + 1 + (if (showMedia) 1 else 0)
            val baseGapCount = (activeSections - 1).coerceAtLeast(1)

            adaptiveNavHeight =
              if (!showNav) 0.dp
              else (realBodyBudget * 0.084f).coerceIn(48.dp, if (compact) 54.dp else 62.dp)
            adaptiveConsoleHeight =
              if (!showVol) 48.dp
              else (realBodyBudget * 0.245f).coerceIn(148.dp, if (compact) 168.dp else 192.dp)
            adaptiveMediaHeight =
              if (!showMedia) 0.dp
              else (realBodyBudget * 0.080f).coerceIn(48.dp, if (compact) 52.dp else 58.dp)

            val minGap = if (realBodyBudget < 500.dp) 5.dp else if (compact) 6.dp else 8.dp
            val maxGap = if (compact) 14.dp else 22.dp
            val fixedRowsHeight =
              headerRowHeight + dotsReserve + adaptiveNavHeight + adaptiveConsoleHeight + adaptiveMediaHeight
            val remainingForPadAndGaps = (realBodyBudget - fixedRowsHeight).coerceAtLeast(156.dp)
            val baselinePod = if (compact) 192.dp else 212.dp
            adaptiveGap = ((remainingForPadAndGaps - baselinePod) / baseGapCount).coerceIn(minGap, maxGap)

            val maxPodByWidth = (innerAvailWidth - 12.dp).coerceAtLeast(148.dp)
            val maxPodByHeight = (remainingForPadAndGaps - adaptiveGap * baseGapCount).coerceAtLeast(140.dp)
            val targetCap = if (compact) 238.dp else 296.dp
            adaptivePodSize = minOf(maxPodByWidth, maxPodByHeight, targetCap).coerceAtLeast(140.dp)
          }

          Column(
            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 2.dp),
            verticalArrangement = Arrangement.spacedBy(adaptiveGap),
          ) {
          val errorStatus = uiState.connectionStatus as? ConnectionStatus.Error
          AnimatedVisibility(visible = errorStatus != null) {
            errorStatus?.let { err ->
              RemoteDiagnosticBanner(
                error = err,
                onRepairClick = onRepairConnection,
                onRetryClick = onRetryConnection,
              )
            }
          }

          if (isWideLayout) {
            val wideSpacing = if (availWidth >= 760.dp) 24.dp else 16.dp
            Row(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .then(
                    if (!uiPrefs.showStreamingShortcuts && !hasErrorBanner) {
                      Modifier.heightIn(min = realBodyBudget)
                    } else {
                      Modifier
                    }
                  ),
              horizontalArrangement = Arrangement.spacedBy(wideSpacing),
              verticalAlignment =
                if (!uiPrefs.showStreamingShortcuts && !hasErrorBanner) {
                  Alignment.CenterVertically
                } else {
                  Alignment.Top
                },
            ) {
              Column(
                modifier = Modifier.weight(1f),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(adaptiveGap),
              ) {
                ModeAndAppsHeaderRow(
                  mode = uiState.inputMode,
                  narrowWidth = isNarrowWidth,
                  isTvKeyboardOpen = uiState.isTvKeyboardOpen,
                  modifier =
                    Modifier.onSizeChanged { size ->
                      val h = with(density) { size.height.toDp() }.coerceIn(48.dp, 72.dp)
                      if (abs(h.value - measuredModeRowHeight.value) > 0.5f) {
                        measuredModeRowHeight = h
                      }
                    },
                  onSwitch = { nextMode ->
                    onSwitchInputMode(nextMode)
                    if (padPagerState.currentPage != 0) {
                      padPagerScope.launch { padPagerState.animateScrollToPage(0) }
                    }
                  },
                  onOpenOttApps = onOpenOttApps,
                  onOpenSearch = onOpenSearch,
                )
                SwipeableInputPadPager(
                  inputMode = uiState.inputMode,
                  pagerState = padPagerState,
                  onKey = onSendKey,
                  onKeyHoldStart = onKeyHoldStart,
                  onKeyHoldEnd = onKeyHoldEnd,
                  onOpenInputSources = onOpenInputSources,
                  compact = compact,
                  targetPodSize = adaptivePodSize,
                )
                AnimatedVisibility(visible = uiPrefs.showNavigationRow) {
                  PrimaryNavigationRow(
                    onKey = onSendKey,
                    onKeyHoldStart = onKeyHoldStart,
                    onKeyHoldEnd = onKeyHoldEnd,
                    onOpenInputSources = onOpenInputSources,
                    compact = compact,
                    targetButtonHeight = adaptiveNavHeight,
                  )
                }
              }

              Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(adaptiveGap),
              ) {
                if (uiPrefs.showVolumeAndChannel) {
                  VolumeAndChannelPod(
                    onKey = onSendKey,
                    onKeyHoldStart = onKeyHoldStart,
                    onKeyHoldEnd = onKeyHoldEnd,
                    isListening = uiState.voiceState.isListening,
                    volumeState = uiState.tvVolumeState,
                    onOpenVoiceInput = onOpenVoiceInput,
                    compact = compact,
                    targetConsoleHeight = adaptiveConsoleHeight,
                  )
                } else {
                  CompactVoiceQuickStrip(
                    isListening = uiState.voiceState.isListening,
                    onOpenVoiceInput = onOpenVoiceInput,
                  )
                }
                AnimatedVisibility(visible = uiPrefs.showMediaTransport) {
                  MediaTransportBar(
                    onKey = onSendKey,
                    onKeyHoldStart = onKeyHoldStart,
                    onKeyHoldEnd = onKeyHoldEnd,
                    compact = compact,
                    targetBarHeight = adaptiveMediaHeight,
                  )
                }
                AnimatedVisibility(visible = uiPrefs.showStreamingShortcuts) {
                  StreamingShortcutsGrid(
                    onLaunchShortcut = onLaunchShortcut,
                    shortcuts = filteredShortcuts,
                    columns = uiPrefs.shortcutColumns,
                    compact = compact,
                    verifiedOnTvIds = uiState.verifiedOnTvShortcutIds,
                    onOpenCustomize = onOpenCustomizeUi,
                    onAddOttApp = null,
                  )
                }
              }
            }
          } else {
            val shouldBalancePortrait = !uiPrefs.showStreamingShortcuts && !hasErrorBanner
            Column(
              modifier =
                Modifier
                  .fillMaxWidth()
                  .then(
                    if (shouldBalancePortrait) Modifier.heightIn(min = realBodyBudget)
                    else Modifier
                  ),
              horizontalAlignment = Alignment.CenterHorizontally,
              verticalArrangement =
                if (shouldBalancePortrait) {
                  Arrangement.spacedBy(adaptiveGap, Alignment.CenterVertically)
                } else {
                  Arrangement.spacedBy(adaptiveGap)
                },
            ) {
              ModeAndAppsHeaderRow(
                mode = uiState.inputMode,
                narrowWidth = isNarrowWidth,
                isTvKeyboardOpen = uiState.isTvKeyboardOpen,
                modifier =
                  Modifier.onSizeChanged { size ->
                    val h = with(density) { size.height.toDp() }.coerceIn(48.dp, 72.dp)
                    if (abs(h.value - measuredModeRowHeight.value) > 0.5f) {
                      measuredModeRowHeight = h
                    }
                  },
                onSwitch = { nextMode ->
                  onSwitchInputMode(nextMode)
                  if (padPagerState.currentPage != 0) {
                    padPagerScope.launch { padPagerState.animateScrollToPage(0) }
                  }
                },
                onOpenOttApps = onOpenOttApps,
                onOpenSearch = onOpenSearch,
              )

              SwipeableInputPadPager(
                inputMode = uiState.inputMode,
                pagerState = padPagerState,
                onKey = onSendKey,
                onKeyHoldStart = onKeyHoldStart,
                onKeyHoldEnd = onKeyHoldEnd,
                onOpenInputSources = onOpenInputSources,
                compact = compact,
                targetPodSize = adaptivePodSize,
              )

              AnimatedVisibility(visible = uiPrefs.showNavigationRow) {
                PrimaryNavigationRow(
                  onKey = onSendKey,
                  onKeyHoldStart = onKeyHoldStart,
                  onKeyHoldEnd = onKeyHoldEnd,
                  onOpenInputSources = onOpenInputSources,
                  compact = compact,
                  targetButtonHeight = adaptiveNavHeight,
                )
              }

              if (uiPrefs.showVolumeAndChannel) {
                VolumeAndChannelPod(
                  onKey = onSendKey,
                  onKeyHoldStart = onKeyHoldStart,
                  onKeyHoldEnd = onKeyHoldEnd,
                  isListening = uiState.voiceState.isListening,
                  volumeState = uiState.tvVolumeState,
                  onOpenVoiceInput = onOpenVoiceInput,
                  compact = compact,
                  targetConsoleHeight = adaptiveConsoleHeight,
                )
              } else {
                CompactVoiceQuickStrip(
                  isListening = uiState.voiceState.isListening,
                  onOpenVoiceInput = onOpenVoiceInput,
                )
              }

              AnimatedVisibility(visible = uiPrefs.showMediaTransport) {
                MediaTransportBar(
                  onKey = onSendKey,
                  onKeyHoldStart = onKeyHoldStart,
                  onKeyHoldEnd = onKeyHoldEnd,
                  compact = compact,
                  targetBarHeight = adaptiveMediaHeight,
                )
              }

              AnimatedVisibility(visible = uiPrefs.showStreamingShortcuts) {
                StreamingShortcutsGrid(
                  onLaunchShortcut = onLaunchShortcut,
                  shortcuts = filteredShortcuts,
                  columns = uiPrefs.shortcutColumns,
                  compact = compact,
                  verifiedOnTvIds = uiState.verifiedOnTvShortcutIds,
                  onOpenCustomize = onOpenCustomizeUi,
                  onAddOttApp = null,
                )
              }
            }
          }

          if (uiPrefs.showStreamingShortcuts || hasErrorBanner) {
            Spacer(Modifier.height(6.dp))
          }
          }
        }
      }
    }
  }
}

@Composable
private fun RemoteDiagnosticBanner(
  error: ConnectionStatus.Error,
  onRepairClick: () -> Unit,
  onRetryClick: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.72f),
    shape = RoundedCornerShape(18.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.6f)),
    modifier = Modifier.fillMaxWidth().testTag("remote_diagnostic_banner"),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.WarningAmber,
          contentDescription = "Connection diagnostic alert",
          tint = MaterialTheme.colorScheme.error,
          modifier = Modifier.size(22.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              if (error.isRapidDropLoop) "Auto-Reconnect Paused"
              else "TV Connection Interrupted",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onErrorContainer,
          )
          Text(
            text = error.diagnosticDetail ?: error.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f),
          )
        }
      }

      if (error.targetIp != null) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Button(
            onClick = onRepairClick,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f).height(48.dp).testTag("remote_diagnostic_repair_button"),
          ) {
            Text("Re-pair TV", maxLines = 1, softWrap = false)
          }
          OutlinedButton(
            onClick = onRetryClick,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
            modifier = Modifier.weight(1f).height(48.dp).testTag("remote_diagnostic_retry_button"),
          ) {
            Text(
              text = "Retry",
              color = MaterialTheme.colorScheme.onErrorContainer,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun TelemetryStatusDot(
  isConnected: Boolean,
  dotColor: androidx.compose.ui.graphics.Color,
) {
  if (isConnected) {
    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by
      infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse_alpha",
      )
    Box(
      modifier =
        Modifier
          .size(10.dp)
          .alpha(pulseAlpha)
          .clip(CircleShape)
          .background(dotColor),
    )
  } else {
    Box(
      modifier =
        Modifier
          .size(10.dp)
          .clip(CircleShape)
          .background(dotColor),
    )
  }
}

@Composable
private fun RemoteTopTelemetryBar(
  status: ConnectionStatus,
  activeProfileName: String,
  activeTvAppLabel: String = "",
  latencyMs: Int? = null,
  isWifiConnected: Boolean = true,
  narrowWidth: Boolean = false,
  ultraNarrowWidth: Boolean = false,
  compactHeight: Boolean = false,
  onOpenConnectionHub: () -> Unit,
  onOpenCustomizeUi: () -> Unit,
  onOpenSettings: () -> Unit,
  onPowerClick: () -> Unit,
) {
  val (title, subtitle, targetDotColor) =
    when {
      status is ConnectionStatus.Connected -> {
        val appPart = activeTvAppLabel.trim().takeIf { it.isNotEmpty() }
        val latencyPart = if (latencyMs != null) " • ${latencyMs}ms" else ""
        val hostPart =
          if (status.port == com.example.remote.protocol.RemoteControlClient.DEFAULT_REMOTE_PORT) status.ipAddress
          else "${status.ipAddress}:${status.port}"
        val detail =
          when {
            appPart != null -> "$appPart • $hostPart$latencyPart"
            narrowWidth -> "$hostPart$latencyPart"
            else -> "$hostPart$latencyPart • $activeProfileName"
          }
        Triple(status.displayName, detail, MaterialTheme.colorScheme.tertiary)
      }
      !isWifiConnected ->
        Triple("Wi-Fi Disconnected", "Join TV Wi-Fi network • $activeProfileName", MaterialTheme.colorScheme.error)
      status is ConnectionStatus.Connecting ->
        Triple(
          if (status.isSilentAutoHeal) "Reconnecting..." else "Connecting...",
          "${status.targetName} (${status.ipAddress})",
          AmberStatus,
        )
      status is ConnectionStatus.Pairing ->
        Triple("Pairing...", status.serverName, AmberStatus)
      status is ConnectionStatus.Error ->
        Triple("Connection Lost", status.message, MaterialTheme.colorScheme.error)
      else ->
        Triple("No TV Connected", "Tap to select or pair a TV • $activeProfileName", MaterialTheme.colorScheme.onSurfaceVariant)
    }

  val animatedDotColor by
    animateColorAsState(
      targetValue = targetDotColor,
      animationSpec = tween(240),
      label = "telemetry_dot_color",
    )

  val barGap =
    when {
      ultraNarrowWidth -> 4.dp
      narrowWidth -> 6.dp
      else -> 8.dp
    }
  val chipHorizPad = if (ultraNarrowWidth) 8.dp else if (narrowWidth) 10.dp else 12.dp
  val chipVertPad = if (compactHeight) 5.dp else if (narrowWidth) 7.dp else 9.dp
  val chipInnerGap = if (ultraNarrowWidth) 6.dp else if (narrowWidth) 8.dp else 10.dp

  Row(
    modifier = Modifier.fillMaxWidth(),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(barGap),
  ) {
    Surface(
      color = MaterialTheme.colorScheme.surface,
      shape = RoundedCornerShape(16.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier =
        Modifier
          .weight(1f)
          .clip(RoundedCornerShape(16.dp))
          .clickable(onClick = onOpenConnectionHub)
          .testTag("remote_tv_selector_chip"),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = chipHorizPad, vertical = chipVertPad),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(chipInnerGap),
      ) {
        TelemetryStatusDot(
          isConnected = status is ConnectionStatus.Connected,
          dotColor = animatedDotColor,
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
        Icon(
          imageVector =
            if (status is ConnectionStatus.Connected) Icons.Rounded.SwapHoriz
            else Icons.Rounded.CastConnected,
          contentDescription = "Switch TV",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(if (ultraNarrowWidth) 18.dp else 20.dp),
        )
      }
    }

    IconButton(
      onClick = onOpenCustomizeUi,
      modifier =
        Modifier
          .size(48.dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.surface)
          .testTag("remote_customize_ui_button"),
    ) {
      Icon(
        imageVector = Icons.Rounded.Tune,
        contentDescription = "Customize UI",
        tint = MaterialTheme.colorScheme.primary,
      )
    }

    IconButton(
      onClick = onOpenSettings,
      modifier =
        Modifier
          .size(48.dp)
          .clip(CircleShape)
          .background(MaterialTheme.colorScheme.surface)
          .testTag("remote_settings_button"),
    ) {
      Icon(
        imageVector = Icons.Rounded.Settings,
        contentDescription = "Settings",
        tint = MaterialTheme.colorScheme.onSurface,
      )
    }

    TactileKeyButton(
      onClick = onPowerClick,
      contentDescription = "Power",
      shape = CircleShape,
      containerColor = MaterialTheme.colorScheme.errorContainer,
      borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.7f),
      modifier = Modifier.size(48.dp).testTag("btn_power"),
    ) {
      Icon(
        imageVector = Icons.Rounded.PowerSettingsNew,
        contentDescription = "TV Power",
        tint = MaterialTheme.colorScheme.error,
      )
    }
  }
}

@Composable
private fun ModeAndAppsHeaderRow(
  mode: RemoteInputMode,
  narrowWidth: Boolean = false,
  isTvKeyboardOpen: Boolean = false,
  modifier: Modifier = Modifier,
  onSwitch: (RemoteInputMode) -> Unit,
  onOpenOttApps: () -> Unit,
  onOpenSearch: () -> Unit,
) {
  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val veryNarrow = narrowWidth || maxWidth < 335.dp
    val showAppsLabel = maxWidth >= 345.dp
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      InputModeSwitcher(
        mode = mode,
        compactPills = veryNarrow,
        onSwitch = onSwitch,
      )

      Spacer(Modifier.width(if (veryNarrow) 4.dp else 8.dp))

      Row(
        horizontalArrangement = Arrangement.spacedBy(if (veryNarrow) 6.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        TactileKeyButton(
          onClick = onOpenSearch,
          contentDescription = "Search TV or Type Directly",
          shape = RoundedCornerShape(999.dp),
          containerColor =
            if (isTvKeyboardOpen) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)
            else MaterialTheme.colorScheme.surface,
          borderColor =
            if (isTvKeyboardOpen) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant,
          modifier = Modifier.size(48.dp).testTag("btn_tv_search"),
        ) {
          Icon(
            imageVector = if (isTvKeyboardOpen) Icons.Rounded.Keyboard else Icons.Rounded.Search,
            contentDescription = if (isTvKeyboardOpen) "TV Keyboard Active" else "Search",
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
          )
        }

        // On-demand OTT Apps Drawer Trigger (OTT apps shown only when requested)
        TactileKeyButton(
          onClick = onOpenOttApps,
          contentDescription = "OTT Apps",
          shape = RoundedCornerShape(999.dp),
          containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
          borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
          modifier = Modifier.height(48.dp).testTag("btn_open_ott_apps"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = if (!showAppsLabel) 12.dp else if (veryNarrow) 10.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (veryNarrow) 4.dp else 5.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Apps,
              contentDescription = "Open OTT Apps",
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(18.dp),
            )
            if (showAppsLabel) {
              Text(
                text = "Apps",
                style = if (veryNarrow) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun CompactVoiceQuickStrip(
  isListening: Boolean,
  onOpenVoiceInput: () -> Unit,
) {
  BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
    val narrow = maxWidth < 330.dp
    TactileKeyButton(
      onClick = onOpenVoiceInput,
      contentDescription = "Voice Command",
      shape = RoundedCornerShape(16.dp),
      containerColor =
        if (isListening) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
      borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
      modifier = Modifier.fillMaxWidth().height(48.dp).testTag("btn_voice_mic"),
    ) {
      Row(
        modifier = Modifier.padding(horizontal = if (narrow) 10.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (narrow) 6.dp else 8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Mic,
          contentDescription = "Voice Command Microphone",
          tint =
            if (isListening) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Text(
          text = if (isListening) "Listening…" else if (narrow) "Voice" else "Voice Command",
          style = if (narrow) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
          fontWeight = FontWeight.SemiBold,
          color =
            if (isListening) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OttAppsDrawerSheet(
  shortcuts: List<TvAppShortcut>,
  columns: Int,
  compact: Boolean,
  verifiedOnTvIds: Set<String>,
  onLaunchShortcut: (TvAppShortcut) -> Unit,
  onAddOttApp: () -> Unit,
  onDismiss: () -> Unit,
  showBannerAd: Boolean = true,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.onSurface,
  ) {
    Column(
      modifier = Modifier.fillMaxWidth().navigationBarsPadding(),
    ) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .testTag("ott_apps_sheet"),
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
              imageVector = Icons.Rounded.Apps,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
            )
            Column {
              Text(
                text = "OTT Apps",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
              )
              Text(
                text = "Tap any app to launch directly on your TV",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
          IconButton(
            onClick = onDismiss,
            modifier = Modifier.size(48.dp).testTag("ott_apps_close_button"),
          ) {
            Icon(
              imageVector = Icons.Rounded.Close,
              contentDescription = "Close OTT Apps",
            )
          }
        }

        StreamingShortcutsGrid(
          onLaunchShortcut = onLaunchShortcut,
          shortcuts = shortcuts,
          columns = columns,
          compact = compact,
          verifiedOnTvIds = verifiedOnTvIds,
          onOpenCustomize = null,
          onAddOttApp = onAddOttApp,
        )
      }
      AdMobAnchoredBanner(visible = showBannerAd)
    }
  }
}

@Composable
private fun InputModeSwitcher(
  mode: RemoteInputMode,
  compactPills: Boolean = false,
  onSwitch: (RemoteInputMode) -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.surface,
    shape = RoundedCornerShape(999.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
  ) {
    Row(
      modifier = Modifier.padding(3.dp),
      horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
      ModePillOption(
        selected = mode == RemoteInputMode.DPAD,
        icon = null,
        label = "D-Pad",
        compact = compactPills,
        testTag = "mode_dpad_button",
        onClick = { onSwitch(RemoteInputMode.DPAD) },
      )
      ModePillOption(
        selected = mode == RemoteInputMode.TOUCHPAD,
        icon = Icons.Rounded.TouchApp,
        label = "Touchpad",
        compact = compactPills,
        testTag = "mode_touchpad_button",
        onClick = { onSwitch(RemoteInputMode.TOUCHPAD) },
      )
    }
  }
}

@Composable
private fun ModePillOption(
  selected: Boolean,
  icon: androidx.compose.ui.graphics.vector.ImageVector?,
  label: String,
  compact: Boolean = false,
  testTag: String,
  onClick: () -> Unit,
) {
  Surface(
    color =
      if (selected) MaterialTheme.colorScheme.primaryContainer
      else androidx.compose.ui.graphics.Color.Transparent,
    shape = RoundedCornerShape(999.dp),
    modifier =
      Modifier
        .clip(RoundedCornerShape(999.dp))
        .clickable(onClick = onClick)
        .testTag(testTag),
  ) {
    Row(
      modifier =
        Modifier
          .defaultMinSize(minHeight = 40.dp)
          .padding(horizontal = if (compact) 8.dp else 12.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 5.dp),
    ) {
      val iconTint =
        if (selected) MaterialTheme.colorScheme.primary
        else MaterialTheme.colorScheme.onSurfaceVariant
      if (icon != null) {
        Icon(
          imageVector = icon,
          contentDescription = null,
          tint = iconTint,
          modifier = Modifier.size(16.dp),
        )
      } else {
        DPadModeGlyph(
          tint = iconTint,
          modifier = Modifier.size(16.dp),
        )
      }
      Text(
        text = label,
        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color =
          if (selected) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

