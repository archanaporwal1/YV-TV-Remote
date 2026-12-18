package com.example.remote.ads

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import java.util.concurrent.atomic.AtomicBoolean
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError
import kotlinx.coroutines.delay

val LocalAdMobTestPlaceholderHeight = compositionLocalOf { 0.dp }
private const val BANNER_RETRY_COOLDOWN_MS = 20_000L
private const val MAX_FOREGROUND_BANNER_RETRIES = 4

private val mainThreadHandler by lazy { Handler(Looper.getMainLooper()) }

private class BannerSlotState(
  initialHasFailed: Boolean = false,
  initialFailedAtMs: Long = 0L,
  val createdBeforeSdkInit: Boolean = false,
) {
  var isLoaded by mutableStateOf(false)
  var hasFailed by mutableStateOf(initialHasFailed)
  var failedAtMs by mutableLongStateOf(initialFailedAtMs)
  @Volatile var disposed: Boolean = false
  val destroyed = AtomicBoolean(false)
}

internal fun resolveAnchoredBannerAdWidthDp(maxWidthDp: Dp): Int {
  val raw = if (maxWidthDp.value.isFinite() && maxWidthDp.value >= 200f) maxWidthDp.value.toInt() else 320
  return raw.coerceIn(200, 728)
}

internal fun resolveFallbackAnchoredBannerAdSize(adWidthDp: Int): AdSize =
  if (adWidthDp < 320) AdSize(adWidthDp.coerceAtLeast(200), 50) else AdSize.BANNER

private data class BannerAdHolder(
  val adView: AdView?,
  val state: BannerSlotState,
)

internal data class AnchoredBannerLayoutMetrics(
  val layoutWidthPx: Int,
  val targetWidthPx: Int,
  val targetHeightPx: Int,
  val visibleHeightPx: Int,
  val placeX: Int,
  val placeY: Int,
)

internal fun computeAnchoredBannerLayoutMetrics(
  constraints: Constraints,
  requestedWidthPx: Int,
  requestedHeightPx: Int,
  verticalPadPx: Int,
  showExpandedBanner: Boolean,
): AnchoredBannerLayoutMetrics {
  val boundedMaxWidth =
    if (constraints.hasBoundedWidth) constraints.maxWidth.coerceAtLeast(1)
    else requestedWidthPx.coerceAtLeast(constraints.minWidth).coerceAtLeast(1)
  val layoutWidthPx = boundedMaxWidth.coerceAtLeast(constraints.minWidth).coerceAtLeast(1)
  val targetWidthPx = requestedWidthPx.coerceIn(1, boundedMaxWidth)

  val boundedMaxHeight =
    if (constraints.hasBoundedHeight) constraints.maxHeight.coerceAtLeast(1)
    else Int.MAX_VALUE
  val targetHeightPx = requestedHeightPx.coerceIn(1, boundedMaxHeight)

  val rawVisibleHeight =
    if (showExpandedBanner) targetHeightPx + (verticalPadPx * 2) else 0
  val visibleHeightPx =
    if (constraints.hasBoundedHeight) {
      val minH = constraints.minHeight.coerceAtMost(constraints.maxHeight)
      rawVisibleHeight.coerceIn(minH, constraints.maxHeight)
    } else {
      rawVisibleHeight.coerceAtLeast(constraints.minHeight)
    }
  val placeX = ((layoutWidthPx - targetWidthPx) / 2).coerceAtLeast(0)
  val placeY = if (showExpandedBanner) verticalPadPx else 0
  return AnchoredBannerLayoutMetrics(
    layoutWidthPx = layoutWidthPx,
    targetWidthPx = targetWidthPx,
    targetHeightPx = targetHeightPx,
    visibleHeightPx = visibleHeightPx,
    placeX = placeX,
    placeY = placeY,
  )
}

internal fun postBannerSlotStateUpdate(
  mainHandler: Handler = mainThreadHandler,
  block: () -> Unit,
) {
  val posted = runCatching { mainHandler.post { runCatching { block() } } }.getOrDefault(false)
  if (!posted) {
    runCatching { block() }
  }
}

internal fun destroyBannerAdViewSafely(
  adView: AdView,
  destroyedFlag: AtomicBoolean,
  mainHandler: Handler = mainThreadHandler,
) {
  runCatching { adView.adListener = object : AdListener() {} }
  runCatching { (adView.parent as? ViewGroup)?.removeView(adView) }
  runCatching { adView.pause() }
  val posted =
    runCatching {
      mainHandler.post {
        if (destroyedFlag.compareAndSet(false, true)) {
          runCatching { (adView.parent as? ViewGroup)?.removeView(adView) }
          runCatching { adView.destroy() }
        }
      }
    }.getOrDefault(false)
  if (!posted && destroyedFlag.compareAndSet(false, true)) {
    runCatching { (adView.parent as? ViewGroup)?.removeView(adView) }
    runCatching { adView.destroy() }
  }
}

internal fun createAnchoredBannerAdViewSafe(
  context: Context,
  adUnitId: String,
  adSize: AdSize,
  onAdLoadedCallback: () -> Unit,
  onAdFailedCallback: () -> Unit,
  autoLoad: Boolean = true,
  adViewFactory: (Context) -> AdView = { AdView(it) },
): AdView? =
  runCatching {
    val heightPx =
      runCatching { adSize.getHeightInPixels(context) }
        .getOrDefault(ViewGroup.LayoutParams.WRAP_CONTENT)
        .let { if (it > 0) it else ViewGroup.LayoutParams.WRAP_CONTENT }

    adViewFactory(context).apply {
      layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, heightPx)
      this.adUnitId = adUnitId
      setAdSize(adSize)
      adListener =
        object : AdListener() {
          override fun onAdLoaded() {
            runCatching {
              post {
                runCatching {
                  resume()
                  requestLayout()
                  invalidate()
                }
              }
            }
            onAdLoadedCallback()
          }

          override fun onAdFailedToLoad(error: LoadAdError) {
            Log.w(
              "AdMobBanner",
              "Banner ad failed to load (code=${error.code}, unit=$adUnitId): ${error.message}",
            )
            onAdFailedCallback()
          }
        }
      if (autoLoad) {
        loadAd(AdRequest.Builder().build())
      }
    }
  }.onFailure {
    onAdFailedCallback()
  }.getOrNull()

@Composable
fun AdMobAnchoredBanner(
  visible: Boolean,
  adUnitId: String = AdMobConfig.bannerAdUnitId(),
  testPlaceholderHeight: Dp = 0.dp,
  modifier: Modifier = Modifier,
) {
  if (!visible) return

  val isInspectionOrTest = LocalInspectionMode.current || AdMobController.isTestHarness()
  if (isInspectionOrTest) {
    val effectiveTestHeight =
      if (testPlaceholderHeight > 0.dp) testPlaceholderHeight
      else LocalAdMobTestPlaceholderHeight.current
    if (effectiveTestHeight > 0.dp) {
      Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier.fillMaxWidth().testTag("admob_banner_container"),
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .height(effectiveTestHeight)
                .testTag("admob_banner_slot"),
          )
        }
      }
    }
    return
  }

  val context = LocalContext.current
  val hostActivity = remember(context) { context.findActivity() }
  val hostContext = hostActivity ?: context
  val lifecycleOwner = LocalLifecycleOwner.current
  val isSdkReady by AdMobController.isSdkReady.collectAsStateWithLifecycle()
  val isSdkInitialized by AdMobController.isSdkInitialized.collectAsStateWithLifecycle()
  val adsInitFailed by AdMobController.adsInitFailed.collectAsStateWithLifecycle()
  val canShowAds by AdMobController.canShowAds.collectAsStateWithLifecycle()
  var retryGeneration by remember(adUnitId) { mutableIntStateOf(0) }
  var autoRetryCount by remember(adUnitId) { mutableIntStateOf(0) }

  BoxWithConstraints(
    modifier = modifier.fillMaxWidth(),
    contentAlignment = Alignment.Center,
  ) {
    val hasMeasurableWidth = !maxWidth.value.isFinite() || maxWidth.value >= 200f
    val adWidthDp = resolveAnchoredBannerAdWidthDp(maxWidth)
    val adSize =
      remember(hostContext, adWidthDp) {
        runCatching {
          AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(hostContext, adWidthDp)
        }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 }
          ?: resolveFallbackAnchoredBannerAdSize(adWidthDp)
      }
    val adHeightDp = adSize.height.coerceAtLeast(50).dp

    val holder =
      remember(
        hostContext,
        adUnitId,
        adWidthDp,
        hasMeasurableWidth,
        isSdkReady,
        adsInitFailed,
        canShowAds,
        retryGeneration,
      ) {
        val hostDestroyed = hostActivity?.let { it.isFinishing || it.isDestroyed } == true
        if (!hasMeasurableWidth || !isSdkReady || adsInitFailed || !canShowAds || hostDestroyed) {
          BannerAdHolder(adView = null, state = BannerSlotState())
        } else {
          val slotState = BannerSlotState(createdBeforeSdkInit = !isSdkInitialized)
          var createdView: AdView? = null
          var failedDuringCreate = false
          createdView =
            createAnchoredBannerAdViewSafe(
              context = hostContext,
              adUnitId = adUnitId,
              adSize = adSize,
              autoLoad = false,
              onAdLoadedCallback = {
                postBannerSlotStateUpdate {
                  if (!slotState.disposed) {
                    slotState.isLoaded = true
                    slotState.hasFailed = false
                    autoRetryCount = 0
                  }
                }
              },
              onAdFailedCallback = {
                if (createdView == null) {
                  failedDuringCreate = true
                } else {
                  postBannerSlotStateUpdate {
                    if (!slotState.disposed) {
                      slotState.isLoaded = false
                      slotState.hasFailed = true
                      slotState.failedAtMs = System.currentTimeMillis()
                    }
                  }
                }
              },
            )
          if (createdView == null && failedDuringCreate) {
            BannerAdHolder(
              adView = null,
              state =
                BannerSlotState(
                  initialHasFailed = true,
                  initialFailedAtMs = System.currentTimeMillis(),
                  createdBeforeSdkInit = !isSdkInitialized,
                ),
            )
          } else {
            BannerAdHolder(adView = createdView, state = slotState)
          }
        }
      }

    val adView = holder.adView
    val slotState = holder.state
    val shouldCollapse = slotState.hasFailed || adsInitFailed || !canShowAds
    val showExpandedBanner = slotState.isLoaded && !shouldCollapse

    LaunchedEffect(adUnitId, isSdkInitialized, slotState.hasFailed, adsInitFailed, canShowAds, autoRetryCount) {
      if (!slotState.hasFailed || adsInitFailed || !canShowAds) return@LaunchedEffect
      if (slotState.createdBeforeSdkInit && isSdkInitialized && autoRetryCount < MAX_FOREGROUND_BANNER_RETRIES) {
        autoRetryCount += 1
        retryGeneration += 1
        return@LaunchedEffect
      }
      if (autoRetryCount < MAX_FOREGROUND_BANNER_RETRIES) {
        val elapsedMs = (System.currentTimeMillis() - slotState.failedAtMs).coerceAtLeast(0L)
        val remainingMs = (BANNER_RETRY_COOLDOWN_MS - elapsedMs).coerceAtLeast(1_500L)
        delay(remainingMs)
        if (!slotState.disposed && slotState.hasFailed && !adsInitFailed && canShowAds) {
          autoRetryCount += 1
          retryGeneration += 1
        }
      }
    }

    LaunchedEffect(showExpandedBanner, adView) {
      if (showExpandedBanner && adView != null) {
        adView.post {
          if (!slotState.disposed) {
            runCatching {
              if (adView.visibility != View.VISIBLE) {
                adView.visibility = View.VISIBLE
              }
              adView.resume()
              adView.requestLayout()
              adView.invalidate()
            }
          }
        }
      }
    }

    DisposableEffect(lifecycleOwner, holder) {
      if (adView == null) {
        onDispose { slotState.disposed = true }
      } else {
        var loadTriggered = false
        var attachListener: View.OnAttachStateChangeListener? = null
        val triggerLoad = {
          val hostDestroyed = hostActivity?.let { it.isFinishing || it.isDestroyed } == true
          if (!slotState.disposed && !loadTriggered && !hostDestroyed) {
            loadTriggered = true
            runCatching {
              adView.resume()
              adView.loadAd(AdRequest.Builder().build())
            }.onFailure {
              if (!slotState.disposed) {
                slotState.isLoaded = false
                slotState.hasFailed = true
                slotState.failedAtMs = System.currentTimeMillis()
              }
            }
          }
        }

        if (adView.isAttachedToWindow) {
          adView.post { triggerLoad() }
        } else {
          val listener =
            object : View.OnAttachStateChangeListener {
              override fun onViewAttachedToWindow(v: View) {
                v.removeOnAttachStateChangeListener(this)
                attachListener = null
                v.post { triggerLoad() }
              }

              override fun onViewDetachedFromWindow(v: View) = Unit
            }
          attachListener = listener
          adView.addOnAttachStateChangeListener(listener)
          adView.post {
            if (adView.isAttachedToWindow) {
              triggerLoad()
            }
          }
        }

        val observer = LifecycleEventObserver { _, event ->
          if (slotState.disposed) return@LifecycleEventObserver
          when (event) {
            Lifecycle.Event.ON_RESUME -> {
              runCatching { adView.resume() }
              if (slotState.hasFailed &&
                !adsInitFailed &&
                canShowAds &&
                (System.currentTimeMillis() - slotState.failedAtMs) >= BANNER_RETRY_COOLDOWN_MS
              ) {
                autoRetryCount = 0
                retryGeneration += 1
              }
            }
            Lifecycle.Event.ON_PAUSE -> runCatching { adView.pause() }
            else -> Unit
          }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
          slotState.disposed = true
          attachListener?.let { listener ->
            runCatching { adView.removeOnAttachStateChangeListener(listener) }
          }
          attachListener = null
          lifecycleOwner.lifecycle.removeObserver(observer)
          destroyBannerAdViewSafely(adView = adView, destroyedFlag = slotState.destroyed)
        }
      }
    }

    Surface(
      color = MaterialTheme.colorScheme.surface,
      modifier = Modifier.fillMaxWidth().testTag("admob_banner_container"),
    ) {
      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        AnimatedVisibility(
          visible = showExpandedBanner,
          enter = fadeIn() + expandVertically(),
          exit = fadeOut() + shrinkVertically(),
        ) {
          HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        if (adView != null && !shouldCollapse) {
          // Always lay out AdView with full non-zero dimensions so AdMob never rejects 0dp height,
          // while collapsing the occupied slot to 0px until onAdLoaded confirms a filled creative.
          Box(
            modifier =
              Modifier
                .fillMaxWidth()
                .clipToBounds()
                .layout { measurable, constraints ->
                  val metrics =
                    computeAnchoredBannerLayoutMetrics(
                      constraints = constraints,
                      requestedWidthPx = adWidthDp.dp.roundToPx(),
                      requestedHeightPx = adHeightDp.roundToPx(),
                      verticalPadPx = 2.dp.roundToPx(),
                      showExpandedBanner = showExpandedBanner,
                    )
                  val placeable =
                    measurable.measure(
                      constraints.copy(
                        minWidth = metrics.targetWidthPx,
                        maxWidth = metrics.targetWidthPx,
                        minHeight = metrics.targetHeightPx,
                        maxHeight = metrics.targetHeightPx,
                      )
                    )
                  layout(metrics.layoutWidthPx, metrics.visibleHeightPx) {
                    placeable.placeRelative(metrics.placeX, metrics.placeY)
                  }
                },
          ) {
            key(adView) {
              AndroidView(
                factory = {
                  runCatching { (adView.parent as? ViewGroup)?.removeView(adView) }
                  adView
                },
                update = { view ->
                  if (showExpandedBanner) {
                    if (view.visibility != View.VISIBLE) {
                      view.visibility = View.VISIBLE
                    }
                    runCatching { view.resume() }
                    view.requestLayout()
                    view.invalidate()
                  }
                },
                onRelease = { view ->
                  runCatching { (view.parent as? ViewGroup)?.removeView(view) }
                },
                modifier = Modifier.fillMaxWidth().height(adHeightDp),
              )
            }
          }
        }
      }
    }
  }
}
