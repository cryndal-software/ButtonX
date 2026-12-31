/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.KeyMappingEntity
import com.example.data.model.ActionType
import com.example.data.model.CapturedKeyEvent
import com.example.data.model.HardwareKeys
import com.example.data.model.InputDeviceInfo
import com.example.data.model.InstalledAppInfo
import com.example.data.model.ScreenScope
import com.example.data.model.TriggerType
import com.example.ui.components.MonoBadge
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.actionIcon

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MappingEditorScreen(
    existing: KeyMappingEntity?,
    latestKeyEvent: CapturedKeyEvent?,
    captureSource: String?,
    lastRawEventLine: String?,
    installedApps: List<InstalledAppInfo>,
    scannedDevices: List<InputDeviceInfo>,
    onRecordingActiveChange: (Boolean) -> Unit,
    onSave: (KeyMappingEntity) -> Unit,
    onTestAction: (KeyMappingEntity) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = {
        onRecordingActiveChange(false)
        onBack()
    })

    var name by remember(existing?.id) { mutableStateOf(existing?.name.orEmpty()) }
    var keyCode by remember(existing?.id) { mutableIntStateOf(existing?.keyCode ?: 115) }
    var keyLabel by remember(existing?.id) { mutableStateOf(existing?.keyLabel ?: "KEY_VOLUMEUP") }
    var androidKeyCode by remember(existing?.id) { mutableIntStateOf(existing?.androidKeyCode ?: android.view.KeyEvent.KEYCODE_VOLUME_UP) }
    var selectedDevicePath by remember(existing?.id) { mutableStateOf(existing?.inputDevicePath.orEmpty()) }
    var trigger by remember(existing?.id) { mutableStateOf(existing?.triggerEnum ?: TriggerType.DOUBLE_PRESS) }
    var scope by remember(existing?.id) { mutableStateOf(existing?.scopeEnum ?: ScreenScope.SCREEN_OFF_ONLY) }
    var action by remember(existing?.id) { mutableStateOf(existing?.actionEnum ?: ActionType.FLASHLIGHT_TOGGLE) }
    var payload by remember(existing?.id) { mutableStateOf(existing?.actionPayload.orEmpty()) }
    var haptic by remember(existing?.id) { mutableStateOf(existing?.hapticFeedback ?: true) }
    var enabled by remember(existing?.id) { mutableStateOf(existing?.isEnabled ?: true) }
    var longPressMs by remember(existing?.id) { mutableIntStateOf(existing?.longPressMs ?: 500) }
    var doubleWindowMs by remember(existing?.id) { mutableIntStateOf(existing?.doubleTapWindowMs ?: 350) }

    var isRecording by remember { mutableStateOf(false) }
    var recordBaselineTimestamp by remember { mutableStateOf(latestKeyEvent?.timestampMs ?: 0L) }
    var showAppPicker by remember { mutableStateOf(false) }
    var showCustomKeyCode by remember { mutableStateOf(false) }
    var customCodeInput by remember { mutableStateOf(keyCode.toString()) }

    LaunchedEffect(isRecording) {
        onRecordingActiveChange(isRecording)
    }

    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { onRecordingActiveChange(false) }
    }

    // Consume live captured key only when recording is active
    LaunchedEffect(latestKeyEvent?.timestampMs, isRecording) {
        if (isRecording && latestKeyEvent != null && latestKeyEvent.isDown &&
            latestKeyEvent.timestampMs > recordBaselineTimestamp
        ) {
            keyCode = latestKeyEvent.evdevCode
            keyLabel = latestKeyEvent.evdevName
            androidKeyCode = latestKeyEvent.androidKeyCode
            if (latestKeyEvent.devicePath.startsWith("/dev/input/event")) {
                selectedDevicePath = latestKeyEvent.devicePath
            }
            if (name.isBlank()) {
                name = "${latestKeyEvent.displayName} ${trigger.badge}"
            }
            isRecording = false
        }
    }

    fun buildEntity(): KeyMappingEntity {
        val resolvedName = name.trim().ifBlank {
            "${HardwareKeys.displayNameFor(keyLabel)} · ${action.label}"
        }
        return KeyMappingEntity(
            id = existing?.id ?: 0L,
            name = resolvedName,
            keyCode = keyCode,
            keyLabel = keyLabel.trim().uppercase().ifBlank { "KEY_CODE_$keyCode" },
            androidKeyCode = androidKeyCode,
            inputDevicePath = selectedDevicePath.trim().ifBlank { null },
            triggerType = trigger.name,
            screenScope = scope.name,
            actionType = action.name,
            actionPayload = payload.trim(),
            hapticFeedback = haptic,
            longPressMs = longPressMs,
            doubleTapWindowMs = doubleWindowMs,
            isEnabled = enabled,
            hitCount = existing?.hitCount ?: 0,
            lastTriggeredAt = existing?.lastTriggeredAt,
            createdAt = existing?.createdAt ?: System.currentTimeMillis(),
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = if (existing == null) "New Button Map" else "Edit Button Map",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            onRecordingActiveChange(false)
                            onBack()
                        },
                        modifier = Modifier.testTag("editor_back_button"),
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { onTestAction(buildEntity()) },
                        modifier = Modifier.testTag("editor_test_action_button"),
                    ) {
                        Icon(
                            Icons.Rounded.PlayArrow,
                            contentDescription = "Test action",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = {
                            onRecordingActiveChange(false)
                            onBack()
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .weight(1f),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                    }
                    Button(
                        onClick = {
                            onRecordingActiveChange(false)
                            onSave(buildEntity())
                        },
                        modifier = Modifier
                            .height(48.dp)
                            .weight(2f)
                            .testTag("save_mapping_button"),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Save Mapping", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 720.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Rule Name
                item {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Rule Name (optional)") },
                        placeholder = { Text("e.g. Pocket Torch") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("editor_name_input"),
                        shape = RoundedCornerShape(14.dp),
                    )
                }

                // Step 1: Hardware Button Recorder
                item {
                    EditorSection("1. Physical Button") {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = if (isRecording) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(
                                1.dp,
                                if (isRecording) MaterialTheme.colorScheme.secondary
                                else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isRecording) "Press any button now..." else HardwareKeys.displayNameFor(keyLabel),
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (isRecording) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                                    )
                                    Text(
                                        text = if (isRecording) {
                                            val src = captureSource ?: "IN-APP"
                                            "Listening via $src (all /dev/input nodes)"
                                        } else {
                                            "$keyLabel · code $keyCode" + if (selectedDevicePath.isNotBlank()) " · $selectedDevicePath" else ""
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    if (isRecording && !lastRawEventLine.isNullOrBlank()) {
                                        Text(
                                            text = lastRawEventLine,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                if (isRecording) {
                                    StatusPulseDot(active = true, color = MaterialTheme.colorScheme.secondary)
                                }
                                Button(
                                    onClick = {
                                        if (!isRecording) {
                                            recordBaselineTimestamp = latestKeyEvent?.timestampMs ?: 0L
                                        }
                                        isRecording = !isRecording
                                    },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("record_button_trigger"),
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.FiberManualRecord,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (isRecording) "Stop" else "Record")
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            HardwareKeys.presets.take(10).forEach { preset ->
                                FilterChip(
                                    selected = keyCode == preset.evdevCode && keyLabel == preset.evdevName,
                                    onClick = {
                                        keyCode = preset.evdevCode
                                        keyLabel = preset.evdevName
                                        androidKeyCode = preset.androidKeyCode
                                        isRecording = false
                                    },
                                    label = { Text(preset.displayName, style = MaterialTheme.typography.labelLarge) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.primary,
                                    ),
                                )
                            }
                            FilterChip(
                                selected = showCustomKeyCode,
                                onClick = {
                                    customCodeInput = keyCode.toString()
                                    showCustomKeyCode = !showCustomKeyCode
                                },
                                label = { Text("Custom Code") },
                            )
                        }

                        if (showCustomKeyCode) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = customCodeInput,
                                    onValueChange = { input ->
                                        customCodeInput = input.filter { it.isDigit() }.take(4)
                                        customCodeInput.toIntOrNull()?.let { parsed ->
                                            if (parsed in 1..767) {
                                                keyCode = parsed
                                                keyLabel = HardwareKeys.fromEvdevCode(parsed)?.evdevName ?: "KEY_CODE_$parsed"
                                                androidKeyCode = HardwareKeys.fromEvdevCode(parsed)?.androidKeyCode ?: 0
                                            }
                                        }
                                    },
                                    label = { Text("Linux evdev code (1–767)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        if (scannedDevices.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "OPTIONAL DEVICE NODE FILTER",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = selectedDevicePath.isBlank(),
                                    onClick = { selectedDevicePath = "" },
                                    label = { Text("Any node") },
                                )
                                scannedDevices.filter { !it.isTouchScreen }.forEach { dev ->
                                    FilterChip(
                                        selected = selectedDevicePath == dev.path,
                                        onClick = { selectedDevicePath = dev.path },
                                        label = { Text(dev.path.removePrefix("/dev/input/")) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Step 2: Gesture Trigger & Timing
                item {
                    EditorSection("2. Trigger Gesture") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TriggerType.entries.forEach { t ->
                                FilterChip(
                                    selected = trigger == t,
                                    onClick = { trigger = t },
                                    label = { Text("${t.badge} ${t.label}") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.tertiary,
                                    ),
                                    modifier = Modifier.testTag("trigger_chip_${t.name.lowercase()}"),
                                )
                            }
                        }

                        if (trigger == TriggerType.LONG_PRESS) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Hold Threshold", style = MaterialTheme.typography.bodySmall)
                                MonoBadge(text = "${longPressMs}ms")
                            }
                            Slider(
                                value = longPressMs.toFloat(),
                                onValueChange = { longPressMs = it.toInt() },
                                valueRange = 250f..1500f,
                                steps = 24,
                            )
                        } else if (trigger == TriggerType.DOUBLE_PRESS || trigger == TriggerType.TRIPLE_PRESS) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text("Tap Window", style = MaterialTheme.typography.bodySmall)
                                MonoBadge(text = "${doubleWindowMs}ms")
                            }
                            Slider(
                                value = doubleWindowMs.toFloat(),
                                onValueChange = { doubleWindowMs = it.toInt() },
                                valueRange = 200f..650f,
                                steps = 8,
                            )
                        }
                    }
                }

                // Step 3: Screen State Scope
                item {
                    EditorSection("3. Screen State") {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ScreenScope.entries.forEach { s ->
                                FilterChip(
                                    selected = scope == s,
                                    onClick = { scope = s },
                                    label = { Text(s.label) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.secondary,
                                    ),
                                    modifier = Modifier.testTag("scope_chip_${s.name.lowercase()}"),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = scope.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Step 4: Target Action
                item {
                    EditorSection("4. Action to Execute") {
                        val grouped = remember { ActionType.entries.groupBy { it.category } }
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            grouped.forEach { (category, actions) ->
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = category.uppercase(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    actions.forEach { itemAction ->
                                        val isSelected = action == itemAction
                                        Surface(
                                            shape = RoundedCornerShape(12.dp),
                                            color = if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)
                                            else MaterialTheme.colorScheme.surfaceContainerHigh,
                                            border = BorderStroke(
                                                1.dp,
                                                if (isSelected) MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.outlineVariant,
                                            ),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    action = itemAction
                                                    if (itemAction == ActionType.LAUNCH_APP && payload.isBlank()) {
                                                        showAppPicker = true
                                                    }
                                                }
                                                .testTag("action_option_${itemAction.name.lowercase()}"),
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Icon(
                                                    imageVector = actionIcon(itemAction),
                                                    contentDescription = null,
                                                    tint = if (isSelected) MaterialTheme.colorScheme.primary
                                                    else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.size(20.dp),
                                                )
                                                Spacer(modifier = Modifier.width(12.dp))
                                                Text(
                                                    text = itemAction.label,
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.weight(1f),
                                                )
                                                if (itemAction.requiresPrivilege) {
                                                    MonoBadge(
                                                        text = "PRIV",
                                                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                                        contentColor = MaterialTheme.colorScheme.secondary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        if (action == ActionType.LAUNCH_APP) {
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = { showAppPicker = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("pick_app_button"),
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(
                                    text = if (payload.isBlank()) "Select Installed App" else "App: $payload",
                                    maxLines = 1,
                                )
                            }
                        }

                        if (action == ActionType.CUSTOM_SHELL) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.4f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)),
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        Icons.Rounded.WarningAmber,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(18.dp),
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Runs directly with Root or Shizuku privileges. Only use commands you trust.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            OutlinedTextField(
                                value = payload,
                                onValueChange = { payload = it },
                                label = { Text("Shell command") },
                                placeholder = { Text("e.g. svc wifi disable") },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("custom_shell_input"),
                                singleLine = true,
                            )
                        }
                    }
                }

                // Step 5: Options
                item {
                    EditorSection("5. Options") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { haptic = !haptic }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Haptic Confirmation", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Short tactile pulse on trigger",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = haptic, onCheckedChange = { haptic = it })
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { enabled = !enabled }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Enable Rule Immediately", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Active as soon as engine starts",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = enabled, onCheckedChange = { enabled = it })
                        }
                    }
                }
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            apps = installedApps,
            onSelect = { app ->
                payload = app.packageName
                if (name.isBlank()) name = "Open ${app.label}"
                showAppPicker = false
            },
            onDismiss = { showAppPicker = false },
        )
    }
}

@Composable
private fun EditorSection(
    title: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun AppPickerDialog(
    apps: List<InstalledAppInfo>,
    onSelect: (InstalledAppInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        if (query.isBlank()) apps
        else apps.filter {
            it.label.contains(query, ignoreCase = true) ||
                it.packageName.contains(query, ignoreCase = true)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select App to Launch") },
        text = {
            Column(modifier = Modifier.heightIn(max = 380.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    placeholder = { Text("Search apps...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(filtered, key = { it.packageName }) { app ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onSelect(app) }
                                .padding(horizontal = 10.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(app.label, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
