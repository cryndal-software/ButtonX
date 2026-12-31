/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example.engine

import com.example.data.local.KeyMappingEntity
import com.example.data.model.CapturedKeyEvent
import com.example.data.model.ScreenScope
import com.example.data.model.TriggerType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Event-driven trigger gesture state machine.
 * Zero polling: uses coroutine timers only during an active button press/multi-tap window.
 */
class KeyTriggerEngine(
    private val scope: CoroutineScope,
    private val onTrigger: suspend (mapping: KeyMappingEntity, event: CapturedKeyEvent, screenWasOff: Boolean) -> Unit,
) {
    private data class KeyState(
        var tapCount: Int = 0,
        var longPressFired: Boolean = false,
        var longPressJob: Job? = null,
        var multiTapJob: Job? = null,
    )

    private val states = ConcurrentHashMap<String, KeyState>()

    @Volatile
    private var rules: List<KeyMappingEntity> = emptyList()

    fun updateRules(mappings: List<KeyMappingEntity>) {
        rules = mappings.filter { it.isEnabled }
    }

    fun onKeyEvent(event: CapturedKeyEvent, isScreenOn: Boolean) {
        val matchingRules = rules.filter { rule ->
            val keyMatches = rule.keyCode == event.evdevCode ||
                (rule.keyLabel.isNotBlank() && rule.keyLabel.equals(event.evdevName, ignoreCase = true)) ||
                (event.androidKeyCode != 0 && rule.androidKeyCode == event.androidKeyCode)
            val deviceMatches = rule.inputDevicePath.isNullOrBlank() ||
                event.devicePath == "FOREGROUND" ||
                rule.inputDevicePath == event.devicePath
            val scopeMatches = when (rule.scopeEnum) {
                ScreenScope.ALWAYS -> true
                ScreenScope.SCREEN_OFF_ONLY -> !isScreenOn
                ScreenScope.SCREEN_ON_ONLY -> isScreenOn
            }
            keyMatches && deviceMatches && scopeMatches
        }

        if (matchingRules.isEmpty()) return

        val stateKey = "${event.evdevName}_${if (isScreenOn) "ON" else "OFF"}"
        val state = states.getOrPut(stateKey) { KeyState() }

        val singleRules = matchingRules.filter { it.triggerEnum == TriggerType.SINGLE_PRESS }
        val doubleRules = matchingRules.filter { it.triggerEnum == TriggerType.DOUBLE_PRESS }
        val tripleRules = matchingRules.filter { it.triggerEnum == TriggerType.TRIPLE_PRESS }
        val longRules = matchingRules.filter { it.triggerEnum == TriggerType.LONG_PRESS }

        if (event.isDown) {
            state.longPressFired = false
            state.multiTapJob?.cancel()
            state.tapCount += 1

            // Schedule long-press timer only when a LONG_PRESS rule exists
            if (longRules.isNotEmpty()) {
                val threshold = longRules.minOf { it.longPressMs }.coerceIn(250, 2000).toLong()
                state.longPressJob?.cancel()
                state.longPressJob = scope.launch {
                    delay(threshold)
                    state.longPressFired = true
                    state.tapCount = 0
                    longRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                }
            }
        } else {
            // Key UP
            state.longPressJob?.cancel()
            state.longPressJob = null

            if (state.longPressFired) {
                state.longPressFired = false
                state.tapCount = 0
                return
            }

            val windowMs = matchingRules.maxOf { it.doubleTapWindowMs }.coerceIn(200, 700).toLong()

            when {
                tripleRules.isNotEmpty() && state.tapCount >= 3 -> {
                    state.tapCount = 0
                    state.multiTapJob?.cancel()
                    scope.launch {
                        tripleRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                    }
                }
                doubleRules.isNotEmpty() && tripleRules.isEmpty() && state.tapCount >= 2 -> {
                    state.tapCount = 0
                    state.multiTapJob?.cancel()
                    scope.launch {
                        doubleRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                    }
                }
                doubleRules.isEmpty() && tripleRules.isEmpty() && singleRules.isNotEmpty() -> {
                    state.tapCount = 0
                    scope.launch {
                        singleRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                    }
                }
                else -> {
                    val capturedCount = state.tapCount
                    state.multiTapJob?.cancel()
                    state.multiTapJob = scope.launch {
                        delay(windowMs)
                        state.tapCount = 0
                        when (capturedCount) {
                            1 -> singleRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                            2 -> doubleRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                            else -> if (capturedCount >= 3) {
                                tripleRules.forEach { rule -> onTrigger(rule, event, !isScreenOn) }
                            }
                        }
                    }
                }
            }
        }
    }

    fun clear() {
        states.values.forEach {
            it.longPressJob?.cancel()
            it.multiTapJob?.cancel()
        }
        states.clear()
    }
}
