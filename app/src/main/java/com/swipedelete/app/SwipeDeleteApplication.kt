package com.swipedelete.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate

class SwipeDeleteApplication : Application() {
    private val preferences by lazy { getSharedPreferences("appearance", MODE_PRIVATE) }

    val oneUi: Boolean
        get() = preferences.getBoolean("one_ui", resources.getBoolean(R.bool.default_one_ui))

    override fun onCreate() {
        super.onCreate()
        applyAppearance(oneUi)
    }

    fun selectAppearance(useOneUi: Boolean) {
        if (useOneUi == oneUi) return
        preferences.edit().putBoolean("one_ui", useOneUi).apply()
        applyAppearance(useOneUi)
    }

    // Both designs stay dark. AppCompat selects the matching resources independently
    // of the system's light/dark schedule and recreates the visible activity.
    private fun applyAppearance(useOneUi: Boolean) {
        AppCompatDelegate.setDefaultNightMode(
            if (useOneUi) AppCompatDelegate.MODE_NIGHT_YES else AppCompatDelegate.MODE_NIGHT_NO
        )
    }
}
