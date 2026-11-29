package com.foyerlauncher.foyer.ai.router

/**
 * Tier-0 deterministic router. The obvious ~70% of launcher commands — "open X",
 * "call <number>", "set alarm for 7", "set a 10 minute timer", "turn on wifi" —
 * don't need an LLM. This resolves them in microseconds with no model load, so
 * the model only ever runs for compositional, conversational or ambiguous input.
 *
 * It is deliberately conservative: it fires only on high-confidence matches and
 * bails (returns null) on anything compound ("… and …"), a contact-name call,
 * or an unresolved app — those fall through to the model.
 */
fun fastRoute(
    query: String,
    index: AppIndex,
): Plan? {
    val q = query.trim().lowercase()
    if (q.isEmpty()) return null

    // Exact settings-alias match BEFORE the compound bail: screens like the
    // Pixel's "Display & touch" contain "and"/"&" in their own names, and must
    // not be mistaken for a two-clause plan ("open display and touch" is one
    // settings screen, not two actions). Exact-phrase only, so a genuine
    // compound like "turn on wifi and open spotify" still reaches the model.
    ActionRegistry.settingKey(q)?.let { return listOf(AiIntent.OpenSetting(it)) }
    settingsPhrase(q)?.let { ActionRegistry.settingKey(it)?.let { key -> return listOf(AiIntent.OpenSetting(key)) } }

    // Anything joining two clauses is a plan — let the model compose it.
    if (" and " in q || "," in q || " then " in q) return null

    // Inventory questions about installed apps ("how many music apps", "list my
    // games") — answered locally, never guessed by the model (SoT §6). Guarded
    // against usage-style questions (those are a future feature).
    if (!q.contains("use") && !q.contains("using") && !q.contains("time") && !q.contains("most")) {
        Regex("^(?:how many|list all|list my|list|which|what|show me)\\s+(.*?)\\bapps?\\b.*$").find(q)?.let { m ->
            return listOf(
                AiIntent.FindApps(
                    m.groupValues[1]
                        .trim()
                        .removePrefix("my ")
                        .trim(),
                ),
            )
        }
    }

    // Flashlight/torch — driven directly by the launcher (CameraManager), not a
    // settings screen and never the model. "turn on the flashlight", "torch off",
    // bare "torch" toggles.
    FLASHLIGHT.find(q)?.let { m ->
        val verb = m.groupValues[1]
        val word = m.groupValues[2].ifEmpty { m.groupValues[3] }
        val on =
            when {
                word == "on" || verb == "enable" || verb == "start" -> true
                word == "off" || verb == "disable" || verb == "stop" -> false
                else -> null // toggle
            }
        return listOf(AiIntent.Flashlight(on))
    }

    // Volume & media transport — AudioManager, zero permission, no model.
    VOLUME_UPDOWN.find(q)?.let { m ->
        val word = m.groupValues.drop(1).first { it.isNotEmpty() }
        return listOf(AiIntent.Volume(if (word == "up" || word == "louder") VolumeOp.UP else VolumeOp.DOWN))
    }
    VOLUME_SET.find(q)?.let { m ->
        val pct = m.groupValues[2].toIntOrNull()
        if (pct != null && pct in 0..100) {
            val stream = m.groupValues[1].let { if (it == "music") "media" else it }.ifBlank { "media" }
            return listOf(AiIntent.Volume(VolumeOp.SET, pct, if (stream == "ringer") "ring" else stream))
        }
    }
    MUTE.find(q)?.let { m ->
        val unmute = m.groupValues[1] in setOf("unmute", "sound on", "ring mode")
        return listOf(AiIntent.Volume(if (unmute) VolumeOp.UNMUTE else VolumeOp.MUTE))
    }
    if (MEDIA_PAUSE.matches(q)) return listOf(AiIntent.Media(MediaKey.PLAY_PAUSE))
    if (MEDIA_NEXT.matches(q)) return listOf(AiIntent.Media(MediaKey.NEXT))
    if (MEDIA_PREV.matches(q)) return listOf(AiIntent.Media(MediaKey.PREVIOUS))

    // "app info for whatsapp" — the system App info page, resolved on-device.
    APP_INFO.find(q)?.let { m ->
        val name =
            m.groupValues
                .drop(1)
                .firstOrNull { it.isNotEmpty() }
                ?.trim()
                .orEmpty()
        // A truncated "app info for" backtracks the connector into the name slot.
        if (name in setOf("for", "about", "of")) return null
        val r = index.lookup(name)
        return when {
            r.app == null && r.candidates.isEmpty() && name.isNotBlank() -> listOf(AiIntent.AppNotFound(name))
            r.app == null -> null
            else -> listOf(AiIntent.AppInfo(r.app))
        }
    }

    Regex("^(?:open|launch|start|run|go to|show)\\s+(?:the\\s+)?(.+?)(?:\\s+app)?$").find(q)?.let { m ->
        val name = m.groupValues[1].trim()
        // "open developer options" / "open wifi settings" resolve to a system action,
        // not an installed app.
        ActionRegistry.settingKey(name)?.let { return listOf(AiIntent.OpenSetting(it)) }
        val r = index.lookup(name)
        // Resolve the app entirely on-device (no model call): confident → open now;
        // ambiguous → carry candidates so the UI asks "did you mean…?"; not installed
        // → say so. Only a blank/degenerate lookup falls through to the model.
        return when {
            r.app == null && r.candidates.isEmpty() && name.isNotBlank() -> listOf(AiIntent.AppNotFound(name))
            r.app == null -> null
            r.confident -> listOf(AiIntent.OpenApp(r.app, true))
            else -> listOf(AiIntent.OpenApp(r.app, false, r.candidates.ifEmpty { listOf(r.app) }))
        }
    }

    Regex("^(?:call|dial)\\s+([0-9+\\-\\s]+)$").find(q)?.let { m ->
        val number = m.groupValues[1].filter { it.isDigit() || it == '+' }
        return if (number.count { it.isDigit() } >= 3) listOf(AiIntent.Call(number)) else null
    }

    Regex("^set (?:an? )?alarm for (\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)?$").find(q)?.let { m ->
        var h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toIntOrNull() ?: 0
        when (m.groupValues[3]) {
            "pm" -> if (h < 12) h += 12
            "am" -> if (h == 12) h = 0
        }
        return if (h in 0..23 && min in 0..59) listOf(AiIntent.SetAlarm(h, min)) else null
    }

    Regex("^set (?:a )?timer for (\\d+)\\s*(hour|hr|min|minute|sec|second)s?$").find(q)?.let { m ->
        val n = m.groupValues[1].toInt()
        val secs =
            when (m.groupValues[2]) {
                "hour", "hr" -> n * 3600
                "min", "minute" -> n * 60
                else -> n
            }
        return if (secs in 1..86_400) listOf(AiIntent.SetTimer(secs, null)) else null
    }

    return null
}

/**
 * A settings request with its command verb stripped ("turn on wifi" → "wifi",
 * "take me to display & touch" → "display & touch"), or null when no verb
 * prefix applied — the bare phrase was already checked directly.
 */
private fun settingsPhrase(q: String): String? {
    val stripped =
        q
            .removePrefix("turn on ")
            .removePrefix("turn off ")
            .removePrefix("toggle ")
            .removePrefix("enable ")
            .removePrefix("disable ")
            .removePrefix("open ")
            .removePrefix("go to ")
            .removePrefix("show me ")
            .removePrefix("take me to ")
            .trim()
    return stripped.takeIf { it != q }
}

/** "turn on (the) flashlight", "switch the torch off", "enable torch", "flashlight". */
private val FLASHLIGHT =
    Regex(
        "^(?:(turn|switch|put|toggle|enable|disable|start|stop)\\s+)?(on|off)?\\s*" +
            "(?:the\\s+|my\\s+)?(?:flash\\s?light|torch)\\s*(on|off)?$",
    )

/** "volume up", "turn the volume down", "turn up the volume", "louder". */
private val VOLUME_UPDOWN =
    Regex("^(?:turn\\s+)?(?:the\\s+)?volume\\s+(up|down)$|^turn\\s+(up|down)\\s+(?:the\\s+)?volume$|^(louder|quieter)$")

/** "set volume to 50", "media volume 50%", "ring volume to 30 percent". */
private val VOLUME_SET =
    Regex("^(?:set\\s+)?(media|music|ring|ringer|alarm)?\\s*volume\\s+(?:to\\s+)?(\\d{1,3})\\s*(?:%|percent)?$")

/** Mute goes to vibrate (full silent needs DND access); unmute restores normal. */
private val MUTE =
    Regex(
        "^(mute|silence|silent mode|vibrate mode|unmute|sound on|ring mode)" +
            "(?:\\s+(?:the\\s+)?(?:phone|ringer|sound))?$|^put (?:the )?phone on vibrate$",
    )

// "play …" deliberately absent: with no active media session a bare media key
// is a silent no-op, while the model's "play" capability opens the player.
private val MEDIA_PAUSE =
    Regex("^(?:pause|resume)(?:\\s+(?:the\\s+)?(?:music|song|playback|media))?$|^stop\\s+(?:the\\s+)?(?:music|playback|media)$")

private val MEDIA_NEXT = Regex("^(?:next|skip)\\s+(?:(?:this|the)\\s+)?(?:song|track)$|^skip$")

private val MEDIA_PREV = Regex("^(?:previous|prev|last)\\s+(?:song|track)$|^go\\s+back\\s+a\\s+(?:song|track)$")

/** "app info (for) whatsapp", "details about spotify". */
private val APP_INFO = Regex("^app\\s*info(?:\\s+(?:for|about|of))?\\s+(.+)$|^(?:info|details)\\s+(?:for|about|of)\\s+(.+)$")
