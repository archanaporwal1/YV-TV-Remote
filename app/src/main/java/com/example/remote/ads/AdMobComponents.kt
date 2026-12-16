package com.example.remote.ads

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.LoadAdError

val LocalAdMobTestPlaceholderHeight = compositionLocalOf { 0.dp }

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
  val lifecycleOwner = LocalLifecycleOwner.current
  var isAdLoaded by remember { mutableStateOf(false) }
  var hasLoadFailed by remember { mutableStateOf(false) }

  Surface(
    color = MaterialTheme.colorScheme.surface,
    modifier = modifier.fillMaxWidth().testTag("admob_banner_container"),
  ) {
    Column(
      modifier = Modifier.fillMaxWidth(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      AnimatedVisibility(
        visible = !hasLoadFailed,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
      ) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
      }

      BoxWithConstraints(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
      ) {
        val adWidthDp = maxWidth.value.toInt().coerceIn(320, 728)
        val adSize =
          remember(context, adWidthDp) {
            AdSize.getCurrentOrientationAnchoredAdaptiveBannerAdSize(context, adWidthDp)
          }
        val reservedBannerHeight =
          if (hasLoadFailed) 0.dp else adSize.height.coerceAtLeast(50).dp

        val adView =
          remember(adUnitId, adWidthDp) {
            AdView(context).apply {
              this.adUnitId = adUnitId
              setAdSize(adSize)
              adListener =
                object : AdListener() {
                  override fun onAdLoaded() {
                    isAdLoaded = true
                    hasLoadFailed = false
                  }

                  override fun onAdFailedToLoad(error: LoadAdError) {
                    isAdLoaded = false
                    hasLoadFailed = true
                  }
                }
              loadAd(AdRequest.Builder().build())
            }
          }

        DisposableEffect(lifecycleOwner, adView) {
          val observer = LifecycleEventObserver { _, event ->
            when (event) {
              Lifecycle.Event.ON_RESUME -> runCatching { adView.resume() }
              Lifecycle.Event.ON_PAUSE -> runCatching { adView.pause() }
              else -> Unit
            }
          }
          lifecycleOwner.lifecycle.addObserver(observer)
          onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching { adView.destroy() }
          }
        }

        Box(
          modifier =
            Modifier
              .fillMaxWidth()
              .then(
                if (hasLoadFailed) {
                  Modifier.height(0.dp)
                } else {
                  Modifier.heightIn(min = reservedBannerHeight).padding(vertical = 2.dp)
                }
              ),
          contentAlignment = Alignment.Center,
        ) {
          AndroidView(
            factory = { adView },
            modifier = Modifier.fillMaxWidth(),
          )
        }
      }
    }
  }
}
