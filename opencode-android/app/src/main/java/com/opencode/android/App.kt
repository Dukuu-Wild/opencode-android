package com.opencode.android

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(
            AGENT_CHANNEL_ID,
            "OpenCode Agent",
            NotificationManager.IMPORTANCE_LOW,
        ).apply { description = "Shown while the local agent server is running" }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    companion object {
        const val AGENT_CHANNEL_ID = "opencode_agent"
    }
}
