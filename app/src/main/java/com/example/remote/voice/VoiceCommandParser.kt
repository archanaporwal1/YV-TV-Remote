package com.example.remote.voice

import com.example.proto.remote.RemoteKeyCode
import com.example.remote.data.TvAppShortcut
import com.example.remote.data.TvAppShortcuts
import com.example.remote.feedback.FeedbackCue

sealed class ParsedVoiceCommand {
  data class SendKey(
    val keyCode: RemoteKeyCode,
    val label: String,
    val cue: FeedbackCue = FeedbackCue.NAV_TICK,
  ) : ParsedVoiceCommand()

  data class SendKeySequence(
    val keys: List<RemoteKeyCode>,
    val label: String,
    val cue: FeedbackCue = FeedbackCue.NAV_TICK,
  ) : ParsedVoiceCommand()

  data class OpenOttApp(
    val shortcut: TvAppShortcut,
    val label: String,
  ) : ParsedVoiceCommand()

  data class SearchTv(
    val query: String,
    val label: String,
  ) : ParsedVoiceCommand()

  data class SearchInOttApp(
    val shortcut: TvAppShortcut,
    val query: String,
    val label: String,
  ) : ParsedVoiceCommand()
}

object VoiceCommandParser {

  private val politePrefixes = listOf("please ", "can you ", "could you ", "hey tv ")
  private val ottVerbs = listOf("open ", "launch ", "start ", "run ", "watch ", "switch to ", "go to ")
  private val defaultVoiceShortcuts: List<TvAppShortcut> by lazy {
    (
      TvAppShortcuts.all +
        TvAppShortcuts.popularAddableCatalog +
        listOfNotNull(
          TvAppShortcuts.findMetadataPreset("play_store"),
          TvAppShortcuts.findMetadataPreset("web_search"),
        )
      ).distinctBy { it.id }
  }

  fun parse(
    transcript: String,
    availableShortcuts: List<TvAppShortcut> = defaultVoiceShortcuts,
  ): ParsedVoiceCommand? {
    val raw = transcript.trim()
    if (raw.isEmpty()) return null

    var strippedRaw = raw
    var changed = true
    while (changed) {
      changed = false
      val lower = strippedRaw.lowercase()
      for (prefix in politePrefixes) {
        if (lower.startsWith(prefix)) {
          strippedRaw = strippedRaw.substring(prefix.length).trimStart()
          changed = true
          break
        }
      }
    }

    val normalizedBeforeTvWake =
      strippedRaw
        .lowercase()
        .replace(Regex("[^a-z0-9+\\s]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    if (normalizedBeforeTvWake.isEmpty()) return null

    // 1. Direct TV key & playback commands (preserve compound "tv av", "tv input", "tv settings")
    matchDirectKeyCommand(normalizedBeforeTvWake)?.let { return it }

    val normalized =
      if (normalizedBeforeTvWake.startsWith("tv ")) {
        normalizedBeforeTvWake.removePrefix("tv ").trim()
      } else {
        normalizedBeforeTvWake
      }

    if (normalized.isEmpty()) return null

    if (normalized != normalizedBeforeTvWake) {
      matchDirectKeyCommand(normalized)?.let { return it }
    }

    // 1b. Direct TV channel number commands ("channel 5", "tune to 24")
    matchChannelNumberCommand(normalized)?.let { return it }

    // 1c. App-targeted search ("search stranger things on netflix", "play lofi beats on youtube")
    matchSearchInAppCommand(normalized, availableShortcuts)?.let { return it }

    // 1d. Global TV search queries ("search stranger things", "search for cricket")
    matchSearchCommand(normalized)?.let { return it }

    // 2. OTT app launch commands ("open netflix", "launch youtube", or exact app name)
    for (verb in ottVerbs) {
      if (normalized.startsWith(verb)) {
        val targetName = normalized.removePrefix(verb).trim()
        findMatchingShortcut(targetName, availableShortcuts)?.let { shortcut ->
          return ParsedVoiceCommand.OpenOttApp(
            shortcut = shortcut,
            label = "Open ${shortcut.name}",
          )
        }
      }
    }

    // Also allow saying just the app name directly (e.g. "Netflix", "YouTube", "Disney Hotstar")
    findMatchingShortcut(normalized, availableShortcuts, exactOrAliasOnly = true)?.let { shortcut ->
      return ParsedVoiceCommand.OpenOttApp(
        shortcut = shortcut,
        label = "Open ${shortcut.name}",
      )
    }

    return null
  }

  private fun matchDirectKeyCommand(normalized: String): ParsedVoiceCommand.SendKey? {
    return when (normalized) {
      "volume up", "louder", "turn up volume", "turn up the volume", "turn the volume up",
      "increase volume", "increase the volume", "raise volume", "sound up" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_VOLUME_UP, "Volume Up", FeedbackCue.NAV_TICK)

      "volume down", "quieter", "softer", "turn down volume", "turn down the volume",
      "turn the volume down", "decrease volume", "decrease the volume", "lower volume", "sound down" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_VOLUME_DOWN, "Volume Down", FeedbackCue.NAV_TICK)

      "mute", "unmute", "mute tv", "mute the tv", "mute volume", "mute audio",
      "unmute tv", "unmute the tv", "toggle mute", "silence" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_VOLUME_MUTE, "Mute Toggle", FeedbackCue.BACK_HOME)

      "channel up", "next channel" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_CHANNEL_UP, "Channel Up", FeedbackCue.NAV_TICK)

      "channel down", "previous channel", "last channel" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_CHANNEL_DOWN, "Channel Down", FeedbackCue.NAV_TICK)

      "play", "pause", "play pause", "resume", "resume playback", "pause playback",
      "pause video", "play video", "pause tv", "pause the tv", "play tv", "play the tv",
      "resume tv", "resume the tv", "pause movie", "play movie" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MEDIA_PLAY_PAUSE, "Play / Pause", FeedbackCue.CONFIRM_CHIME)

      "stop", "stop playback", "stop video" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MEDIA_STOP, "Stop Playback", FeedbackCue.BACK_HOME)

      "next", "next track", "next episode", "next video", "skip" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MEDIA_NEXT, "Next", FeedbackCue.NAV_TICK)

      "previous", "previous track", "previous episode", "previous video", "replay", "restart" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MEDIA_PREVIOUS, "Previous", FeedbackCue.NAV_TICK)

      "rewind", "skip back", "seek back", "go backward" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MEDIA_REWIND, "Rewind", FeedbackCue.NAV_TICK)

      "fast forward", "forward", "skip forward", "seek forward" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MEDIA_FAST_FORWARD, "Fast Forward", FeedbackCue.NAV_TICK)

      "home", "go home", "home screen", "go to home", "go to home screen",
      "home page", "tv home", "press home" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_HOME, "Home", FeedbackCue.BACK_HOME)

      "back", "go back", "return", "press back", "exit", "close", "close app" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_BACK, "Back", FeedbackCue.BACK_HOME)

      "menu", "open menu", "options" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_MENU, "Menu", FeedbackCue.NAV_TICK)

      "search", "open search", "tv search", "search tv", "search on tv" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_SEARCH, "TV Search", FeedbackCue.NAV_TICK)

      "input", "hdmi", "hdmi input", "source", "switch input", "change input", "change source",
      "tv input", "tv av", "av input", "av source", "tv source", "tv av hdmi", "input source" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT, "Input Source", FeedbackCue.NAV_TICK)

      "live tv", "watch live tv", "tv mode", "switch to tv", "switch to live tv", "antenna", "cable tv" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV, "Live TV", FeedbackCue.NAV_TICK)

      "hdmi 1", "hdmi one", "switch to hdmi 1", "switch to hdmi one", "go to hdmi 1", "input hdmi 1" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_1, "HDMI 1", FeedbackCue.CONFIRM_CHIME)

      "hdmi 2", "hdmi two", "switch to hdmi 2", "switch to hdmi two", "go to hdmi 2", "input hdmi 2" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_2, "HDMI 2", FeedbackCue.CONFIRM_CHIME)

      "hdmi 3", "hdmi three", "switch to hdmi 3", "switch to hdmi three", "go to hdmi 3", "input hdmi 3" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_3, "HDMI 3", FeedbackCue.CONFIRM_CHIME)

      "hdmi 4", "hdmi four", "switch to hdmi 4", "switch to hdmi four", "go to hdmi 4", "input hdmi 4" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_HDMI_4, "HDMI 4", FeedbackCue.CONFIRM_CHIME)

      "av", "av 1", "av one", "composite", "composite 1", "switch to av", "switch to av 1" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_1, "AV 1", FeedbackCue.CONFIRM_CHIME)

      "av 2", "av two", "composite 2", "switch to av 2" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_COMPOSITE_2, "AV 2", FeedbackCue.CONFIRM_CHIME)

      "component", "component 1", "switch to component" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_COMPONENT_1, "Component 1", FeedbackCue.CONFIRM_CHIME)

      "vga", "vga 1", "pc input", "switch to vga" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_TV_INPUT_VGA_1, "VGA Input", FeedbackCue.CONFIRM_CHIME)

      "set top box", "stb", "stb input", "cable box" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_STB_INPUT, "Set-Top Box", FeedbackCue.CONFIRM_CHIME)

      "avr", "avr input", "receiver", "soundbar input" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_AVR_INPUT, "AVR Input", FeedbackCue.CONFIRM_CHIME)

      "info", "tv info", "show info", "program info" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_INFO, "TV Info", FeedbackCue.NAV_TICK)

      "all apps", "apps", "app drawer", "tv apps" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_ALL_APPS, "All Apps", FeedbackCue.NAV_TICK)

      "power", "power off", "power on", "power off tv", "power on tv",
      "turn off", "turn off tv", "turn off the tv", "turn off television", "turn off the television",
      "turn on", "turn on tv", "turn on the tv", "turn on television", "turn on the television",
      "switch off", "switch off tv", "switch on", "switch on tv", "wake up", "sleep" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_POWER, "Power Toggle", FeedbackCue.POWER_OR_APP)

      "settings", "open settings", "tv settings", "open tv settings", "go to settings" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_SETTINGS, "TV Settings", FeedbackCue.NAV_TICK)

      "captions", "subtitles", "toggle captions", "toggle subtitles", "captions on", "captions off", "subtitles on", "subtitles off", "closed captions" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_CAPTIONS, "Captions", FeedbackCue.NAV_TICK)

      "guide", "open guide", "tv guide", "channel guide", "tv listings" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_GUIDE, "TV Guide", FeedbackCue.NAV_TICK)

      "ok", "okay", "select", "enter", "enter key", "press ok", "press enter", "press select", "confirm", "click" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_DPAD_CENTER, "Select OK", FeedbackCue.CONFIRM_CHIME)

      "up", "move up", "scroll up", "go up" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_DPAD_UP, "D-Pad Up", FeedbackCue.NAV_TICK)

      "down", "move down", "scroll down", "go down" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_DPAD_DOWN, "D-Pad Down", FeedbackCue.NAV_TICK)

      "left", "move left", "go left" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_DPAD_LEFT, "D-Pad Left", FeedbackCue.NAV_TICK)

      "right", "move right", "go right" ->
        ParsedVoiceCommand.SendKey(RemoteKeyCode.KEYCODE_DPAD_RIGHT, "D-Pad Right", FeedbackCue.NAV_TICK)

      else -> null
    }
  }

  private fun matchChannelNumberCommand(normalized: String): ParsedVoiceCommand.SendKeySequence? {
    val match = Regex("^(?:channel|tune to|go to channel|switch to channel)\\s+(\\d{1,4})$").matchEntire(normalized)
      ?: return null
    val digits = match.groupValues[1]
    val keys =
      digits.map { ch ->
        when (ch) {
          '0' -> RemoteKeyCode.KEYCODE_0
          '1' -> RemoteKeyCode.KEYCODE_1
          '2' -> RemoteKeyCode.KEYCODE_2
          '3' -> RemoteKeyCode.KEYCODE_3
          '4' -> RemoteKeyCode.KEYCODE_4
          '5' -> RemoteKeyCode.KEYCODE_5
          '6' -> RemoteKeyCode.KEYCODE_6
          '7' -> RemoteKeyCode.KEYCODE_7
          '8' -> RemoteKeyCode.KEYCODE_8
          else -> RemoteKeyCode.KEYCODE_9
        }
      }
    return ParsedVoiceCommand.SendKeySequence(
      keys = keys,
      label = "Channel $digits",
      cue = FeedbackCue.NAV_TICK,
    )
  }

  private fun matchSearchInAppCommand(
    normalized: String,
    availableShortcuts: List<TvAppShortcut>,
  ): ParsedVoiceCommand.SearchInOttApp? {
    val trailingAppMatch =
      Regex("^(?:search for|search|find|play|watch)\\s+(.+?)\\s+(?:on|in)\\s+(.+)$")
        .matchEntire(normalized)
    if (trailingAppMatch != null) {
      val query = trailingAppMatch.groupValues[1].trim()
      val appPart = trailingAppMatch.groupValues[2].trim()
      if (query.isNotEmpty() && appPart.isNotEmpty()) {
        findMatchingShortcut(appPart, availableShortcuts, exactOrAliasOnly = true)?.let { shortcut ->
          return ParsedVoiceCommand.SearchInOttApp(
            shortcut = shortcut,
            query = query,
            label = "Search ${shortcut.name} for \"$query\"",
          )
        }
      }
    }

    val leadingAppMatch =
      Regex("^search\\s+(.+?)\\s+for\\s+(.+)$")
        .matchEntire(normalized)
    if (leadingAppMatch != null) {
      val appPart = leadingAppMatch.groupValues[1].trim()
      val query = leadingAppMatch.groupValues[2].trim()
      if (query.isNotEmpty() && appPart.isNotEmpty()) {
        findMatchingShortcut(appPart, availableShortcuts, exactOrAliasOnly = true)?.let { shortcut ->
          return ParsedVoiceCommand.SearchInOttApp(
            shortcut = shortcut,
            query = query,
            label = "Search ${shortcut.name} for \"$query\"",
          )
        }
      }
    }

    return null
  }

  private fun matchSearchCommand(normalized: String): ParsedVoiceCommand.SearchTv? {
    val prefixes = listOf("search for ", "search on tv for ", "search tv for ", "find ", "search ")
    for (prefix in prefixes) {
      if (normalized.startsWith(prefix)) {
        val query = normalized.removePrefix(prefix).trim()
        if (query.isNotEmpty()) {
          return ParsedVoiceCommand.SearchTv(
            query = query,
            label = "Search \"$query\"",
          )
        }
      }
    }
    return null
  }

  private fun findMatchingShortcut(
    spokenTarget: String,
    shortcuts: List<TvAppShortcut>,
    exactOrAliasOnly: Boolean = false,
  ): TvAppShortcut? {
    val clean = spokenTarget.replace(Regex("[^a-z0-9+\\s]"), " ").replace(Regex("\\s+"), " ").trim()
    if (clean.isEmpty()) return null
    val compactSpoken = clean.replace(" ", "")

    val aliases =
      mapOf(
        "youtube tv" to "youtube",
        "amazon prime" to "prime_video",
        "prime" to "prime_video",
        "prime video" to "prime_video",
        "hotstar" to "hotstar",
        "jiohotstar" to "hotstar",
        "jio hotstar" to "hotstar",
        "disney hotstar" to "hotstar",
        "disney plus" to "hotstar",
        "disney+ hotstar" to "hotstar",
        "disney" to "hotstar",
        "jio cinema" to "jiocinema",
        "jio tv" to "jiotv",
        "sony liv" to "sonyliv",
        "zee 5" to "zee5",
        "zee five" to "zee5",
        "sun next" to "sunnxt",
        "airtel xstream" to "airtel_xstream",
        "airtel xstream play" to "airtel_xstream",
        "airtel extreme" to "airtel_xstream",
        "tata play" to "tata_play_binge",
        "tata play binge" to "tata_play_binge",
        "tata sky binge" to "tata_play_binge",
        "mx player" to "mx_player",
        "amazon mx player" to "mx_player",
        "lionsgate" to "lionsgate_play",
        "lionsgate play" to "lionsgate_play",
        "shemaroo" to "shemaroome",
        "shemaroo me" to "shemaroome",
        "eros now" to "eros_now",
        "manorama max" to "manoramamax",
        "etv win" to "etv_win",
        "jio saavn" to "jiosaavn",
        "saavn" to "jiosaavn",
        "apple tv" to "apple_tv",
        "apple tv plus" to "apple_tv",
        "discovery plus" to "discovery_plus",
        "fan code" to "fancode",
        "hbo max" to "max",
        "play store" to "play_store",
        "google play" to "play_store",
        "google play store" to "play_store",
        "browser" to "web_search",
        "tv browser" to "web_search",
        "web browser" to "web_search",
      )

    aliases[clean]?.let { aliasId ->
      shortcuts.firstOrNull { it.id == aliasId }?.let { return it }
    }

    shortcuts.firstOrNull { shortcut ->
      val normalizedName = shortcut.name.lowercase().replace(Regex("[^a-z0-9+\\s]"), " ").replace(Regex("\\s+"), " ").trim()
      val compactName = normalizedName.replace(" ", "")
      normalizedName == clean ||
        compactName == compactSpoken ||
        shortcut.id.replace("_", "") == compactSpoken
    }?.let { return it }

    if (exactOrAliasOnly) return null

    return shortcuts.firstOrNull { shortcut ->
      val normalizedName = shortcut.name.lowercase().replace(Regex("[^a-z0-9+\\s]"), " ").replace(Regex("\\s+"), " ").trim()
      normalizedName.contains(clean) || clean.contains(normalizedName)
    }
  }
}
