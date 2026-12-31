/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatterySaver
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.KeyMappingEntity
import com.example.data.model.ActiveBackend
import com.example.data.model.ScreenScope
import com.example.engine.PermissionState
import com.example.engine.PrivilegeStatus
import com.example.service.ServiceRuntimeState
import com.example.ui.MappingFilter
import com.example.ui.StarterPreset
import com.example.ui.components.MonoBadge
import com.example.ui.components.StatusPulseDot
import com.example.ui.components.actionIcon

@Composable
fun MappingsScreen(
    mappings: List<KeyMappingEntity>,
    filter: MappingFilter,
    serviceState: ServiceRuntimeState,
    privilegeStatus: PrivilegeStatus,
    onFilterChange: (MappingFilter) -> Unit,
    onToggleService: () -> Unit,
    onCreateNew: () -> Unit,
    onEditMapping: (KeyMappingEntity) -> Unit,
    onToggleEnabled: (KeyMappingEntity) -> Unit,
    onDeleteMapping: (Long) -> Unit,
    onTestMapping: (KeyMappingEntity) -> Unit,
    onAddPreset: (StarterPreset) -> Unit,
    onOpenEngineTab: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val filtered = when (filter) {
        MappingFilter.ALL -> mappings
        MappingFilter.SCREEN_OFF -> mappings.filter { it.scopeEnum != ScreenScope.SCREEN_ON_ONLY }
        MappingFilter.ENABLED -> mappings.filter { it.isEnabled }
    }
    val enabledCount = mappings.count { it.isEnabled }
    val screenOffCount = mappings.count { it.isEnabled && it.scopeEnum != ScreenScope.SCREEN_ON_ONLY }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 760.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                EngineHeroCard(
                    serviceState = serviceState,
                    privilegeStatus = privilegeStatus,
                    enabledCount = enabledCount,
                    screenOffCount = screenOffCount,
                    onToggleService = onToggleService,
                    onOpenEngineTab = onOpenEngineTab,
                )
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Hardware Rules",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    MonoBadge(
                        text = "${mappings.size} TOTAL",
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(MappingFilter.entries) { chip ->
                        FilterChip(
                            selected = filter == chip,
                            onClick = { onFilterChange(chip) },
                            label = {
                                Text(
                                    text = chip.label,
                                    style = MaterialTheme.typography.labelLarge,
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.primary,
                            ),
                            modifier = Modifier.testTag("filter_chip_${chip.name.lowercase()}"),
                        )
                    }
                }
            }

            if (filtered.isEmpty()) {
                item {
                    EmptyMappingsCard(
                        hasAnyMappings = mappings.isNotEmpty(),
                        onCreateNew = onCreateNew,
                        onAddPreset = onAddPreset,
                    )
                }
            } else {
                items(filtered, key = { it.id }) { mapping ->
                    KeyMappingCard(
                        mapping = mapping,
                        onEdit = { onEditMapping(mapping) },
                        onToggleEnabled = { onToggleEnabled(mapping) },
                        onDelete = { onDeleteMapping(mapping.id) },
                        onTest = { onTestMapping(mapping) },
                    )
                }

                item {
                    Spacer(modifier = Modifier.height(6.dp))
                    QuickPresetStrip(onAddPreset = onAddPreset)
                }
            }
        }
    }
}

@Composable
private fun EngineHeroCard(
    serviceState: ServiceRuntimeState,
    privilegeStatus: PrivilegeStatus,
    enabledCount: Int,
    screenOffCount: Int,
    onToggleService: () -> Unit,
    onOpenEngineTab: () -> Unit,
) {
    val isLive = serviceState.isRunning && serviceState.activeBackend != ActiveBackend.NONE
    val statusColor by animateColorAsState(
        targetValue = when {
            isLive -> MaterialTheme.colorScheme.primary
            serviceState.isRunning -> MaterialTheme.colorScheme.secondary
            else -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = spring(),
        label = "heroStatusColor",
    )

    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (isLive) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
            else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("engine_hero_card"),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // Subtle generated hardware background artwork
            Image(
                painter = painterResource(id = R.drawable.img_hardware_banner_1797951114298),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .matchParentSize(),
                alpha = 0.42f,
            )
            // Gradient scrim to guarantee high contrast for text and controls
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.96f),
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f),
                                MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.55f),
                            )
                        )
                    )
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StatusPulseDot(
                            active = serviceState.isRunning,
                            color = statusColor,
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                isLive -> "DAEMON LIVE"
                                serviceState.isRunning -> "STANDBY"
                                else -> "IDLE"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = statusColor,
                            fontWeight = FontWeight.Bold,
                        )
                    }

                    val backendBadge = when {
                        serviceState.activeBackend == ActiveBackend.ROOT -> "ROOT"
                        serviceState.activeBackend == ActiveBackend.SHIZUKU -> "SHIZUKU"
                        privilegeStatus.rootState == PermissionState.GRANTED -> "ROOT READY"
                        privilegeStatus.shizukuState == PermissionState.GRANTED -> "SHIZUKU READY"
                        else -> "NO PRIVILEGE"
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (serviceState.stealthModeActive) {
                            MonoBadge(
                                text = "NO NOTIF",
                                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                                contentColor = MaterialTheme.colorScheme.tertiary,
                                borderColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f),
                            )
                        }
                        MonoBadge(
                            text = backendBadge,
                            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                            contentColor = if (backendBadge.contains("NO")) MaterialTheme.colorScheme.secondary else statusColor,
                            borderColor = statusColor.copy(alpha = 0.4f),
                            leadingIcon = Icons.Rounded.Shield,
                            modifier = Modifier.clickable(onClick = onOpenEngineTab),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = "ButtonX",
                    style = MaterialTheme.typography.displaySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = serviceState.statusMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(modifier = Modifier.height(16.dp))

                // Metrics strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HeroMetricPill(
                        label = "ACTIVE",
                        value = enabledCount.toString(),
                        icon = Icons.Rounded.Bolt,
                        modifier = Modifier.weight(1f),
                    )
                    HeroMetricPill(
                        label = "SCR OFF",
                        value = screenOffCount.toString(),
                        icon = Icons.Rounded.DarkMode,
                        modifier = Modifier.weight(1f),
                    )
                    HeroMetricPill(
                        label = "IDLE CPU",
                        value = "~0%",
                        icon = Icons.Rounded.BatterySaver,
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Button(
                        onClick = onToggleService,
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("toggle_engine_button"),
                        shape = RoundedCornerShape(14.dp),
                        colors = if (serviceState.isRunning) {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.errorContainer,
                                contentColor = MaterialTheme.colorScheme.error,
                            )
                        } else {
                            ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary,
                                contentColor = MaterialTheme.colorScheme.onPrimary,
                            )
                        },
                    ) {
                        Icon(
                            imageVector = if (serviceState.isRunning) Icons.Rounded.Stop else Icons.Rounded.PowerSettingsNew,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (serviceState.isRunning) "Stop Engine" else "Start Engine",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }

                    OutlinedButton(
                        onClick = onOpenEngineTab,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("setup_backend_button"),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Text(
                            text = "Setup",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroMetricPill(
    label: String,
    value: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun KeyMappingCard(
    mapping: KeyMappingEntity,
    onEdit: () -> Unit,
    onToggleEnabled: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
) {
    val action = mapping.actionEnum
    val scope = mapping.scopeEnum
    val trigger = mapping.triggerEnum
    val cardAlpha = if (mapping.isEnabled) 1f else 0.72f

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onEdit)
            .testTag("mapping_card_${mapping.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (mapping.isEnabled) MaterialTheme.colorScheme.outlineVariant
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 10.dp, top = 14.dp, bottom = 6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (mapping.isEnabled) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerHigh
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = actionIcon(action),
                        contentDescription = action.label,
                        tint = if (mapping.isEnabled) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = mapping.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = cardAlpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = buildString {
                            append(action.label)
                            if (mapping.actionPayload.isNotBlank()) {
                                append(" · ")
                                append(mapping.actionPayload.take(26))
                            }
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                Switch(
                    checked = mapping.isEnabled,
                    onCheckedChange = { onToggleEnabled() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                    ),
                    modifier = Modifier.testTag("mapping_switch_${mapping.id}"),
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                MonoBadge(
                    text = mapping.keyLabel.removePrefix("KEY_"),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                )
                MonoBadge(
                    text = trigger.badge,
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    contentColor = MaterialTheme.colorScheme.tertiary,
                    borderColor = Color.Transparent,
                )
                if (scope == ScreenScope.SCREEN_OFF_ONLY) {
                    MonoBadge(
                        text = "SCR OFF",
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.secondary,
                        borderColor = Color.Transparent,
                        leadingIcon = Icons.Rounded.DarkMode,
                    )
                } else if (scope == ScreenScope.ALWAYS) {
                    MonoBadge(
                        text = "ON/OFF",
                        containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                        contentColor = MaterialTheme.colorScheme.primary,
                        borderColor = Color.Transparent,
                    )
                }
                if (mapping.hitCount > 0) {
                    MonoBadge(
                        text = "${mapping.hitCount} hits",
                        containerColor = Color.Transparent,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        borderColor = null,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onTest,
                    modifier = Modifier.testTag("test_mapping_${mapping.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PlayArrow,
                        contentDescription = "Test action",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.testTag("edit_mapping_${mapping.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Edit mapping",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(19.dp),
                    )
                }
                IconButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("delete_mapping_${mapping.id}"),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = "Delete mapping",
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyMappingsCard(
    hasAnyMappings: Boolean,
    onCreateNew: () -> Unit,
    onAddPreset: (StarterPreset) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(60.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Keyboard,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(30.dp),
                )
            }
            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = if (hasAnyMappings) "No rules match this filter" else "No button maps yet",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = if (hasAnyMappings) {
                    "Try switching to All or create a new screen-off rule."
                } else {
                    "Map volume, camera, or headset buttons to actions that fire even with the screen off."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(18.dp))
            Button(
                onClick = onCreateNew,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("empty_create_mapping_button"),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Create First Mapping", style = MaterialTheme.typography.labelLarge)
            }

            if (!hasAnyMappings) {
                Spacer(modifier = Modifier.height(20.dp))
                QuickPresetStrip(onAddPreset = onAddPreset)
            }
        }
    }
}

@Composable
private fun QuickPresetStrip(
    onAddPreset: (StarterPreset) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = "ONE-TAP TEMPLATES",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(StarterPreset.defaults) { preset ->
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier
                        .clickable { onAddPreset(preset) }
                        .testTag("preset_${preset.title.lowercase().replace(' ', '_')}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = actionIcon(preset.action),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = preset.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = preset.subtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}
