package com.example.remote.ads

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.example.remote.data.RemotePreferencesStore
import com.google.android.gms.ads.AdError
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAd
import com.google.android.gms.ads.rewardedinterstitial.RewardedInterstitialAdLoadCallback
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean

object AdMobConfig {
  const val APP_ID = "ca-app-pub-3553150965996503~1810056405"
  const val PROD_BANNER_AD_UNIT_ID = "ca-app-pub-3553150965996503/2047437509"
  const val PROD_REWARDED_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3553150965996503/6697128953"

  // Google-provided sample ad unit IDs used automatically in DEBUG builds to protect against invalid traffic.
  const val TEST_BANNER_AD_UNIT_ID = "ca-app-pub-3940256099942544/9214589741"
  const val TEST_REWARDED_INTERSTITIAL_AD_UNIT_ID = "ca-app-pub-3940256099942544/5354046379"

  // Reduced-frequency policy compared to typical ad-heavy utility/navigation apps:
  // - Skip the first 2 natural screen transitions in a session
  // - Require at least 4 minutes between full-screen skippable ads
  // - Require at least 3 natural transitions since the last ad
  // - Cap at most 3 full-screen ads per rolling 60-minute window
  const val INITIAL_GRACE_TRANSITIONS = 2
  const val MIN_INTERVAL_BETWEEN_ADS_MS = 4L * 60L * 1000L
  const val MIN_TRANSITIONS_BETWEEN_ADS = 3
  const val MAX_ADS_PER_HOUR = 3
  const val ONE_HOUR_MS = 60L * 60L * 1000L

  fun bannerAdUnitId(isDebugBuild: Boolean = BuildConfig.DEBUG): String =
    if (isDebugBuild) TEST_BANNER_AD_UNIT_ID else PROD_BANNER_AD_UNIT_ID

  fun rewardedInterstitialAdUnitId(isDebugBuild: Boolean = BuildConfig.DEBUG): String =
    if (isDebugBuild) TEST_REWARDED_INTERSTITIAL_AD_UNIT_ID else PROD_REWARDED_INTERSTITIAL_AD_UNIT_ID
}

/**
 * Enforces reduced-frequency full-screen ad pacing across natural screen transitions.
 * Thread-safe and deterministic so cooldown & hourly cap rules can be tested cleanly.
 */
class AdFrequencyLimiter(
  private val initialGraceTransitions: Int = AdMobConfig.INITIAL_GRACE_TRANSITIONS,
  private val minIntervalMs: Long = AdMobConfig.MIN_INTERVAL_BETWEEN_ADS_MS,
  private val minTransitionsBetweenAds: Int = AdMobConfig.MIN_TRANSITIONS_BETWEEN_ADS,
  private val maxAdsPerHour: Int = AdMobConfig.MAX_ADS_PER_HOUR,
  private val persistenceStore: RemotePreferencesStore? = null,
) {
  private var sessionTransitions = 0
  private var transitionsSinceLastAd = 0
  private var lastShownAtMs: Long = persistenceStore?.loadLastInterstitialShownAtMs() ?: 0L
  private val recentHourTimestamps: MutableList<Long> =
    (persistenceStore?.loadRecentInterstitialTimestampsMs() ?: emptyList()).toMutableList()

  @Synchronized
  fun recordTransitionAndCheckEligible(nowMs: Long = System.currentTimeMillis()): Boolean {
    sessionTransitions += 1
    transitionsSinceLastAd += 1

    pruneOldTimestamps(nowMs)

    if (sessionTransitions <= initialGraceTransitions) {
      return false
    }
    if (lastShownAtMs > 0L && transitionsSinceLastAd < minTransitionsBetweenAds) {
      return false
    }
    if (lastShownAtMs > 0L && (nowMs - lastShownAtMs) < minIntervalMs) {
      return false
    }
    if (recentHourTimestamps.size >= maxAdsPerHour) {
      return false
    }
    return true
  }

  @Synchronized
  fun markAdShown(nowMs: Long = System.currentTimeMillis()) {
    lastShownAtMs = nowMs
    transitionsSinceLastAd = 0
    pruneOldTimestamps(nowMs)
    recentHourTimestamps.add(nowMs)
    persistenceStore?.saveInterstitialAdHistory(
      lastShownAtMs = lastShownAtMs,
      recentTimestampsMs = recentHourTimestamps.toList(),
    )
  }

  private fun pruneOldTimestamps(nowMs: Long) {
    val cutoff = nowMs - AdMobConfig.ONE_HOUR_MS
    recentHourTimestamps.removeAll { it < cutoff || it > nowMs }
  }
}

object AdMobController {
  private const val TAG = "AdMobController"
  private const val UMP_SAFETY_TIMEOUT_MS = 4_000L
  private const val SDK_INIT_SAFETY_TIMEOUT_MS = 5_000L

  private val sdkInitStarted = AtomicBoolean(false)
  private val sdkInitialized = AtomicBoolean(false)
  private val mainScopeHandler =
    CoroutineExceptionHandler { _, throwable ->
      if (throwable is VirtualMachineError) throw throwable
      Log.w(TAG, "Recovered from async AdMob coroutine error", throwable)
    }
  private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main + mainScopeHandler)

  @Volatile private var rewardedInterstitialAd: RewardedInterstitialAd? = null
  @Volatile private var frequencyLimiter: AdFrequencyLimiter? = null

  private val _isRewardedAdReady = MutableStateFlow(false)
  val isRewardedAdReady: StateFlow<Boolean> = _isRewardedAdReady.asStateFlow()

  private val _isRewardedAdLoading = MutableStateFlow(false)
  val isRewardedAdLoading: StateFlow<Boolean> = _isRewardedAdLoading.asStateFlow()

  private val _canShowAds = MutableStateFlow(true)
  val canShowAds: StateFlow<Boolean> = _canShowAds.asStateFlow()

  private val _isSdkReady = MutableStateFlow(false)
  val isSdkReady: StateFlow<Boolean> = _isSdkReady.asStateFlow()

  private val _isSdkInitialized = MutableStateFlow(false)
  val isSdkInitialized: StateFlow<Boolean> = _isSdkInitialized.asStateFlow()

  private val _adsInitFailed = MutableStateFlow(false)
  val adsInitFailed: StateFlow<Boolean> = _adsInitFailed.asStateFlow()

  fun isTestHarness(): Boolean =
    Build.FINGERPRINT.contains("robolectric", ignoreCase = true) ||
      Build.HARDWARE.contains("robolectric", ignoreCase = true) ||
      Build.MODEL.contains("robolectric", ignoreCase = true)

  private fun getOrCreateLimiter(context: Context): AdFrequencyLimiter {
    frequencyLimiter?.let { return it }
    val store = RemotePreferencesStore(context.applicationContext ?: context)
    return AdFrequencyLimiter(persistenceStore = store).also { frequencyLimiter = it }
  }

  fun initialize(activity: Activity) {
    if (isTestHarness()) {
      _isSdkReady.value = true
      _isSdkInitialized.value = true
      return
    }
    if (activity.isFinishing || activity.isDestroyed) {
      return
    }
    runCatching {
      val appContext = activity.applicationContext ?: activity
      val activityRef = WeakReference(activity)
      getOrCreateLimiter(appContext)

      if (sdkInitialized.get()) {
        _adsInitFailed.value = false
        _isSdkReady.value = true
        _isSdkInitialized.value = true
        preloadRewardedInterstitial(appContext)
        return
      }

      val consentParams =
        runCatching { ConsentRequestParameters.Builder().build() }.getOrNull()
      val consentInfo =
        runCatching { UserMessagingPlatform.getConsentInformation(appContext) }.getOrNull()

      if (consentInfo != null && consentParams != null) {
        if (runCatching { consentInfo.canRequestAds() }.getOrDefault(false)) {
          initializeMobileAdsSdk(appContext)
        } else {
          // Ensure SDK initialization still proceeds if UMP stalls on devices without GMS.
          mainScope.launch {
            delay(UMP_SAFETY_TIMEOUT_MS)
            if (!sdkInitStarted.get() && _canShowAds.value) {
              initializeMobileAdsSdk(appContext)
            }
          }
        }

        runCatching {
          consentInfo.requestConsentInfoUpdate(
            activity,
            consentParams,
            {
              runCatching {
                val canServeNow = runCatching { consentInfo.canRequestAds() }.getOrDefault(true)
                val currentActivity = activityRef.get()
                if (currentActivity == null || currentActivity.isFinishing || currentActivity.isDestroyed) {
                  _canShowAds.value = canServeNow
                  if (canServeNow) {
                    initializeMobileAdsSdk(appContext)
                  } else {
                    _isSdkReady.value = true
                  }
                  return@runCatching
                }
                runCatching {
                  UserMessagingPlatform.loadAndShowConsentFormIfRequired(currentActivity) { loadError ->
                    runCatching {
                      if (loadError != null) {
                        Log.w(TAG, "Consent form notice: ${loadError.message}")
                      }
                      val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(true)
                      _canShowAds.value = allowed
                      if (allowed) {
                        initializeMobileAdsSdk(appContext)
                      } else {
                        _isSdkReady.value = true
                      }
                    }
                  }
                }.onFailure { err ->
                  Log.w(TAG, "Consent form skipped due to UI error: ${err.message}")
                  val allowed = runCatching { consentInfo.canRequestAds() }.getOrDefault(true)
                  _canShowAds.value = allowed
                  if (allowed) {
                    initializeMobileAdsSdk(appContext)
                  } else {
                    _isSdkReady.value = true
                  }
                }
              }
            },
            { requestError ->
              runCatching {
                Log.w(TAG, "Consent info update skipped: ${requestError.message}")
                if (runCatching { consentInfo.canRequestAds() }.getOrDefault(true) || !sdkInitialized.get()) {
                  initializeMobileAdsSdk(appContext)
                }
              }
            },
          )
        }.onFailure { err ->
          Log.w(TAG, "Consent info update failed cleanly: ${err.message}")
          initializeMobileAdsSdk(appContext)
        }
      } else {
        initializeMobileAdsSdk(appContext)
      }
    }.onFailure { err ->
      Log.e(TAG, "AdMob controller initialization skipped cleanly", err)
      _adsInitFailed.value = true
      _isSdkReady.value = true
    }
  }

  private fun initializeMobileAdsSdk(appContext: Context) {
    if (!sdkInitStarted.compareAndSet(false, true)) {
      if (sdkInitialized.get()) {
        _isSdkReady.value = true
        preloadRewardedInterstitial(appContext)
      }
      return
    }
    mainScope.launch {
      // Safety valve so banner containers never stay blocked if Play Services stalls without invoking callback.
      val safetyJob =
        launch {
          delay(SDK_INIT_SAFETY_TIMEOUT_MS)
          if (!_isSdkReady.value) {
            _isSdkReady.value = true
          }
        }
      runCatching {
        MobileAds.initialize(appContext) {
          runCatching {
            safetyJob.cancel()
            sdkInitialized.set(true)
            _adsInitFailed.value = false
            _isSdkInitialized.value = true
            _isSdkReady.value = true
            mainScope.launch {
              preloadRewardedInterstitial(appContext)
            }
          }
        }
      }.onFailure { err ->
        safetyJob.cancel()
        sdkInitStarted.set(false)
        _adsInitFailed.value = true
        _isSdkReady.value = true
        Log.e(TAG, "Failed to initialize MobileAds SDK", err)
      }
    }
  }

  fun preloadRewardedInterstitial(context: Context) {
    if (isTestHarness()) return
    if (!_canShowAds.value || _adsInitFailed.value) return
    if (!sdkInitialized.get()) return
    if (rewardedInterstitialAd != null || _isRewardedAdLoading.value) return
    val appContext = context.applicationContext ?: context
    _isRewardedAdLoading.value = true

    mainScope.launch {
      if (rewardedInterstitialAd != null) {
        _isRewardedAdLoading.value = false
        return@launch
      }
      runCatching {
        RewardedInterstitialAd.load(
          appContext,
          AdMobConfig.rewardedInterstitialAdUnitId(),
          AdRequest.Builder().build(),
          object : RewardedInterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: RewardedInterstitialAd) {
              runCatching {
                rewardedInterstitialAd = ad
                _isRewardedAdReady.value = true
                _isRewardedAdLoading.value = false
              }
            }

            override fun onAdFailedToLoad(adError: LoadAdError) {
              runCatching {
                Log.w(TAG, "Rewarded interstitial failed to load: ${adError.message}")
                rewardedInterstitialAd = null
                _isRewardedAdReady.value = false
                _isRewardedAdLoading.value = false
              }
            }
          },
        )
      }.onFailure { err ->
        Log.e(TAG, "Error requesting rewarded interstitial ad", err)
        _isRewardedAdLoading.value = false
      }
    }
  }

  /**
   * Checks reduced-frequency pacing and, if eligible and loaded, presents the native
   * skippable Rewarded Interstitial ad at a natural app transition.
   */
  fun maybeShowOnNaturalTransition(
    activity: Activity,
    nowMs: Long = System.currentTimeMillis(),
    onAdCompletedOrSkipped: () -> Unit = {},
  ): Boolean {
    if (activity.isFinishing || activity.isDestroyed) {
      return false
    }
    val appContext = activity.applicationContext ?: activity
    val limiter = getOrCreateLimiter(appContext)
    if (!limiter.recordTransitionAndCheckEligible(nowMs)) {
      preloadRewardedInterstitial(appContext)
      return false
    }
    if (isTestHarness() || !_canShowAds.value || _adsInitFailed.value) {
      return false
    }

    val ad = rewardedInterstitialAd
    if (ad == null) {
      preloadRewardedInterstitial(appContext)
      return false
    }

    ad.fullScreenContentCallback =
      object : FullScreenContentCallback() {
        override fun onAdShowedFullScreenContent() {
          runCatching { limiter.markAdShown(System.currentTimeMillis()) }
        }

        override fun onAdDismissedFullScreenContent() {
          runCatching {
            rewardedInterstitialAd = null
            _isRewardedAdReady.value = false
            preloadRewardedInterstitial(appContext)
            onAdCompletedOrSkipped()
          }
        }

        override fun onAdFailedToShowFullScreenContent(adError: AdError) {
          runCatching {
            Log.w(TAG, "Rewarded interstitial failed to show: ${adError.message}")
            rewardedInterstitialAd = null
            _isRewardedAdReady.value = false
            preloadRewardedInterstitial(appContext)
            onAdCompletedOrSkipped()
          }
        }
      }

    rewardedInterstitialAd = null
    _isRewardedAdReady.value = false
    val showResult =
      runCatching {
        ad.show(activity) {
          // Built-in SDK intro + skippable rewarded interstitial handles user completion/skip cleanly.
        }
      }
    if (showResult.isFailure) {
      Log.w(TAG, "Rewarded interstitial threw on show: ${showResult.exceptionOrNull()?.message}")
      runCatching { onAdCompletedOrSkipped() }
      return false
    }
    return true
  }
}

tailrec fun Context.findActivity(): Activity? =
  when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
  }
