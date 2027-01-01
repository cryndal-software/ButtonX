/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeveloperBoard
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.local.EngineSettings
import com.example.data.model.BackendPreference
import com.example.data.model.InputDeviceInfo
import com.example.data.model.ThemeMode
import com.example.engine.PermissionState
import com.example.service.ServiceRuntimeState
import com.example.ui.DiagnosticUiState
import com.example.ui.components.MonoBadge
import com.example.ui.components.permissionColors

@Composable
fun EngineScreen(
    settings: EngineSettings,
    diagnostics: DiagnosticUiState,
    serviceState: ServiceRuntimeState,
    onBackendPreferenceChange: (BackendPreference) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    onTestRoot: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onEnableAntiFreeze: () -> Unit,
    onToggleLowPowerFilter: (Boolean) -> Unit,
    onToggleWakeLockPulse: (Boolean) -> Unit,
    onToggleStartOnBoot: (Boolean) -> Unit,
    onToggleGlobalHaptics: (Boolean) -> Unit,
    onScanDevices: () -> Unit,
    onToggleDevicePath: (String) -> Unit,
    onToggleDirectCapture: () -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text(
                            text = "Engine & Power",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        Text(
                            text = "Root, Shizuku, evdev nodes & Doze tuning",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(
                        onClick = onRefreshDiagnostics,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("refresh_diagnostics_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (diagnostics.isCheckingPrivileges) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Check", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Preferred Backend Selector
            item {
                SectionCard(
                    title = "Detection Backend",
                    icon = Icons.Rounded.DeveloperBoard,
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        BackendPreference.entries.forEachIndexed { index, pref ->
                            SegmentedButton(
                                selected = settings.preferredBackend == pref,
                                onClick = { onBackendPreferenceChange(pref) },
                                shape = SegmentedButtonDefaults.itemShape(index, BackendPreference.entries.size),
                                modifier = Modifier.testTag("backend_pref_${pref.name.lowercase()}"),
                            ) {
                                Text(
                                    text = pref.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = settings.preferredBackend.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // Root (su) Card
            item {
                val (bg, fg) = permissionColors(diagnostics.privilegeStatus.rootState)
                SectionCard(
                    title = "Root Permission (su)",
                    icon = Icons.Rounded.Security,
                    trailing = {
                        MonoBadge(
                            text = diagnostics.privilegeStatus.rootState.label.uppercase(),
                            containerColor = bg,
                            contentColor = fg,
                            borderColor = fg.copy(alpha = 0.3f),
                        )
                    },
                ) {
                    Text(
                        text = diagnostics.privilegeStatus.rootDetail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onTestRoot,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("test_root_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Shield, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Probe su Binary", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            // Shizuku Card
            item {
                val (bg, fg) = permissionColors(diagnostics.privilegeStatus.shizukuState)
                SectionCard(
                    title = "Shizuku Permission",
                    icon = Icons.Rounded.Usb,
                    trailing = {
                        MonoBadge(
                            text = diagnostics.privilegeStatus.shizukuState.label.uppercase(),
                            containerColor = bg,
                            contentColor = fg,
                            borderColor = fg.copy(alpha = 0.3f),
                        )
                    },
                ) {
                    Text(
                        text = diagnostics.privilegeStatus.shizukuDetail,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onRequestShizuku,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("request_shizuku_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = when (diagnostics.privilegeStatus.shizukuState) {
                                PermissionState.GRANTED -> "Open Shizuku Manager"
                                PermissionState.DENIED -> "Request Shizuku Access"
                                PermissionState.NOT_RUNNING -> "Open Shizuku to Start"
                                else -> "Check Shizuku"
                            },
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            // Ultra-Low Battery Tuning
            item {
                SectionCard(
                    title = "Low-Battery Optimization",
                    icon = Icons.Rounded.BatterySaver,
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (diagnostics.isIgnoringBatteryOptimizations) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (diagnostics.isIgnoringBatteryOptimizations) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (diagnostics.isIgnoringBatteryOptimizations) Icons.Rounded.CheckCircle
                                else Icons.Rounded.Settings,
                                contentDescription = null,
                                tint = if (diagnostics.isIgnoringBatteryOptimizations) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (diagnostics.isIgnoringBatteryOptimizations) {
                                        "Unrestricted background access"
                                    } else {
                                        "Battery optimization active"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Required for reliable screen-off button detection.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            OutlinedButton(
                                onClick = onOpenBatterySettings,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("open_battery_settings_button"),
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Open", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val keepAliveOk = diagnostics.isKeepAliveActive || serviceState.keepAliveBound
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = if (keepAliveOk) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                        },
                        border = BorderStroke(
                            1.dp,
                            if (keepAliveOk) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
                            else MaterialTheme.colorScheme.secondary.copy(alpha = 0.4f),
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = if (keepAliveOk) Icons.Rounded.CheckCircle else Icons.Rounded.Shield,
                                contentDescription = null,
                                tint = if (keepAliveOk) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (keepAliveOk) "Anti-Freeze Keep-Alive active"
                                    else "Enable Anti-Freeze Keep-Alive",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Prevents Android from freezing ButtonX after 5-10 min with zero notification.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (!keepAliveOk) {
                                Button(
                                    onClick = onEnableAntiFreeze,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("enable_antifreeze_button"),
                                    shape = RoundedCornerShape(10.dp),
                                ) {
                                    Text("Enable", style = MaterialTheme.typography.labelLarge)
                                }
                            } else {
                                MonoBadge(
                                    text = "NO FREEZE",
                                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                                    contentColor = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    EngineToggleRow(
                        title = "Filter EV_KEY nodes only",
                        subtitle = "Ignores touchscreen events so CPU stays asleep",
                        checked = settings.lowPowerDeviceFilter,
                        onCheckedChange = onToggleLowPowerFilter,
                        tag = "toggle_evkey_filter",
                    )
                    EngineToggleRow(
                        title = "Event-driven WakeLock pulse",
                        subtitle = "Uses max 3s pulse on press — zero permanent lock",
                        checked = settings.shortWakeLockPulse,
                        onCheckedChange = onToggleWakeLockPulse,
                        tag = "toggle_wakelock_pulse",
                    )
                    EngineToggleRow(
                        title = "Start automatically on boot",
                        subtitle = "Resumes last engine state after reboot",
                        checked = settings.startOnBoot,
                        onCheckedChange = onToggleStartOnBoot,
                        tag = "toggle_start_boot",
                    )
                    EngineToggleRow(
                        title = "Global haptic confirmation",
                        subtitle = "Short vibration pulse when screen is off",
                        checked = settings.globalHaptics,
                        onCheckedChange = onToggleGlobalHaptics,
                        tag = "toggle_global_haptics",
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MonoBadge(
                            text = "EVENTS: ${serviceState.eventsProcessed}",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurface,
                        )
                        MonoBadge(
                            text = "PULSES: ${serviceState.wakeLocksUsed}",
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.primary,
                        )
                        MonoBadge(
                            text = "POLL: 0ms",
                            containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                            contentColor = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }

            // Input Device Scanner (/dev/input/event*)
            item {
                SectionCard(
                    title = "Input Nodes (/dev/input)",
                    icon = Icons.Rounded.PowerSettingsNew,
                ) {
                    Text(
                        text = "Selecting only your hardware key device avoids touchscreen wakeups and cuts background power usage sharply.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedButton(
                        onClick = onScanDevices,
                        enabled = !diagnostics.isScanningDevices,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("scan_devices_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        if (diagnostics.isScanningDevices) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Scan /dev/input/event*", style = MaterialTheme.typography.labelLarge)
                    }
                    diagnostics.deviceScanMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                        )
                    }
                }
            }

            if (diagnostics.scannedDevices.isNotEmpty()) {
                items(diagnostics.scannedDevices, key = { it.path }) { device ->
                    InputDeviceRow(
                        device = device,
                        selected = device.path in settings.selectedDevicePaths,
                        onToggle = { onToggleDevicePath(device.path) },
                    )
                }
            }

            // Live Hardware Key Tester
            item {
                SectionCard(
                    title = "Live Button Monitor",
                    icon = Icons.Rounded.Keyboard,
                    trailing = {
                        if (diagnostics.isDirectCaptureActive) {
                            MonoBadge(
                                text = diagnostics.directCaptureSource ?: "LIVE",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.primary,
                            )
                        }
                    },
                ) {
                    val last = diagnostics.lastLiveKey
                    if (last == null) {
                        Text(
                            text = "Tap Listen via Root/Shizuku to capture ANY physical or OEM key (like Infinix Folax / AI button) across all /dev/input/event* nodes.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = last.displayName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = "${last.evdevName} · code ${last.evdevCode} · ${last.devicePath} · ${last.source}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            MonoBadge(
                                text = if (last.isDown) "DOWN" else "UP",
                                containerColor = if (last.isDown) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.surfaceContainerHigh,
                                contentColor = if (last.isDown) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    val rawLine = diagnostics.lastRawEventLine ?: serviceState.lastRawLine
                    if (!rawLine.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = rawLine,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = onToggleDirectCapture,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("toggle_live_capture_button"),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Text(
                            text = if (diagnostics.isDirectCaptureActive) "Stop Live Capture"
                            else "Listen All Inputs (Root / Shizuku)",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                }
            }

            // Theme selector
            item {
                SectionCard(
                    title = "Appearance",
                    icon = Icons.Rounded.Palette,
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        ThemeMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = settings.themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                shape = SegmentedButtonDefaults.itemShape(index, ThemeMode.entries.size),
                                modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}"),
                            ) {
                                Text(mode.label, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: ImageVector,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                trailing?.invoke()
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun EngineToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary,
            ),
            modifier = Modifier.testTag(tag),
        )
    }
}

@Composable
private fun InputDeviceRow(
    device: InputDeviceInfo,
    selected: Boolean,
    onToggle: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
        shape = RoundedCornerShape(14.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.6f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggle() },
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = device.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = device.path + if (device.isTouchScreen) " · Touchscreen (skip for battery)" else " · Key Device",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (device.hasKeyEvents && !device.isTouchScreen) {
                MonoBadge(
                    text = "EV_KEY",
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}
