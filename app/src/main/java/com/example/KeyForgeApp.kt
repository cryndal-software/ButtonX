/*
 * Copyright (c) 2026 Cryndal Software
 *
 * This Source Code Form is subject to the terms of the Mozilla Public
 * License, v. 2.0. If a copy of the MPL was not distributed with this
 * file, You can obtain one at https://mozilla.org/MPL/2.0/.
 */

package com.example

import android.app.Application
import com.example.data.local.KeyForgeDatabase
import com.example.data.local.SettingsStore
import com.example.data.model.CapturedKeyEvent
import com.example.data.repository.KeyMapperRepository
import com.example.engine.ActionExecutor
import com.example.engine.PrivilegeManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

class KeyForgeApp : Application() {
    lateinit var database: KeyForgeDatabase
        private set
    lateinit var repository: KeyMapperRepository
        private set
    lateinit var settingsStore: SettingsStore
        private set
    lateinit var privilegeManager: PrivilegeManager
        private set
    lateinit var actionExecutor: ActionExecutor
        private set

    private val _capturedKeys = MutableSharedFlow<CapturedKeyEvent>(extraBufferCapacity = 32)
    val capturedKeys: SharedFlow<CapturedKeyEvent> = _capturedKeys.asSharedFlow()

    override fun onCreate() {
        super.onCreate()
        database = KeyForgeDatabase.getInstance(this)
        repository = KeyMapperRepository(
            mappingDao = database.keyMappingDao(),
            eventLogDao = database.eventLogDao(),
        )
        settingsStore = SettingsStore(this)
        privilegeManager = PrivilegeManager(this).apply {
            initShizukuListeners()
        }
        actionExecutor = ActionExecutor(this, privilegeManager)

        if (settingsStore.settings.value.serviceDesiredRunning &&
            !com.example.service.KeyMapperService.runtimeState.value.isRunning
        ) {
            runCatching { com.example.service.KeyMapperService.start(this) }
        }
    }

    fun emitCapturedKey(event: CapturedKeyEvent) {
        _capturedKeys.tryEmit(event)
    }
}
