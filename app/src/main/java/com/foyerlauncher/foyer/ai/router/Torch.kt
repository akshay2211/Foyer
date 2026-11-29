package com.foyerlauncher.foyer.ai.router

import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.foyerlauncher.foyer.ai.engine.AI_TAG

/**
 * Direct flashlight control. [CameraManager.setTorchMode] needs no runtime
 * permission, so the launcher can toggle the torch itself instead of bouncing
 * through a settings screen or another app. State is mirrored through a
 * [CameraManager.TorchCallback] so a toggle stays truthful even when the torch
 * was last changed elsewhere (quick-settings tile, camera app).
 */
object Torch {
    @Volatile private var torchOn = false

    @Volatile private var watching = false

    fun available(context: Context): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)

    fun isOn(context: Context): Boolean {
        watch(context)
        return torchOn
    }

    /** Turns the torch on/off; returns false when no flash unit could be driven. */
    fun set(
        context: Context,
        on: Boolean,
    ): Boolean {
        watch(context)
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        return runCatching {
            val id = flashCameraId(cm) ?: return false
            cm.setTorchMode(id, on)
            torchOn = on
            true
        }.onFailure { Log.w(AI_TAG, "torch: set($on) failed — ${it.message}") }
            .getOrDefault(false)
    }

    /** The back camera's flash unit, or any flash unit as a fallback. */
    private fun flashCameraId(cm: CameraManager): String? {
        val withFlash =
            cm.cameraIdList.filter { id ->
                runCatching {
                    cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                }.getOrDefault(false)
            }
        return withFlash.firstOrNull { id ->
            runCatching {
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }.getOrDefault(false)
        } ?: withFlash.firstOrNull()
    }

    private fun watch(context: Context) {
        if (watching) return
        watching = true
        val cm = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        runCatching {
            cm.registerTorchCallback(
                object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(
                        cameraId: String,
                        enabled: Boolean,
                    ) {
                        // Fires per camera; near-universally one flash unit, so last write wins.
                        torchOn = enabled
                    }
                },
                Handler(Looper.getMainLooper()),
            )
        }.onFailure { watching = false }
    }
}
