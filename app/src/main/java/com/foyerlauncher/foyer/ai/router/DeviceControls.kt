package com.foyerlauncher.foyer.ai.router

import android.content.Context
import android.media.AudioManager
import android.util.Log
import android.view.KeyEvent
import com.foyerlauncher.foyer.ai.engine.AI_TAG

/**
 * Zero-permission device controls beyond [Torch]: stream volume and media
 * transport, both via [AudioManager], acting in place with no app hand-off.
 * Media keys reach whichever app owns the active media session, so "pause
 * music" works without knowing (or opening) the player.
 */
object DeviceControls {
    private fun audio(context: Context) = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    private fun stream(name: String) =
        when (name) {
            "ring", "ringer" -> AudioManager.STREAM_RING
            "alarm" -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_MUSIC
        }

    fun adjustVolume(
        context: Context,
        streamName: String,
        up: Boolean,
    ) {
        runCatching {
            audio(context).adjustStreamVolume(
                stream(streamName),
                if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
                AudioManager.FLAG_SHOW_UI,
            )
        }.onFailure { Log.w(AI_TAG, "volume: adjust failed — ${it.message}") }
    }

    fun setVolumePercent(
        context: Context,
        streamName: String,
        percent: Int,
    ) {
        runCatching {
            val am = audio(context)
            val s = stream(streamName)
            val max = am.getStreamMaxVolume(s)
            am.setStreamVolume(s, (max * percent.coerceIn(0, 100) + 50) / 100, AudioManager.FLAG_SHOW_UI)
        }.onFailure { Log.w(AI_TAG, "volume: set failed — ${it.message}") }
    }

    /** Mute means vibrate: full silent requires DND access, which the launcher doesn't ask for. */
    fun setMuted(
        context: Context,
        muted: Boolean,
    ) {
        runCatching {
            audio(context).ringerMode = if (muted) AudioManager.RINGER_MODE_VIBRATE else AudioManager.RINGER_MODE_NORMAL
        }.onFailure { Log.w(AI_TAG, "volume: ringer change failed — ${it.message}") }
    }

    /** Sends a media key (down+up) to the active media session's owner. */
    fun mediaKey(
        context: Context,
        keyCode: Int,
    ) {
        runCatching {
            val am = audio(context)
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
        }.onFailure { Log.w(AI_TAG, "media: key $keyCode failed — ${it.message}") }
    }
}
