package com.opencode.android.onboarding

import android.content.Context

/** Persisted wizard results. API keys go into the guest's auth.json (0600 in app-private
 *  storage); only non-secret settings live here. */
class OnboardingState(context: Context) {
    private val prefs = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    var completed: Boolean
        get() = prefs.getBoolean("completed", false)
        set(v) = prefs.edit().putBoolean("completed", v).apply()

    var projectPath: String?
        get() = prefs.getString("projectPath", null)
        set(v) = prefs.edit().putString("projectPath", v).apply()

    var providerId: String
        get() = prefs.getString("providerId", "opencode")!! // default: OpenCode Zen
        set(v) = prefs.edit().putString("providerId", v).apply()

    var model: String
        get() = prefs.getString("model", "")!!
        set(v) = prefs.edit().putString("model", v).apply()

    /** UI + agent-answer language: "en" or "ru". First run defaults to the device locale. */
    var language: String
        get() = prefs.getString("language", null)
            ?: if (java.util.Locale.getDefault().language == "ru") "ru" else "en"
        set(v) = prefs.edit().putString("language", v).apply()
}
