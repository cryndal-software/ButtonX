/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.engine

import com.example.data.model.CapturedKeyEvent
import com.example.data.model.HardwareKeys
import com.example.data.model.InputDeviceInfo

/**
 * Universal Linux evdev parser for Android `getevent -lt`, `getevent -t`, `getevent -l`,
 * and single-device `getevent -lt /dev/input/eventX` (which omits the device path prefix!).
 *
 * Handles vendor/OEM dedicated buttons (e.g., Infinix Folax/AI key, MediaTek kpd, GPIO keys)
 * including hex-only unmapped key codes and `0x`-prefixed values.
 */
object EvdevParser {

    private val SAFE_DEVICE_PATH = Regex("^/dev/input/event[0-9]{1,3}$")

    // Matches labeled output WITH optional timestamp AND optional `/dev/input/eventX:` prefix:
    // `[  123.456] /dev/input/event2: EV_KEY KEY_VOLUMEUP DOWN`
    // `[  123.456] EV_KEY 02e0 DOWN`
    // `EV_KEY KEY_PROG1 00000001`
    private val LABELED_LINE = Regex(
        """^(?:\[\s*([\d.]+)\]\s+)?(?:(/dev/input/event\d+):\s+)?(?:EV_KEY|0001)\s+(\S+)\s+(DOWN|UP|REPEAT|0x[0-9a-fA-F]+|[0-9a-fA-F]{1,8})\s*$""",
        RegexOption.IGNORE_CASE,
    )

    // Matches raw hex output WITH optional timestamp AND optional `/dev/input/eventX:` prefix:
    // `/dev/input/event2: 0001 02e0 00000001`
    // `[  123.456] 0001 02e0 00000001`
    private val RAW_HEX_LINE = Regex(
        """^(?:\[\s*([\d.]+)\]\s+)?(?:(/dev/input/event\d+):\s+)?0001\s+(?:0x)?([0-9a-fA-F]{1,4})\s+(?:0x)?([0-9a-fA-F]{1,8})\s*$""",
        RegexOption.IGNORE_CASE,
    )

    fun isSafeDevicePath(path: String): Boolean = SAFE_DEVICE_PATH.matches(path.trim())

    fun parseKeyLine(
        line: String,
        source: String,
        defaultDevicePath: String? = null,
    ): CapturedKeyEvent? {
        val trimmed = line.replace("\r", "").trim()
        if (trimmed.isEmpty()) return null

        // Ignore getevent headers / noise lines quickly
        if (trimmed.startsWith("add device") ||
            trimmed.startsWith("name:") ||
            trimmed.startsWith("could not") ||
            trimmed.contains("SYN_REPORT") ||
            trimmed.contains("EV_SYN") ||
            trimmed.contains("EV_ABS") ||
            trimmed.contains("EV_MSC")
        ) {
            return null
        }

        // Try labeled format first (handles `EV_KEY <name|hex> DOWN|UP|00000001|00000000`)
        LABELED_LINE.matchEntire(trimmed)?.let { match ->
            val kernelTs = match.groupValues[1].toDoubleOrNull()
            val rawDevice = match.groupValues[2]
            val device = rawDevice.ifBlank { defaultDevicePath ?: "/dev/input/event?" }
            val keyToken = match.groupValues[3]
            val state = match.groupValues[4].uppercase()

            val isDown = when (state) {
                "DOWN", "1", "00000001", "0X1", "0X00000001" -> true
                "UP", "0", "00000000", "0X0", "0X00000000" -> false
                "REPEAT", "2", "00000002", "0X2", "0X00000002" -> return null // Skip auto-repeat
                else -> {
                    val v = state.removePrefix("0X").toLongOrNull(16) ?: return null
                    when (v) {
                        1L -> true
                        0L -> false
                        else -> return null
                    }
                }
            }

            return buildCapturedEvent(
                device = device,
                keyToken = keyToken,
                isDown = isDown,
                source = source,
                kernelTimestampSec = kernelTs,
            )
        }

        // Fallback: raw hex `0001 <code> <value>`
        RAW_HEX_LINE.matchEntire(trimmed)?.let { match ->
            val kernelTs = match.groupValues[1].toDoubleOrNull()
            val rawDevice = match.groupValues[2]
            val device = rawDevice.ifBlank { defaultDevicePath ?: "/dev/input/event?" }
            val code = match.groupValues[3].toIntOrNull(16) ?: return null
            val value = match.groupValues[4].toLongOrNull(16) ?: return null
            if (value == 2L) return null
            if (value != 0L && value != 1L) return null

            val preset = HardwareKeys.fromEvdevCode(code)
            val evdevName = preset?.evdevName ?: "KEY_0x${code.toString(16).uppercase().padStart(4, '0')}"
            return CapturedKeyEvent(
                devicePath = device,
                evdevName = evdevName,
                evdevCode = code,
                androidKeyCode = preset?.androidKeyCode ?: 0,
                displayName = preset?.displayName ?: "Key 0x${code.toString(16).uppercase()} (#$code)",
                isDown = value == 1L,
                source = source,
                kernelTimestampSec = kernelTs,
            )
        }

        return null
    }

    private fun buildCapturedEvent(
        device: String,
        keyToken: String,
        isDown: Boolean,
        source: String,
        kernelTimestampSec: Double?,
    ): CapturedKeyEvent {
        val upper = keyToken.uppercase()
        val preset = HardwareKeys.fromEvdevName(upper)
        if (preset != null) {
            return CapturedKeyEvent(
                devicePath = device,
                evdevName = preset.evdevName,
                evdevCode = preset.evdevCode,
                androidKeyCode = preset.androidKeyCode,
                displayName = preset.displayName,
                isDown = isDown,
                source = source,
                kernelTimestampSec = kernelTimestampSec,
            )
        }

        // Handle unmapped hex codes emitted by `getevent -lt` for OEM keys (e.g. Infinix Folax: `02e0`, `0x01fd`, `00000250`)
        val cleanedHex = upper.removePrefix("0X")
        val isPureHex = cleanedHex.isNotEmpty() && cleanedHex.all { it in '0'..'9' || it in 'A'..'F' }
        val parsedHex = if (isPureHex) cleanedHex.toIntOrNull(16) else null

        if (parsedHex != null) {
            val codePreset = HardwareKeys.fromEvdevCode(parsedHex)
            val evdevName = codePreset?.evdevName ?: "KEY_0x${parsedHex.toString(16).uppercase().padStart(4, '0')}"
            val display = codePreset?.displayName ?: "Key 0x${parsedHex.toString(16).uppercase()} (#$parsedHex)"
            return CapturedKeyEvent(
                devicePath = device,
                evdevName = evdevName,
                evdevCode = parsedHex,
                androidKeyCode = codePreset?.androidKeyCode ?: 0,
                displayName = display,
                isDown = isDown,
                source = source,
                kernelTimestampSec = kernelTimestampSec,
            )
        }

        // Named Linux/vendor key not in our preset catalog (e.g. KEY_PROG1, KEY_ASSIST, KEY_AI, KEY_VOICE)
        val stableCode = lookupCommonVendorCode(upper) ?: (upper.hashCode().and(0x0FFF) + 0x1000)
        return CapturedKeyEvent(
            devicePath = device,
            evdevName = upper,
            evdevCode = stableCode,
            androidKeyCode = 0,
            displayName = HardwareKeys.displayNameFor(upper),
            isDown = isDown,
            source = source,
            kernelTimestampSec = kernelTimestampSec,
        )
    }

    private fun lookupCommonVendorCode(name: String): Int? = when (name) {
        "KEY_PROG1" -> 148
        "KEY_PROG2" -> 149
        "KEY_PROG3" -> 202
        "KEY_PROG4" -> 203
        "KEY_F12" -> 88
        "KEY_F13" -> 183
        "KEY_F14" -> 184
        "KEY_F15" -> 185
        "KEY_F16" -> 186
        "KEY_VOICE_ASSIST", "KEY_VOICECOMMAND" -> 582
        "KEY_ASSISTANT" -> 583
        "KEY_MEDIA" -> 226
        "KEY_WAKEUP" -> 143
        "KEY_SLEEP" -> 142
        "KEY_VENDOR" -> 0x1C0
        else -> null
    }

    /**
     * Parses `getevent -p` output into structured [InputDeviceInfo] records.
     */
    fun parseDevicesOutput(output: String): List<InputDeviceInfo> {
        val results = mutableListOf<InputDeviceInfo>()
        var currentPath: String? = null
        var currentName = "Unknown Input"
        var hasKey = false
        var isTouch = false
        val sampleKeys = mutableListOf<String>()

        fun flush() {
            val path = currentPath ?: return
            if (isSafeDevicePath(path)) {
                results.add(
                    InputDeviceInfo(
                        path = path,
                        name = currentName,
                        hasKeyEvents = hasKey,
                        isTouchScreen = isTouch,
                        sampleKeys = sampleKeys.distinct().take(6),
                    )
                )
            }
            currentPath = null
            currentName = "Unknown Input"
            hasKey = false
            isTouch = false
            sampleKeys.clear()
        }

        val addDeviceRegex = Regex("""add device \d+:\s*(/dev/input/event\d+)""")
        val nameRegex = Regex("""name:\s*"([^"]+)"""")

        for (rawLine in output.lineSequence()) {
            val line = rawLine.trim()
            val addMatch = addDeviceRegex.find(line)
            if (addMatch != null) {
                flush()
                currentPath = addMatch.groupValues[1]
                continue
            }
            if (currentPath == null) continue

            val nameMatch = nameRegex.find(line)
            if (nameMatch != null) {
                currentName = nameMatch.groupValues[1]
                val lower = currentName.lowercase()
                if (lower.contains("touch") ||
                    lower.contains("fts") ||
                    lower.contains("goodix_ts") ||
                    lower.contains("mtk-tpd")
                ) {
                    isTouch = true
                }
                if (lower.contains("folax") ||
                    lower.contains("ai_key") ||
                    lower.contains("gpio") ||
                    lower.contains("kpd") ||
                    lower.contains("pwrkey") ||
                    lower.contains("hall") ||
                    lower.contains("button")
                ) {
                    hasKey = true
                }
                continue
            }

            if (line.startsWith("KEY (0001):") || (line.contains("0001:") && line.contains("KEY_"))) {
                hasKey = true
            }
            if (line.contains("0035") && line.contains("0036")) {
                isTouch = true // ABS_MT_POSITION_X & Y
            }
            if (hasKey && sampleKeys.size < 6) {
                Regex("""KEY_[A-Z0-9_]+""").findAll(line).forEach { m ->
                    if (sampleKeys.size < 6) sampleKeys.add(m.value)
                }
            }
        }
        flush()

        return results.sortedWith(
            compareByDescending<InputDeviceInfo> { it.hasKeyEvents && !it.isTouchScreen }
                .thenByDescending { it.hasKeyEvents }
                .thenBy { it.path }
        )
    }
}
