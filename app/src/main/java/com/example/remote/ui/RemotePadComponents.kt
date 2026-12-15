package com.example.remote.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.example.proto.remote.RemoteKeyCode
import com.example.remote.data.TvAppShortcut
import com.example.remote.data.TvAppShortcuts
import com.example.remote.feedback.FeedbackCue
import com.example.remote.protocol.TvVolumeState
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val HOLD_ACTIVATION_THRESHOLD_MS = 210L

@Composable
fun Modifier.holdableRemoteGesture(
  interactionSource: MutableInteractionSource,
  contentDescription: String,
  onClick: () -> Unit,
  onHoldStart: (() -> Unit)? = null,
  onHoldEnd: (() -> Unit)? = null,
): Modifier {
  if (onHoldStart == null || onHoldEnd == null) {
    return this.clickable(
      interactionSource = interactionSource,
      indication = androidx.compose.material3.ripple(color = MaterialTheme.colorScheme.primary),
      onClickLabel = contentDescription,
      onClick = onClick,
    )
  }

  val currentOnClick by rememberUpdatedState(onClick)
  val currentOnHoldStart by rememberUpdatedState(onHoldStart)
  val currentOnHoldEnd by rememberUpdatedState(onHoldEnd)
  var activeHold by remember { mutableStateOf(false) }

  DisposableEffect(Unit) {
    onDispose {
      if (activeHold) {
        activeHold = false
        currentOnHoldEnd()
      }
    }
  }

  return this
    .indication(
      interactionSource = interactionSource,
      indication = androidx.compose.material3.ripple(color = MaterialTheme.colorScheme.primary),
    )
    .semantics {
      onClick(label = contentDescription) {
        currentOnClick()
        true
      }
    }
    .pointerInput(interactionSource) {
      awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val press = PressInteraction.Press(down.position)
        interactionSource.tryEmit(press)

        var upBeforeThreshold: PointerInputChange? = null
        var cancelledBeforeThreshold = false
        val timedOut =
          withTimeoutOrNull(HOLD_ACTIVATION_THRESHOLD_MS) {
            val result = waitForUpOrCancellation()
            if (result == null) {
              cancelledBeforeThreshold = true
            } else {
              upBeforeThreshold = result
            }
            false
          } ?: true

        if (!timedOut) {
          if (upBeforeThreshold != null) {
            upBeforeThreshold?.consume()
            interactionSource.tryEmit(PressInteraction.Release(press))
            currentOnClick()
          } else if (cancelledBeforeThreshold) {
            interactionSource.tryEmit(PressInteraction.Cancel(press))
          }
          return@awaitEachGesture
        }

        // Held past threshold: emit START_LONG and keep key pressed until release/cancel
        activeHold = true
        currentOnHoldStart()
        val releaseEvent = waitForUpOrCancellation()
        if (releaseEvent != null) {
          releaseEvent.consume()
          interactionSource.tryEmit(PressInteraction.Release(press))
        } else {
          interactionSource.tryEmit(PressInteraction.Cancel(press))
        }
        if (activeHold) {
          activeHold = false
          currentOnHoldEnd()
        }
      }
    }
}

@Composable
fun TactileKeyButton(
  onClick: () -> Unit,
  contentDescription: String,
  modifier: Modifier = Modifier,
  onHoldStart: (() -> Unit)? = null,
  onHoldEnd: (() -> Unit)? = null,
  shape: Shape = RoundedCornerShape(16.dp),
  containerColor: Color = MaterialTheme.colorScheme.surfaceVariant,
  borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
  content: @Composable () -> Unit,
) {
  val interactionSource = remember { MutableInteractionSource() }
  val isPressed by interactionSource.collectIsPressedAsState()
  val scale by
    animateFloatAsState(
      targetValue = if (isPressed) 0.93f else 1f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "key_scale",
    )
  val animatedBorder by
    animateColorAsState(
      targetValue = if (isPressed) MaterialTheme.colorScheme.primary else borderColor,
      label = "key_border",
    )

  val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val sheenBrush =
    remember(containerColor, isDarkSurface) {
      if (containerColor == Color.Transparent) {
        Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
      } else if (isDarkSurface) {
        Brush.verticalGradient(
          listOf(Color.White.copy(alpha = 0.06f), Color.Transparent, Color.Black.copy(alpha = 0.14f))
        )
      } else {
        Brush.verticalGradient(
          listOf(Color.White.copy(alpha = 0.55f), Color.Transparent, Color.Black.copy(alpha = 0.04f))
        )
      }
    }

  Surface(
    color = containerColor,
    shape = shape,
    border = BorderStroke(1.dp, animatedBorder),
    modifier =
      modifier
        .scale(scale)
        .clip(shape)
        .holdableRemoteGesture(
          interactionSource = interactionSource,
          contentDescription = contentDescription,
          onClick = onClick,
          onHoldStart = onHoldStart,
          onHoldEnd = onHoldEnd,
        ),
  ) {
    Box(
      modifier = Modifier.background(sheenBrush),
      contentAlignment = Alignment.Center,
    ) {
      content()
    }
  }
}

@Composable
fun ClassicDPadPod(
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  targetSize: Dp = Dp.Unspecified,
) {
  val podSize =
    if (targetSize.isSpecified) targetSize.coerceIn(140.dp, 310.dp)
    else if (compact) 212.dp else 248.dp
  val ringSize = podSize * 0.94f
  val padInset = (podSize * 0.032f).coerceIn(2.dp, 10.dp)
  val centerGap = if (podSize < 176.dp) 4.dp else 6.dp
  val centerSize = (podSize * 0.30f).coerceIn(48.dp, 88.dp)
  val armBreadth = ((podSize - centerSize) / 2f - padInset - centerGap).coerceAtLeast(40.dp)
  val armLength = centerSize
  val arrowSize = (armBreadth * 0.46f).coerceIn(20.dp, 36.dp)

  val glowColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)
  val spokeColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
  val innerRingColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)

  Box(
    modifier =
      modifier
        .size(podSize)
        .drawBehind {
          drawCircle(
            brush =
              Brush.radialGradient(
                colors = listOf(glowColor, Color.Transparent),
                center = center,
                radius = size.minDimension * 0.56f,
              )
          )
        },
    contentAlignment = Alignment.Center,
  ) {
    // Outer precision chassis ring with engraved 45° quadrant spokes
    Surface(
      shape = CircleShape,
      color = MaterialTheme.colorScheme.surface,
      border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.outline),
      tonalElevation = 6.dp,
      modifier = Modifier.size(ringSize),
    ) {
      Canvas(modifier = Modifier.fillMaxSize()) {
        val outerR = size.minDimension * 0.47f
        val innerR = ((centerSize / 2f) + 2.dp).toPx().coerceAtMost(outerR * 0.72f)
        val angles = listOf(45.0, 135.0, 225.0, 315.0)
        angles.forEach { deg ->
          val rad = Math.toRadians(deg)
          val start =
            Offset(
              center.x + (innerR * cos(rad)).toFloat(),
              center.y + (innerR * sin(rad)).toFloat(),
            )
          val end =
            Offset(
              center.x + (outerR * cos(rad)).toFloat(),
              center.y + (outerR * sin(rad)).toFloat(),
            )
          drawLine(
            color = spokeColor,
            start = start,
            end = end,
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round,
          )
        }
        drawCircle(
          color = innerRingColor,
          radius = innerR,
          style = Stroke(width = 1.2.dp.toPx()),
        )
      }
    }

    // Up
    TactileKeyButton(
      onClick = { onKey(RemoteKeyCode.KEYCODE_DPAD_UP, FeedbackCue.NAV_TICK) },
      onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_DPAD_UP, FeedbackCue.NAV_TICK) },
      onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_UP) },
      contentDescription = "D-Pad Up",
      shape = RoundedCornerShape(24.dp),
      containerColor = Color.Transparent,
      borderColor = Color.Transparent,
      modifier = Modifier.align(Alignment.TopCenter).padding(top = padInset).size(armLength, armBreadth).testTag("dpad_up"),
    ) {
      Icon(
        imageVector = Icons.Rounded.KeyboardArrowUp,
        contentDescription = "Up",
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(arrowSize),
      )
    }

    // Down
    TactileKeyButton(
      onClick = { onKey(RemoteKeyCode.KEYCODE_DPAD_DOWN, FeedbackCue.NAV_TICK) },
      onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_DPAD_DOWN, FeedbackCue.NAV_TICK) },
      onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_DOWN) },
      contentDescription = "D-Pad Down",
      shape = RoundedCornerShape(24.dp),
      containerColor = Color.Transparent,
      borderColor = Color.Transparent,
      modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = padInset).size(armLength, armBreadth).testTag("dpad_down"),
    ) {
      Icon(
        imageVector = Icons.Rounded.KeyboardArrowDown,
        contentDescription = "Down",
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(arrowSize),
      )
    }

    // Left
    TactileKeyButton(
      onClick = { onKey(RemoteKeyCode.KEYCODE_DPAD_LEFT, FeedbackCue.NAV_TICK) },
      onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_DPAD_LEFT, FeedbackCue.NAV_TICK) },
      onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_LEFT) },
      contentDescription = "D-Pad Left",
      shape = RoundedCornerShape(24.dp),
      containerColor = Color.Transparent,
      borderColor = Color.Transparent,
      modifier = Modifier.align(Alignment.CenterStart).padding(start = padInset).size(armBreadth, armLength).testTag("dpad_left"),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
        contentDescription = "Left",
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(arrowSize),
      )
    }

    // Right
    TactileKeyButton(
      onClick = { onKey(RemoteKeyCode.KEYCODE_DPAD_RIGHT, FeedbackCue.NAV_TICK) },
      onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_DPAD_RIGHT, FeedbackCue.NAV_TICK) },
      onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_RIGHT) },
      contentDescription = "D-Pad Right",
      shape = RoundedCornerShape(24.dp),
      containerColor = Color.Transparent,
      borderColor = Color.Transparent,
      modifier = Modifier.align(Alignment.CenterEnd).padding(end = padInset).size(armBreadth, armLength).testTag("dpad_right"),
    ) {
      Icon(
        imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
        contentDescription = "Right",
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(arrowSize),
      )
    }

    // Center OK Button
    TactileKeyButton(
      onClick = { onKey(RemoteKeyCode.KEYCODE_DPAD_CENTER, FeedbackCue.CONFIRM_CHIME) },
      onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_DPAD_CENTER, FeedbackCue.CONFIRM_CHIME) },
      onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_CENTER) },
      contentDescription = "Select OK",
      shape = CircleShape,
      containerColor = MaterialTheme.colorScheme.primaryContainer,
      borderColor = MaterialTheme.colorScheme.primary,
      modifier = Modifier.size(centerSize).testTag("dpad_center"),
    ) {
      Text(
        text = "OK",
        style = if (podSize < 176.dp) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        softWrap = false,
      )
    }
  }
}

@Composable
fun TouchpadSurfacePod(
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  targetHeight: Dp = Dp.Unspecified,
) {
  val thresholdPx = with(LocalDensity.current) { 42.dp.toPx() }
  val currentOnKey by rememberUpdatedState(onKey)
  val currentOnKeyHoldStart by rememberUpdatedState(onKeyHoldStart)
  val currentOnKeyHoldEnd by rememberUpdatedState(onKeyHoldEnd)

  var lastGestureLabel by remember { mutableStateOf("Tap OK • Hold Menu • 2x Back • Swipe") }
  var isFingerDown by remember { mutableStateOf(false) }
  var isHoldingOk by remember { mutableStateOf(false) }
  var activeFingerOffset by remember { mutableStateOf<Offset?>(null) }
  var lastFingerOffset by remember { mutableStateOf<Offset?>(null) }
  var activeHold by remember { mutableStateOf(false) }
  val primaryCyan = MaterialTheme.colorScheme.primary
  val padHeight =
    if (targetHeight.isSpecified) targetHeight.coerceIn(140.dp, 310.dp)
    else if (compact) 212.dp else 248.dp

  DisposableEffect(Unit) {
    onDispose {
      if (activeHold) {
        activeHold = false
        isHoldingOk = false
        currentOnKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_CENTER)
      }
    }
  }

  val haloStrength by
    animateFloatAsState(
      targetValue = if (isFingerDown) 1f else 0f,
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "touchpad_halo_strength",
    )
  val borderColor by
    animateColorAsState(
      targetValue =
        when {
          isHoldingOk -> primaryCyan
          isFingerDown -> primaryCyan.copy(alpha = 0.85f)
          else -> primaryCyan.copy(alpha = 0.42f)
        },
      animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
      label = "touchpad_border_color",
    )

  Surface(
    shape = RoundedCornerShape(28.dp),
    color = MaterialTheme.colorScheme.surface,
    border = BorderStroke(if (isHoldingOk) 2.dp else 1.5.dp, borderColor),
    modifier =
      modifier
        .fillMaxWidth()
        .height(padHeight)
        .testTag("touchpad_surface")
        .semantics {
          onClick(label = "Select OK") {
            lastGestureLabel = "OK Selected"
            currentOnKey(RemoteKeyCode.KEYCODE_DPAD_CENTER, FeedbackCue.CONFIRM_CHIME)
            true
          }
        }
        .pointerInput(thresholdPx) {
          val touchSlop = viewConfiguration.touchSlop
          val holdTimeoutMs = viewConfiguration.longPressTimeoutMillis.coerceIn(260L, 420L)
          val doubleTapTimeoutMs = viewConfiguration.doubleTapTimeoutMillis.coerceIn(135L, 180L)
          awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            isFingerDown = true
            activeFingerOffset = down.position
            lastFingerOffset = down.position

            var dragAccum = Offset.Zero
            var totalDragDistance = 0f
            var didSwipe = false
            var isDragging = false
            var releasedUp = false
            var cancelled = false

            fun consumeSwipeSteps(delta: Offset) {
              dragAccum += delta
              while (abs(dragAccum.x) >= thresholdPx || abs(dragAccum.y) >= thresholdPx) {
                if (abs(dragAccum.x) >= abs(dragAccum.y) && abs(dragAccum.x) >= thresholdPx) {
                  if (dragAccum.x > 0f) {
                    lastGestureLabel = "Swipe →"
                    currentOnKey(RemoteKeyCode.KEYCODE_DPAD_RIGHT, FeedbackCue.NAV_TICK)
                    dragAccum = dragAccum.copy(x = dragAccum.x - thresholdPx, y = 0f)
                  } else {
                    lastGestureLabel = "Swipe ←"
                    currentOnKey(RemoteKeyCode.KEYCODE_DPAD_LEFT, FeedbackCue.NAV_TICK)
                    dragAccum = dragAccum.copy(x = dragAccum.x + thresholdPx, y = 0f)
                  }
                  didSwipe = true
                } else if (abs(dragAccum.y) >= thresholdPx) {
                  if (dragAccum.y > 0f) {
                    lastGestureLabel = "Swipe ↓"
                    currentOnKey(RemoteKeyCode.KEYCODE_DPAD_DOWN, FeedbackCue.NAV_TICK)
                    dragAccum = dragAccum.copy(x = 0f, y = dragAccum.y - thresholdPx)
                  } else {
                    lastGestureLabel = "Swipe ↑"
                    currentOnKey(RemoteKeyCode.KEYCODE_DPAD_UP, FeedbackCue.NAV_TICK)
                    dragAccum = dragAccum.copy(x = 0f, y = dragAccum.y + thresholdPx)
                  }
                  didSwipe = true
                } else {
                  break
                }
              }
            }

            try {
              val holdWindowCompleted =
                withTimeoutOrNull(holdTimeoutMs) {
                  while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                    if (change == null) {
                      cancelled = true
                      return@withTimeoutOrNull false
                    }
                    if (!change.pressed) {
                      releasedUp = true
                      return@withTimeoutOrNull false
                    }
                    val delta = change.position - change.previousPosition
                    activeFingerOffset = change.position
                    lastFingerOffset = change.position
                    totalDragDistance += delta.getDistance()
                    if (totalDragDistance > touchSlop) {
                      isDragging = true
                      change.consume()
                      consumeSwipeSteps(delta)
                      return@withTimeoutOrNull false
                    }
                  }
                  @Suppress("UNREACHABLE_CODE")
                  false
                } ?: true

              if (isDragging) {
                while (true) {
                  val event = awaitPointerEvent()
                  val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                  if (change == null || !change.pressed) break
                  val delta = change.position - change.previousPosition
                  activeFingerOffset = change.position
                  lastFingerOffset = change.position
                  change.consume()
                  consumeSwipeSteps(delta)
                }
              } else if (holdWindowCompleted && !releasedUp && !cancelled) {
                activeHold = true
                isHoldingOk = true
                lastGestureLabel = "Holding OK…"
                currentOnKeyHoldStart(RemoteKeyCode.KEYCODE_DPAD_CENTER, FeedbackCue.CONFIRM_CHIME)
                while (true) {
                  val event = awaitPointerEvent()
                  val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes.firstOrNull()
                  if (change == null || !change.pressed) break
                  activeFingerOffset = change.position
                  lastFingerOffset = change.position
                  change.consume()
                }
                if (activeHold) {
                  activeHold = false
                  isHoldingOk = false
                  lastGestureLabel = "OK Released"
                  currentOnKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_CENTER)
                }
              } else if (releasedUp && !didSwipe && !cancelled) {
                isFingerDown = false
                activeFingerOffset = null
                val secondDown =
                  withTimeoutOrNull(doubleTapTimeoutMs) {
                    awaitFirstDown(requireUnconsumed = false)
                  }
                if (secondDown != null) {
                  isFingerDown = true
                  activeFingerOffset = secondDown.position
                  lastFingerOffset = secondDown.position
                  val secondUp = waitForUpOrCancellation()
                  if (secondUp != null) {
                    secondUp.consume()
                    lastGestureLabel = "Back"
                    currentOnKey(RemoteKeyCode.KEYCODE_BACK, FeedbackCue.BACK_HOME)
                  }
                } else {
                  lastGestureLabel = "OK Selected"
                  currentOnKey(RemoteKeyCode.KEYCODE_DPAD_CENTER, FeedbackCue.CONFIRM_CHIME)
                }
              }
            } finally {
              isFingerDown = false
              activeFingerOffset = null
              if (activeHold) {
                activeHold = false
                isHoldingOk = false
                currentOnKeyHoldEnd(RemoteKeyCode.KEYCODE_DPAD_CENTER)
              }
            }
          }
        },
  ) {
    Box(
      modifier =
        Modifier
          .fillMaxSize()
          .drawBehind {
            drawCircle(
              brush =
                Brush.radialGradient(
                  colors = listOf(primaryCyan.copy(alpha = 0.14f), Color.Transparent),
                  center = center,
                  radius = size.maxDimension * 0.55f,
                )
            )
            val touchCenter = activeFingerOffset ?: lastFingerOffset
            if (touchCenter != null && haloStrength > 0.01f) {
              drawCircle(
                brush =
                  Brush.radialGradient(
                    colors =
                      listOf(
                        primaryCyan.copy(alpha = (if (isHoldingOk) 0.36f else 0.28f) * haloStrength),
                        primaryCyan.copy(alpha = 0.08f * haloStrength),
                        Color.Transparent,
                      ),
                    center = touchCenter,
                    radius = size.minDimension * (0.34f + 0.14f * haloStrength),
                  ),
                center = touchCenter,
                radius = size.minDimension * (0.34f + 0.14f * haloStrength),
              )
            }
          },
      contentAlignment = Alignment.Center,
    ) {
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.TouchApp,
          contentDescription = "Touchpad",
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(34.dp).scale(1f + 0.08f * haloStrength),
        )
        Text(
          text = lastGestureLabel,
          style = MaterialTheme.typography.titleSmall,
          color =
            if (isFingerDown) MaterialTheme.colorScheme.onSurface
            else MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.padding(horizontal = 16.dp).testTag("touchpad_gesture_label"),
        )
      }
    }
  }
}

@Composable
fun SwipeableInputPadPager(
  inputMode: RemoteInputMode,
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  onOpenInputSources: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  pagerState: PagerState = rememberPagerState(pageCount = { 2 }),
  compact: Boolean = false,
  targetPodSize: Dp = Dp.Unspecified,
) {
  val scope = rememberCoroutineScope()
  val isCompactPod = targetPodSize.isSpecified && targetPodSize < 176.dp
  val dotsTopGap = if (isCompactPod) 3.dp else 5.dp
  val allowHorizontalSwipe = inputMode != RemoteInputMode.TOUCHPAD || pagerState.currentPage != 0

  Column(
    modifier = modifier.fillMaxWidth(),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    HorizontalPager(
      state = pagerState,
      userScrollEnabled = allowHorizontalSwipe,
      modifier = Modifier.fillMaxWidth().testTag("pad_horizontal_pager"),
    ) { page ->
      Box(
        modifier = Modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
      ) {
        if (page == 0) {
          if (inputMode == RemoteInputMode.DPAD) {
            ClassicDPadPod(
              onKey = onKey,
              onKeyHoldStart = onKeyHoldStart,
              onKeyHoldEnd = onKeyHoldEnd,
              compact = compact,
              targetSize = targetPodSize,
            )
          } else {
            TouchpadSurfacePod(
              onKey = onKey,
              onKeyHoldStart = onKeyHoldStart,
              onKeyHoldEnd = onKeyHoldEnd,
              compact = compact,
              targetHeight = targetPodSize,
            )
          }
        } else {
          NumberAndTvSourcePad(
            onKey = onKey,
            onKeyHoldStart = onKeyHoldStart,
            onKeyHoldEnd = onKeyHoldEnd,
            onOpenInputSources = onOpenInputSources,
            compact = compact,
            targetHeight = targetPodSize,
          )
        }
      }
    }

    Spacer(Modifier.height(dotsTopGap))

    Row(
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier.height(16.dp).testTag("pad_pager_dots"),
    ) {
      val pageZeroSelected = pagerState.currentPage == 0
      val pageOneSelected = pagerState.currentPage == 1

      Box(
        contentAlignment = Alignment.Center,
        modifier =
          Modifier
            .clip(CircleShape)
            .clickable {
              scope.launch { pagerState.animateScrollToPage(0) }
            }
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .semantics {
              contentDescription = if (inputMode == RemoteInputMode.DPAD) "D-Pad page" else "Touchpad page"
            }
            .testTag("pad_dot_dpad"),
      ) {
        Box(
          modifier =
            Modifier
              .size(width = if (pageZeroSelected) 16.dp else 7.dp, height = 7.dp)
              .clip(CircleShape)
              .background(
                if (pageZeroSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant
              ),
        )
      }

      Box(
        contentAlignment = Alignment.Center,
        modifier =
          Modifier
            .clip(CircleShape)
            .clickable {
              scope.launch { pagerState.animateScrollToPage(1) }
            }
            .padding(horizontal = 6.dp, vertical = 3.dp)
            .semantics {
              contentDescription = "Number pad, TV AV HDMI, and Menu page"
            }
            .testTag("pad_dot_numbers"),
      ) {
        Box(
          modifier =
            Modifier
              .size(width = if (pageOneSelected) 16.dp else 7.dp, height = 7.dp)
              .clip(CircleShape)
              .background(
                if (pageOneSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant
              ),
        )
      }
    }
  }
}

@Composable
fun NumberAndTvSourcePad(
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  onOpenInputSources: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  targetHeight: Dp = Dp.Unspecified,
) {
  val podHeight =
    if (targetHeight.isSpecified) targetHeight.coerceIn(140.dp, 310.dp)
    else if (compact) 212.dp else 248.dp
  val rowGap = if (podHeight < 176.dp) 4.dp else 6.dp
  val colGap = if (podHeight < 176.dp) 6.dp else 8.dp
  val keyHeight = ((podHeight - rowGap * 3) / 4f).coerceAtLeast(32.dp)
  val gridMaxWidth = (podHeight * 1.18f).coerceIn(220.dp, 336.dp)
  val keyShape = RoundedCornerShape(if (keyHeight < 42.dp) 10.dp else 14.dp)
  val digitFontSize =
    when {
      keyHeight >= 56.dp -> 21.sp
      keyHeight >= 44.dp -> 18.sp
      else -> 15.sp
    }

  val digitRows =
    listOf(
      listOf("1" to RemoteKeyCode.KEYCODE_1, "2" to RemoteKeyCode.KEYCODE_2, "3" to RemoteKeyCode.KEYCODE_3),
      listOf("4" to RemoteKeyCode.KEYCODE_4, "5" to RemoteKeyCode.KEYCODE_5, "6" to RemoteKeyCode.KEYCODE_6),
      listOf("7" to RemoteKeyCode.KEYCODE_7, "8" to RemoteKeyCode.KEYCODE_8, "9" to RemoteKeyCode.KEYCODE_9),
    )

  Column(
    modifier =
      modifier
        .widthIn(max = gridMaxWidth)
        .fillMaxWidth()
        .height(podHeight)
        .testTag("number_tv_pad"),
    verticalArrangement = Arrangement.spacedBy(rowGap),
  ) {
    digitRows.forEach { rowDigits ->
      Row(
        modifier = Modifier.fillMaxWidth().weight(1f),
        horizontalArrangement = Arrangement.spacedBy(colGap),
      ) {
        rowDigits.forEach { (digit, keyCode) ->
          TactileKeyButton(
            onClick = { onKey(keyCode, FeedbackCue.NAV_TICK) },
            onHoldStart = { onKeyHoldStart(keyCode, FeedbackCue.NAV_TICK) },
            onHoldEnd = { onKeyHoldEnd(keyCode) },
            contentDescription = "Number $digit",
            shape = keyShape,
            modifier = Modifier.weight(1f).fillMaxSize().testTag("num_btn_$digit"),
          ) {
            Text(
              text = digit,
              fontSize = digitFontSize,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.onSurface,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
    }

    // Bottom row: TV/AV/HDMI | 0 | Menu
    Row(
      modifier = Modifier.fillMaxWidth().weight(1f),
      horizontalArrangement = Arrangement.spacedBy(colGap),
    ) {
      TactileKeyButton(
        onClick = {
          if (onOpenInputSources != null) {
            onOpenInputSources()
          } else {
            onKey(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.NAV_TICK)
          }
        },
        onHoldStart = {
          if (onOpenInputSources != null) {
            onOpenInputSources()
          } else {
            onKeyHoldStart(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.NAV_TICK)
          }
        },
        onHoldEnd = {
          if (onOpenInputSources == null) {
            onKeyHoldEnd(RemoteKeyCode.KEYCODE_TV_INPUT)
          }
        },
        contentDescription = "TV AV HDMI Input",
        shape = keyShape,
        containerColor = MaterialTheme.colorScheme.surface,
        borderColor = MaterialTheme.colorScheme.outline,
        modifier = Modifier.weight(1f).fillMaxSize().testTag("num_btn_tv_input"),
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
          modifier = Modifier.padding(horizontal = 4.dp),
        ) {
          Text(
            text = "TV / AV",
            fontSize = if (keyHeight < 42.dp) 10.sp else 11.5.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            softWrap = false,
          )
          if (keyHeight >= 40.dp) {
            Text(
              text = "HDMI",
              fontSize = 9.5.sp,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }

      TactileKeyButton(
        onClick = { onKey(RemoteKeyCode.KEYCODE_0, FeedbackCue.NAV_TICK) },
        onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_0, FeedbackCue.NAV_TICK) },
        onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_0) },
        contentDescription = "Number 0",
        shape = keyShape,
        modifier = Modifier.weight(1f).fillMaxSize().testTag("num_btn_0"),
      ) {
        Text(
          text = "0",
          fontSize = digitFontSize,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          softWrap = false,
        )
      }

      TactileKeyButton(
        onClick = { onKey(RemoteKeyCode.KEYCODE_MENU, FeedbackCue.NAV_TICK) },
        onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_MENU, FeedbackCue.NAV_TICK) },
        onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_MENU) },
        contentDescription = "Menu",
        shape = keyShape,
        containerColor = MaterialTheme.colorScheme.surface,
        borderColor = MaterialTheme.colorScheme.outline,
        modifier = Modifier.weight(1f).fillMaxSize().testTag("num_btn_menu"),
      ) {
        Text(
          text = "Menu",
          fontSize = if (keyHeight < 42.dp) 11.5.sp else 13.5.sp,
          fontWeight = FontWeight.SemiBold,
          color = MaterialTheme.colorScheme.onSurface,
          maxLines = 1,
          softWrap = false,
        )
      }
    }
  }
}

@Composable
fun PrimaryNavigationRow(
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  onOpenInputSources: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  targetButtonHeight: Dp = Dp.Unspecified,
) {
  val btnHeight =
    if (targetButtonHeight.isSpecified) targetButtonHeight.coerceIn(48.dp, 68.dp)
    else if (compact) 50.dp else 56.dp
  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val isUltraNarrow = maxWidth < 330.dp
    val rowSpacing =
      when {
        isUltraNarrow -> 6.dp
        maxWidth > 500.dp -> 14.dp
        else -> 10.dp
      }
    val iconSize =
      when {
        btnHeight >= 60.dp -> 22.dp
        isUltraNarrow -> 18.dp
        else -> 20.dp
      }
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(rowSpacing),
    ) {
      NavActionButton(
        icon = Icons.AutoMirrored.Rounded.ArrowBack,
        label = "Back",
        testTag = "btn_back",
        iconSize = iconSize,
        narrowLabel = isUltraNarrow,
        onClick = { onKey(RemoteKeyCode.KEYCODE_BACK, FeedbackCue.BACK_HOME) },
        onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_BACK, FeedbackCue.BACK_HOME) },
        onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_BACK) },
        modifier = Modifier.weight(1f).height(btnHeight),
      )
      NavActionButton(
        icon = Icons.Rounded.Home,
        label = "Home",
        testTag = "btn_home",
        iconSize = iconSize,
        narrowLabel = isUltraNarrow,
        onClick = { onKey(RemoteKeyCode.KEYCODE_HOME, FeedbackCue.BACK_HOME) },
        onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_HOME, FeedbackCue.BACK_HOME) },
        onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_HOME) },
        modifier = Modifier.weight(1f).height(btnHeight),
      )
      NavActionButton(
        icon = Icons.Rounded.Menu,
        label = "Menu",
        testTag = "btn_menu",
        iconSize = iconSize,
        narrowLabel = isUltraNarrow,
        onClick = { onKey(RemoteKeyCode.KEYCODE_MENU, FeedbackCue.NAV_TICK) },
        onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_MENU, FeedbackCue.NAV_TICK) },
        onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_MENU) },
        modifier = Modifier.weight(1f).height(btnHeight),
      )
      TactileKeyButton(
        onClick = {
          if (onOpenInputSources != null) {
            onOpenInputSources()
          } else {
            onKey(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.NAV_TICK)
          }
        },
        onHoldStart = {
          if (onOpenInputSources != null) {
            onOpenInputSources()
          } else {
            onKeyHoldStart(RemoteKeyCode.KEYCODE_TV_INPUT, FeedbackCue.NAV_TICK)
          }
        },
        onHoldEnd = {
          if (onOpenInputSources == null) {
            onKeyHoldEnd(RemoteKeyCode.KEYCODE_TV_INPUT)
          }
        },
        contentDescription = "Input",
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.weight(1f).height(btnHeight).testTag("btn_input"),
      ) {
        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.Center,
          modifier = Modifier.padding(horizontal = 4.dp),
        ) {
          TvInputSourceGlyph(
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(iconSize),
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text = "Input",
            style = if (isUltraNarrow) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }
  }
}

@Composable
private fun NavActionButton(
  icon: ImageVector,
  label: String,
  testTag: String,
  iconSize: Dp = 20.dp,
  narrowLabel: Boolean = false,
  onClick: () -> Unit,
  onHoldStart: (() -> Unit)? = null,
  onHoldEnd: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  TactileKeyButton(
    onClick = onClick,
    onHoldStart = onHoldStart,
    onHoldEnd = onHoldEnd,
    contentDescription = label,
    shape = RoundedCornerShape(16.dp),
    modifier = modifier.testTag(testTag),
  ) {
    Column(
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.Center,
      modifier = Modifier.padding(horizontal = 4.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = label,
        tint = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(iconSize),
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = label,
        style = if (narrowLabel) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
  }
}

@Composable
fun VolumeAndChannelPod(
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  isListening: Boolean = false,
  volumeState: TvVolumeState = TvVolumeState(),
  onOpenVoiceInput: () -> Unit = {},
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  targetConsoleHeight: Dp = Dp.Unspecified,
) {
  val consoleHeight =
    if (targetConsoleHeight.isSpecified) targetConsoleHeight.coerceIn(146.dp, 204.dp)
    else if (compact) 154.dp else 166.dp
  val centerGap = if (consoleHeight <= 152.dp) 6.dp else 8.dp
  val centerButtonHeight = ((consoleHeight - centerGap) / 2f).coerceIn(48.dp, 88.dp)
  val volDownInteraction = remember { MutableInteractionSource() }
  val volUpInteraction = remember { MutableInteractionSource() }
  val chDownInteraction = remember { MutableInteractionSource() }
  val chUpInteraction = remember { MutableInteractionSource() }
  val isDarkSurface = MaterialTheme.colorScheme.surface.luminance() < 0.5f
  val rockerSheen =
    remember(isDarkSurface) {
      if (isDarkSurface) {
        Brush.verticalGradient(
          listOf(Color.White.copy(alpha = 0.05f), Color.Transparent, Color.Black.copy(alpha = 0.16f))
        )
      } else {
        Brush.verticalGradient(
          listOf(Color.White.copy(alpha = 0.6f), Color.Transparent, Color.Black.copy(alpha = 0.05f))
        )
      }
    }

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val isNarrowConsole = maxWidth < 340.dp
    val podGap =
      when {
        isNarrowConsole -> 8.dp
        maxWidth > 500.dp -> 16.dp
        else -> 12.dp
      }
    val centerWeight = if (isNarrowConsole) 1.24f else 1.08f
    val centerInnerPad = if (isNarrowConsole) 5.dp else 8.dp
    val centerInnerGap = if (isNarrowConsole) 4.dp else 6.dp
    val centerIconSize = if (isNarrowConsole) 16.dp else 19.dp

    Row(
      modifier = Modifier.fillMaxWidth().height(consoleHeight),
      horizontalArrangement = Arrangement.spacedBy(podGap),
      verticalAlignment = Alignment.CenterVertically,
    ) {
    // Left Sculpted Vertical Volume Rocker
    Surface(
      color = MaterialTheme.colorScheme.surfaceVariant,
      shape = RoundedCornerShape(28.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier = Modifier.weight(1f).fillMaxSize(),
    ) {
      Column(
        modifier = Modifier.fillMaxSize().background(rockerSheen),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
              .holdableRemoteGesture(
                interactionSource = volUpInteraction,
                contentDescription = "Volume Up",
                onClick = { onKey(RemoteKeyCode.KEYCODE_VOLUME_UP, FeedbackCue.VOLUME_STEP) },
                onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_VOLUME_UP, FeedbackCue.VOLUME_STEP) },
                onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_VOLUME_UP) },
              )
              .testTag("btn_vol_up"),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Add,
            contentDescription = "Volume Up",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp),
          )
        }

        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(3.dp),
          modifier =
            Modifier
              .padding(vertical = 2.dp)
              .semantics(mergeDescendants = true) {
                contentDescription =
                  when {
                    volumeState.isMuted -> "TV Volume Muted"
                    volumeState.isAvailable -> "TV Volume ${volumeState.level} of ${volumeState.max}"
                    else -> "TV Volume"
                  }
              }
              .testTag("volume_telemetry_label"),
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector =
                if (volumeState.isMuted) Icons.AutoMirrored.Rounded.VolumeOff
                else Icons.AutoMirrored.Rounded.VolumeUp,
              contentDescription = null,
              tint =
                if (volumeState.isMuted) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(14.dp),
            )
            val volLabel =
              when {
                volumeState.isMuted -> "MUTED"
                volumeState.isAvailable -> "VOL ${volumeState.level}"
                else -> "VOL"
              }
            Text(
              text = volLabel,
              style = MaterialTheme.typography.labelSmall,
              fontWeight = FontWeight.Bold,
              color =
                if (volumeState.isMuted) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant,
              maxLines = 1,
              softWrap = false,
            )
          }
          if (volumeState.isAvailable && volumeState.max > 0) {
            val fraction =
              if (volumeState.isMuted) 0f
              else (volumeState.level.toFloat() / volumeState.max.toFloat()).coerceIn(0f, 1f)
            Box(
              modifier =
                Modifier
                  .size(width = 44.dp, height = 3.dp)
                  .clip(RoundedCornerShape(2.dp))
                  .background(MaterialTheme.colorScheme.outlineVariant),
            ) {
              Box(
                modifier =
                  Modifier
                    .fillMaxWidth(fraction)
                    .height(3.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(
                      if (volumeState.isMuted) MaterialTheme.colorScheme.error
                      else MaterialTheme.colorScheme.primary
                    ),
              )
            }
          }
        }

        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
              .holdableRemoteGesture(
                interactionSource = volDownInteraction,
                contentDescription = "Volume Down",
                onClick = { onKey(RemoteKeyCode.KEYCODE_VOLUME_DOWN, FeedbackCue.VOLUME_STEP) },
                onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_VOLUME_DOWN, FeedbackCue.VOLUME_STEP) },
                onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_VOLUME_DOWN) },
              )
              .testTag("btn_vol_down"),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.Remove,
            contentDescription = "Volume Down",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(26.dp),
          )
        }
      }
    }

    // Center Quick-Action Stack: Voice Mic • Mute
    Column(
      modifier = Modifier.weight(centerWeight).fillMaxSize(),
      verticalArrangement = Arrangement.SpaceBetween,
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      TactileKeyButton(
        onClick = onOpenVoiceInput,
        contentDescription = "Voice Command",
        shape = RoundedCornerShape(18.dp),
        containerColor =
          if (isListening) MaterialTheme.colorScheme.primary
          else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
        borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.7f),
        modifier = Modifier.fillMaxWidth().height(centerButtonHeight).testTag("btn_voice_mic"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(centerInnerGap),
          modifier = Modifier.padding(horizontal = centerInnerPad),
        ) {
          Icon(
            imageVector = Icons.Rounded.Mic,
            contentDescription = "Voice Command Microphone",
            tint =
              if (isListening) MaterialTheme.colorScheme.onPrimary
              else MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(centerIconSize),
          )
          Text(
            text = if (isListening) "Listening" else "Voice",
            style = if (isNarrowConsole) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color =
              if (isListening) MaterialTheme.colorScheme.onPrimary
              else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }

      TactileKeyButton(
        onClick = { onKey(RemoteKeyCode.KEYCODE_VOLUME_MUTE, FeedbackCue.VOLUME_STEP) },
        contentDescription = "Mute",
        shape = RoundedCornerShape(18.dp),
        containerColor =
          if (volumeState.isMuted) MaterialTheme.colorScheme.errorContainer
          else MaterialTheme.colorScheme.surface,
        borderColor =
          if (volumeState.isMuted) MaterialTheme.colorScheme.error
          else MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.fillMaxWidth().height(centerButtonHeight).testTag("btn_mute"),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(centerInnerGap),
          modifier = Modifier.padding(horizontal = centerInnerPad),
        ) {
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
            contentDescription = "Mute",
            tint =
              if (volumeState.isMuted) MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(centerIconSize),
          )
          Text(
            text = if (volumeState.isMuted) "Unmute" else "Mute",
            style = if (isNarrowConsole) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
            fontWeight = if (volumeState.isMuted) FontWeight.Bold else FontWeight.Medium,
            color =
              if (volumeState.isMuted) MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
    }

    // Right Sculpted Vertical Channel Rocker
    Surface(
      color = MaterialTheme.colorScheme.surfaceVariant,
      shape = RoundedCornerShape(28.dp),
      border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
      modifier = Modifier.weight(1f).fillMaxSize(),
    ) {
      Column(
        modifier = Modifier.fillMaxSize().background(rockerSheen),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
              .holdableRemoteGesture(
                interactionSource = chUpInteraction,
                contentDescription = "Channel Up",
                onClick = { onKey(RemoteKeyCode.KEYCODE_CHANNEL_UP, FeedbackCue.NAV_TICK) },
                onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_CHANNEL_UP, FeedbackCue.NAV_TICK) },
                onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_CHANNEL_UP) },
              )
              .testTag("btn_ch_up"),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.KeyboardArrowUp,
            contentDescription = "Channel Up",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp),
          )
        }

        Text(
          text = "CH",
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          softWrap = false,
          modifier = Modifier.padding(vertical = 2.dp),
        )

        Box(
          modifier =
            Modifier
              .weight(1f)
              .fillMaxWidth()
              .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
              .holdableRemoteGesture(
                interactionSource = chDownInteraction,
                contentDescription = "Channel Down",
                onClick = { onKey(RemoteKeyCode.KEYCODE_CHANNEL_DOWN, FeedbackCue.NAV_TICK) },
                onHoldStart = { onKeyHoldStart(RemoteKeyCode.KEYCODE_CHANNEL_DOWN, FeedbackCue.NAV_TICK) },
                onHoldEnd = { onKeyHoldEnd(RemoteKeyCode.KEYCODE_CHANNEL_DOWN) },
              )
              .testTag("btn_ch_down"),
          contentAlignment = Alignment.Center,
        ) {
          Icon(
            imageVector = Icons.Rounded.KeyboardArrowDown,
            contentDescription = "Channel Down",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(28.dp),
          )
        }
      }
    }
    }
  }
}

@Composable
fun MediaTransportBar(
  onKey: (RemoteKeyCode, FeedbackCue) -> Unit,
  onKeyHoldStart: (RemoteKeyCode, FeedbackCue) -> Unit = { _, _ -> },
  onKeyHoldEnd: (RemoteKeyCode) -> Unit = {},
  modifier: Modifier = Modifier,
  compact: Boolean = false,
  targetBarHeight: Dp = Dp.Unspecified,
) {
  val barHeight =
    if (targetBarHeight.isSpecified) targetBarHeight.coerceIn(48.dp, 64.dp)
    else if (compact) 48.dp else 52.dp
  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val isUltraNarrow = maxWidth < 330.dp
    val mediaGap =
      when {
        isUltraNarrow -> 4.dp
        maxWidth < 370.dp -> 6.dp
        maxWidth > 500.dp -> 12.dp
        else -> 8.dp
      }
    val iconSize = if (isUltraNarrow) 20.dp else if (barHeight >= 58.dp) 26.dp else 24.dp
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(mediaGap),
    ) {
      val buttons =
        listOf(
          Triple(Icons.Rounded.SkipPrevious, "Previous", RemoteKeyCode.KEYCODE_MEDIA_PREVIOUS),
          Triple(Icons.Rounded.FastRewind, "Rewind", RemoteKeyCode.KEYCODE_MEDIA_REWIND),
          Triple(null, "Play Pause", RemoteKeyCode.KEYCODE_MEDIA_PLAY_PAUSE),
          Triple(Icons.Rounded.FastForward, "Fast Forward", RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD),
          Triple(Icons.Rounded.SkipNext, "Next", RemoteKeyCode.KEYCODE_MEDIA_NEXT),
        )

      buttons.forEachIndexed { index, (icon, label, keyCode) ->
        val isPlayPause = index == 2
        val cue = if (isPlayPause) FeedbackCue.CONFIRM_CHIME else FeedbackCue.NAV_TICK
        TactileKeyButton(
          onClick = { onKey(keyCode, cue) },
          onHoldStart = if (isPlayPause) null else ({ onKeyHoldStart(keyCode, cue) }),
          onHoldEnd = if (isPlayPause) null else ({ onKeyHoldEnd(keyCode) }),
          contentDescription = label,
          shape = RoundedCornerShape(16.dp),
          containerColor =
            if (isPlayPause) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surfaceVariant,
          borderColor =
            if (isPlayPause) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outlineVariant,
          modifier =
            Modifier
              .weight(if (isPlayPause) 1.24f else 1f)
              .height(barHeight)
              .testTag("media_${keyCode.name.lowercase()}"),
        ) {
          if (icon == null) {
            PlayPauseGlyph(
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(iconSize),
            )
          } else {
            Icon(
              imageVector = icon,
              contentDescription = label,
              tint = MaterialTheme.colorScheme.onSurface,
              modifier = Modifier.size(iconSize),
            )
          }
        }
      }
    }
  }
}

@Composable
fun StreamingShortcutsGrid(
  onLaunchShortcut: (TvAppShortcut) -> Unit,
  modifier: Modifier = Modifier,
  shortcuts: List<TvAppShortcut> = TvAppShortcuts.all,
  columns: Int = 3,
  compact: Boolean = false,
  verifiedOnTvIds: Set<String> = emptySet(),
  onOpenCustomize: (() -> Unit)? = null,
  onAddOttApp: (() -> Unit)? = null,
) {
  val safeColumns = columns.coerceIn(2, 4)

  BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
    val gridWidth = maxWidth
    val widthSuggestedCols = (gridWidth / 122.dp).toInt().coerceIn(2, 5)
    val effectiveColumns =
      when {
        gridWidth < 310.dp -> minOf(safeColumns, 2)
        gridWidth < 360.dp -> minOf(safeColumns, 3)
        gridWidth >= 540.dp && shortcuts.size > safeColumns ->
          maxOf(safeColumns, minOf(widthSuggestedCols, shortcuts.size))
        else -> safeColumns
      }
    val rowGap = if (gridWidth < 340.dp) 8.dp else 10.dp
    val tileHeight =
      when {
        compact -> 74.dp
        gridWidth >= 540.dp -> 94.dp
        else -> 88.dp
      }
    val logoSize = if (compact || gridWidth < 330.dp) 36.dp else 42.dp

    Column(
      modifier = Modifier.fillMaxWidth(),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column {
        Text(
          text = "QUICK-LAUNCH STREAMING",
          style = MaterialTheme.typography.labelMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (verifiedOnTvIds.isNotEmpty()) {
          Text(
            text = "${verifiedOnTvIds.size} synced on your TV",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary,
          )
        }
      }
      if (onAddOttApp != null) {
        Surface(
          color = MaterialTheme.colorScheme.primaryContainer,
          shape = RoundedCornerShape(999.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)),
          modifier =
            Modifier
              .defaultMinSize(minHeight = 48.dp)
              .clip(RoundedCornerShape(999.dp))
              .clickable(onClick = onAddOttApp)
              .testTag("remote_add_ott_button"),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Add,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(16.dp),
            )
            Text(
              text = "Add App",
              style = MaterialTheme.typography.labelMedium,
              fontWeight = FontWeight.SemiBold,
              color = MaterialTheme.colorScheme.primary,
              maxLines = 1,
              softWrap = false,
            )
          }
        }
      }
    }

      if (shortcuts.isEmpty()) {
        Surface(
          color = MaterialTheme.colorScheme.surface,
          shape = RoundedCornerShape(16.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(16.dp))
              .then(if (onOpenCustomize != null) Modifier.clickable(onClick = onOpenCustomize) else Modifier)
              .testTag("shortcuts_empty_card"),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
          ) {
            Text(
              text = "No streaming apps selected",
              style = MaterialTheme.typography.titleSmall,
              color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
              text =
                when {
                  onAddOttApp != null ->
                    "Tap Add App to add streaming shortcuts, or enable apps in Customize UI."
                  else ->
                    "Enable OTT apps in Customize UI."
                },
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
        }
      } else {
        val rows = remember(shortcuts, effectiveColumns) { shortcuts.chunked(effectiveColumns) }
        rows.forEach { rowItems ->
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(rowGap),
          ) {
            rowItems.forEach { shortcut ->
              TactileKeyButton(
                onClick = { onLaunchShortcut(shortcut) },
                contentDescription = "Launch ${shortcut.name}",
                shape = RoundedCornerShape(18.dp),
                containerColor = MaterialTheme.colorScheme.surface,
                borderColor = shortcut.accentColor.copy(alpha = 0.35f),
                modifier = Modifier.weight(1f).height(tileHeight).testTag("shortcut_${shortcut.id}"),
              ) {
                val isVerifiedOnTv = shortcut.id in verifiedOnTvIds
                Box(
                  modifier =
                    Modifier
                      .fillMaxSize()
                      .background(
                        Brush.verticalGradient(
                          colors =
                            listOf(
                              shortcut.accentColor.copy(alpha = 0.14f),
                              Color.Transparent,
                            )
                        )
                      ),
                ) {
                  if (isVerifiedOnTv) {
                    Box(
                      modifier =
                        Modifier
                          .align(Alignment.TopEnd)
                          .padding(top = 7.dp, end = 7.dp)
                          .size(7.dp)
                          .clip(CircleShape)
                          .background(MaterialTheme.colorScheme.tertiary)
                          .testTag("verified_tv_dot_${shortcut.id}"),
                    )
                  }
                  Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                  ) {
                    OttAppIconTile(
                      shortcut = shortcut,
                      modifier = Modifier.size(logoSize),
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                      text = shortcut.name,
                      style = MaterialTheme.typography.labelMedium,
                      fontWeight = FontWeight.SemiBold,
                      color = MaterialTheme.colorScheme.onSurface,
                      maxLines = 1,
                      overflow = TextOverflow.Ellipsis,
                      textAlign = TextAlign.Center,
                    )
                  }
                }
              }
            }
            repeat(effectiveColumns - rowItems.size) {
              Spacer(modifier = Modifier.weight(1f))
            }
          }
        }
      }
    }
  }
}
