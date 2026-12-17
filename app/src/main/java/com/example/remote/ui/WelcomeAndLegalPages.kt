package com.example.remote.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.core.net.toUri
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.R
import com.example.remote.ads.AdMobAnchoredBanner
import kotlinx.coroutines.delay

enum class LegalHelpTopic(val label: String) {
  HELP("Help"),
  PRIVACY_POLICY("Privacy"),
  TERMS_OF_USE("Terms"),
}

const val SUPPORT_EMAIL_ADDRESS = "yourview.in@gmail.com"
const val BRAND_WEBSITE_HOST = "yourview.in"
private const val WELCOME_AUTO_ADVANCE_MS = 1450L

@Composable
fun WelcomeLandingScreen(
  connectionStatus: ConnectionStatus,
  isDarkTheme: Boolean,
  pauseAutoAdvance: Boolean,
  onToggleDarkLight: () -> Unit,
  onContinue: () -> Unit,
  onOpenLegalTopic: (LegalHelpTopic) -> Unit,
  modifier: Modifier = Modifier,
) {
  var entered by remember { mutableStateOf(false) }
  LaunchedEffect(Unit) {
    entered = true
  }

  LaunchedEffect(pauseAutoAdvance) {
    if (!pauseAutoAdvance) {
      delay(WELCOME_AUTO_ADVANCE_MS)
      onContinue()
    }
  }

  val logoScale by
    animateFloatAsState(
      targetValue = if (entered) 1f else 0.86f,
      animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
      label = "welcome_logo_scale",
    )
  val infiniteTransition = rememberInfiniteTransition(label = "welcome_halo")
  val haloPulse by
    infiniteTransition.animateFloat(
      initialValue = 0.94f,
      targetValue = 1.08f,
      animationSpec =
        infiniteRepeatable(
          animation = tween(1600, easing = FastOutSlowInEasing),
          repeatMode = RepeatMode.Reverse,
        ),
      label = "welcome_halo_pulse",
    )

  val statusText =
    when (connectionStatus) {
      is ConnectionStatus.Connected -> "Connected to ${connectionStatus.displayName}"
      is ConnectionStatus.Connecting -> "Connecting to ${connectionStatus.targetName}..."
      else -> "Preparing local Wi-Fi discovery & encrypted TV keys..."
    }

  BoxWithConstraints(
    modifier =
      modifier
        .fillMaxSize()
        .background(
          Brush.verticalGradient(
            colors =
              listOf(
                MaterialTheme.colorScheme.background,
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDarkTheme) 0.24f else 0.35f),
                MaterialTheme.colorScheme.background,
              )
          )
        )
        .testTag("welcome_screen"),
  ) {
    val containerMinHeight = maxHeight
    val compactHeight = containerMinHeight < 630.dp
    val horizPad = if (maxWidth < 345.dp) 16.dp else 24.dp

    Box(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
      contentAlignment = Alignment.Center,
    ) {
      Column(
        modifier =
          Modifier
            .widthIn(max = 520.dp)
            .fillMaxWidth()
            .heightIn(min = containerMinHeight)
            .padding(horizontal = horizPad, vertical = if (compactHeight) 14.dp else 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
      ) {
      // Top quick theme switch + brand badge
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Surface(
          color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
          shape = RoundedCornerShape(999.dp),
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
          ) {
            Icon(
              imageVector = Icons.Rounded.Wifi,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.primary,
              modifier = Modifier.size(15.dp),
            )
            Text(
              text = "Local Wi-Fi Remote",
              style = MaterialTheme.typography.labelMedium,
              color = MaterialTheme.colorScheme.onSurface,
            )
          }
        }

        Surface(
          color = MaterialTheme.colorScheme.surface,
          shape = CircleShape,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
          IconButton(
            onClick = onToggleDarkLight,
            modifier = Modifier.size(48.dp).testTag("welcome_theme_toggle_button"),
          ) {
            Icon(
              imageVector = if (isDarkTheme) Icons.Rounded.LightMode else Icons.Rounded.DarkMode,
              contentDescription = if (isDarkTheme) "Switch to Light Mode" else "Switch to Dark Mode",
              tint = MaterialTheme.colorScheme.primary,
            )
          }
        }
      }

      // Center Showcase
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 10.dp else 16.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Box(
          contentAlignment = Alignment.Center,
          modifier = Modifier.size(if (compactHeight) 112.dp else 136.dp),
        ) {
          Box(
            modifier =
              Modifier
                .fillMaxSize()
                .scale(haloPulse)
                .clip(CircleShape)
                .background(
                  Brush.radialGradient(
                    colors =
                      listOf(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f),
                        Color.Transparent,
                      )
                  )
                ),
          )
          Surface(
            shape = RoundedCornerShape(28.dp),
            border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
            shadowElevation = 10.dp,
            modifier =
              Modifier
                .size(if (compactHeight) 88.dp else 104.dp)
                .scale(logoScale),
          ) {
            Image(
              painter = painterResource(id = R.drawable.yv_remote_logo),
              contentDescription = "Smart TV Remote App Logo",
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxSize().testTag("welcome_logo_image"),
            )
          }
        }

        Column(
          horizontalAlignment = Alignment.CenterHorizontally,
          verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = "Smart TV Remote",
            style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
          )
          Text(
            text = "by YourView • $BRAND_WEBSITE_HOST",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.Center,
          )
          if (!compactHeight) {
            Text(
              text = "Fast, private Wi-Fi control for your Android TV & Google TV with D-Pad, touchpad, voice, and OTT shortcuts.",
              style = MaterialTheme.typography.bodyMedium,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
              textAlign = TextAlign.Center,
              modifier = Modifier.padding(top = 4.dp, start = 8.dp, end = 8.dp),
            )
          }
        }

        // Loading / initialization indicator card
        AnimatedVisibility(visible = entered, enter = fadeIn(tween(320))) {
          Surface(
            color = MaterialTheme.colorScheme.surface,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier.fillMaxWidth(),
          ) {
            Column(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
              verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
              ) {
                Icon(
                  imageVector =
                    if (connectionStatus is ConnectionStatus.Connected) Icons.Rounded.CheckCircle
                    else Icons.Rounded.Security,
                  contentDescription = null,
                  tint =
                    if (connectionStatus is ConnectionStatus.Connected) MaterialTheme.colorScheme.tertiary
                    else MaterialTheme.colorScheme.primary,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = statusText,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurface,
                  maxLines = 1,
                  overflow = TextOverflow.Ellipsis,
                )
              }
              LinearProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
                strokeCap = StrokeCap.Round,
                modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(999.dp)),
              )
            }
          }
        }
      }

      // Bottom Continue CTA & Legal Links
      Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Button(
          onClick = onContinue,
          shape = RoundedCornerShape(16.dp),
          colors =
            ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.primary,
              contentColor = MaterialTheme.colorScheme.onPrimary,
            ),
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
          modifier = Modifier.fillMaxWidth().height(52.dp).testTag("welcome_continue_button"),
        ) {
          Text(
            text = "Continue to Remote Hub",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
          )
          Spacer(Modifier.width(8.dp))
          Icon(
            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
        }

        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceEvenly,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          TextButton(
            onClick = { onOpenLegalTopic(LegalHelpTopic.HELP) },
            modifier = Modifier.height(48.dp).testTag("welcome_help_link"),
          ) {
            Text("Help", maxLines = 1, softWrap = false)
          }
          Text(
            text = "•",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alpha(0.6f),
          )
          TextButton(
            onClick = { onOpenLegalTopic(LegalHelpTopic.PRIVACY_POLICY) },
            modifier = Modifier.height(48.dp).testTag("welcome_privacy_link"),
          ) {
            Text("Privacy Policy", maxLines = 1, softWrap = false)
          }
          Text(
            text = "•",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.alpha(0.6f),
          )
          TextButton(
            onClick = { onOpenLegalTopic(LegalHelpTopic.TERMS_OF_USE) },
            modifier = Modifier.height(48.dp).testTag("welcome_terms_link"),
          ) {
            Text("Terms", maxLines = 1, softWrap = false)
          }
        }
      }
      }
    }
  }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun LegalHelpModalSheet(
  initialTopic: LegalHelpTopic,
  onDismiss: () -> Unit,
  onNotifyBanner: (String) -> Unit,
  showBannerAd: Boolean = true,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  var selectedTopic by remember(initialTopic) { mutableStateOf(initialTopic) }
  val context = LocalContext.current
  val clipboardManager = LocalClipboardManager.current
  var copiedFeedback by remember { mutableStateOf(false) }

  val openSupportMail: () -> Unit = {
    val mailUri =
      (
        "mailto:$SUPPORT_EMAIL_ADDRESS?subject=" +
          Uri.encode("Smart TV Remote Support (v${BuildConfig.VERSION_NAME})")
      ).toUri()
    val intent = Intent(Intent.ACTION_SENDTO, mailUri)
    val launched = runCatching { context.startActivity(intent) }
    if (launched.isFailure) {
      clipboardManager.setText(AnnotatedString(SUPPORT_EMAIL_ADDRESS))
      copiedFeedback = true
      onNotifyBanner("No email app found — copied $SUPPORT_EMAIL_ADDRESS")
    }
  }

  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    containerColor = MaterialTheme.colorScheme.surface,
    contentColor = MaterialTheme.colorScheme.onSurface,
  ) {
    Column(modifier = Modifier.fillMaxWidth().navigationBarsPadding()) {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f, fill = false)
            .padding(horizontal = 20.dp)
            .testTag("legal_help_sheet"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
      // Header
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text =
              when (selectedTopic) {
                LegalHelpTopic.HELP -> "Help & Support"
                LegalHelpTopic.PRIVACY_POLICY -> "Privacy Policy"
                LegalHelpTopic.TERMS_OF_USE -> "Terms of Use"
              },
            style = MaterialTheme.typography.headlineSmall,
          )
          Text(
            text = "Smart TV Remote v${BuildConfig.VERSION_NAME} • YourView ($BRAND_WEBSITE_HOST)",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        IconButton(
          onClick = onDismiss,
          modifier = Modifier.size(48.dp).testTag("legal_help_close_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Close,
            contentDescription = "Close",
          )
        }
      }

      // Topic Switcher Tabs
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        LegalHelpTopic.entries.forEach { topic ->
          val selected = selectedTopic == topic
          val icon =
            when (topic) {
              LegalHelpTopic.HELP -> Icons.AutoMirrored.Rounded.HelpOutline
              LegalHelpTopic.PRIVACY_POLICY -> Icons.Rounded.PrivacyTip
              LegalHelpTopic.TERMS_OF_USE -> Icons.Rounded.Description
            }
          FilterChip(
            selected = selected,
            onClick = { selectedTopic = topic },
            leadingIcon = {
              Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
              )
            },
            label = { Text(topic.label, maxLines = 1, softWrap = false) },
            colors =
              FilterChipDefaults.filterChipColors(
                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                selectedLabelColor = MaterialTheme.colorScheme.primary,
                selectedLeadingIconColor = MaterialTheme.colorScheme.primary,
              ),
            modifier =
              Modifier.testTag(
                when (topic) {
                  LegalHelpTopic.HELP -> "legal_tab_help"
                  LegalHelpTopic.PRIVACY_POLICY -> "legal_tab_privacy"
                  LegalHelpTopic.TERMS_OF_USE -> "legal_tab_terms"
                }
              ),
          )
        }
      }

      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

      // Topic Body
      LazyColumn(
        modifier = Modifier.fillMaxWidth().weight(1f, fill = false).testTag("legal_help_content_list"),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 28.dp),
      ) {
        when (selectedTopic) {
          LegalHelpTopic.HELP -> {
            item {
              PolicyInfoCard(
                icon = Icons.Rounded.Wifi,
                title = "1. Connecting & Pairing Your Android TV",
                body =
                  "Make sure your phone and Android TV / Google TV are connected to the same Wi-Fi network. " +
                    "Open Smart TV Remote and tap Scan Wi-Fi (or use Manual IP on port 6466). When prompted, " +
                    "enter the 6-character hexadecimal code displayed on your TV screen to complete encrypted TLS pairing.",
              )
            }
            item {
              PolicyInfoCard(
                title = "2. Auto-Reconnect & Sleep Wake Tips",
                body =
                  "Smart TV Remote saves your paired certificate locally and automatically reconnects when returning " +
                    "from another app or waking from sleep. If a TV does not wake over Wi-Fi, enable Networked Standby " +
                    "(or disable deep Wi-Fi power saving) in your TV's Network/Power settings and verify router AP/Client Isolation is off.",
              )
            }
            item {
              PolicyInfoCard(
                title = "3. Remote Controls, Voice & OTT Apps",
                body =
                  "• Switch seamlessly between D-Pad and Touchpad modes from the top mode bar.\n" +
                    "• Tap Apps to launch popular or custom OTT streaming apps directly on your TV.\n" +
                    "• Tap the Microphone icon for hands-free Voice Commands (or type commands directly if speech services are unavailable).\n" +
                    "• Use Customize UI to switch themes (Dark/Light/System), accent colors, or visible control rows.",
              )
            }
            item {
              SupportContactCard(
                copiedFeedback = copiedFeedback,
                onEmailSupport = openSupportMail,
                onCopyEmail = {
                  clipboardManager.setText(AnnotatedString(SUPPORT_EMAIL_ADDRESS))
                  copiedFeedback = true
                  onNotifyBanner("Copied $SUPPORT_EMAIL_ADDRESS")
                },
              )
            }
          }

          LegalHelpTopic.PRIVACY_POLICY -> {
            item {
              PolicyInfoCard(
                icon = Icons.Rounded.PrivacyTip,
                title = "Overview — Local TV Control & AdMob Disclosure",
                body =
                  "Smart TV Remote is developed by YourView ($BRAND_WEBSITE_HOST). TV discovery, pairing, and remote commands " +
                    "operate strictly over your local Wi-Fi network without requiring an account. To keep the app free, " +
                    "Smart TV Remote displays low-frequency Google AdMob banner ads and occasional skippable rewarded interstitial ads, " +
                    "which may use the Google Advertising ID and consent preferences managed in your device's Ads settings.",
              )
            }
            item {
              PolicyInfoCard(
                title = "Data Stored Locally on Your Device",
                body =
                  "All configuration data stays on your phone:\n" +
                    "• Saved TV nicknames, local LAN IPv4 addresses, ports, and user profiles (SharedPreferences).\n" +
                    "• UI customization, dark/light mode, feedback preferences, and custom OTT app shortcuts.\n" +
                    "• Device RSA-2048 X.509 pairing certificates and per-TV pairing tokens encrypted with AES-256-GCM " +
                    "via Android Keystore in Jetpack DataStore (excluded from cloud backups).\n" +
                    "• TV Search, Live Keyboard Input, Paste-to-TV, and Share-to-TV (Android Share Sheet) send text or links " +
                    "strictly when you initiate them directly to your paired TV over local TLS—never stored on external servers.",
              )
            }
            item {
              PolicyInfoCard(
                title = "Permissions & How They Are Used",
                body =
                  "• Nearby Wi-Fi Devices (or Location on Android 12 and below, never used for GPS tracking): Required by Android OS " +
                    "to discover _androidtvremote2._tcp TVs on your local Wi-Fi via mDNS.\n" +
                    "• Wi-Fi & Multicast State: Used to bind sockets to Wi-Fi and receive TV discovery announcements.\n" +
                    "• Clipboard Access (On-Tap Only): Read only when you explicitly tap the Paste button in TV Search or Keyboard mode; " +
                    "Smart TV Remote never reads or monitors your clipboard in the background.\n" +
                    "• Microphone (RECORD_AUDIO — Optional): Requested only when you open Voice Control and tap the mic button. " +
                    "Spoken audio is processed by your device's Android Speech Recognition service to match remote actions. " +
                    "Smart TV Remote does not record in the background or send audio to YourView servers.\n" +
                    "• Vibration: Used strictly for optional tactile button haptics.",
              )
            }
            item {
              PolicyInfoCard(
                title = "Data Retention & Deletion",
                body =
                  "You can edit or delete saved TVs, profiles, and custom shortcuts inside the app at any time. " +
                    "Uninstalling Smart TV Remote or clearing app storage permanently removes all local preferences and TLS pairing keys.",
              )
            }
            item {
              SupportContactCard(
                copiedFeedback = copiedFeedback,
                onEmailSupport = openSupportMail,
                onCopyEmail = {
                  clipboardManager.setText(AnnotatedString(SUPPORT_EMAIL_ADDRESS))
                  copiedFeedback = true
                  onNotifyBanner("Copied $SUPPORT_EMAIL_ADDRESS")
                },
              )
            }
          }

          LegalHelpTopic.TERMS_OF_USE -> {
            item {
              PolicyInfoCard(
                icon = Icons.Rounded.Description,
                title = "1. Authorized Local Network Use",
                body =
                  "By using Smart TV Remote, you agree to pair and control only Android TV or Google TV devices that you own " +
                    "or have explicit permission from the owner to operate on your local Wi-Fi network.",
              )
            }
            item {
              PolicyInfoCard(
                title = "2. Compatibility & Service Availability",
                body =
                  "Smart TV Remote communicates using the local Android TV Remote Protocol v2 (TLS ports 6466/6467). " +
                    "Connectivity depends on your Wi-Fi network stability, router multicast settings, and your TV manufacturer's firmware. " +
                    "The app is provided \"AS IS\" without warranties of uninterrupted operation.",
              )
            }
            item {
              PolicyInfoCard(
                title = "3. Third-Party Apps & Trademarks",
                body =
                  "Android TV and Google TV are trademarks of Google LLC. Streaming app names, badges, and launch links " +
                    "(such as YouTube, Netflix, Prime Video, Disney+ Hotstar, JioCinema, SonyLIV, ZEE5, and others) belong to " +
                    "their respective trademark owners. They are provided solely as convenience shortcuts to launch apps already installed " +
                    "or supported on your TV, with no affiliation or endorsement implied.",
              )
            }
            item {
              PolicyInfoCard(
                title = "4. Limitation of Liability & Contact",
                body =
                  "To the maximum extent permitted by applicable law, YourView ($BRAND_WEBSITE_HOST) is not liable for indirect or " +
                    "incidental damages arising from local network outages, third-party TV firmware updates, or unauthorized use " +
                    "of a paired phone. For questions, bug reports, or legal inquiries, contact $SUPPORT_EMAIL_ADDRESS.",
              )
            }
            item {
              SupportContactCard(
                copiedFeedback = copiedFeedback,
                onEmailSupport = openSupportMail,
                onCopyEmail = {
                  clipboardManager.setText(AnnotatedString(SUPPORT_EMAIL_ADDRESS))
                  copiedFeedback = true
                  onNotifyBanner("Copied $SUPPORT_EMAIL_ADDRESS")
                },
              )
            }
          }
        }
      }
      }
      AdMobAnchoredBanner(visible = showBannerAd)
    }
  }
}

@Composable
private fun PolicyInfoCard(
  title: String,
  body: String,
  icon: ImageVector? = null,
) {
  Surface(
    color = MaterialTheme.colorScheme.surfaceVariant,
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        if (icon != null) {
          Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
          )
        }
        Text(
          text = title,
          style = MaterialTheme.typography.titleSmall,
          color = MaterialTheme.colorScheme.onSurface,
        )
      }
      Text(
        text = body,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

@Composable
private fun SupportContactCard(
  copiedFeedback: Boolean,
  onEmailSupport: () -> Unit,
  onCopyEmail: () -> Unit,
) {
  Surface(
    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
    shape = RoundedCornerShape(16.dp),
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)),
    modifier = Modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier.padding(14.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Icon(
          imageVector = Icons.Rounded.Email,
          contentDescription = null,
          tint = MaterialTheme.colorScheme.primary,
          modifier = Modifier.size(18.dp),
        )
        Column {
          Text(
            text = "Support & Feedback",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          Text(
            text = SUPPORT_EMAIL_ADDRESS,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.testTag("support_email_text"),
          )
        }
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        Button(
          onClick = onEmailSupport,
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          modifier = Modifier.weight(1f).height(48.dp).testTag("help_email_support_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.Email,
            contentDescription = null,
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text("Email Support", maxLines = 1, softWrap = false)
        }

        OutlinedButton(
          onClick = onCopyEmail,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
          modifier = Modifier.height(48.dp).testTag("help_copy_email_button"),
        ) {
          Icon(
            imageVector = Icons.Rounded.ContentCopy,
            contentDescription = "Copy Support Email",
            modifier = Modifier.size(16.dp),
          )
          Spacer(Modifier.width(6.dp))
          Text(
            text = if (copiedFeedback) "Copied" else "Copy",
            maxLines = 1,
            softWrap = false,
          )
        }
      }
    }
  }
}
