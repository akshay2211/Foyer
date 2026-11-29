package com.foyerlauncher.foyer.ai.router

/** Broad grouping for a system action, for future filtering/retrieval (§12). */
enum class ActionCategory { SYSTEM, CONNECTIVITY, DISPLAY, PRIVACY, DEVELOPER, POWER }

/**
 * One supported deterministic system action. [id] is the stable settings key the
 * executor ([settingAction] in CommandRouter) maps to a public Android Intent.
 */
data class ActionDefinition(
    val id: String,
    val aliases: List<String>,
    val description: String,
    val category: ActionCategory,
)

/**
 * The central deterministic registry of supported system/settings actions (§12).
 * Tier-0 routing resolves these from natural language with zero model calls and
 * no app-list search; the LLM never produces them. Free of Android imports so it
 * stays unit-testable in isolation.
 */
object ActionRegistry {
    val ACTIONS: List<ActionDefinition> =
        listOf(
            ActionDefinition(
                "root",
                listOf("settings", "phone settings", "system settings", "device settings"),
                "Open system settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "developer",
                listOf("developer options", "developer settings", "developer mode", "dev options", "usb debugging"),
                "Open Developer options",
                ActionCategory.DEVELOPER,
            ),
            ActionDefinition(
                "wifi",
                listOf("wifi", "wi-fi", "wifi settings", "wi-fi settings", "wireless"),
                "Open Wi-Fi settings",
                ActionCategory.CONNECTIVITY,
            ),
            ActionDefinition(
                "bluetooth",
                listOf("bluetooth", "bluetooth settings", "bt"),
                "Open Bluetooth settings",
                ActionCategory.CONNECTIVITY,
            ),
            ActionDefinition(
                "airplane",
                listOf("airplane", "airplane mode", "flight mode"),
                "Open Airplane mode settings",
                ActionCategory.CONNECTIVITY,
            ),
            ActionDefinition(
                "data",
                listOf("data", "mobile data", "data usage", "cellular"),
                "Open Data usage settings",
                ActionCategory.CONNECTIVITY,
            ),
            ActionDefinition(
                "display",
                // "display & touch" is the Pixel settings menu's own name for the
                // screen — people read commands straight off the phone's UI.
                listOf("display", "display settings", "brightness", "screen", "display and touch", "display & touch"),
                "Open Display settings",
                ActionCategory.DISPLAY,
            ),
            ActionDefinition(
                "sound",
                listOf("sound", "sound settings", "volume", "audio"),
                "Open Sound settings",
                ActionCategory.DISPLAY,
            ),
            ActionDefinition(
                "notification",
                listOf("notification", "notifications", "notification settings"),
                "Open Notification settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "location",
                listOf("location", "location settings", "gps"),
                "Open Location settings",
                ActionCategory.PRIVACY,
            ),
            ActionDefinition(
                "accessibility",
                listOf("accessibility", "accessibility settings"),
                "Open Accessibility settings",
                ActionCategory.PRIVACY,
            ),
            ActionDefinition(
                "battery",
                listOf("battery", "battery saver", "battery settings"),
                "Open Battery settings",
                ActionCategory.POWER,
            ),
            ActionDefinition(
                "security",
                listOf("security", "security settings", "screen lock", "lock screen settings"),
                "Open Security settings",
                ActionCategory.PRIVACY,
            ),
            ActionDefinition(
                "privacy",
                listOf("privacy", "privacy settings", "permissions", "permission manager"),
                "Open Privacy settings",
                ActionCategory.PRIVACY,
            ),
            ActionDefinition(
                "storage",
                listOf("storage", "storage settings", "internal storage", "free up space"),
                "Open Storage settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "date",
                // No bare "date"/"time" alias — those are questions, not settings.
                listOf("date and time", "date & time", "date settings", "time settings"),
                "Open Date & time settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "locale",
                listOf("language", "languages", "language settings", "locale"),
                "Open Language settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "input",
                listOf("keyboard", "keyboard settings", "input method", "input settings"),
                "Open Keyboard settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "default_apps",
                listOf("default apps", "default applications", "default app settings"),
                "Open Default apps settings",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "about",
                listOf("about phone", "about device", "device info", "phone info", "android version"),
                "Open About phone",
                ActionCategory.SYSTEM,
            ),
            ActionDefinition(
                "nfc",
                listOf("nfc", "nfc settings"),
                "Open NFC settings",
                ActionCategory.CONNECTIVITY,
            ),
            ActionDefinition(
                "vpn",
                listOf("vpn", "vpn settings"),
                "Open VPN settings",
                ActionCategory.CONNECTIVITY,
            ),
            ActionDefinition(
                "cast",
                listOf("cast", "screen cast", "cast settings", "screen mirroring"),
                "Open Cast settings",
                ActionCategory.CONNECTIVITY,
            ),
        )

    private val byAlias: Map<String, String> =
        buildMap { ACTIONS.forEach { a -> a.aliases.forEach { put(it, a.id) } } }

    /** Resolves a normalized phrase to a settings key, or null if it isn't a system action. */
    fun settingKey(phrase: String): String? = byAlias[phrase.trim().lowercase()]

    /** Looks up the definition for a settings key. */
    fun definition(id: String): ActionDefinition? = ACTIONS.firstOrNull { it.id == id }

    /** Pipe-joined keys for the "setting" action schema in the prompt. */
    fun keyList(): String = ACTIONS.joinToString("|") { it.id }

    /**
     * Compact `key: alias, alias…` reference for grounding the model on a semantic
     * settings request (e.g. mapping "usb debugging" → developer) — SoT §16.
     * With a [query], retrieval-first: only actions sharing a word with the query
     * are listed (full list when nothing matches), keeping the prompt inside the
     * engine's token budget now that the registry has grown.
     */
    fun promptReference(query: String? = null): String {
        val relevant =
            if (query == null) {
                ACTIONS
            } else {
                val tokens =
                    query
                        .lowercase()
                        .split(Regex("[^a-z0-9&-]+"))
                        .filter { it.isNotBlank() }
                        .toSet()
                ACTIONS
                    .filter { a ->
                        a.id in tokens || a.aliases.any { alias -> alias.split(" ").any { it in tokens } }
                    }.ifEmpty { ACTIONS }
            }
        return relevant.joinToString("\n") { a -> "${a.id}: ${a.aliases.joinToString(", ")}" }
    }
}
