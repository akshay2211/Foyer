package com.foyerlauncher.foyer.ai.router

import android.util.Log
import com.foyerlauncher.foyer.ai.engine.AI_TAG

/**
 * The grounding gate: a *model-produced* step with side effects (an alarm set
 * silently, a chat opened, a call dialled) must be anchored by words the user
 * actually said. A small model forced to pick from an action menu will
 * sometimes substitute the nearest-sounding action for a request it can't
 * serve ("turn on flashlight" → alarm); slot validation can't catch that —
 * the hallucinated slots are perfectly valid. This can, deterministically.
 *
 * Only side-effectful intents are vetted; answers, app opens and searches pass
 * through (wrongly opening Spotify is visible and harmless; a silent 7am alarm
 * is not). Applied to LLM output only — Tier-0 plans are grounded by
 * construction, their regexes *are* the anchor words.
 */
fun vetPlan(
    plan: Plan,
    query: String,
): Plan {
    val q = query.lowercase()
    val tokens = q.split(Regex("[^a-z0-9']+")).filter { it.isNotBlank() }

    fun anchored(stems: Set<String>) = tokens.any { t -> stems.any { t.startsWith(it) } }
    return plan.filter { intent ->
        val ok =
            when (intent) {
                is AiIntent.SetAlarm -> anchored(ALARM_STEMS) || TIME_PHRASE.containsMatchIn(q)
                is AiIntent.SetTimer -> anchored(TIMER_STEMS) || TIME_PHRASE.containsMatchIn(q)
                is AiIntent.Call -> anchored(CALL_STEMS)
                is AiIntent.Message -> anchored(MESSAGE_STEMS)
                is AiIntent.Email -> anchored(EMAIL_STEMS)
                is AiIntent.CreateEvent -> anchored(EVENT_STEMS)
                is AiIntent.Capture -> anchored(CAPTURE_STEMS)
                is AiIntent.Flashlight -> anchored(FLASHLIGHT_STEMS)
                is AiIntent.Volume -> anchored(VOLUME_STEMS)
                is AiIntent.Media -> anchored(MEDIA_STEMS)
                else -> true
            }
        if (!ok) Log.w(AI_TAG, "vet: dropped ungrounded $intent for \"$query\"")
        ok
    }
}

// Stems, not words — "texting" anchors "text", "scheduled" anchors "schedul".
// Generous on purpose (incl. common Hinglish verbs — the assistant already
// accepts "haan"/"nahi"): a false *negative* only costs a fallback round-trip,
// a false positive silently mutates phone state. Deliberately absent: stems so
// generic they anchor anything ("stop", "play", "set") — those would re-admit
// exactly the substitution class this gate exists to drop.
private val ALARM_STEMS = setOf("alarm", "wake", "remind", "utha", "jaga", "laga")
private val TIMER_STEMS = setOf("timer", "countdown", "remind")
private val CALL_STEMS = setOf("call", "dial", "phone", "ring", "bula", "lagao")
private val MESSAGE_STEMS = setOf("messag", "msg", "text", "whatsapp", "sms", "send", "tell", "reply", "bhej", "bol", "likh")
private val EMAIL_STEMS = setOf("email", "mail")
private val EVENT_STEMS = setOf("calendar", "event", "meeting", "schedul", "appointment", "remind", "invite")
private val CAPTURE_STEMS = setOf("photo", "pictur", "selfie", "video", "record", "captur", "camera", "click", "snap", "shoot")
private val FLASHLIGHT_STEMS = setOf("flash", "torch", "light")
private val VOLUME_STEMS = setOf("volume", "loud", "quiet", "mute", "unmute", "silen", "vibrat", "sound", "ring", "awaaz")
private val MEDIA_STEMS = setOf("pause", "resume", "next", "skip", "previous", "prev", "song", "track", "music", "gaana", "baja")

/** "at 7", "7:30 pm", "in 10 minutes" — an explicit time anchors alarm/timer too. */
private val TIME_PHRASE =
    Regex(
        "\\b\\d{1,2}:\\d{2}\\b" +
            "|\\b\\d{1,2}\\s*(am|pm|a\\.m|p\\.m|o'?clock)\\b" +
            "|\\b(in|for)\\s+(a|an|\\d+)\\s*(minute|min|second|sec|hour|hr)s?\\b",
    )
