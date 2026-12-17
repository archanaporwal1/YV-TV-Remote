package com.example.remote.ads

import android.content.Context
import android.util.Log
import android.view.ViewGroup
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

val LocalAdMobTestPlaceholderHeight = compositionLocalOf { 0.dp }
private const val BANNER_RETRY_COOLDOWN_MS = 30_000L

private class BannerSlotState(
  initialHasFailed: Boolean = false,
  initialFailedAtMs: Long = 0L,
) {
  var isLoaded by mutableStateOf(false)
  var hasFailed by mutableStateOf(initialHasFailed)
  var failedAtMs by mutableLongStateOf(initialFailedAtMs)
  @Volatile var disposed: Boolean = false
}

private data class BannerAdHolder(
  val adView: AdView?,
  val state: BannerSlotState,
)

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
            post { requestLayout() }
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
  val adsInitFailed by AdMobController.adsInitFailed.collectAsStateWithLifecycle()
  val canShowAds by AdMobController.canShowAds.collectAsStateWithLifecycle()
  var retryGeneration by remember(adUnitId) { mutableIntStateOf(0) }

  BoxWithConstraints(
    modifier = modifier.fillMaxWidth(),
    contentAlignment = Alignment.Center,
  ) {
    val hasMeasurableWidth = !maxWidth.value.isFinite() || maxWidth.value >= 200f
    val finiteMaxWidthDp =
      if (maxWidth.value.isFinite() && maxWidth.value >= 200f) maxWidth.value.toInt() else 320
    val adWidthDp = finiteMaxWidthDp.coerceIn(320, 728)
    val adSize =
      remember(hostContext, adWidthDp) {
        runCatching {
          AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(hostContext, adWidthDp)
        }.getOrNull()?.takeIf { it.width > 0 && it.height > 0 } ?: AdSize.BANNER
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
          val slotState = BannerSlotState()
          var createdView: AdView? = null
          var failedDuringCreate = false
          createdView =
            createAnchoredBannerAdViewSafe(
              context = hostContext,
              adUnitId = adUnitId,
              adSize = adSize,
              autoLoad = false,
              onAdLoadedCallback = {
                if (!slotState.disposed) {
                  slotState.isLoaded = true
                  slotState.hasFailed = false
                }
              },
              onAdFailedCallback = {
                if (createdView == null) {
                  failedDuringCreate = true
                } else if (!slotState.disposed) {
                  slotState.isLoaded = false
                  slotState.hasFailed = true
                  slotState.failedAtMs = System.currentTimeMillis()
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

    DisposableEffect(lifecycleOwner, holder) {
      if (adView == null) {
        onDispose { slotState.disposed = true }
      } else {
        var loadTriggered = false
        adView.post {
          val hostDestroyed = hostActivity?.let { it.isFinishing || it.isDestroyed } == true
          if (!slotState.disposed && !loadTriggered && !hostDestroyed) {
            loadTriggered = true
            runCatching { adView.loadAd(AdRequest.Builder().build()) }
              .onFailure {
                if (!slotState.disposed) {
                  slotState.isLoaded = false
                  slotState.hasFailed = true
                  slotState.failedAtMs = System.currentTimeMillis()
                }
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
          lifecycleOwner.lifecycle.removeObserver(observer)
          runCatching { adView.adListener = object : AdListener() {} }
          runCatching { (adView.parent as? ViewGroup)?.removeView(adView) }
          runCatching { adView.pause() }
          runCatching { adView.removeAllViews() }
          runCatching { adView.destroy() }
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
                  val targetWidthPx = adWidthDp.dp.roundToPx().coerceAtMost(constraints.maxWidth)
                  val targetHeightPx = adHeightDp.roundToPx()
                  val verticalPadPx = 2.dp.roundToPx()
                  val placeable =
                    measurable.measure(
                      constraints.copy(
                        minWidth = targetWidthPx,
                        maxWidth = targetWidthPx,
                        minHeight = targetHeightPx,
                        maxHeight = targetHeightPx,
                      )
                    )
                  val visibleHeight =
                    if (showExpandedBanner) placeable.height + (verticalPadPx * 2) else 0
                  layout(constraints.maxWidth, visibleHeight) {
                    val x = ((constraints.maxWidth - placeable.width) / 2).coerceAtLeast(0)
                    placeable.placeRelative(x, if (showExpandedBanner) verticalPadPx else 0)
                  }
                },
          ) {
            key(adView) {
              AndroidView(
                factory = {
                  runCatching { (adView.parent as? ViewGroup)?.removeView(adView) }
                  adView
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
