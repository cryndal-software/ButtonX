/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.data.model

import android.view.KeyEvent

enum class TriggerType(val label: String, val badge: String, val description: String) {
    SINGLE_PRESS("Single Press", "1×", "Triggers on a quick tap"),
    DOUBLE_PRESS("Double Press", "2×", "Two quick presses within window"),
    TRIPLE_PRESS("Triple Press", "3×", "Three rapid presses within window"),
    LONG_PRESS("Long Press", "HOLD", "Press and hold past threshold"),
}

enum class ScreenScope(val label: String, val shortLabel: String, val description: String) {
    ALWAYS("Always Active", "ON/OFF", "Works when screen is on or off"),
    SCREEN_OFF_ONLY("Screen Off Only", "OFF ONLY", "Deep-sleep pocket trigger"),
    SCREEN_ON_ONLY("Screen On Only", "ON ONLY", "Active only while unlocked/lit"),
}

enum class ActionType(
    val label: String,
    val category: String,
    val requiresPrivilege: Boolean,
    val needsPayload: Boolean = false,
    val payloadHint: String = "",
) {
    FLASHLIGHT_TOGGLE("Toggle Flashlight", "Hardware", false),
    MEDIA_PLAY_PAUSE("Play / Pause Media", "Media", false),
    MEDIA_NEXT("Next Track", "Media", false),
    MEDIA_PREV("Previous Track", "Media", false),
    VOLUME_MUTE("Toggle Mute", "Audio", false),
    RINGER_CYCLE("Cycle Ringer Mode", "Audio", false),
    LAUNCH_CAMERA("Open Camera", "Apps", false),
    LAUNCH_APP("Launch App", "Apps", false, needsPayload = true, payloadHint = "Select installed app"),
    VIBRATE_PING("Haptic Pulse", "System", false),
    SCREEN_LOCK("Power / Lock Screen", "Privileged", true),
    SCREENSHOT("Take Screenshot", "Privileged", true),
    EXPAND_NOTIFICATIONS("Expand Notifications", "Privileged", true),
    CUSTOM_SHELL("Run Shell Command", "Privileged", true, needsPayload = true, payloadHint = "e.g. svc wifi disable"),
}

enum class BackendPreference(val label: String, val description: String) {
    AUTO("Auto", "Prefers Root, falls back to Shizuku"),
    ROOT("Root (su)", "Direct Linux evdev via su"),
    SHIZUKU("Shizuku", "ADB-level shell via Shizuku Binder"),
}

enum class ActiveBackend(val label: String) {
    NONE("Standby"),
    ROOT("ROOT"),
    SHIZUKU("SHIZUKU"),
}

enum class ThemeMode(val label: String) {
    DARK("OLED Dark"),
    SYSTEM("System"),
    LIGHT("Light"),
}

data class HardwareKeyPreset(
    val evdevCode: Int,
    val evdevName: String,
    val displayName: String,
    val androidKeyCode: Int,
)

object HardwareKeys {
    val presets = listOf(
        HardwareKeyPreset(115, "KEY_VOLUMEUP", "Volume Up", KeyEvent.KEYCODE_VOLUME_UP),
        HardwareKeyPreset(114, "KEY_VOLUMEDOWN", "Volume Down", KeyEvent.KEYCODE_VOLUME_DOWN),
        HardwareKeyPreset(116, "KEY_POWER", "Power Button", KeyEvent.KEYCODE_POWER),
        HardwareKeyPreset(212, "KEY_CAMERA", "Camera Shutter", KeyEvent.KEYCODE_CAMERA),
        HardwareKeyPreset(226, "KEY_HEADSETHOOK", "Headset Button", KeyEvent.KEYCODE_HEADSETHOOK),
        HardwareKeyPreset(164, "KEY_PLAYPAUSE", "Play / Pause Key", KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE),
        HardwareKeyPreset(113, "KEY_MUTE", "Hardware Mute", KeyEvent.KEYCODE_VOLUME_MUTE),
        HardwareKeyPreset(172, "KEY_HOMEPAGE", "Home Key", KeyEvent.KEYCODE_HOME),
        HardwareKeyPreset(158, "KEY_BACK", "Back Key", KeyEvent.KEYCODE_BACK),
        HardwareKeyPreset(139, "KEY_MENU", "Menu / Action Key", KeyEvent.KEYCODE_MENU),
        HardwareKeyPreset(217, "KEY_SEARCH", "Assist / Search", KeyEvent.KEYCODE_SEARCH),
        HardwareKeyPreset(580, "KEY_APPSELECT", "App Switch", KeyEvent.KEYCODE_APP_SWITCH),
        HardwareKeyPreset(59, "KEY_F1", "Macro F1", KeyEvent.KEYCODE_F1),
        HardwareKeyPreset(60, "KEY_F2", "Macro F2", KeyEvent.KEYCODE_F2),
        HardwareKeyPreset(61, "KEY_F3", "Macro F3", KeyEvent.KEYCODE_F3),
        HardwareKeyPreset(62, "KEY_F4", "Macro F4", KeyEvent.KEYCODE_F4),
    )

    private val byName = presets.associateBy { it.evdevName }
    private val byEvdevCode = presets.associateBy { it.evdevCode }
    private val byAndroidCode = presets.associateBy { it.androidKeyCode }

    fun fromEvdevName(name: String): HardwareKeyPreset? = byName[name.uppercase()]
    fun fromEvdevCode(code: Int): HardwareKeyPreset? = byEvdevCode[code]
    fun fromAndroidKeyCode(code: Int): HardwareKeyPreset? = byAndroidCode[code]

    fun displayNameFor(evdevName: String): String {
        return fromEvdevName(evdevName)?.displayName
            ?: evdevName.removePrefix("KEY_").removePrefix("BTN_").replace('_', ' ')
                .lowercase()
                .split(' ')
                .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
    }
}

data class InputDeviceInfo(
    val path: String,
    val name: String,
    val hasKeyEvents: Boolean,
    val isTouchScreen: Boolean,
    val sampleKeys: List<String> = emptyList(),
)

data class CapturedKeyEvent(
    val devicePath: String,
    val evdevName: String,
    val evdevCode: Int,
    val androidKeyCode: Int,
    val displayName: String,
    val isDown: Boolean,
    val source: String,
    val kernelTimestampSec: Double? = null,
    val timestampMs: Long = System.currentTimeMillis(),
)

data class InstalledAppInfo(
    val label: String,
    val packageName: String,
)
