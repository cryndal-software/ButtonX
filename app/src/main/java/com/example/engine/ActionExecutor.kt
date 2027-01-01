/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.engine

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.view.KeyEvent
import com.example.data.local.KeyMappingEntity
import com.example.data.model.ActionType
import com.example.data.model.ActiveBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ActionExecutionResult(
    val succeeded: Boolean,
    val detail: String,
    val latencyMs: Long,
)

/**
 * Executes remapped actions via real Android hardware/system APIs and privileged shell backends.
 */
class ActionExecutor(
    private val context: Context,
    private val privilegeManager: PrivilegeManager,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager

    @Volatile
    private var torchEnabled = false

    @Volatile
    private var torchCameraId: String? = null

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cameraId == torchCameraId) {
                torchEnabled = enabled
            }
        }
    }

    init {
        initTorch()
    }

    private fun initTorch() {
        runCatching {
            val manager = cameraManager ?: return
            val flashIds = manager.cameraIdList.filter { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            torchCameraId = flashIds.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: flashIds.firstOrNull()
            manager.registerTorchCallback(torchCallback, Handler(Looper.getMainLooper()))
        }
    }

    fun release() {
        runCatching { cameraManager?.unregisterTorchCallback(torchCallback) }
    }

    suspend fun execute(
        mapping: KeyMappingEntity,
        backend: ActiveBackend,
        globalHaptics: Boolean,
    ): ActionExecutionResult = withContext(Dispatchers.IO) {
        val start = SystemClock.elapsedRealtime()
        val action = mapping.actionEnum
        val result: Pair<Boolean, String> = when (action) {
            ActionType.FLASHLIGHT_TOGGLE -> toggleFlashlight()
            ActionType.MEDIA_PLAY_PAUSE -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, "Play/Pause")
            ActionType.MEDIA_NEXT -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT, "Next Track")
            ActionType.MEDIA_PREV -> dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS, "Previous Track")
            ActionType.VOLUME_MUTE -> toggleVolumeMute()
            ActionType.RINGER_CYCLE -> cycleRingerMode()
            ActionType.LAUNCH_CAMERA -> launchCamera()
            ActionType.LAUNCH_APP -> launchApp(mapping.actionPayload)
            ActionType.VIBRATE_PING -> vibratePulse(strong = true) to "Haptic pulse fired"
            ActionType.SCREEN_LOCK -> runPrivileged(
                backend = backend,
                rootCmd = "input keyevent 26",
                shizukuCmd = arrayOf("input", "keyevent", "26"),
                successLabel = "Power/lock keyevent dispatched",
            )
            ActionType.SCREENSHOT -> {
                val filename = "/sdcard/Pictures/ButtonX_${System.currentTimeMillis()}.png"
                runPrivileged(
                    backend = backend,
                    rootCmd = "screencap -p $filename",
                    shizukuCmd = arrayOf("screencap", "-p", filename),
                    successLabel = "Saved $filename",
                )
            }
            ActionType.EXPAND_NOTIFICATIONS -> runPrivileged(
                backend = backend,
                rootCmd = "cmd statusbar expand-notifications",
                shizukuCmd = arrayOf("cmd", "statusbar", "expand-notifications"),
                successLabel = "Expanded notification shade",
            )
            ActionType.CUSTOM_SHELL -> runCustomShell(backend, mapping.actionPayload)
        }

        if (result.first && globalHaptics && mapping.hapticFeedback && action != ActionType.VIBRATE_PING) {
            vibratePulse(strong = false)
        }

        ActionExecutionResult(
            succeeded = result.first,
            detail = result.second,
            latencyMs = (SystemClock.elapsedRealtime() - start).coerceAtLeast(1L),
        )
    }

    private fun toggleFlashlight(): Pair<Boolean, String> {
        val manager = cameraManager ?: return false to "Camera service unavailable"
        val camId = torchCameraId ?: return false to "No flashlight hardware detected"
        return try {
            val next = !torchEnabled
            manager.setTorchMode(camId, next)
            torchEnabled = next
            true to if (next) "Flashlight turned ON" else "Flashlight turned OFF"
        } catch (e: Exception) {
            false to (e.message ?: "Failed to toggle torch")
        }
    }

    private fun dispatchMediaKey(keyCode: Int, label: String): Pair<Boolean, String> {
        val am = audioManager ?: return false to "Audio service unavailable"
        return try {
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0))
            true to "Sent $label media event"
        } catch (e: Exception) {
            false to (e.message ?: "Failed to dispatch media key")
        }
    }

    private fun toggleVolumeMute(): Pair<Boolean, String> {
        val am = audioManager ?: return false to "Audio service unavailable"
        return try {
            am.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                AudioManager.ADJUST_TOGGLE_MUTE,
                AudioManager.FLAG_SHOW_UI,
            )
            true to "Toggled media volume mute"
        } catch (e: Exception) {
            false to (e.message ?: "Failed to toggle mute")
        }
    }

    private fun cycleRingerMode(): Pair<Boolean, String> {
        val am = audioManager ?: return false to "Audio service unavailable"
        val dndGranted = notificationManager?.isNotificationPolicyAccessGranted == true
        return try {
            val next = when (am.ringerMode) {
                AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
                AudioManager.RINGER_MODE_VIBRATE -> if (dndGranted) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL
                else -> AudioManager.RINGER_MODE_NORMAL
            }
            am.ringerMode = next
            val name = when (next) {
                AudioManager.RINGER_MODE_NORMAL -> "Normal"
                AudioManager.RINGER_MODE_VIBRATE -> "Vibrate"
                else -> "Silent"
            }
            true to "Ringer set to $name"
        } catch (e: Exception) {
            false to (e.message ?: "Ringer change blocked by policy")
        }
    }

    private fun launchCamera(): Pair<Boolean, String> {
        return try {
            val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true to "Camera launched"
        } catch (e: Exception) {
            false to (e.message ?: "No camera app found")
        }
    }

    private fun launchApp(packageName: String): Pair<Boolean, String> {
        val safePkg = packageName.trim()
        if (!PACKAGE_REGEX.matches(safePkg)) {
            return false to "No valid app selected"
        }
        return try {
            val intent = context.packageManager.getLaunchIntentForPackage(safePkg)
                ?: return false to "App not installed: $safePkg"
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true to "Launched $safePkg"
        } catch (e: Exception) {
            false to (e.message ?: "Failed to launch app")
        }
    }

    fun vibratePulse(strong: Boolean): Boolean {
        return runCatching {
            val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (!vibrator.hasVibrator()) return@runCatching false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val duration = if (strong) 75L else 28L
                val amplitude = if (strong) 220 else 110
                vibrator.vibrate(VibrationEffect.createOneShot(duration, amplitude))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(if (strong) 75L else 28L)
            }
            true
        }.getOrDefault(false)
    }

    private suspend fun runPrivileged(
        backend: ActiveBackend,
        rootCmd: String,
        shizukuCmd: Array<String>,
        successLabel: String,
    ): Pair<Boolean, String> {
        val res = when (backend) {
            ActiveBackend.ROOT -> privilegeManager.runRootCommand(rootCmd)
            ActiveBackend.SHIZUKU -> privilegeManager.runShizukuCommand(shizukuCmd)
            ActiveBackend.NONE -> return false to "Requires Root or Shizuku engine active"
        }
        return if (res.isSuccess) {
            true to successLabel
        } else {
            false to res.stderr.ifBlank { "Exit code ${res.exitCode}" }
        }
    }

    private suspend fun runCustomShell(backend: ActiveBackend, command: String): Pair<Boolean, String> {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return false to "Custom shell command is empty"
        return when (backend) {
            ActiveBackend.ROOT -> {
                val res = privilegeManager.runRootCommand(trimmed)
                if (res.isSuccess) true to (res.stdout.take(80).ifBlank { "Executed via Root" })
                else false to res.stderr.ifBlank { "Exit code ${res.exitCode}" }
            }
            ActiveBackend.SHIZUKU -> {
                val res = privilegeManager.runShizukuCommand(arrayOf("sh", "-c", trimmed))
                if (res.isSuccess) true to (res.stdout.take(80).ifBlank { "Executed via Shizuku" })
                else false to res.stderr.ifBlank { "Exit code ${res.exitCode}" }
            }
            ActiveBackend.NONE -> false to "Start Root or Shizuku engine to run shell commands"
        }
    }

    companion object {
        private val PACKAGE_REGEX = Regex("^[a-zA-Z0-9._]+$")
    }
}
