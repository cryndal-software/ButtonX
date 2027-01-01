/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.service

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import com.example.KeyForgeApp
import com.example.MainActivity
import com.example.R
import com.example.data.local.EventLogEntity
import com.example.data.local.KeyMappingEntity
import com.example.data.local.SettingsStore
import com.example.data.model.ActiveBackend
import com.example.data.model.BackendPreference
import com.example.data.model.CapturedKeyEvent
import com.example.engine.EvdevParser
import com.example.engine.KeyTriggerEngine
import com.example.engine.PermissionState
import com.example.engine.PrivilegeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class ServiceRuntimeState(
    val isRunning: Boolean = false,
    val activeBackend: ActiveBackend = ActiveBackend.NONE,
    val stealthModeActive: Boolean = true,
    val keepAliveBound: Boolean = false,
    val statusMessage: String = "Engine stopped",
    val activeRuleCount: Int = 0,
    val screenOffRuleCount: Int = 0,
    val eventsProcessed: Long = 0,
    val wakeLocksUsed: Long = 0,
    val lastCapturedKey: CapturedKeyEvent? = null,
    val lastRawLine: String? = null,
    val monitoredDevices: List<String> = emptyList(),
)

/**
 * ButtonX low-battery background listener service.
 *
 * Stealth Mode (DEFAULT ON):
 * - Runs completely without any persistent status-bar notification.
 * - Uses `START_STICKY` + `stopWithTask="false"` + `onTaskRemoved()` AlarmManager revive
 *   so swiping ButtonX from Recents does NOT stop button detection.
 * - Blocking kernel stream (`getevent -lt`) sleeps at ~0.0% CPU while idle.
 * - Short event-driven 3s partial WakeLock pulse only when a key fires with screen off.
 */
class KeyMapperService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var readerJob: Job? = null
    private var rulesJob: Job? = null
    private var activeRootProcess: Process? = null
    private var activeShizukuStream: PrivilegeManager.ShizukuRemoteStream? = null

    private lateinit var app: KeyForgeApp
    private lateinit var triggerEngine: KeyTriggerEngine
    private lateinit var powerManager: PowerManager
    private var pulseWakeLock: PowerManager.WakeLock? = null
    private var isInForegroundMode = false

    private var keepAliveObserverJob: Job? = null
    private var shizukuObserverJob: Job? = null

    private enum class KernelClockType { UNKNOWN, MONOTONIC, BOOTTIME }
    @Volatile
    private var detectedClockType = KernelClockType.UNKNOWN

    override fun onCreate() {
        super.onCreate()
        app = application as KeyForgeApp
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        pulseWakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ButtonX:ActionPulse").apply {
            setReferenceCounted(false)
        }

        triggerEngine = KeyTriggerEngine(serviceScope) { mapping, event, screenWasOff ->
            handleTriggeredMapping(mapping, event, screenWasOff)
        }

        keepAliveObserverJob = serviceScope.launch {
            KeepAliveAccessibilityService.isConnected.collect { connected ->
                _runtimeState.update { it.copy(keepAliveBound = connected) }
            }
        }

        shizukuObserverJob = serviceScope.launch {
            app.privilegeManager.shizukuEvents.collect {
                val desired = app.settingsStore.settings.value.serviceDesiredRunning
                val pref = app.settingsStore.settings.value.preferredBackend
                val state = _runtimeState.value
                if (desired &&
                    state.isRunning &&
                    state.activeBackend == ActiveBackend.NONE &&
                    pref != BackendPreference.ROOT &&
                    app.privilegeManager.isShizukuPermissionGranted()
                ) {
                    startListening()
                }
            }
        }

        rulesJob = serviceScope.launch {
            app.repository.mappings.collect { mappings ->
                triggerEngine.updateRules(mappings)
                val enabled = mappings.filter { it.isEnabled }
                val offCount = enabled.count { it.scopeEnum.name != "SCREEN_ON_ONLY" }
                _runtimeState.update {
                    it.copy(activeRuleCount = enabled.size, screenOffRuleCount = offCount)
                }
                if (_runtimeState.value.isRunning && isInForegroundMode) {
                    updateNotification()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                val previousBackend = _runtimeState.value.activeBackend
                app.settingsStore.setServiceDesiredRunning(false)
                cancelScheduledRestart()
                stopListening()
                if (previousBackend != ActiveBackend.NONE) {
                    serviceScope.launch {
                        runCatching { app.privilegeManager.setKeepAliveAccessibility(false, previousBackend) }
                    }
                }
                exitForegroundIfNeeded()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                app.settingsStore.setServiceDesiredRunning(true)
                applyNotificationMode()
                startListening()
            }
            else -> {
                app.settingsStore.setServiceDesiredRunning(true)
                applyNotificationMode()
                startListening()
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val settings = app.settingsStore.settings.value
        if (settings.serviceDesiredRunning && settings.keepAliveOnTaskRemoved) {
            scheduleSilentRestart()
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun scheduleSilentRestart() {
        runCatching {
            val restartIntent = Intent(this, ServiceRestartReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                this,
                RESTART_REQUEST_CODE,
                restartIntent,
                PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
            )
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            alarmManager.set(
                AlarmManager.ELAPSED_REALTIME,
                SystemClock.elapsedRealtime() + 1200L,
                pendingIntent,
            )
        }
    }

    private fun cancelScheduledRestart() {
        runCatching {
            val restartIntent = Intent(this, ServiceRestartReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                this,
                RESTART_REQUEST_CODE,
                restartIntent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            ) ?: return
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }
    }

    private fun applyNotificationMode() {
        val stealth = app.settingsStore.settings.value.stealthNoNotification
        if (stealth) {
            exitForegroundIfNeeded()
            _runtimeState.update { it.copy(stealthModeActive = true) }
        } else {
            createNotificationChannel()
            val notification = buildNotification("Initializing low-power listener...")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForegroundMode = true
            _runtimeState.update { it.copy(stealthModeActive = false) }
        }
    }

    private fun exitForegroundIfNeeded() {
        if (isInForegroundMode) {
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            isInForegroundMode = false
        }
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.cancel(NOTIFICATION_ID)
        }
    }

    private fun startListening() {
        stopListening()

        readerJob = serviceScope.launch {
            val status = app.privilegeManager.refreshStatus()
            val settings = app.settingsStore.settings.value

            val chosenBackend = when (settings.preferredBackend) {
                BackendPreference.ROOT ->
                    if (status.rootState == PermissionState.GRANTED) ActiveBackend.ROOT else ActiveBackend.NONE
                BackendPreference.SHIZUKU ->
                    if (status.shizukuState == PermissionState.GRANTED) ActiveBackend.SHIZUKU else ActiveBackend.NONE
                BackendPreference.AUTO -> when {
                    status.rootState == PermissionState.GRANTED -> ActiveBackend.ROOT
                    status.shizukuState == PermissionState.GRANTED -> ActiveBackend.SHIZUKU
                    else -> ActiveBackend.NONE
                }
            }

            if (chosenBackend == ActiveBackend.NONE) {
                val hint = when (settings.preferredBackend) {
                    BackendPreference.ROOT -> "Root (su) unavailable — grant root or switch to Auto/Shizuku"
                    BackendPreference.SHIZUKU -> "Shizuku not ready — start Shizuku and grant permission"
                    BackendPreference.AUTO -> "No Root or Shizuku detected — standby (in-app test active)"
                }
                _runtimeState.update {
                    it.copy(
                        isRunning = true,
                        activeBackend = ActiveBackend.NONE,
                        stealthModeActive = settings.stealthNoNotification,
                        statusMessage = hint,
                        monitoredDevices = emptyList(),
                    )
                }
                if (isInForegroundMode) updateNotification()
                return@launch
            }

            val selectedDevices = settings.selectedDevicePaths.filter { EvdevParser.isSafeDevicePath(it) }.toSet()

            // Prevent Android Cached Apps Freezer & Doze from freezing ButtonX after 5-10 minutes
            app.privilegeManager.applyBackgroundExemptions(chosenBackend)
            if (settings.stealthNoNotification && !KeepAliveAccessibilityService.isConnected.value) {
                app.privilegeManager.setKeepAliveAccessibility(true, chosenBackend)
            }

            val isProtected = KeepAliveAccessibilityService.isConnected.value ||
                KeepAliveAccessibilityService.isEnabledInSettings(this@KeyMapperService) ||
                powerManager.isIgnoringBatteryOptimizations(packageName) ||
                !settings.stealthNoNotification
            val modeText = when {
                !settings.stealthNoNotification -> "Foreground"
                isProtected -> "Silent · Anti-Freeze active"
                else -> "Silent · Enable Anti-Freeze in Engine"
            }
            detectedClockType = KernelClockType.UNKNOWN

            _runtimeState.update {
                it.copy(
                    isRunning = true,
                    activeBackend = chosenBackend,
                    stealthModeActive = settings.stealthNoNotification,
                    keepAliveBound = KeepAliveAccessibilityService.isConnected.value,
                    statusMessage = "Listening via ${chosenBackend.label} · $modeText",
                    monitoredDevices = selectedDevices.toList(),
                )
            }
            if (isInForegroundMode) updateNotification()

            while (isActive) {
                val streamOpened = if (chosenBackend == ActiveBackend.ROOT) {
                    runRootStreamLoop(selectedDevices)
                } else {
                    runShizukuStreamLoop(selectedDevices)
                }

                if (!isActive) break

                if (!streamOpened) {
                    _runtimeState.update {
                        it.copy(
                            activeBackend = ActiveBackend.NONE,
                            statusMessage = "${chosenBackend.label} stream unavailable — check permission",
                        )
                    }
                    if (isInForegroundMode) updateNotification()
                    break
                }
                delay(2000L)
            }
        }
    }

    private fun runRootStreamLoop(selectedDevices: Set<String>): Boolean {
        val process = app.privilegeManager.startRootEventStream(selectedDevices) ?: return false
        activeRootProcess = process
        return try {
            process.inputStream.bufferedReader().use { reader ->
                while (serviceScope.isActive) {
                    val line = reader.readLine() ?: break
                    processEvdevLine(line, selectedDevices, ActiveBackend.ROOT)
                }
            }
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { process.destroy() }
            if (activeRootProcess === process) activeRootProcess = null
        }
    }

    private fun runShizukuStreamLoop(selectedDevices: Set<String>): Boolean {
        val remote = app.privilegeManager.startShizukuEventStream(selectedDevices) ?: return false
        activeShizukuStream = remote
        return try {
            remote.openReader()?.use { reader ->
                while (serviceScope.isActive) {
                    val line = reader.readLine() ?: break
                    processEvdevLine(line, selectedDevices, ActiveBackend.SHIZUKU)
                }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        } finally {
            remote.destroy()
            if (activeShizukuStream === remote) activeShizukuStream = null
        }
    }

    private fun processEvdevLine(
        line: String,
        selectedDevices: Set<String>,
        backend: ActiveBackend,
    ) {
        val defaultDevice = if (selectedDevices.size == 1) selectedDevices.first() else null
        val parsed = EvdevParser.parseKeyLine(line, backend.label, defaultDevicePath = defaultDevice)
        if (parsed == null) {
            val trimmed = line.trim()
            if (trimmed.contains("EV_KEY", ignoreCase = true) ||
                trimmed.contains("could not", ignoreCase = true) ||
                trimmed.contains("Permission denied", ignoreCase = true)
            ) {
                _runtimeState.update { it.copy(lastRawLine = trimmed.take(120)) }
            }
            return
        }
        if (selectedDevices.size > 1 && parsed.devicePath !in selectedDevices) return

        // Discard stale events that sat buffered in an OS pipe while Android froze the process
        if (isStaleBufferedEvent(parsed.kernelTimestampSec)) {
            _runtimeState.update { it.copy(lastRawLine = "Discarded stale queued event (${parsed.evdevName})") }
            return
        }

        val screenOn = powerManager.isInteractive
        if (!screenOn && app.settingsStore.settings.value.shortWakeLockPulse) {
            acquirePulseWakeLock()
        }

        _runtimeState.update {
            it.copy(
                eventsProcessed = it.eventsProcessed + 1,
                lastCapturedKey = parsed,
                lastRawLine = line.trim().take(120),
            )
        }
        app.emitCapturedKey(parsed)
        triggerEngine.onKeyEvent(parsed, screenOn)
    }

    private fun isStaleBufferedEvent(kernelTsSec: Double?): Boolean {
        if (kernelTsSec == null) return false
        val uptimeSec = SystemClock.uptimeMillis() / 1000.0
        val boottimeSec = SystemClock.elapsedRealtime() / 1000.0

        if (detectedClockType == KernelClockType.UNKNOWN) {
            detectedClockType = when {
                kotlin.math.abs(uptimeSec - kernelTsSec) <= 2.5 -> KernelClockType.MONOTONIC
                kotlin.math.abs(boottimeSec - kernelTsSec) <= 2.5 -> KernelClockType.BOOTTIME
                else -> KernelClockType.UNKNOWN
            }
            return false
        }

        val currentClockSec = when (detectedClockType) {
            KernelClockType.MONOTONIC -> uptimeSec
            KernelClockType.BOOTTIME -> boottimeSec
            KernelClockType.UNKNOWN -> return false
        }
        val ageSec = currentClockSec - kernelTsSec
        // Only reject clearly stale events (e.g., > 2.5s old from a frozen pipe) while tolerating minor jitter
        return ageSec > 2.5 && ageSec < 86400.0
    }

    private fun acquirePulseWakeLock() {
        runCatching {
            pulseWakeLock?.acquire(3500L)
            _runtimeState.update { it.copy(wakeLocksUsed = it.wakeLocksUsed + 1) }
        }
    }

    private suspend fun handleTriggeredMapping(
        mapping: KeyMappingEntity,
        event: CapturedKeyEvent,
        screenWasOff: Boolean,
    ) {
        if (screenWasOff && app.settingsStore.settings.value.shortWakeLockPulse) {
            acquirePulseWakeLock()
        }
        val backend = _runtimeState.value.activeBackend
        val settings = app.settingsStore.settings.value
        val result = app.actionExecutor.execute(mapping, backend, settings.globalHaptics)
        app.repository.recordMappingHit(mapping.id)
        app.repository.logEvent(
            EventLogEntity(
                mappingId = mapping.id,
                buttonLabel = mapping.keyLabel,
                triggerType = mapping.triggerType,
                actionLabel = mapping.actionEnum.label,
                screenWasOff = screenWasOff,
                backendUsed = backend.label,
                latencyMs = result.latencyMs,
                succeeded = result.succeeded,
                detail = result.detail,
            )
        )
    }

    private fun stopListening() {
        readerJob?.cancel()
        readerJob = null
        runCatching { activeRootProcess?.destroy() }
        activeRootProcess = null
        runCatching { activeShizukuStream?.destroy() }
        activeShizukuStream = null
        triggerEngine.clear()
        runCatching {
            if (pulseWakeLock?.isHeld == true) pulseWakeLock?.release()
        }
        _runtimeState.update {
            it.copy(
                isRunning = false,
                activeBackend = ActiveBackend.NONE,
                statusMessage = "Engine stopped",
            )
        }
    }

    override fun onDestroy() {
        val settings = app.settingsStore.settings.value
        stopListening()
        if (settings.serviceDesiredRunning && settings.keepAliveOnTaskRemoved) {
            scheduleSilentRestart()
        }
        keepAliveObserverJob?.cancel()
        shizukuObserverJob?.cancel()
        rulesJob?.cancel()
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun updateNotification() {
        if (!isInForegroundMode) return
        val state = _runtimeState.value
        val text = if (state.activeBackend == ActiveBackend.NONE) {
            "Standby · ${state.activeRuleCount} rules configured"
        } else {
            "${state.activeBackend.label} active · ${state.activeRuleCount} rules (${state.screenOffRuleCount} screen-off)"
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm?.notify(NOTIFICATION_ID, buildNotification(text))
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, KeyMapperService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(contentText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openIntent)
            .addAction(0, getString(R.string.notification_action_stop), stopIntent)
            .build()
    }

    companion object {
        const val CHANNEL_ID = "buttonx_engine_channel"
        const val NOTIFICATION_ID = 1007
        private const val RESTART_REQUEST_CODE = 4209
        const val ACTION_START = "com.cryndal.buttonx.action.START_ENGINE"
        const val ACTION_STOP = "com.cryndal.buttonx.action.STOP_ENGINE"
        const val ACTION_RESTART = "com.cryndal.buttonx.action.RESTART_ENGINE"

        private val _runtimeState = MutableStateFlow(ServiceRuntimeState())
        val runtimeState: StateFlow<ServiceRuntimeState> = _runtimeState.asStateFlow()

        fun start(context: Context) {
            val stealth = SettingsStore(context).settings.value.stealthNoNotification
            val intent = Intent(context, KeyMapperService::class.java).apply { action = ACTION_START }
            dispatchServiceStart(context, intent, stealth)
        }

        fun restart(context: Context) {
            val stealth = SettingsStore(context).settings.value.stealthNoNotification
            val intent = Intent(context, KeyMapperService::class.java).apply { action = ACTION_RESTART }
            dispatchServiceStart(context, intent, stealth)
        }

        private fun dispatchServiceStart(context: Context, intent: Intent, stealth: Boolean) {
            if (stealth) {
                runCatching { context.startService(intent) }
                    .onFailure {
                        _runtimeState.update {
                            it.copy(
                                statusMessage = "Disable battery optimization so stealth mode can run",
                            )
                        }
                    }
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, KeyMapperService::class.java).apply { action = ACTION_STOP }
            runCatching { context.startService(intent) }
        }
    }
}
