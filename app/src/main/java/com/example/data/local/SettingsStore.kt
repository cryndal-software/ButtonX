/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.data.local

import android.content.Context
import com.example.data.model.BackendPreference
import com.example.data.model.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class EngineSettings(
    val preferredBackend: BackendPreference = BackendPreference.AUTO,
    val lowPowerDeviceFilter: Boolean = true,
    val shortWakeLockPulse: Boolean = true,
    val stealthNoNotification: Boolean = true,
    val keepAliveOnTaskRemoved: Boolean = true,
    val startOnBoot: Boolean = false,
    val globalHaptics: Boolean = true,
    val autoCheckUpdates: Boolean = true,
    val lastUpdateCheckAt: Long = 0L,
    val selectedDevicePaths: Set<String> = emptySet(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val serviceDesiredRunning: Boolean = false,
)

class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<EngineSettings> = _settings.asStateFlow()

    private fun load(): EngineSettings {
        val backend = runCatching {
            BackendPreference.valueOf(prefs.getString(KEY_BACKEND, BackendPreference.AUTO.name) ?: BackendPreference.AUTO.name)
        }.getOrDefault(BackendPreference.AUTO)
        val theme = runCatching {
            ThemeMode.valueOf(prefs.getString(KEY_THEME, ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name)
        }.getOrDefault(ThemeMode.SYSTEM)
        val devices = prefs.getStringSet(KEY_SELECTED_DEVICES, emptySet())?.toSet().orEmpty()
        return EngineSettings(
            preferredBackend = backend,
            lowPowerDeviceFilter = prefs.getBoolean(KEY_LOW_POWER_FILTER, true),
            shortWakeLockPulse = prefs.getBoolean(KEY_WAKELOCK_PULSE, true),
            stealthNoNotification = prefs.getBoolean(KEY_STEALTH_NO_NOTIF, true),
            keepAliveOnTaskRemoved = prefs.getBoolean(KEY_KEEP_ALIVE_TASK_REMOVED, true),
            startOnBoot = prefs.getBoolean(KEY_START_ON_BOOT, false),
            globalHaptics = prefs.getBoolean(KEY_GLOBAL_HAPTICS, true),
            autoCheckUpdates = prefs.getBoolean(KEY_AUTO_CHECK_UPDATES, true),
            lastUpdateCheckAt = prefs.getLong(KEY_LAST_UPDATE_CHECK, 0L),
            selectedDevicePaths = devices,
            themeMode = theme,
            serviceDesiredRunning = prefs.getBoolean(KEY_SERVICE_DESIRED, false),
        )
    }

    fun setPreferredBackend(backend: BackendPreference) {
        prefs.edit().putString(KEY_BACKEND, backend.name).apply()
        _settings.update { it.copy(preferredBackend = backend) }
    }

    fun setLowPowerDeviceFilter(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LOW_POWER_FILTER, enabled).apply()
        _settings.update { it.copy(lowPowerDeviceFilter = enabled) }
    }

    fun setShortWakeLockPulse(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_WAKELOCK_PULSE, enabled).apply()
        _settings.update { it.copy(shortWakeLockPulse = enabled) }
    }

    fun setStealthNoNotification(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_STEALTH_NO_NOTIF, enabled).apply()
        _settings.update { it.copy(stealthNoNotification = enabled) }
    }

    fun setKeepAliveOnTaskRemoved(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_ALIVE_TASK_REMOVED, enabled).apply()
        _settings.update { it.copy(keepAliveOnTaskRemoved = enabled) }
    }

    fun setStartOnBoot(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_START_ON_BOOT, enabled).apply()
        _settings.update { it.copy(startOnBoot = enabled) }
    }

    fun setGlobalHaptics(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GLOBAL_HAPTICS, enabled).apply()
        _settings.update { it.copy(globalHaptics = enabled) }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CHECK_UPDATES, enabled).apply()
        _settings.update { it.copy(autoCheckUpdates = enabled) }
    }

    fun setLastUpdateCheckAt(timestamp: Long) {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK, timestamp).apply()
        _settings.update { it.copy(lastUpdateCheckAt = timestamp) }
    }

    fun setSelectedDevicePaths(paths: Set<String>) {
        prefs.edit().putStringSet(KEY_SELECTED_DEVICES, paths).apply()
        _settings.update { it.copy(selectedDevicePaths = paths) }
    }

    fun toggleDevicePath(path: String) {
        val current = _settings.value.selectedDevicePaths.toMutableSet()
        if (!current.add(path)) {
            current.remove(path)
        }
        setSelectedDevicePaths(current)
    }

    fun setThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _settings.update { it.copy(themeMode = mode) }
    }

    fun setServiceDesiredRunning(running: Boolean) {
        prefs.edit().putBoolean(KEY_SERVICE_DESIRED, running).apply()
        _settings.update { it.copy(serviceDesiredRunning = running) }
    }

    companion object {
        private const val PREFS_NAME = "buttonx_prefs"
        private const val KEY_BACKEND = "preferred_backend"
        private const val KEY_LOW_POWER_FILTER = "low_power_device_filter"
        private const val KEY_WAKELOCK_PULSE = "short_wakelock_pulse"
        private const val KEY_STEALTH_NO_NOTIF = "stealth_no_notification"
        private const val KEY_KEEP_ALIVE_TASK_REMOVED = "keep_alive_task_removed"
        private const val KEY_START_ON_BOOT = "start_on_boot"
        private const val KEY_GLOBAL_HAPTICS = "global_haptics"
        private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
        private const val KEY_LAST_UPDATE_CHECK = "last_update_check"
        private const val KEY_SELECTED_DEVICES = "selected_devices"
        private const val KEY_THEME = "theme_mode_v2"
        private const val KEY_SERVICE_DESIRED = "service_desired_running"
    }
}
