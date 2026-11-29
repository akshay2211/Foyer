package com.foyerlauncher.foyer

import com.foyerlauncher.foyer.ai.router.AiIntent
import com.foyerlauncher.foyer.ai.router.MediaKey
import com.foyerlauncher.foyer.ai.router.VolumeOp
import com.foyerlauncher.foyer.ai.router.vetPlan
import com.foyerlauncher.foyer.data.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The grounding gate: a model-produced side-effect action must be anchored by
 * words the user actually said, or it's dropped. This is the regression test
 * for the flashlight→alarm substitution bug — valid slots, wrong action.
 */
class GroundingTest {
    private val alarm = AiIntent.SetAlarm(7, 0)

    @Test fun ungrounded_alarm_is_dropped() {
        assertTrue(vetPlan(listOf(alarm), "turn on flashlight").isEmpty())
        assertTrue(vetPlan(listOf(alarm), "switch on the torch").isEmpty())
    }

    @Test fun grounded_alarm_survives() {
        assertEquals(listOf(alarm), vetPlan(listOf(alarm), "set an alarm for 7"))
        assertEquals(listOf(alarm), vetPlan(listOf(alarm), "wake me up tomorrow morning"))
        assertEquals(listOf(alarm), vetPlan(listOf(alarm), "remind me in the morning"))
    }

    @Test fun explicit_time_grounds_alarm_without_keyword() {
        assertEquals(listOf(alarm), vetPlan(listOf(alarm), "get me up at 7 am"))
        val timer = AiIntent.SetTimer(600, null)
        assertEquals(listOf(timer), vetPlan(listOf(timer), "ping me in 10 minutes"))
    }

    @Test fun ungrounded_call_and_message_are_dropped() {
        assertTrue(vetPlan(listOf(AiIntent.Call("+123456")), "turn on flashlight").isEmpty())
        assertTrue(vetPlan(listOf(AiIntent.Message("whatsapp", "mom", "hi")), "open the camera please").isEmpty())
    }

    @Test fun grounded_call_and_message_survive() {
        val call = AiIntent.Call("+123456")
        assertEquals(listOf(call), vetPlan(listOf(call), "ring dad for me"))
        val msg = AiIntent.Message("whatsapp", "mom", "hi")
        assertEquals(listOf(msg), vetPlan(listOf(msg), "whatsapp mom that i'm late"))
        assertEquals(listOf(msg), vetPlan(listOf(msg), "texting mom hi"))
    }

    @Test fun mixed_plan_drops_only_the_ungrounded_step() {
        val app = AppEntry(label = "Spotify", packageName = "com.spotify", activityName = "Main")
        val plan = listOf(AiIntent.OpenApp(app, true), alarm)
        assertEquals(listOf<AiIntent>(AiIntent.OpenApp(app, true)), vetPlan(plan, "open spotify"))
    }

    @Test fun ungrounded_volume_and_media_are_dropped() {
        assertTrue(vetPlan(listOf(AiIntent.Volume(VolumeOp.UP)), "open spotify").isEmpty())
        assertTrue(vetPlan(listOf(AiIntent.Media(MediaKey.NEXT)), "turn on flashlight").isEmpty())
        // "stop"/"play" are not anchors — too generic to prove a media request.
        assertTrue(vetPlan(listOf(AiIntent.Media(MediaKey.PLAY_PAUSE)), "stop the timer").isEmpty())
    }

    @Test fun flashlight_is_vetted_like_other_silent_controls() {
        val torch = AiIntent.Flashlight(true)
        assertEquals(listOf(torch), vetPlan(listOf(torch), "turn on the torch"))
        assertEquals(listOf(torch), vetPlan(listOf(torch), "turn on the light"))
        assertTrue(vetPlan(listOf(torch), "set an alarm for 7 am").isEmpty())
    }

    @Test fun grounded_volume_and_media_survive() {
        val vol = AiIntent.Volume(VolumeOp.UP)
        assertEquals(listOf(vol), vetPlan(listOf(vol), "make it louder"))
        val next = AiIntent.Media(MediaKey.NEXT)
        assertEquals(listOf(next), vetPlan(listOf(next), "skip this song"))
    }

    @Test fun visible_or_harmless_intents_always_pass() {
        val benign =
            listOf(
                AiIntent.Web("weather"),
                AiIntent.Answer("168"),
                AiIntent.Unsupported("screenshots"),
            )
        assertEquals(benign, vetPlan(benign, "anything at all"))
    }
}
