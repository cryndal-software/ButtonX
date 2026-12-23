package com.example.engine

import com.example.data.model.CapturedKeyEvent
import com.example.data.model.HardwareKeys
import com.example.data.model.InputDeviceInfo

/**
 * Parses Linux evdev lines emitted by `getevent -lt` and device descriptors from `getevent -p`.
 *
 * Example `getevent -lt` lines:
 * `[   1234.567890] /dev/input/event2: EV_KEY       KEY_VOLUMEUP         DOWN`
 * `[   1234.612345] /dev/input/event2: EV_KEY       KEY_VOLUMEUP         UP`
 * `/dev/input/event2: 0001 0073 00000001`
 */
object EvdevParser {

    private val SAFE_DEVICE_PATH = Regex("^/dev/input/event[0-9]{1,3}$")

    // Matches: [  123.456] /dev/input/event2: EV_KEY KEY_VOLUMEUP DOWN
    private val LABELED_LINE = Regex(
        """^(?:\[\s*[\d.]+\]\s+)?(/dev/input/event\d+):\s+EV_KEY\s+(\S+)\s+(DOWN|UP|00000001|00000000|00000002)\s*$"""
    )

    // Matches raw hex: /dev/input/event2: 0001 0073 00000001
    private val RAW_HEX_LINE = Regex(
        """^(?:\[\s*[\d.]+\]\s+)?(/dev/input/event\d+):\s+0001\s+([0-9a-fA-F]{4})\s+([0-9a-fA-F]{8})\s*$"""
    )

    fun isSafeDevicePath(path: String): Boolean = SAFE_DEVICE_PATH.matches(path.trim())

    fun parseKeyLine(line: String, source: String): CapturedKeyEvent? {
        val trimmed = line.trim()
        if (trimmed.isEmpty()) return null

        LABELED_LINE.matchEntire(trimmed)?.let { match ->
            val device = match.groupValues[1]
            val keyToken = match.groupValues[2]
            val state = match.groupValues[3]
            if (state == "00000002") return null // Ignore kernel auto-repeat ticks to save CPU

            val isDown = state == "DOWN" || state == "00000001"
            val preset = HardwareKeys.fromEvdevName(keyToken)
            val hexCode = keyToken.toIntOrNull(16)
            val evdevCode = preset?.evdevCode ?: hexCode ?: keyToken.hashCode().and(0xFFFF)
            val evdevName = preset?.evdevName ?: keyToken
            val displayName = preset?.displayName ?: HardwareKeys.displayNameFor(evdevName)
            val androidCode = preset?.androidKeyCode ?: 0

            return CapturedKeyEvent(
                devicePath = device,
                evdevName = evdevName,
                evdevCode = evdevCode,
                androidKeyCode = androidCode,
                displayName = displayName,
                isDown = isDown,
                source = source,
            )
        }

        RAW_HEX_LINE.matchEntire(trimmed)?.let { match ->
            val device = match.groupValues[1]
            val code = match.groupValues[2].toIntOrNull(16) ?: return null
            val value = match.groupValues[3].toIntOrNull(16) ?: return null
            if (value == 2) return null // Ignore auto-repeat

            val preset = HardwareKeys.fromEvdevCode(code)
            val evdevName = preset?.evdevName ?: "KEY_CODE_$code"
            return CapturedKeyEvent(
                devicePath = device,
                evdevName = evdevName,
                evdevCode = code,
                androidKeyCode = preset?.androidKeyCode ?: 0,
                displayName = preset?.displayName ?: "Key #$code",
                isDown = value == 1,
                source = source,
            )
        }

        return null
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
                if (currentName.contains("touch", ignoreCase = true) ||
                    currentName.contains("fts", ignoreCase = true) ||
                    currentName.contains("goodix_ts", ignoreCase = true)
                ) {
                    isTouch = true
                }
                continue
            }

            if (line.startsWith("KEY (0001):") || line.contains("0001:") && line.contains("KEY_")) {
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
