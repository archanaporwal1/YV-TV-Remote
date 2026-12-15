package com.example.remote.data

import android.net.Uri
import androidx.compose.ui.graphics.Color
import androidx.core.net.toUri

enum class CustomOttIconStyle(
  val key: String,
  val label: String,
) {
  BADGE("badge", "Monogram"),
  PLAY("play", "Play"),
  TV("tv", "Live TV"),
  MOVIE("movie", "Cinema"),
  SPORTS("sports", "Sports"),
  MUSIC("music", "Music"),
  LIVE("live", "Stream");

  companion object {
    fun fromKey(key: String?): CustomOttIconStyle =
      entries.firstOrNull { it.key.equals(key, ignoreCase = true) } ?: BADGE
  }
}

data class TvAppShortcut(
  val id: String,
  val name: String,
  val badge: String,
  val appLink: String,
  val accentColor: Color,
  val isCustom: Boolean = false,
  val iconStyle: CustomOttIconStyle = CustomOttIconStyle.BADGE,
  val packageNames: List<String> = emptyList(),
  val nativeSchemes: List<String> = emptyList(),
)

data class OttLaunchPlan(
  val nativeCandidates: List<String>,
  val browserFallback: String?,
)

object TvAppShortcuts {
  val all: List<TvAppShortcut> =
    listOf(
      TvAppShortcut(
        id = "youtube",
        name = "YouTube",
        badge = "YT",
        appLink = "https://www.youtube.com",
        accentColor = Color(0xFFFF3B30),
        packageNames =
          listOf(
            "com.google.android.youtube.tv",
            "com.google.android.youtube.googletv",
            "com.google.android.youtube",
          ),
        nativeSchemes =
          listOf(
            "https://www.youtube.com",
            "vnd.youtube://",
            "vnd.youtube.launch://",
          ),
      ),
      TvAppShortcut(
        id = "netflix",
        name = "Netflix",
        badge = "NF",
        appLink = "https://www.netflix.com",
        accentColor = Color(0xFFE50914),
        packageNames =
          listOf(
            "com.netflix.ninja",
            "com.netflix.mediaclient",
          ),
        nativeSchemes = listOf("nflx://www.netflix.com/browse", "nflx://", "netflix://"),
      ),
      TvAppShortcut(
        id = "prime_video",
        name = "Prime Video",
        badge = "PV",
        appLink = "https://app.primevideo.com",
        accentColor = Color(0xFF0578FF),
        packageNames =
          listOf(
            "com.amazon.amazonvideo.livingroom",
            "com.amazon.avod.thirdpartyclient",
            "com.amazon.firebat",
          ),
        nativeSchemes = listOf("https://app.primevideo.com"),
      ),
      TvAppShortcut(
        id = "jiocinema",
        name = "JioCinema",
        badge = "JC",
        appLink = "https://www.jiocinema.com",
        accentColor = Color(0xFFD9008D),
        packageNames =
          listOf(
            "com.jio.media.stb.ondemand",
            "com.jio.media.ondemand",
            "com.jio.media.jiocinema",
          ),
        nativeSchemes = listOf("https://www.jiocinema.com", "jiocinema://"),
      ),
      TvAppShortcut(
        id = "hotstar",
        name = "JioHotstar",
        badge = "JH",
        appLink = "https://www.jiohotstar.com",
        accentColor = Color(0xFFE1007A),
        packageNames =
          listOf(
            "in.startv.hotstar",
            "in.startv.hotstaronly",
            "in.startv.hotstar.dplus.tv",
            "com.hotstar.disney",
            "in.startv.hotstartvonly",
          ),
        nativeSchemes = listOf("https://www.hotstar.com", "https://www.jiohotstar.com", "hotstar://"),
      ),
      TvAppShortcut(
        id = "sonyliv",
        name = "SonyLIV",
        badge = "SL",
        appLink = "https://www.sonyliv.com",
        accentColor = Color(0xFFF5A623),
        packageNames = listOf("com.sonyliv", "com.sonyliv.tv"),
        nativeSchemes = listOf("https://www.sonyliv.com", "sonyliv://"),
      ),
      TvAppShortcut(
        id = "zee5",
        name = "ZEE5",
        badge = "Z5",
        appLink = "https://www.zee5.com",
        accentColor = Color(0xFFA259FF),
        packageNames = listOf("com.graymatrix.did", "com.zee5.aosp", "com.zee5.tv"),
        nativeSchemes = listOf("https://www.zee5.com", "zee5://"),
      ),
      TvAppShortcut(
        id = "sunnxt",
        name = "Sun NXT",
        badge = "SN",
        appLink = "https://www.sunnxt.com",
        accentColor = Color(0xFFFF5700),
        packageNames = listOf("com.suntv.sunnxt", "com.suntv.sunnxt.tv"),
        nativeSchemes = listOf("https://www.sunnxt.com", "sunnxt://"),
      ),
      TvAppShortcut(
        id = "jiotv",
        name = "JioTV",
        badge = "JT",
        appLink = "https://jiotv.com",
        accentColor = Color(0xFFE60023),
        packageNames =
          listOf(
            "com.jio.jioplay.tv",
            "com.jio.media.jiotvplus",
            "com.jio.jioplay.tv.app",
          ),
        nativeSchemes = listOf("jiotv://"),
      ),
    )

  val defaultEnabledIds: Set<String> = all.map { it.id }.toSet()

  val customColorPalette: List<Color> =
    listOf(
      Color(0xFF1DB954),
      Color(0xFF9146FF),
      Color(0xFFF47521),
      Color(0xFFE5A00D),
      Color(0xFF00B4D8),
      Color(0xFFE11D48),
      Color(0xFF2563EB),
      Color(0xFF10B981),
    )

  val popularAddableCatalog: List<TvAppShortcut> =
    listOf(
      // Popular Indian OTT Platforms
      TvAppShortcut(
        id = "airtel_xstream",
        name = "Airtel Xstream",
        badge = "AX",
        appLink = "https://www.airtelxstream.in",
        accentColor = Color(0xFFE40000),
        isCustom = true,
        iconStyle = CustomOttIconStyle.TV,
        packageNames =
          listOf(
            "tv.accedo.airtel.wynk",
            "com.airtel.tv",
          ),
        nativeSchemes = listOf("airtelxstream://"),
      ),
      TvAppShortcut(
        id = "tata_play_binge",
        name = "Tata Play Binge",
        badge = "TPB",
        appLink = "https://www.tataplaybinge.com",
        accentColor = Color(0xFFD91E7A),
        isCustom = true,
        iconStyle = CustomOttIconStyle.TV,
        packageNames =
          listOf(
            "com.tatasky.binge",
            "com.tataplay.binge",
          ),
        nativeSchemes = listOf("tataplaybinge://"),
      ),
      TvAppShortcut(
        id = "mx_player",
        name = "MX Player",
        badge = "MX",
        appLink = "https://www.mxplayer.in",
        accentColor = Color(0xFF0066FF),
        isCustom = true,
        iconStyle = CustomOttIconStyle.PLAY,
        packageNames =
          listOf(
            "com.mxtech.videoplayer.television",
            "com.mxtech.videoplayer.ad",
            "com.amazon.mxplayer.tv",
            "com.mxtech.videoplayer.pro",
          ),
        nativeSchemes = listOf("mxplayer://"),
      ),
      TvAppShortcut(
        id = "aha",
        name = "aha",
        badge = "AHA",
        appLink = "https://www.aha.video",
        accentColor = Color(0xFFFF6D00),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "ahaflix.tv",
            "com.aha.video.telugu",
          ),
        nativeSchemes = listOf("aha://"),
      ),
      TvAppShortcut(
        id = "hoichoi",
        name = "hoichoi",
        badge = "HC",
        appLink = "https://www.hoichoi.tv",
        accentColor = Color(0xFFE50914),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "com.viewlift.hoichoi",
            "com.hoichoi.tv.android",
          ),
        nativeSchemes = listOf("hoichoi://"),
      ),
      TvAppShortcut(
        id = "fancode",
        name = "FanCode",
        badge = "FC",
        appLink = "https://www.fancode.com",
        accentColor = Color(0xFFFF5000),
        isCustom = true,
        iconStyle = CustomOttIconStyle.SPORTS,
        packageNames =
          listOf(
            "com.fancode.tv",
            "com.dream11sportsguru",
          ),
        nativeSchemes = listOf("fancode://"),
      ),
      TvAppShortcut(
        id = "lionsgate_play",
        name = "Lionsgate Play",
        badge = "LP",
        appLink = "https://lionsgateplay.com",
        accentColor = Color(0xFFF5B82E),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "com.lionsgateplay.videoapp",
            "com.lionsgateplay.tv",
          ),
        nativeSchemes = listOf("lionsgateplay://"),
      ),
      TvAppShortcut(
        id = "shemaroome",
        name = "ShemarooMe",
        badge = "SM",
        appLink = "https://www.shemaroome.com",
        accentColor = Color(0xFFFF4136),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "com.shemaroo.shemaroome",
            "com.shemaroo.shemaroometv",
          ),
        nativeSchemes = listOf("shemaroome://"),
      ),
      TvAppShortcut(
        id = "eros_now",
        name = "Eros Now",
        badge = "EN",
        appLink = "https://erosnow.com",
        accentColor = Color(0xFF00A88F),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "com.erosnow",
            "com.erosnow.tv",
          ),
        nativeSchemes = listOf("erosnow://"),
      ),
      TvAppShortcut(
        id = "manoramamax",
        name = "ManoramaMAX",
        badge = "MM",
        appLink = "https://www.manoramamax.com",
        accentColor = Color(0xFFC6182F),
        isCustom = true,
        iconStyle = CustomOttIconStyle.TV,
        packageNames =
          listOf(
            "com.mmtv.manoramamax.tv",
            "com.mmtv.manoramamax",
          ),
        nativeSchemes = listOf("manoramamax://"),
      ),
      TvAppShortcut(
        id = "etv_win",
        name = "ETV Win",
        badge = "ETV",
        appLink = "https://www.etvwin.com",
        accentColor = Color(0xFFFFD000),
        isCustom = true,
        iconStyle = CustomOttIconStyle.TV,
        packageNames =
          listOf(
            "com.etvwin.tv",
            "com.etvwin.android",
          ),
        nativeSchemes = listOf("etvwin://"),
      ),
      TvAppShortcut(
        id = "chaupal",
        name = "Chaupal",
        badge = "CH",
        appLink = "https://chaupal.tv",
        accentColor = Color(0xFFFFB800),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "com.chaupal.tv",
            "com.bosctech.chaupal",
          ),
        nativeSchemes = listOf("chaupal://"),
      ),
      TvAppShortcut(
        id = "stage",
        name = "STAGE",
        badge = "STG",
        appLink = "https://www.stage.in",
        accentColor = Color(0xFFE11D48),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames =
          listOf(
            "in.stage.tv",
            "in.stage",
          ),
        nativeSchemes = listOf("stage://"),
      ),
      TvAppShortcut(
        id = "jiosaavn",
        name = "JioSaavn",
        badge = "JS",
        appLink = "https://www.jiosaavn.com",
        accentColor = Color(0xFF2BC5B4),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MUSIC,
        packageNames =
          listOf(
            "com.jio.media.jiobeats",
            "com.jio.media.jiobeats.tv",
          ),
        nativeSchemes = listOf("jiosaavn://"),
      ),
      // Global Streaming Platforms
      TvAppShortcut(
        id = "apple_tv",
        name = "Apple TV+",
        badge = "ATV",
        appLink = "https://tv.apple.com",
        accentColor = Color(0xFF4B5563),
        isCustom = true,
        iconStyle = CustomOttIconStyle.TV,
        packageNames =
          listOf(
            "com.apple.atve.androidtv.appletv",
            "com.apple.atve.sony.appletv",
            "com.apple.atve.amazon.appletv",
          ),
        nativeSchemes = listOf("appletv://"),
      ),
      TvAppShortcut(
        id = "spotify",
        name = "Spotify",
        badge = "SP",
        appLink = "https://open.spotify.com",
        accentColor = Color(0xFF1DB954),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MUSIC,
        packageNames =
          listOf(
            "com.spotify.tv.android",
            "com.spotify.music",
          ),
        nativeSchemes = listOf("spotify://"),
      ),
      TvAppShortcut(
        id = "twitch",
        name = "Twitch",
        badge = "TW",
        appLink = "https://www.twitch.tv",
        accentColor = Color(0xFF9146FF),
        isCustom = true,
        iconStyle = CustomOttIconStyle.LIVE,
        packageNames = listOf("tv.twitch.android.app"),
        nativeSchemes = listOf("twitch://home"),
      ),
      TvAppShortcut(
        id = "plex",
        name = "Plex",
        badge = "PX",
        appLink = "https://app.plex.tv",
        accentColor = Color(0xFFE5A00D),
        isCustom = true,
        iconStyle = CustomOttIconStyle.PLAY,
        packageNames = listOf("com.plexapp.android", "com.plexapp.tv"),
        nativeSchemes = listOf("plex://"),
      ),
      TvAppShortcut(
        id = "crunchyroll",
        name = "Crunchyroll",
        badge = "CR",
        appLink = "https://www.crunchyroll.com",
        accentColor = Color(0xFFF47521),
        isCustom = true,
        iconStyle = CustomOttIconStyle.PLAY,
        packageNames = listOf("com.crunchyroll.crunchyroid", "com.ellation.crunchyroll"),
        nativeSchemes = listOf("crunchyroll://"),
      ),
      TvAppShortcut(
        id = "discovery_plus",
        name = "Discovery+",
        badge = "D+",
        appLink = "https://www.discoveryplus.com",
        accentColor = Color(0xFF0077B6),
        isCustom = true,
        iconStyle = CustomOttIconStyle.TV,
        packageNames =
          listOf(
            "com.discovery.discoveryplus.androidtv",
            "com.discovery.discoveryplus.in",
          ),
        nativeSchemes = listOf("discoveryplus://"),
      ),
      TvAppShortcut(
        id = "max",
        name = "Max",
        badge = "MAX",
        appLink = "https://play.max.com",
        accentColor = Color(0xFF002BE7),
        isCustom = true,
        iconStyle = CustomOttIconStyle.MOVIE,
        packageNames = listOf("com.wbd.stream"),
        nativeSchemes = listOf("max://"),
      ),
      TvAppShortcut(
        id = "hulu",
        name = "Hulu",
        badge = "HU",
        appLink = "https://www.hulu.com",
        accentColor = Color(0xFF1CE783),
        isCustom = true,
        iconStyle = CustomOttIconStyle.LIVE,
        packageNames =
          listOf(
            "com.hulu.livingroomplus",
            "com.hulu.plus",
          ),
        nativeSchemes = listOf("hulu://"),
      ),
    )

  private val domainToKnownPackages: Map<String, Pair<List<String>, List<String>>> =
    buildMap {
      (all + popularAddableCatalog).forEach { shortcut ->
        val host = extractHost(shortcut.appLink)
        if (host.isNotEmpty()) {
          put(host, shortcut.packageNames to shortcut.nativeSchemes)
        }
      }
      put("tubitv.com", listOf("com.tubitv") to listOf("tubitv://"))
      put("pluto.tv", listOf("tv.pluto.android") to listOf("plutotv://"))
      put("vimeo.com", listOf("com.vimeo.android.videoapp") to listOf("vimeo://"))
      put("dailymotion.com", listOf("com.dailymotion.dailymotion") to listOf("dailymotion://"))
      put("viki.com", listOf("com.viki.android") to listOf("viki://"))
      put("altbalaji.com", listOf("com.balaji.alt") to listOf("altbalaji://"))
      put("kodi.tv", listOf("org.xbmc.kodi") to listOf("kodi://"))
      put("tataskybinge.com", listOf("com.tatasky.binge", "com.tataplay.binge") to listOf("tataplaybinge://"))
      put("discoveryplus.in", listOf("com.discovery.discoveryplus.in", "com.discovery.discoveryplus.androidtv") to listOf("discoveryplus://"))
      put("primevideo.in", listOf("com.amazon.amazonvideo.livingroom", "com.amazon.avod.thirdpartyclient", "com.amazon.firebat") to listOf("https://app.primevideo.com"))
      put("jiotvplus.com", listOf("com.jio.jioplay.tv", "com.jio.media.jiotvplus", "com.jio.jioplay.tv.app") to listOf("jiotv://"))
      put("airtel.tv", listOf("tv.accedo.airtel.wynk", "com.airtel.tv") to listOf("airtelxstream://"))
      put("plex.tv", listOf("com.plexapp.android", "com.plexapp.tv") to listOf("plex://"))
      put("hbomax.com", listOf("com.wbd.stream") to listOf("max://"))
      put("saavn.com", listOf("com.jio.media.jiobeats", "com.jio.media.jiobeats.tv") to listOf("jiosaavn://"))
      put(
        "hotstar.com",
        listOf("in.startv.hotstar", "in.startv.hotstaronly", "in.startv.hotstar.dplus.tv", "com.hotstar.disney", "in.startv.hotstartvonly") to
          listOf("https://www.hotstar.com", "https://www.jiohotstar.com", "hotstar://"),
      )
      put(
        "jiohotstar.com",
        listOf("in.startv.hotstar", "in.startv.hotstaronly", "in.startv.hotstar.dplus.tv", "com.hotstar.disney", "in.startv.hotstartvonly") to
          listOf("https://www.hotstar.com", "https://www.jiohotstar.com", "hotstar://"),
      )
    }

  private val reverseDnsPrefixes = setOf("com", "org", "net", "tv", "in", "de", "uk", "jp", "io")
  private val webTlds = setOf("com", "org", "net", "tv", "in", "io", "co", "app", "video", "live", "watch", "me")
  private val tvPackageSuffixes = setOf("tv", "app", "in", "video", "live", "watch", "me")

  val customKeyboardOnlyBrands: Set<String> =
    setOf(
      "netflix",
      "prime_video",
      "hotstar",
      "jiocinema",
      "sonyliv",
      "zee5",
      "sunnxt",
      "airtel_xstream",
      "mx_player",
      "aha",
      "apple_tv",
      "discovery_plus",
      "max",
      "hulu",
      "crunchyroll",
    )

  fun findMetadataPreset(id: String): TvAppShortcut? =
    when (id) {
      "play_store" ->
        TvAppShortcut(
          id = "play_store",
          name = "Play Store",
          badge = "PS",
          appLink = "https://play.google.com/store/apps",
          accentColor = Color(0xFF01875F),
          isCustom = true,
          packageNames = listOf("com.android.vending"),
          nativeSchemes = listOf("market://launch?id=com.android.vending", "https://play.google.com/store/apps"),
        )
      "web_search" ->
        TvAppShortcut(
          id = "web_search",
          name = "TV Browser",
          badge = "WEB",
          appLink = "https://www.google.com",
          accentColor = Color(0xFF4285F4),
          isCustom = true,
        )
      else -> all.firstOrNull { it.id == id } ?: popularAddableCatalog.firstOrNull { it.id == id }
    }

  fun isPackageIdentifier(input: String): Boolean {
    val trimmed = input.trim()
    val packagePattern = Regex("^[a-z][a-z0-9_]*(\\.[a-z][a-z0-9_]*){1,5}$")
    if (!packagePattern.matches(trimmed)) return false
    val segments = trimmed.split('.')
    if (segments.first() !in reverseDnsPrefixes) return false
    val last = segments.last()
    if (last !in webTlds) return true
    return last in tvPackageSuffixes &&
      segments.size >= 3 &&
      !(segments.size == 3 && segments.first() == "tv" && last == "tv")
  }

  fun normalizeAppLink(input: String): String {
    val trimmed = input.trim()
    if (trimmed.isEmpty()) return ""
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:.*").matches(trimmed)) {
      return trimmed
    }
    if (isPackageIdentifier(trimmed)) {
      return "market://details?id=$trimmed"
    }
    return "https://$trimmed"
  }

  fun buildLaunchPlan(
    shortcut: TvAppShortcut,
    detectedPackages: List<String> = emptyList(),
  ): OttLaunchPlan {
    val presetMeta = findMetadataPreset(shortcut.id)
    val brandMeta =
      OttBrandResolver.resolveBrandKey(shortcut)
        ?.let { findMetadataPreset(it) }
    val link = shortcut.appLink.trim()

    val uri = runCatching { link.toUri() }.getOrNull()
    val scheme = uri?.scheme?.lowercase().orEmpty()
    val host = extractHost(link)
    val marketPackage =
      when {
        scheme == "market" -> uri?.getQueryParameter("id")?.trim().orEmpty()
        (scheme == "http" || scheme == "https") &&
          host == "play.google.com" &&
          uri?.encodedPath?.contains("/store/apps/details") == true ->
          uri.getQueryParameter("id")?.trim().orEmpty()
        else -> ""
      }

    val domainMatch =
      domainToKnownPackages.entries.firstOrNull { (knownHost, _) ->
        host == knownHost || host.endsWith(".$knownHost")
      }?.value

    val cleanDetected =
      detectedPackages
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()

    val resolvedPackages =
      buildList {
        addAll(cleanDetected)
        addAll(shortcut.packageNames)
        if (presetMeta != null) addAll(presetMeta.packageNames)
        if (brandMeta != null) addAll(brandMeta.packageNames)
        if (marketPackage.isNotEmpty()) add(marketPackage)
        if (domainMatch != null) addAll(domainMatch.first)
      }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val resolvedSchemes =
      buildList {
        addAll(shortcut.nativeSchemes)
        if (presetMeta != null) addAll(presetMeta.nativeSchemes)
        if (brandMeta != null) addAll(brandMeta.nativeSchemes)
        if (domainMatch != null) addAll(domainMatch.second)
      }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val isWebFallback = scheme == "http" || scheme == "https"
    val hostAndPath =
      if (isWebFallback && host.isNotEmpty()) {
        val rawHost = uri?.host.orEmpty()
        val path = uri?.encodedPath.orEmpty()
        val query = uri?.encodedQuery?.let { "?$it" }.orEmpty()
        "$rawHost$path$query"
      } else {
        ""
      }

    // Real Android TV Remote v2 compatibility order:
    // 1. Confirmed installed package(s) on THIS TV via market://launch?id=<pkg> and VIEW/LEANBACK intents
    // 2. Direct verified Android TV App Links & native deep links (e.g. https://www.youtube.com,
    //    https://app.primevideo.com, https://www.hotstar.com, vnd.youtube://, nflx://, spotify://)
    //    Note: For Play-Store-first regional/TV apps without guaranteed App Links, primary
    //    market://launch?id=<primaryPkg> is placed right ahead of unverified web/scheme guesses
    //    so Android TV opens the native app directly without hitting a browser or silent no-op.
    // 3. Package-scoped ACTION_VIEW intents, LEANBACK_LAUNCHER/LAUNCHER intents, and secondary
    //    market://launch?id=<pkg> variants for non-Play-Store or multi-package TVs
    // 4. Explicit non-http user link if provided
    val resolvedBrand = OttBrandResolver.resolveBrandKey(shortcut)
    val appLinkFirstBrands =
      setOf("youtube", "prime_video", "hotstar", "spotify", "twitch", "plex", "apple_tv")
    val verifiedAppLinks =
      resolvedSchemes.filter { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }
    val customSchemes =
      resolvedSchemes.filterNot { it.startsWith("https://", ignoreCase = true) || it.startsWith("http://", ignoreCase = true) }

    val nativeCandidates =
      buildList {
        cleanDetected.forEach { pkg ->
          add("market://launch?id=$pkg")
          if (isWebFallback && hostAndPath.isNotEmpty()) {
            add(
              "intent://$hostAndPath#Intent;scheme=$scheme;action=android.intent.action.VIEW;package=$pkg;end"
            )
          }
          add(
            "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LEANBACK_LAUNCHER;package=$pkg;end"
          )
          add(
            "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;package=$pkg;end"
          )
        }

        if (resolvedBrand in appLinkFirstBrands) {
          if (resolvedBrand == "spotify" || resolvedBrand == "twitch" || resolvedBrand == "plex") {
            addAll(customSchemes)
            addAll(verifiedAppLinks)
          } else {
            addAll(verifiedAppLinks)
            addAll(customSchemes)
          }
          resolvedPackages.firstOrNull()?.let { primaryPkg ->
            add("market://launch?id=$primaryPkg")
          }
        } else {
          addAll(customSchemes)
          resolvedPackages.firstOrNull()?.let { primaryPkg ->
            add(
              "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LEANBACK_LAUNCHER;package=$primaryPkg;end"
            )
            add("market://launch?id=$primaryPkg")
          }
          addAll(verifiedAppLinks)
        }

        if (isWebFallback && hostAndPath.isNotEmpty()) {
          resolvedPackages.forEach { pkg ->
            add(
              "intent://$hostAndPath#Intent;scheme=$scheme;action=android.intent.action.VIEW;package=$pkg;end"
            )
          }
        }
        resolvedPackages.forEach { pkg ->
          add(
            "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LEANBACK_LAUNCHER;package=$pkg;end"
          )
        }
        resolvedPackages.forEach { pkg ->
          add("market://launch?id=$pkg")
        }
        resolvedPackages.forEach { pkg ->
          add(
            "intent:#Intent;action=android.intent.action.MAIN;category=android.intent.category.LAUNCHER;package=$pkg;end"
          )
        }
        if (!isWebFallback && scheme != "market" && link.isNotEmpty()) {
          add(link)
        }
      }.distinct()

    val browserFallback =
      when {
        isWebFallback && link.isNotEmpty() -> link
        marketPackage.isNotEmpty() -> "https://play.google.com/store/apps/details?id=$marketPackage"
        scheme == "market" && link.isNotEmpty() -> link
        else -> null
      }

    return OttLaunchPlan(
      nativeCandidates = nativeCandidates,
      browserFallback = browserFallback,
    )
  }

  fun extractFirstUrlOrLink(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val explicitUrl =
      Regex("""(?:https?|market)://[^\s<>"]+""", RegexOption.IGNORE_CASE)
        .find(trimmed)
        ?.value
        ?.trimEnd('.', ',', ';', ')', '!', '?', ']')
    if (explicitUrl != null) return explicitUrl
    val wwwUrl =
      Regex("""(?:www\.[a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+(?:/[^\s<>"]*)?)""", RegexOption.IGNORE_CASE)
        .find(trimmed)
        ?.value
        ?.trimEnd('.', ',', ';', ')', '!', '?', ']')
    if (wwwUrl != null) return "https://$wwwUrl"
    if (trimmed.any { it.isWhitespace() }) return null
    if (isPackageIdentifier(trimmed)) return "market://details?id=$trimmed"
    val bareDomainMatch =
      Regex("""^([a-zA-Z0-9-]+(?:\.[a-zA-Z0-9-]+)+)(?:/[^\s<>"]*)?$""").matchEntire(trimmed)
        ?: return null
    val host = bareDomainMatch.groupValues[1].lowercase()
    val tld = host.substringAfterLast('.')
    val knownDomainMatched = domainToKnownPackages.keys.any { host == it || host.endsWith(".$it") }
    val validWebTld = tld in webTlds || (tld.length == 2 && tld.all { it.isLetter() })
    return if (knownDomainMatched || validWebTld || trimmed.contains('/')) {
      "https://$trimmed"
    } else {
      null
    }
  }

  fun looksLikeUrlOrLink(raw: String): Boolean = extractFirstUrlOrLink(raw) != null

  fun buildSearchLaunchPlan(
    shortcut: TvAppShortcut,
    query: String,
    detectedPackages: List<String> = emptyList(),
  ): OttLaunchPlan? {
    val cleanQuery = query.trim()
    if (cleanQuery.isEmpty()) return null
    val encoded = Uri.encode(cleanQuery)
    val brandKey = OttBrandResolver.resolveBrandKey(shortcut) ?: shortcut.id
    val presetMeta = findMetadataPreset(shortcut.id)
    val brandMeta = brandKey.let { findMetadataPreset(it) }

    val cleanDetected =
      detectedPackages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val resolvedPackages =
      buildList {
        addAll(cleanDetected)
        addAll(shortcut.packageNames)
        if (presetMeta != null) addAll(presetMeta.packageNames)
        if (brandMeta != null) addAll(brandMeta.packageNames)
      }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val searchUrl =
      when (brandKey) {
        "youtube" -> "https://www.youtube.com/results?search_query=$encoded"
        "netflix" -> "https://www.netflix.com/search?q=$encoded"
        "prime_video" -> "https://app.primevideo.com/search?phrase=$encoded"
        "hotstar" -> "https://www.jiohotstar.com/in/explore?search_query=$encoded"
        "jiocinema" -> "https://www.jiocinema.com/search/$encoded"
        "sonyliv" -> "https://www.sonyliv.com/search?q=$encoded"
        "zee5" -> "https://www.zee5.com/search?q=$encoded"
        "sunnxt" -> "https://www.sunnxt.com/search?q=$encoded"
        "airtel_xstream" -> "https://www.airtelxstream.in/search?q=$encoded"
        "mx_player" -> "https://www.mxplayer.in/search?q=$encoded"
        "aha" -> "https://www.aha.video/search?q=$encoded"
        "spotify" -> "https://open.spotify.com/search/$encoded"
        "apple_tv" -> "https://tv.apple.com/search?term=$encoded"
        "twitch" -> "https://www.twitch.tv/search?term=$encoded"
        "plex" -> "https://app.plex.tv/desktop/#!/search?query=$encoded"
        "crunchyroll" -> "https://www.crunchyroll.com/search?q=$encoded"
        "jiosaavn" -> "https://www.jiosaavn.com/search/$encoded"
        "discovery_plus" -> "https://www.discoveryplus.com/search?q=$encoded"
        "max" -> "https://play.max.com/search?q=$encoded"
        "hulu" -> "https://www.hulu.com/search?q=$encoded"
        "play_store" -> "https://play.google.com/store/search?q=$encoded&c=apps"
        "web_search" -> "https://www.google.com/search?q=$encoded"
        else -> {
          val normalizedBase = normalizeAppLink(shortcut.appLink)
          val baseUri = runCatching { normalizedBase.toUri() }.getOrNull()
          val host = baseUri?.host?.takeIf { it.isNotBlank() }
          if (host != null && (baseUri.scheme == "http" || baseUri.scheme == "https")) {
            "${baseUri.scheme}://$host/search?q=$encoded"
          } else {
            return buildLaunchPlan(shortcut, detectedPackages)
          }
        }
      }

    val uri = runCatching { searchUrl.toUri() }.getOrNull()
    val scheme = uri?.scheme?.lowercase().orEmpty()
    val rawHost = uri?.host.orEmpty()
    val path = uri?.encodedPath.orEmpty()
    val queryPart = uri?.encodedQuery?.let { "?$it" }.orEmpty()
    val hostAndPath = "$rawHost$path$queryPart"

    val customSchemeSearches =
      when (brandKey) {
        "youtube" -> listOf("https://www.youtube.com/results?search_query=$encoded", "vnd.youtube://results?search_query=$encoded")
        "netflix" -> listOf("https://www.netflix.com/search?q=$encoded")
        "prime_video" -> listOf("https://app.primevideo.com/search?phrase=$encoded")
        "hotstar" -> listOf("https://www.hotstar.com/in/explore?search_query=$encoded", "https://www.jiohotstar.com/in/explore?search_query=$encoded")
        "spotify" -> listOf("spotify:search:$encoded", "https://open.spotify.com/search/$encoded")
        "play_store" -> listOf("market://search?q=$encoded&c=apps")
        else -> emptyList()
      }

    val nativeCandidates =
      buildList {
        if (hostAndPath.isNotEmpty() && (scheme == "http" || scheme == "https")) {
          cleanDetected.forEach { pkg ->
            add(
              "intent://$hostAndPath#Intent;scheme=$scheme;action=android.intent.action.VIEW;package=$pkg;end"
            )
          }
        }
        addAll(customSchemeSearches)
        if (hostAndPath.isNotEmpty() && (scheme == "http" || scheme == "https")) {
          resolvedPackages.forEach { pkg ->
            add(
              "intent://$hostAndPath#Intent;scheme=$scheme;action=android.intent.action.VIEW;package=$pkg;end"
            )
          }
        }
      }.distinct()

    return OttLaunchPlan(
      nativeCandidates = nativeCandidates,
      browserFallback = searchUrl,
    )
  }

  fun buildUrlInjectionPlan(
    rawUrl: String,
    detectedPackages: List<String> = emptyList(),
  ): OttLaunchPlan {
    val normalized = normalizeAppLink(rawUrl)
    val uri = runCatching { normalized.toUri() }.getOrNull()
    val scheme = uri?.scheme?.lowercase().orEmpty()
    val host = extractHost(normalized)
    val rawHost = uri?.host.orEmpty()
    val path = uri?.encodedPath.orEmpty()
    val queryPart = uri?.encodedQuery?.let { "?$it" }.orEmpty()
    val hostAndPath = "$rawHost$path$queryPart"

    val cleanDetected =
      detectedPackages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
    val domainMatch =
      domainToKnownPackages.entries.firstOrNull { (knownHost, _) ->
        host == knownHost || host.endsWith(".$knownHost")
      }?.value

    val youtubeVideoId =
      when {
        host == "youtu.be" -> uri?.pathSegments?.firstOrNull()?.takeIf { it.isNotBlank() }
        host == "youtube.com" || host.endsWith(".youtube.com") -> {
          uri?.getQueryParameter("v")?.takeIf { it.isNotBlank() }
            ?: uri?.pathSegments?.let { segs ->
              val idx = segs.indexOfFirst { it == "shorts" || it == "live" || it == "embed" }
              if (idx >= 0 && idx + 1 < segs.size) segs[idx + 1].takeIf { it.isNotBlank() } else null
            }
        }
        else -> null
      }

    val youtubePackages =
      if (youtubeVideoId != null || host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")) {
        findMetadataPreset("youtube")?.packageNames.orEmpty()
      } else {
        emptyList()
      }

    val resolvedPackages =
      buildList {
        addAll(cleanDetected)
        addAll(youtubePackages)
        if (domainMatch != null) addAll(domainMatch.first)
      }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    val nativeCandidates =
      buildList {
        if (youtubeVideoId != null) {
          add("vnd.youtube://$youtubeVideoId")
          resolvedPackages.forEach { pkg ->
            add(
              "intent://www.youtube.com/watch?v=$youtubeVideoId#Intent;scheme=https;action=android.intent.action.VIEW;package=$pkg;end"
            )
          }
        }
        if (hostAndPath.isNotEmpty() && (scheme == "http" || scheme == "https")) {
          resolvedPackages.forEach { pkg ->
            add(
              "intent://$hostAndPath#Intent;scheme=$scheme;action=android.intent.action.VIEW;package=$pkg;end"
            )
          }
        }
      }.distinct()

    return OttLaunchPlan(
      nativeCandidates = nativeCandidates,
      browserFallback =
        if (youtubeVideoId != null) "https://www.youtube.com/watch?v=$youtubeVideoId"
        else normalized.takeIf { it.isNotBlank() },
    )
  }

  private fun extractHost(url: String): String {
    val parsed = runCatching { url.trim().toUri() }.getOrNull() ?: return ""
    return parsed.host?.lowercase()?.removePrefix("www.").orEmpty()
  }

  fun suggestBadge(name: String): String {
    val words =
      name
        .trim()
        .split(Regex("\\s+"))
        .map { it.filter(Char::isLetterOrDigit) }
        .filter { it.isNotEmpty() }
    if (words.isEmpty()) return "TV"
    return when (words.size) {
      1 -> words[0].take(2).uppercase()
      else -> words.take(3).map { it.first() }.joinToString("").uppercase()
    }
  }
}
