package com.phoneai.assistant

import android.app.Application
import com.phoneai.assistant.data.SettingsRepository

class PhoneAiApp : Application() {
    lateinit var settings: SettingsRepository
        private set

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository(this)
    }
}
