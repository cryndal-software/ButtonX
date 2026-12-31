/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.ActionType
import com.example.data.model.ScreenScope
import com.example.data.model.TriggerType

@Entity(tableName = "key_mappings")
data class KeyMappingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val keyCode: Int,
    val keyLabel: String,
    val androidKeyCode: Int,
    val inputDevicePath: String? = null,
    val triggerType: String = TriggerType.DOUBLE_PRESS.name,
    val screenScope: String = ScreenScope.ALWAYS.name,
    val actionType: String = ActionType.FLASHLIGHT_TOGGLE.name,
    val actionPayload: String = "",
    val hapticFeedback: Boolean = true,
    val longPressMs: Int = 500,
    val doubleTapWindowMs: Int = 350,
    val isEnabled: Boolean = true,
    val hitCount: Int = 0,
    val lastTriggeredAt: Long? = null,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val triggerEnum: TriggerType
        get() = runCatching { TriggerType.valueOf(triggerType) }.getOrDefault(TriggerType.SINGLE_PRESS)

    val scopeEnum: ScreenScope
        get() = runCatching { ScreenScope.valueOf(screenScope) }.getOrDefault(ScreenScope.ALWAYS)

    val actionEnum: ActionType
        get() = runCatching { ActionType.valueOf(actionType) }.getOrDefault(ActionType.FLASHLIGHT_TOGGLE)
}

@Entity(tableName = "event_logs")
data class EventLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val mappingId: Long? = null,
    val buttonLabel: String,
    val triggerType: String,
    val actionLabel: String,
    val screenWasOff: Boolean,
    val backendUsed: String,
    val latencyMs: Long,
    val succeeded: Boolean,
    val detail: String,
    val timestamp: Long = System.currentTimeMillis(),
)
