package com.example.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.local.SettingsStore

class ServiceRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val settings = SettingsStore(context).settings.value
        if (settings.serviceDesiredRunning && settings.keepAliveOnTaskRemoved) {
            runCatching { KeyMapperService.start(context) }
        }
    }
}
