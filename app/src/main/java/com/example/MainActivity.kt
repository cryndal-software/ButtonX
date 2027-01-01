/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.local.KeyMappingEntity
import com.example.ui.KeyForgeViewModel
import com.example.ui.components.UpdateAvailableDialog
import com.example.ui.screens.EngineScreen
import com.example.ui.screens.LogsScreen
import com.example.ui.screens.MappingEditorScreen
import com.example.ui.screens.MappingsScreen
import com.example.ui.screens.SettingsScreen
import com.example.ui.theme.KeyForgeTheme

enum class AppTab(
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
) {
    MAPPINGS("Mappings", Icons.Rounded.Keyboard, Icons.Outlined.Keyboard),
    ENGINE("Engine", Icons.Rounded.Tune, Icons.Outlined.Tune),
    LOGS("Activity", Icons.Rounded.History, Icons.Outlined.History),
    SETTINGS("Settings", Icons.Rounded.Settings, Icons.Outlined.Settings),
}

class MainActivity : ComponentActivity() {
    private val viewModel: KeyForgeViewModel by viewModels()

    @Volatile
    private var captureHardwareKeysInApp: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by viewModel.settings.collectAsStateWithLifecycle()
            KeyForgeTheme(themeMode = settings.themeMode) {
                ButtonXRootApp(
                    viewModel = viewModel,
                    onHardwareCaptureChanged = { captureHardwareKeysInApp = it },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshBatteryStatus()
        viewModel.refreshShizukuStatus()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val code = event.keyCode
        val isHardwareCandidate = code != KeyEvent.KEYCODE_BACK &&
            code != KeyEvent.KEYCODE_UNKNOWN
        if (isHardwareCandidate && (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP)) {
            if (event.repeatCount == 0) {
                viewModel.emitInAppKeyEvent(code, event.action == KeyEvent.ACTION_DOWN)
            }
            if (captureHardwareKeysInApp) {
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}

@Composable
private fun ButtonXRootApp(
    viewModel: KeyForgeViewModel,
    onHardwareCaptureChanged: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val mappings by viewModel.mappings.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val serviceState by viewModel.serviceState.collectAsStateWithLifecycle()
    val diagnostics by viewModel.diagnostics.collectAsStateWithLifecycle()
    val mappingFilter by viewModel.mappingFilter.collectAsStateWithLifecycle()
    val logFilter by viewModel.logFilter.collectAsStateWithLifecycle()
    val updateState by viewModel.updateState.collectAsStateWithLifecycle()

    var currentTab by rememberSaveable { mutableStateOf(AppTab.MAPPINGS) }
    var isEditorOpen by rememberSaveable { mutableStateOf(false) }
    var editingMapping by remember { mutableStateOf<KeyMappingEntity?>(null) }

    val snackbarHostState = remember { SnackbarHostState() }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { viewModel.toggleEngineService() },
    )
    val legacyShizukuPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
        onResult = { viewModel.refreshShizukuStatus() },
    )

    fun onToggleEngineClick() {
        // In Stealth Mode (default ON), zero notification is shown — no POST_NOTIFICATIONS needed!
        if (!serviceState.isRunning &&
            !settings.stealthNoNotification &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        ) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        viewModel.toggleEngineService()
    }

    LaunchedEffect(diagnostics.feedbackBanner) {
        val msg = diagnostics.feedbackBanner ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearFeedback()
    }

    LaunchedEffect(currentTab, isEditorOpen) {
        if (!isEditorOpen) {
            onHardwareCaptureChanged(false)
        }
    }

    BackHandler(enabled = !isEditorOpen && currentTab != AppTab.MAPPINGS) {
        currentTab = AppTab.MAPPINGS
    }

    // Show auto-update popup whenever a newer GitHub release is detected
    val pendingRelease = updateState.pendingRelease
    if (pendingRelease != null) {
        UpdateAvailableDialog(
            release = pendingRelease,
            downloadState = updateState.downloadState,
            onDownload = viewModel::downloadPendingUpdate,
            onInstall = viewModel::installDownloadedApk,
            onOpenBrowser = { viewModel.openReleasePage(pendingRelease.htmlUrl) },
            onDismiss = viewModel::dismissUpdateDialog,
        )
    }

    if (isEditorOpen) {
        MappingEditorScreen(
            existing = editingMapping,
            latestKeyEvent = diagnostics.lastLiveKey,
            captureSource = diagnostics.directCaptureSource,
            lastRawEventLine = diagnostics.lastRawEventLine ?: serviceState.lastRawLine,
            installedApps = diagnostics.installedApps,
            scannedDevices = diagnostics.scannedDevices,
            onRecordingActiveChange = { active ->
                onHardwareCaptureChanged(active)
                if (active) viewModel.startDirectKeyCapture()
                else viewModel.stopDirectKeyCapture()
            },
            onSave = { entity ->
                viewModel.stopDirectKeyCapture()
                viewModel.saveMapping(entity)
                isEditorOpen = false
                editingMapping = null
            },
            onTestAction = { viewModel.testMappingAction(it) },
            onBack = {
                viewModel.stopDirectKeyCapture()
                isEditorOpen = false
                editingMapping = null
            },
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            floatingActionButton = {
                if (currentTab == AppTab.MAPPINGS) {
                    ExtendedFloatingActionButton(
                        onClick = {
                            editingMapping = null
                            isEditorOpen = true
                        },
                        icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
                        text = { Text("New Map", style = MaterialTheme.typography.labelLarge) },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.testTag("fab_new_mapping"),
                    )
                }
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars,
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label, style = MaterialTheme.typography.labelLarge) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                                ),
                                modifier = Modifier.testTag("nav_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }
            },
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding),
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.windowInsetsPadding(WindowInsets.navigationBars),
                    ) {
                        AppTab.entries.forEach { tab ->
                            val selected = currentTab == tab
                            NavigationRailItem(
                                selected = selected,
                                onClick = { currentTab = tab },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = tab.label,
                                    )
                                },
                                label = { Text(tab.label) },
                                modifier = Modifier.testTag("rail_tab_${tab.name.lowercase()}"),
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f)) {
                    when (currentTab) {
                        AppTab.MAPPINGS -> MappingsScreen(
                            mappings = mappings,
                            filter = mappingFilter,
                            serviceState = serviceState,
                            privilegeStatus = diagnostics.privilegeStatus,
                            onFilterChange = viewModel::setMappingFilter,
                            onToggleService = ::onToggleEngineClick,
                            onCreateNew = {
                                editingMapping = null
                                isEditorOpen = true
                            },
                            onEditMapping = { mapping ->
                                editingMapping = mapping
                                isEditorOpen = true
                            },
                            onToggleEnabled = viewModel::toggleMappingEnabled,
                            onDeleteMapping = viewModel::deleteMapping,
                            onTestMapping = viewModel::testMappingAction,
                            onAddPreset = viewModel::addStarterPreset,
                            onOpenEngineTab = { currentTab = AppTab.ENGINE },
                        )

                        AppTab.ENGINE -> EngineScreen(
                            settings = settings,
                            diagnostics = diagnostics,
                            serviceState = serviceState,
                            onBackendPreferenceChange = viewModel::setBackendPreference,
                            onRefreshDiagnostics = viewModel::refreshDiagnostics,
                            onTestRoot = viewModel::testRootAccess,
                            onRequestShizuku = {
                                viewModel.requestShizukuPermission {
                                    legacyShizukuPermissionLauncher.launch(
                                        com.example.engine.PrivilegeManager.SHIZUKU_PERMISSION,
                                    )
                                }
                            },
                            onOpenBatterySettings = viewModel::openBatteryOptimizationSettings,
                            onEnableAntiFreeze = viewModel::enableAntiFreezeKeepAlive,
                            onToggleLowPowerFilter = viewModel::setLowPowerFilter,
                            onToggleWakeLockPulse = viewModel::setWakeLockPulse,
                            onToggleStartOnBoot = viewModel::setStartOnBoot,
                            onToggleGlobalHaptics = viewModel::setGlobalHaptics,
                            onScanDevices = viewModel::scanInputDevices,
                            onToggleDevicePath = viewModel::toggleDevicePath,
                            onToggleDirectCapture = viewModel::toggleDirectKeyCapture,
                            onThemeModeChange = viewModel::setThemeMode,
                        )

                        AppTab.LOGS -> LogsScreen(
                            logs = logs,
                            filter = logFilter,
                            onFilterChange = viewModel::setLogFilter,
                            onClearLogs = viewModel::clearLogs,
                        )

                        AppTab.SETTINGS -> SettingsScreen(
                            settings = settings,
                            isIgnoringBatteryOptimizations = diagnostics.isIgnoringBatteryOptimizations,
                            isKeepAliveActive = diagnostics.isKeepAliveActive || serviceState.keepAliveBound,
                            updateState = updateState,
                            onThemeModeChange = viewModel::setThemeMode,
                            onToggleStealthMode = viewModel::setStealthNoNotification,
                            onToggleKeepAlive = viewModel::setKeepAliveOnTaskRemoved,
                            onToggleStartOnBoot = viewModel::setStartOnBoot,
                            onToggleAutoCheckUpdates = viewModel::setAutoCheckUpdates,
                            onOpenBatterySettings = viewModel::openBatteryOptimizationSettings,
                            onEnableAntiFreeze = viewModel::enableAntiFreezeKeepAlive,
                            onCheckForUpdates = { viewModel.checkForUpdates(manual = true) },
                            onOpenSource = viewModel::openSourceRepo,
                            onOpenWebsite = viewModel::openCryndalWebsite,
                            onReportIssue = viewModel::openReportEmail,
                        )
                    }
                }
            }
        }
    }
}
