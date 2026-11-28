package com.andsi.airlyrics.app

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import com.andsi.airlyrics.app.platform.AppNightMode
import com.andsi.airlyrics.i18n.LanguageSettingsStore
import com.andsi.airlyrics.media.NotificationListenerDemand
import com.andsi.airlyrics.settings.store.ThemeSettingsStore
import com.andsi.airlyrics.ui.theme.AppearancePreferences
import com.andsi.airlyrics.ui.theme.AppearancePreferencesProvider

internal class AirLyricsApplication : Application(), AppearancePreferencesProvider {
    override fun appearancePreferences(context: Context) = AppearancePreferences(
        isDark = ThemeSettingsStore.isDark(context),
        accent = ThemeSettingsStore.getAccent(context),
        buttonStyle = ThemeSettingsStore.getButtonStyle(context)
    )

    override fun onCreate() {
        super.onCreate()
        com.andsi.airlyrics.core.text.ChineseText.ensureLoaded(this)
        LanguageSettingsStore.initialize(this)
        AppNightMode.applyStoredMode(this)
        com.andsi.airlyrics.lyrics.storage.LyricsStorage.scheduleCacheMaintenance(this)
        com.andsi.airlyrics.settings.store.FloatingLyricsFontStore.scheduleRetiredFontCleanup(this)
        registerActivityLifecycleCallbacks(UiVisibilityListenerDemand(this))
    }

    /** Holds notification listener demand while any activity of this process is started. */
    private class UiVisibilityListenerDemand(
        private val application: Application
    ) : ActivityLifecycleCallbacks {
        private var startedActivities = 0

        override fun onActivityStarted(activity: Activity) {
            if (startedActivities++ == 0) {
                NotificationListenerDemand.acquire(
                    application,
                    NotificationListenerDemand.Reason.UI_VISIBLE
                )
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (startedActivities == 0) return
            if (--startedActivities == 0 && !activity.isChangingConfigurations) {
                NotificationListenerDemand.release(
                    NotificationListenerDemand.Reason.UI_VISIBLE,
                    immediate = true
                )
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
