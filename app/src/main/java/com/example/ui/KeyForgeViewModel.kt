/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.KeyForgeApp
import com.example.data.local.EngineSettings
import com.example.data.local.EventLogEntity
import com.example.data.local.KeyMappingEntity
import com.example.data.model.ActionType
import com.example.data.model.ActiveBackend
import com.example.data.model.BackendPreference
import com.example.data.model.CapturedKeyEvent
import com.example.data.model.HardwareKeys
import com.example.data.model.InputDeviceInfo
import com.example.data.model.InstalledAppInfo
import com.example.data.model.ScreenScope
import com.example.data.model.ThemeMode
import com.example.data.model.TriggerType
import com.example.BuildConfig
import com.example.engine.AppUpdater
import com.example.engine.DownloadState
import com.example.engine.EvdevParser
import com.example.engine.PermissionState
import com.example.engine.PrivilegeStatus
import com.example.engine.ReleaseInfo
import com.example.engine.ShizukuEvent
import com.example.engine.ShizukuRequestOutcome
import com.example.engine.UpdateCheckResult
import com.example.service.KeyMapperService
import com.example.service.ServiceRuntimeState
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MappingFilter(val label: String) {
    ALL("All"),
    SCREEN_OFF("Screen Off"),
    ENABLED("Enabled"),
}

enum class LogFilter(val label: String) {
    ALL("All"),
    SCREEN_OFF("Screen Off"),
    FAILED("Issues"),
}

data class DiagnosticUiState(
    val privilegeStatus: PrivilegeStatus = PrivilegeStatus(),
    val isCheckingPrivileges: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = false,
    val isKeepAliveActive: Boolean = false,
    val scannedDevices: List<InputDeviceInfo> = emptyList(),
    val isScanningDevices: Boolean = false,
    val deviceScanMessage: String? = null,
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val lastLiveKey: CapturedKeyEvent? = null,
    val lastRawEventLine: String? = null,
    val isDirectCaptureActive: Boolean = false,
    val directCaptureSource: String? = null,
    val feedbackBanner: String? = null,
)

data class UpdateUiState(
    val isChecking: Boolean = false,
    val statusMessage: String? = null,
    val pendingRelease: ReleaseInfo? = null,
    val downloadState: DownloadState = DownloadState.Idle,
)

class KeyForgeViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as KeyForgeApp
    private val repository = app.repository
    private val settingsStore = app.settingsStore
    private val privilegeManager = app.privilegeManager
    private val actionExecutor = app.actionExecutor

    val mappings: StateFlow<List<KeyMappingEntity>> = repository.mappings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val logs: StateFlow<List<EventLogEntity>> = repository.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val settings: StateFlow<EngineSettings> = settingsStore.settings
    val serviceState: StateFlow<ServiceRuntimeState> = KeyMapperService.runtimeState

    private val _diagnostics = MutableStateFlow(DiagnosticUiState())
    val diagnostics: StateFlow<DiagnosticUiState> = _diagnostics.asStateFlow()

    private val _mappingFilter = MutableStateFlow(MappingFilter.ALL)
    val mappingFilter: StateFlow<MappingFilter> = _mappingFilter.asStateFlow()

    private val _logFilter = MutableStateFlow(LogFilter.ALL)
    val logFilter: StateFlow<LogFilter> = _logFilter.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private var directCaptureJob: Job? = null
    private var directCaptureProcess: Process? = null
    private var directShizukuStream: com.example.engine.PrivilegeManager.ShizukuRemoteStream? = null

    init {
        refreshDiagnostics()
        loadInstalledApps()
        if (settings.value.autoCheckUpdates) {
            checkForUpdates(manual = false)
        }
        viewModelScope.launch {
            app.capturedKeys.collect { key ->
                _diagnostics.update { it.copy(lastLiveKey = key) }
            }
        }
        viewModelScope.launch {
            com.example.service.KeepAliveAccessibilityService.isConnected.collect { connected ->
                val enabled = connected || com.example.service.KeepAliveAccessibilityService.isEnabledInSettings(app)
                _diagnostics.update { it.copy(isKeepAliveActive = enabled) }
            }
        }
        viewModelScope.launch {
            privilegeManager.shizukuEvents.collect { event ->
                val (state, detail) = privilegeManager.probeShizuku()
                _diagnostics.update {
                    it.copy(
                        privilegeStatus = it.privilegeStatus.copy(
                            shizukuState = state,
                            shizukuDetail = detail,
                            lastCheckedAt = System.currentTimeMillis(),
                        ),
                    )
                }
                if (event is ShizukuEvent.PermissionResult) {
                    _diagnostics.update {
                        it.copy(
                            feedbackBanner = if (event.granted) {
                                "Shizuku permission granted"
                            } else {
                                "Shizuku permission denied — enable ButtonX in Shizuku Authorized apps"
                            },
                        )
                    }
                }
                if (state == PermissionState.GRANTED &&
                    settings.value.serviceDesiredRunning &&
                    serviceState.value.activeBackend == ActiveBackend.NONE
                ) {
                    KeyMapperService.restart(app)
                }
            }
        }
    }

    /**
     * Spins up a temporary Root/Shizuku `getevent -lt` listener across ALL `/dev/input/event*`
     * nodes so OEM dedicated keys (such as Infinix Folax / AI buttons) are detected immediately
     * during Record mode or Live Monitor even when the background engine is stopped or filtered.
     */
    fun startDirectKeyCapture() {
        if (directCaptureJob?.isActive == true) return
        directCaptureJob = viewModelScope.launch(Dispatchers.IO) {
            val status = privilegeManager.refreshStatus()
            val useRoot = status.rootState == PermissionState.GRANTED
            val useShizuku = !useRoot && status.shizukuState == PermissionState.GRANTED

            if (!useRoot && !useShizuku) {
                _diagnostics.update {
                    it.copy(
                        isDirectCaptureActive = false,
                        directCaptureSource = "IN-APP",
                        privilegeStatus = status,
                    )
                }
                return@launch
            }

            _diagnostics.update {
                it.copy(
                    isDirectCaptureActive = true,
                    directCaptureSource = if (useRoot) "ROOT" else "SHIZUKU",
                    privilegeStatus = status,
                    lastRawEventLine = "Listening on all /dev/input/event* nodes...",
                )
            }

            try {
                if (useRoot) {
                    val process = privilegeManager.startRootEventStream(emptySet()) ?: run {
                        _diagnostics.update {
                            it.copy(
                                isDirectCaptureActive = false,
                                lastRawEventLine = "Failed to spawn su getevent -lt",
                            )
                        }
                        return@launch
                    }
                    directCaptureProcess = process
                    process.inputStream.bufferedReader().use { reader ->
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            val trimmed = line.trim()
                            if (trimmed.contains("EV_KEY", ignoreCase = true) ||
                                trimmed.contains("could not", ignoreCase = true) ||
                                trimmed.contains("denied", ignoreCase = true)
                            ) {
                                _diagnostics.update { it.copy(lastRawEventLine = trimmed.take(120)) }
                            }
                            val parsed = EvdevParser.parseKeyLine(line, "ROOT") ?: continue
                            app.emitCapturedKey(parsed)
                        }
                    }
                } else {
                    val remote = privilegeManager.startShizukuEventStream(emptySet()) ?: return@launch
                    directShizukuStream = remote
                    remote.openReader()?.use { reader ->
                        while (isActive) {
                            val line = reader.readLine() ?: break
                            val trimmed = line.trim()
                            if (trimmed.contains("EV_KEY", ignoreCase = true)) {
                                _diagnostics.update { it.copy(lastRawEventLine = trimmed.take(120)) }
                            }
                            val parsed = EvdevParser.parseKeyLine(line, "SHIZUKU") ?: continue
                            app.emitCapturedKey(parsed)
                        }
                    }
                }
            } catch (_: Exception) {
                // Stream cancelled or closed cleanly
            } finally {
                stopDirectCaptureResources()
                _diagnostics.update {
                    it.copy(isDirectCaptureActive = false, directCaptureSource = null)
                }
            }
        }
    }

    fun stopDirectKeyCapture() {
        directCaptureJob?.cancel()
        directCaptureJob = null
        stopDirectCaptureResources()
        _diagnostics.update { it.copy(isDirectCaptureActive = false, directCaptureSource = null) }
    }

    fun toggleDirectKeyCapture() {
        if (_diagnostics.value.isDirectCaptureActive) stopDirectKeyCapture()
        else startDirectKeyCapture()
    }

    private fun stopDirectCaptureResources() {
        runCatching { directCaptureProcess?.destroy() }
        directCaptureProcess = null
        runCatching { directShizukuStream?.destroy() }
        directShizukuStream = null
    }

    override fun onCleared() {
        stopDirectKeyCapture()
        super.onCleared()
    }

    fun setMappingFilter(filter: MappingFilter) {
        _mappingFilter.value = filter
    }

    fun setLogFilter(filter: LogFilter) {
        _logFilter.value = filter
    }

    fun clearFeedback() {
        _diagnostics.update { it.copy(feedbackBanner = null) }
    }

    fun emitInAppKeyEvent(androidKeyCode: Int, isDown: Boolean) {
        val preset = HardwareKeys.fromAndroidKeyCode(androidKeyCode)
        val evdevName = preset?.evdevName ?: "KEY_ANDROID_$androidKeyCode"
        val display = preset?.displayName ?: androidKeyCodeToLabel(androidKeyCode)
        val event = CapturedKeyEvent(
            devicePath = "FOREGROUND",
            evdevName = evdevName,
            evdevCode = preset?.evdevCode ?: androidKeyCode,
            androidKeyCode = androidKeyCode,
            displayName = display,
            isDown = isDown,
            source = "IN-APP",
        )
        app.emitCapturedKey(event)
    }

    private fun androidKeyCodeToLabel(code: Int): String {
        return android.view.KeyEvent.keyCodeToString(code)
            .removePrefix("KEYCODE_")
            .replace('_', ' ')
            .lowercase()
            .split(' ')
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }
    }

    fun refreshDiagnostics() {
        viewModelScope.launch {
            _diagnostics.update { it.copy(isCheckingPrivileges = true) }
            val status = privilegeManager.refreshStatus()
            val ignoringBattery = checkBatteryExemption()
            val keepAlive = checkKeepAliveActive()
            _diagnostics.update {
                it.copy(
                    privilegeStatus = status,
                    isCheckingPrivileges = false,
                    isIgnoringBatteryOptimizations = ignoringBattery,
                    isKeepAliveActive = keepAlive,
                )
            }
        }
    }

    fun refreshBatteryStatus() {
        _diagnostics.update {
            it.copy(
                isIgnoringBatteryOptimizations = checkBatteryExemption(),
                isKeepAliveActive = checkKeepAliveActive(),
            )
        }
    }

    fun refreshShizukuStatus() {
        viewModelScope.launch {
            val (state, detail) = privilegeManager.probeShizuku()
            _diagnostics.update {
                it.copy(
                    privilegeStatus = it.privilegeStatus.copy(
                        shizukuState = state,
                        shizukuDetail = detail,
                        lastCheckedAt = System.currentTimeMillis(),
                    ),
                )
            }
        }
    }

    private fun checkKeepAliveActive(): Boolean {
        return com.example.service.KeepAliveAccessibilityService.isConnected.value ||
            com.example.service.KeepAliveAccessibilityService.isEnabledInSettings(app)
    }

    private fun checkBatteryExemption(): Boolean {
        return runCatching {
            val pm = app.getSystemService(PowerManager::class.java)
            pm?.isIgnoringBatteryOptimizations(app.packageName) == true
        }.getOrDefault(false)
    }

    fun openBatteryOptimizationSettings() {
        val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }

    fun enableAntiFreezeKeepAlive() {
        viewModelScope.launch {
            val status = privilegeManager.refreshStatus()
            val backend = when {
                status.rootState == PermissionState.GRANTED -> com.example.data.model.ActiveBackend.ROOT
                status.shizukuState == PermissionState.GRANTED -> com.example.data.model.ActiveBackend.SHIZUKU
                else -> com.example.data.model.ActiveBackend.NONE
            }
            var ok = false
            if (backend != com.example.data.model.ActiveBackend.NONE) {
                privilegeManager.applyBackgroundExemptions(backend)
                ok = privilegeManager.setKeepAliveAccessibility(true, backend)
            }
            if (ok) {
                kotlinx.coroutines.delay(500L)
                val active = checkKeepAliveActive()
                _diagnostics.update {
                    it.copy(
                        isKeepAliveActive = active,
                        isIgnoringBatteryOptimizations = checkBatteryExemption(),
                        feedbackBanner = if (active) "Anti-Freeze Keep-Alive active (zero notification)"
                        else "Enable ButtonX in Accessibility settings to prevent OS freeze",
                    )
                }
                if (!active) openAccessibilitySettings()
            } else {
                openAccessibilitySettings()
                _diagnostics.update {
                    it.copy(feedbackBanner = "Toggle ButtonX ON under Accessibility to prevent 5-min OS freeze")
                }
            }
        }
    }

    fun openAccessibilitySettings() {
        val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }

    fun testRootAccess() {
        viewModelScope.launch {
            _diagnostics.update { it.copy(isCheckingPrivileges = true) }
            val (state, detail) = privilegeManager.probeRoot()
            _diagnostics.update {
                it.copy(
                    privilegeStatus = it.privilegeStatus.copy(
                        rootState = state,
                        rootDetail = detail,
                        lastCheckedAt = System.currentTimeMillis(),
                    ),
                    isCheckingPrivileges = false,
                    feedbackBanner = detail,
                )
            }
        }
    }

    fun requestShizukuPermission(onNeedLegacyRuntimePermission: (() -> Unit)? = null) {
        when (privilegeManager.requestShizukuPermission(openManagerIfGranted = true)) {
            ShizukuRequestOutcome.DIALOG_SHOWN -> {
                _diagnostics.update {
                    it.copy(feedbackBanner = "Approve ButtonX in the Shizuku permission prompt")
                }
            }
            ShizukuRequestOutcome.NEEDS_PRE_V11_RUNTIME_PERMISSION -> {
                if (onNeedLegacyRuntimePermission != null) {
                    onNeedLegacyRuntimePermission()
                } else {
                    privilegeManager.launchShizukuManager()
                }
            }
            ShizukuRequestOutcome.ALREADY_GRANTED,
            ShizukuRequestOutcome.ALREADY_GRANTED_OPENED_MANAGER -> {
                refreshShizukuStatus()
            }
            ShizukuRequestOutcome.NOT_RUNNING_LAUNCHED_MANAGER -> {
                _diagnostics.update {
                    it.copy(feedbackBanner = "Start Shizuku first, then return to ButtonX")
                }
            }
            ShizukuRequestOutcome.NOT_INSTALLED -> {
                _diagnostics.update {
                    it.copy(feedbackBanner = "Shizuku app (moe.shizuku.privileged.api) is not installed.")
                }
            }
            ShizukuRequestOutcome.FAILED -> {
                _diagnostics.update {
                    it.copy(feedbackBanner = "Could not request Shizuku permission. Check Shizuku Manager.")
                }
            }
        }
    }

    fun scanInputDevices() {
        viewModelScope.launch {
            _diagnostics.update { it.copy(isScanningDevices = true, deviceScanMessage = null) }
            val status = privilegeManager.refreshStatus()
            val rawOutput: String? = when {
                status.rootState == PermissionState.GRANTED ->
                    privilegeManager.runRootCommand("getevent -p", 6000L).takeIf { it.isSuccess }?.stdout
                status.shizukuState == PermissionState.GRANTED ->
                    privilegeManager.runShizukuCommand(arrayOf("getevent", "-p")).takeIf { it.isSuccess }?.stdout
                else -> null
            }
            if (rawOutput.isNullOrBlank()) {
                _diagnostics.update {
                    it.copy(
                        isScanningDevices = false,
                        deviceScanMessage = "Grant Root or Shizuku first to inspect /dev/input/event* hardware nodes.",
                    )
                }
                return@launch
            }
            val parsed = EvdevParser.parseDevicesOutput(rawOutput)
            _diagnostics.update {
                it.copy(
                    isScanningDevices = false,
                    scannedDevices = parsed,
                    deviceScanMessage = if (parsed.isEmpty()) "No EV_KEY input nodes reported." else "Found ${parsed.size} input nodes. Select button devices to minimize CPU wakeups.",
                )
            }
        }
    }

    fun toggleEngineService() {
        if (serviceState.value.isRunning) {
            KeyMapperService.stop(app)
            _diagnostics.update { it.copy(feedbackBanner = "ButtonX engine stopped") }
        } else {
            KeyMapperService.start(app)
            val mode = if (settings.value.stealthNoNotification) "silent background" else "low-power"
            _diagnostics.update { it.copy(feedbackBanner = "Starting $mode listener...") }
        }
    }

    fun restartEngineIfRunning() {
        if (serviceState.value.isRunning) {
            KeyMapperService.restart(app)
        }
    }

    fun setBackendPreference(pref: BackendPreference) {
        settingsStore.setPreferredBackend(pref)
        restartEngineIfRunning()
    }

    fun setLowPowerFilter(enabled: Boolean) {
        settingsStore.setLowPowerDeviceFilter(enabled)
        restartEngineIfRunning()
    }

    fun setWakeLockPulse(enabled: Boolean) {
        settingsStore.setShortWakeLockPulse(enabled)
    }

    fun setStealthNoNotification(enabled: Boolean) {
        settingsStore.setStealthNoNotification(enabled)
        restartEngineIfRunning()
        _diagnostics.update {
            it.copy(
                feedbackBanner = if (enabled) "Stealth mode ON — no notification will be shown"
                else "Stealth mode OFF — silent notification enabled",
            )
        }
    }

    fun setKeepAliveOnTaskRemoved(enabled: Boolean) {
        settingsStore.setKeepAliveOnTaskRemoved(enabled)
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        settingsStore.setAutoCheckUpdates(enabled)
    }

    fun setStartOnBoot(enabled: Boolean) {
        settingsStore.setStartOnBoot(enabled)
    }

    fun setGlobalHaptics(enabled: Boolean) {
        settingsStore.setGlobalHaptics(enabled)
    }

    fun checkForUpdates(manual: Boolean) {
        if (_updateState.value.isChecking) return
        viewModelScope.launch {
            _updateState.update { it.copy(isChecking = true, statusMessage = if (manual) "Checking for updates..." else it.statusMessage) }
            val result = AppUpdater.checkForUpdate(BuildConfig.VERSION_NAME)
            settingsStore.setLastUpdateCheckAt(System.currentTimeMillis())
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = "Update ${result.release.versionTag} available",
                            pendingRelease = result.release,
                            downloadState = DownloadState.Idle,
                        )
                    }
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = "Up to date (v${result.currentVersion})",
                        )
                    }
                    if (manual) {
                        _diagnostics.update { it.copy(feedbackBanner = "ButtonX v${result.currentVersion} is up to date") }
                    }
                }
                is UpdateCheckResult.Error -> {
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            statusMessage = if (manual) result.message else "Auto-check skipped (offline or unavailable)",
                        )
                    }
                    if (manual) {
                        _diagnostics.update { it.copy(feedbackBanner = "Update check failed: ${result.message}") }
                    }
                }
            }
        }
    }

    fun downloadPendingUpdate() {
        val release = _updateState.value.pendingRelease ?: return
        viewModelScope.launch {
            _updateState.update { it.copy(downloadState = DownloadState.Downloading(0f, 0L, release.apkSizeBytes)) }
            val result = AppUpdater.downloadApk(app, release) { progress, downloaded, total ->
                _updateState.update {
                    it.copy(downloadState = DownloadState.Downloading(progress, downloaded, total))
                }
            }
            result.onSuccess { file ->
                _updateState.update { it.copy(downloadState = DownloadState.ReadyToInstall(file)) }
                val started = AppUpdater.installApk(app, file)
                if (!started) {
                    _diagnostics.update {
                        it.copy(feedbackBanner = "Allow 'Install unknown apps' for ButtonX, then tap Install again.")
                    }
                }
            }.onFailure { err ->
                _updateState.update {
                    it.copy(downloadState = DownloadState.Failed(err.message ?: "Download failed"))
                }
            }
        }
    }

    fun installDownloadedApk(file: File) {
        val started = AppUpdater.installApk(app, file)
        if (!started) {
            _diagnostics.update {
                it.copy(feedbackBanner = "Allow 'Install unknown apps' for ButtonX, then tap Install.")
            }
        }
    }

    fun dismissUpdateDialog() {
        _updateState.update { it.copy(pendingRelease = null, downloadState = DownloadState.Idle) }
    }

    fun openSourceRepo() = AppUpdater.openExternalUrl(app, AppUpdater.REPO_URL)

    fun openReleasePage(url: String) = AppUpdater.openExternalUrl(app, url)

    fun openCryndalWebsite() = AppUpdater.openExternalUrl(app, AppUpdater.WEBSITE_URL)

    fun openReportEmail() = AppUpdater.openEmail(
        app,
        AppUpdater.REPORT_EMAIL,
        "ButtonX v${BuildConfig.VERSION_NAME} Feedback / Issue",
    )

    fun toggleDevicePath(path: String) {
        settingsStore.toggleDevicePath(path)
        restartEngineIfRunning()
    }

    fun setThemeMode(mode: ThemeMode) {
        settingsStore.setThemeMode(mode)
    }

    fun saveMapping(mapping: KeyMappingEntity) {
        viewModelScope.launch {
            repository.saveMapping(mapping)
            _diagnostics.update { it.copy(feedbackBanner = "Saved \"${mapping.name}\"") }
        }
    }

    fun toggleMappingEnabled(mapping: KeyMappingEntity) {
        viewModelScope.launch {
            repository.setMappingEnabled(mapping.id, !mapping.isEnabled)
        }
    }

    fun deleteMapping(id: Long) {
        viewModelScope.launch {
            repository.deleteMapping(id)
            _diagnostics.update { it.copy(feedbackBanner = "Mapping removed") }
        }
    }

    fun addStarterPreset(preset: StarterPreset) {
        viewModelScope.launch {
            repository.saveMapping(preset.toEntity())
            _diagnostics.update { it.copy(feedbackBanner = "Added \"${preset.title}\"") }
        }
    }

    fun testMappingAction(mapping: KeyMappingEntity) {
        viewModelScope.launch {
            val active = serviceState.value.activeBackend.takeIf { it != ActiveBackend.NONE }
                ?: when {
                    _diagnostics.value.privilegeStatus.rootState == PermissionState.GRANTED -> ActiveBackend.ROOT
                    _diagnostics.value.privilegeStatus.shizukuState == PermissionState.GRANTED -> ActiveBackend.SHIZUKU
                    else -> ActiveBackend.NONE
                }
            val result = actionExecutor.execute(
                mapping = mapping,
                backend = active,
                globalHaptics = settings.value.globalHaptics,
            )
            repository.logEvent(
                EventLogEntity(
                    mappingId = mapping.id.takeIf { it > 0L },
                    buttonLabel = mapping.keyLabel,
                    triggerType = mapping.triggerType,
                    actionLabel = mapping.actionEnum.label,
                    screenWasOff = false,
                    backendUsed = "TEST",
                    latencyMs = result.latencyMs,
                    succeeded = result.succeeded,
                    detail = result.detail,
                )
            )
            _diagnostics.update {
                it.copy(feedbackBanner = "${if (result.succeeded) "OK" else "Error"}: ${result.detail} (${result.latencyMs}ms)")
            }
        }
    }

    fun clearLogs() {
        viewModelScope.launch {
            repository.clearLogs()
            _diagnostics.update { it.copy(feedbackBanner = "Activity log cleared") }
        }
    }

    private fun loadInstalledApps() {
        viewModelScope.launch {
            val apps = withContext(Dispatchers.IO) {
                val pm = app.packageManager
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.queryIntentActivities(intent, 0)
                }
                resolveInfos.map {
                    InstalledAppInfo(
                        label = it.loadLabel(pm).toString(),
                        packageName = it.activityInfo.packageName,
                    )
                }.distinctBy { it.packageName }.sortedBy { it.label.lowercase() }
            }
            _diagnostics.update { it.copy(installedApps = apps) }
        }
    }
}

data class StarterPreset(
    val title: String,
    val subtitle: String,
    val keyCode: Int,
    val keyLabel: String,
    val androidKeyCode: Int,
    val trigger: TriggerType,
    val scope: ScreenScope,
    val action: ActionType,
) {
    fun toEntity() = KeyMappingEntity(
        name = title,
        keyCode = keyCode,
        keyLabel = keyLabel,
        androidKeyCode = androidKeyCode,
        triggerType = trigger.name,
        screenScope = scope.name,
        actionType = action.name,
        hapticFeedback = true,
        isEnabled = true,
    )

    companion object {
        val defaults = listOf(
            StarterPreset(
                title = "Pocket Torch",
                subtitle = "Vol Up · 2× · Screen Off",
                keyCode = 115,
                keyLabel = "KEY_VOLUMEUP",
                androidKeyCode = android.view.KeyEvent.KEYCODE_VOLUME_UP,
                trigger = TriggerType.DOUBLE_PRESS,
                scope = ScreenScope.SCREEN_OFF_ONLY,
                action = ActionType.FLASHLIGHT_TOGGLE,
            ),
            StarterPreset(
                title = "Skip Track",
                subtitle = "Vol Up · Hold · Always",
                keyCode = 115,
                keyLabel = "KEY_VOLUMEUP",
                androidKeyCode = android.view.KeyEvent.KEYCODE_VOLUME_UP,
                trigger = TriggerType.LONG_PRESS,
                scope = ScreenScope.ALWAYS,
                action = ActionType.MEDIA_NEXT,
            ),
            StarterPreset(
                title = "Quick Camera",
                subtitle = "Vol Down · 2× · Screen Off",
                keyCode = 114,
                keyLabel = "KEY_VOLUMEDOWN",
                androidKeyCode = android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
                trigger = TriggerType.DOUBLE_PRESS,
                scope = ScreenScope.SCREEN_OFF_ONLY,
                action = ActionType.LAUNCH_CAMERA,
            ),
            StarterPreset(
                title = "Silent Toggle",
                subtitle = "Vol Down · Hold · Always",
                keyCode = 114,
                keyLabel = "KEY_VOLUMEDOWN",
                androidKeyCode = android.view.KeyEvent.KEYCODE_VOLUME_DOWN,
                trigger = TriggerType.LONG_PRESS,
                scope = ScreenScope.ALWAYS,
                action = ActionType.RINGER_CYCLE,
            ),
        )
    }
}
