package com.foyerlauncher.foyer.ai.router

/**
 * The capability catalog — the single source of truth for what the on-device
 * model is allowed to do. Every entry is a *typed template*: the model only
 * picks an `action` id and fills the declared slots; it never authors a raw
 * Android Intent. Construction, validation and safety all live in Kotlin
 * ([CommandRouter]), so a hallucinated or malformed reply can at worst fail to
 * build — never fire something arbitrary.
 *
 * This list generates:
 *  - the "allowed actions" block in the prompts, and
 *  - the few-shot examples,
 * so adding a capability is a one-line change instead of editing four places.
 */
data class Capability(
    val id: String,
    /** The JSON shape shown to the model. */
    val schema: String,
    /** Few-shot pairs: user utterance -> the JSON the model should emit. */
    val shots: List<Pair<String, String>> = emptyList(),
)

val CAPABILITIES: List<Capability> =
    listOf(
        Capability(
            "open_app",
            """{"action":"open_app","app":"<installed app name>"}""",
            listOf("open camera" to """{"action":"open_app","app":"Camera"}"""),
        ),
        Capability("alarm", """{"action":"alarm","hour":<0-23>,"minute":<0-59>}"""),
        Capability("timer", """{"action":"timer","seconds":<int>,"label":"<optional>"}"""),
        Capability(
            "flashlight",
            """{"action":"flashlight","on":true|false}""",
            listOf(
                "turn on the flashlight" to """{"action":"flashlight","on":true}""",
                "torch off" to """{"action":"flashlight","on":false}""",
            ),
        ),
        Capability("call", """{"action":"call","number":"<digits>"}"""),
        Capability(
            "setting",
            """{"action":"setting","key":"${ActionRegistry.keyList()}"}""",
            listOf("where can i enable usb debugging" to """{"action":"setting","key":"developer"}"""),
        ),
        Capability(
            "volume",
            """{"action":"volume","direction":"up|down|mute|unmute|set","percent":<0-100 only with set>,"stream":"media|ring|alarm"}""",
            listOf(
                "volume up" to """{"action":"volume","direction":"up"}""",
                "set media volume to 50%" to """{"action":"volume","direction":"set","percent":50,"stream":"media"}""",
                "put the phone on vibrate" to """{"action":"volume","direction":"mute"}""",
            ),
        ),
        Capability(
            "media",
            """{"action":"media","control":"pause|next|previous"}""",
            listOf(
                "pause the music" to """{"action":"media","control":"pause"}""",
                "next song" to """{"action":"media","control":"next"}""",
            ),
        ),
        Capability(
            "app_info",
            """{"action":"app_info","app":"<installed app name>"}""",
            listOf("app info for whatsapp" to """{"action":"app_info","app":"WhatsApp"}"""),
        ),
        Capability(
            "message",
            """{"action":"message","app":"whatsapp|sms","to":"<contact or number>","text":"<the message you write>"}""",
            listOf(
                "whatsapp mom that i'll be home late" to
                    """{"action":"message","app":"whatsapp","to":"mom","text":"Hi mom, I'll be home late tonight."}""",
                // Teaches that "open <app> and message/send … to <contact>" is ONE message action.
                "open whatsapp and send hello to Mitali" to
                    """{"action":"message","app":"whatsapp","to":"Mitali","text":"Hello"}""",
                "open whatsapp and message John i'm on my way" to
                    """{"action":"message","app":"whatsapp","to":"John","text":"I'm on my way."}""",
            ),
        ),
        Capability("email", """{"action":"email","to":"<email or name>","subject":"<subject>","text":"<body you write>"}"""),
        Capability(
            "navigate",
            """{"action":"navigate","to":"<place>"}""",
            listOf("navigate to the airport" to """{"action":"navigate","to":"airport"}"""),
        ),
        Capability("map", """{"action":"map","query":"<place or category>"}"""),
        Capability(
            "play",
            """{"action":"play","query":"<song or artist>"}""",
            listOf("play despacito" to """{"action":"play","query":"despacito"}"""),
        ),
        Capability("capture", """{"action":"capture","kind":"photo|video"}"""),
        Capability("event", """{"action":"event","title":"<title>","when":"<optional natural time>"}"""),
        Capability("note", """{"action":"note","text":"<content>"}"""),
        Capability("web", """{"action":"web","query":"<text>"}"""),
        Capability(
            "answer",
            """{"action":"answer","text":"<short answer>"}""",
            listOf("what is 24 times 7" to """{"action":"answer","text":"168"}"""),
        ),
        Capability(
            // The escape hatch: a clear request no capability serves. Without it a
            // small model substitutes the nearest action instead (the flashlight→alarm
            // class of bug) — saying "can't" must be a first-class choice.
            "unsupported",
            """{"action":"unsupported","what":"<the thing you cannot do>"}""",
            listOf(
                "take a screenshot" to """{"action":"unsupported","what":"screenshots"}""",
                "turn on the tv" to """{"action":"unsupported","what":"controlling your tv"}""",
            ),
        ),
        Capability(
            "find_apps",
            """{"action":"find_apps","query":"<category, keyword, or what the app is for>"}""",
            listOf(
                "how many music apps do i have" to """{"action":"find_apps","query":"music"}""",
                "list all my games" to """{"action":"find_apps","query":"games"}""",
                "which app do i use to scan documents" to """{"action":"find_apps","query":"scan documents"}""",
            ),
        ),
    )

/** The allowed-actions block for the prompt, generated from the catalog. */
fun allowedActionsBlock(): String = CAPABILITIES.joinToString("\n") { it.schema }

/**
 * The few-shot block, generated from the catalog. Uses a flat `"input" -> json`
 * form (not a User:/Assistant: transcript) so a small model demonstrates the
 * mapping without being taught to role-play extra conversation turns.
 */
fun fewShotBlock(): String = CAPABILITIES.flatMap { it.shots }.joinToString("\n") { (user, json) -> "\"$user\" -> $json" }
