package com.example.service

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.example.data.local.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Zero-overhead, zero-notification AccessibilityService binding.
 *
 * Subscribes to ZERO accessibility events (`accessibilityEventTypes="0"`) and cannot read window content.
 * Its sole purpose is maintaining an official `system_server` service binding so Android's
 * Cached Apps Freezer & OOM killer never freezes ButtonX during screen-off or after swiping
 * the app from Recents — without showing any status-bar notification.
 */
class KeepAliveAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        _isConnected.value = true
        val settings = SettingsStore(this).settings.value
        if (settings.serviceDesiredRunning && !KeyMapperService.runtimeState.value.isRunning) {
            runCatching { KeyMapperService.start(this) }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally unused: accessibilityEventTypes="0" so zero CPU wakeups occur.
    }

    override fun onInterrupt() {
        // No-op
    }

    override fun onUnbind(intent: Intent?): Boolean {
        _isConnected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        _isConnected.value = false
        super.onDestroy()
    }

    companion object {
        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()

        fun componentName(context: Context): String {
            return ComponentName(context, KeepAliveAccessibilityService::class.java).flattenToString()
        }

        fun isEnabledInSettings(context: Context): Boolean {
            if (_isConnected.value) return true
            return runCatching {
                val enabled = Settings.Secure.getInt(
                    context.contentResolver,
                    Settings.Secure.ACCESSIBILITY_ENABLED,
                    0,
                )
                if (enabled != 1) return@runCatching false
                val services = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ) ?: return@runCatching false
                val full = componentName(context)
                val short = ComponentName(context, KeepAliveAccessibilityService::class.java).flattenToShortString()
                services.split(':').any { it.equals(full, ignoreCase = true) || it.equals(short, ignoreCase = true) }
            }.getOrDefault(false)
        }
    }
}
