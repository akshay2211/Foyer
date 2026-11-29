package com.foyerlauncher.foyer

import com.foyerlauncher.foyer.ai.router.ActionCategory
import com.foyerlauncher.foyer.ai.router.ActionRegistry
import com.foyerlauncher.foyer.ai.router.AiIntent
import com.foyerlauncher.foyer.ai.router.AppCatalog
import com.foyerlauncher.foyer.ai.router.AppIndex
import com.foyerlauncher.foyer.ai.router.MediaKey
import com.foyerlauncher.foyer.ai.router.Normalizer
import com.foyerlauncher.foyer.ai.router.ResolverConfig
import com.foyerlauncher.foyer.ai.router.VolumeOp
import com.foyerlauncher.foyer.ai.router.allowedActionsBlock
import com.foyerlauncher.foyer.ai.router.fastRoute
import com.foyerlauncher.foyer.data.AppEntry
import com.foyerlauncher.foyer.data.key
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the deterministic, offline layers of the assistant (SRS §14):
 * text normalization, the app resolver, the action registry, and Tier-0 routing.
 * These are pure Kotlin — no Android runtime, no LLM.
 */
class ResolverTest {
    private fun app(
        label: String,
        pkg: String = label.lowercase().replace(" ", "."),
    ) = AppEntry(label = label, packageName = "com.$pkg", activityName = "Main")

    private val apps =
        listOf(
            app("Spotify"),
            app("WhatsApp"),
            app("Blinkit"),
            app("Google Maps"),
            app("Google Drive"),
            app("Camera"),
            app("Instagram"),
        )
    private val index = AppIndex.of(apps)

    // ---- §5.2 Normalization ----

    @Test fun normalize_collapses_repeated_prefix() {
        assertEquals("open developer options", Normalizer.normalize("open open developer options"))
        assertEquals("developer options", Normalizer.stripLeadingVerb("open developer options"))
    }

    @Test fun normalize_collapses_whitespace_keeps_case() {
        assertEquals("OPEN Spotify", Normalizer.normalize("  OPEN   Spotify "))
    }

    // ---- §14.1 Resolver ----

    @Test fun exact_match_is_confident() {
        val r = index.lookup("spotify")
        assertEquals("Spotify", r.app?.label)
        assertTrue(r.confident)
    }

    @Test fun typo_resolves_via_subsequence() {
        val r = index.lookup("spotfy")
        assertEquals("Spotify", r.app?.label)
        assertTrue(r.confident)
    }

    @Test fun spaced_name_resolves() {
        val r = index.lookup("whats app")
        assertEquals("WhatsApp", r.app?.label)
        assertTrue(r.confident)
    }

    @Test fun blanket_offers_blinkit_but_not_confident() {
        val r = index.lookup("blanket")
        assertEquals("Blinkit", r.app?.label)
        assertTrue(!r.confident)
        assertTrue(r.candidates.any { it.label == "Blinkit" })
    }

    @Test fun uninstalled_app_is_no_match() {
        val r = index.lookup("netflix")
        assertNull(r.app)
    }

    @Test fun short_query_is_not_a_spurious_subsequence() {
        // "amol" is a scattered subsequence of "warmup & cooldown" but must NOT
        // confidently auto-open it (regression for the Amol/AMUL bug).
        val idx = AppIndex.of(listOf(app("Warmup & Cooldown")))
        assertTrue(!idx.lookup("amol").confident)
    }

    @Test fun multiple_google_apps_are_ambiguous() {
        val r = index.lookup("google")
        assertTrue(!r.confident)
        assertTrue(r.candidates.size >= 2)
    }

    @Test fun alias_music_maps_to_spotify() {
        val r = index.lookup("music")
        assertEquals("Spotify", r.app?.label)
        assertTrue(r.confident)
    }

    // ---- §15 Confidence bands (numeric, centralized) ----

    @Test fun confidence_scores_land_in_expected_bands() {
        val cfg = ResolverConfig.DEFAULT
        assertTrue(index.lookup("spotify").score >= cfg.autoThreshold) // execute
        val blanket = index.lookup("blanket")
        assertTrue(blanket.score >= cfg.confirmThreshold && blanket.score < cfg.autoThreshold) // confirm
        assertEquals(1, blanket.candidates.size) // single "did you mean"
        val google = index.lookup("google")
        assertTrue(google.score in cfg.candidateThreshold..cfg.confirmThreshold) // candidates band
        assertTrue(index.lookup("netflix").score < cfg.candidateThreshold) // no match
    }

    @Test fun thresholds_are_tunable() {
        // A stricter policy turns an auto-open into a confirmation.
        val strict = ResolverConfig(autoThreshold = 0.99f)
        val r = index.lookup("spotfy", strict) // subsequence scores 0.90
        assertTrue(!r.confident)
    }

    // ---- §5.4 / §12 Action registry ----

    @Test fun registry_resolves_developer_and_wifi() {
        assertEquals("developer", ActionRegistry.settingKey("developer options"))
        assertEquals("developer", ActionRegistry.settingKey("developer mode"))
        assertEquals("developer", ActionRegistry.settingKey("usb debugging"))
        assertEquals("wifi", ActionRegistry.settingKey("wifi settings"))
        assertNull(ActionRegistry.settingKey("spotify"))
    }

    @Test fun registry_exposes_definitions_with_category() {
        val dev = ActionRegistry.definition("developer")!!
        assertEquals(ActionCategory.DEVELOPER, dev.category)
        assertTrue(dev.aliases.contains("developer options"))
        // Every alias round-trips to a real definition.
        ActionRegistry.ACTIONS.forEach { a ->
            a.aliases.forEach { assertEquals(a.id, ActionRegistry.settingKey(it)) }
        }
    }

    // ---- §14.3 Tier-0 routing (deterministic, no LLM) ----

    @Test fun route_open_app_confident() {
        val plan = fastRoute("open spotify", index)!!
        assertEquals(
            AiIntent.OpenApp(app("Spotify"), true).let { it.app.label to it.confident },
            (plan[0] as AiIntent.OpenApp).let { it.app.label to it.confident },
        )
    }

    @Test fun route_open_open_developer_options_hits_settings() {
        val plan = fastRoute(Normalizer.normalize("open open developer options"), index)!!
        assertEquals("developer", (plan[0] as AiIntent.OpenSetting).key)
    }

    @Test fun route_bare_developer_options_hits_settings() {
        val plan = fastRoute("developer options", index)!!
        assertEquals("developer", (plan[0] as AiIntent.OpenSetting).key)
    }

    @Test fun route_verbed_settings_phrases_are_deterministic() {
        assertEquals("developer", (fastRoute("enable usb debugging", index)!![0] as AiIntent.OpenSetting).key)
        assertEquals("wifi", (fastRoute("take me to wifi settings", index)!![0] as AiIntent.OpenSetting).key)
        assertEquals("accessibility", (fastRoute("open accessibility settings", index)!![0] as AiIntent.OpenSetting).key)
    }

    @Test fun setting_schema_includes_full_registry_keys() {
        // The model's "setting" schema is generated from the registry, so it can
        // emit developer/accessibility/etc. for paraphrased requests.
        val schema = allowedActionsBlock()
        assertTrue(schema.contains("developer"))
        assertTrue(schema.contains("accessibility"))
        assertTrue(ActionRegistry.promptReference().contains("usb debugging"))
    }

    @Test fun route_flashlight_is_deterministic() {
        assertEquals(AiIntent.Flashlight(true), fastRoute("turn on flashlight", index)!!.single())
        assertEquals(AiIntent.Flashlight(true), fastRoute("turn on the flash light", index)!!.single())
        assertEquals(AiIntent.Flashlight(true), fastRoute("enable torch", index)!!.single())
        assertEquals(AiIntent.Flashlight(false), fastRoute("torch off", index)!!.single())
        assertEquals(AiIntent.Flashlight(false), fastRoute("switch off the torch", index)!!.single())
        assertEquals(AiIntent.Flashlight(null), fastRoute("flashlight", index)!!.single())
        assertEquals(AiIntent.Flashlight(null), fastRoute("toggle torch", index)!!.single())
    }

    @Test fun route_settings_alias_with_and_beats_compound_bail() {
        // Pixel's own menu name contains "and"/"&" — one screen, not two clauses.
        assertEquals("display", (fastRoute("open display and touch", index)!!.single() as AiIntent.OpenSetting).key)
        assertEquals("display", (fastRoute("display & touch", index)!!.single() as AiIntent.OpenSetting).key)
        // A genuine compound still falls through to the model.
        assertNull(fastRoute("turn on wifi and open spotify", index))
    }

    @Test fun prompt_reference_filters_to_query_relevant_actions() {
        val filtered = ActionRegistry.promptReference("open display and touch")
        assertTrue(filtered.contains("display"))
        assertTrue(!filtered.contains("vpn"))
        // No overlap at all falls back to the full list.
        assertTrue(ActionRegistry.promptReference("xyzzy").contains("vpn"))
        // Zero-arg keeps the full list (prompt-generation call sites without a query).
        assertTrue(ActionRegistry.promptReference().contains("vpn"))
    }

    @Test fun route_volume_is_deterministic() {
        assertEquals(AiIntent.Volume(VolumeOp.UP), fastRoute("volume up", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.UP), fastRoute("turn up the volume", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.DOWN), fastRoute("turn the volume down", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.DOWN), fastRoute("quieter", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.SET, 50, "media"), fastRoute("set volume to 50", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.SET, 30, "ring"), fastRoute("ring volume 30%", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.MUTE), fastRoute("mute", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.MUTE), fastRoute("put the phone on vibrate", index)!!.single())
        assertEquals(AiIntent.Volume(VolumeOp.UNMUTE), fastRoute("unmute", index)!!.single())
    }

    @Test fun route_media_transport_is_deterministic() {
        assertEquals(AiIntent.Media(MediaKey.PLAY_PAUSE), fastRoute("pause", index)!!.single())
        assertEquals(AiIntent.Media(MediaKey.PLAY_PAUSE), fastRoute("pause the music", index)!!.single())
        assertEquals(AiIntent.Media(MediaKey.PLAY_PAUSE), fastRoute("stop the music", index)!!.single())
        assertEquals(AiIntent.Media(MediaKey.NEXT), fastRoute("next song", index)!!.single())
        assertEquals(AiIntent.Media(MediaKey.NEXT), fastRoute("skip", index)!!.single())
        assertEquals(AiIntent.Media(MediaKey.PREVIOUS), fastRoute("previous track", index)!!.single())
        // Bare "next"/"stop" stay ambiguous — they fall through to the model.
        assertNull(fastRoute("next", index))
        assertNull(fastRoute("stop", index))
        // "play music" must reach the model's "play" capability (opens the app);
        // a bare media key with no active session would be a silent no-op.
        assertNull(fastRoute("play music", index))
    }

    @Test fun route_app_info_resolves_on_device() {
        assertEquals("Spotify", (fastRoute("app info for spotify", index)!!.single() as AiIntent.AppInfo).app.label)
        assertEquals("Spotify", (fastRoute("app info spotify", index)!!.single() as AiIntent.AppInfo).app.label)
        assertTrue(fastRoute("app info for flurble", index)!!.single() is AiIntent.AppNotFound)
        // Truncated input must not backtrack the connector into the app name.
        assertNull(fastRoute("app info for", index))
    }

    @Test fun route_ambiguous_open_is_not_confident() {
        val plan = fastRoute("open blanket", index)!!
        assertTrue(!(plan[0] as AiIntent.OpenApp).confident)
    }

    @Test fun route_conversational_falls_through_to_llm() {
        assertNull(fastRoute("what's the weather like", index))
    }

    @Test fun route_inventory_question_is_deterministic() {
        assertEquals("music", (fastRoute("how many music apps do i have", index)!![0] as AiIntent.FindApps).query)
        assertEquals("music", (fastRoute("list all music apps", index)!![0] as AiIntent.FindApps).query)
    }

    @Test fun route_usage_question_not_treated_as_inventory() {
        // "…use most today" is a (future) usage question, not an inventory count.
        assertNull(fastRoute("what apps did i use most today", index))
    }

    // ---- §6 Deterministic inventory queries ----

    @Test fun catalog_counts_by_category() {
        val music = listOf(app("Spotify").also { it.category = 1 }, app("Gaana").also { it.category = 1 })
        val other = listOf(app("Chrome").also { it.category = 7 })
        val answer = AppCatalog.describe(music + other, "music")
        assertTrue(answer.contains("2"))
        assertTrue(answer.contains("Spotify"))
        assertTrue(!answer.contains("Chrome"))
    }

    @Test fun catalog_reports_none_when_absent() {
        val answer = AppCatalog.describe(listOf(app("Chrome").also { it.category = 7 }), "music")
        assertTrue(answer.lowercase().contains("don't see any"))
    }
}
