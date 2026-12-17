package com.andsi.airlyrics.settings

import com.andsi.airlyrics.settings.store.NeteaseAccountSettings
import com.andsi.airlyrics.settings.store.NowPlayingSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class NeteaseAccountSessionTest {
    @Test
    fun neteaseAccountRoundTripsAndClearsCleanly() {
        val context = RuntimeEnvironment.getApplication()
        NowPlayingSettingsStore.clearNeteaseAccount(context)

        val initial = NowPlayingSettingsStore.getNeteaseAccount(context)
        assertFalse(initial.isLoggedIn)
        assertEquals("", initial.nickname)

        val saved = NeteaseAccountSettings(
            cookies = "MUSIC_U=secret_u; __csrf=csrf_1; os=pc; appver=3.0.18.203152",
            musicU = "secret_u",
            csrf = "csrf_1",
            nickname = "CloudListener"
        )
        NowPlayingSettingsStore.setNeteaseAccount(context, saved)

        val loaded = NowPlayingSettingsStore.getNeteaseAccount(context)
        assertTrue(loaded.isLoggedIn)
        assertEquals(saved, loaded)

        NowPlayingSettingsStore.clearNeteaseAccount(context)
        val cleared = NowPlayingSettingsStore.getNeteaseAccount(context)
        assertFalse(cleared.isLoggedIn)
        assertEquals("", cleared.cookies)
        assertEquals("", cleared.musicU)
        assertEquals("", cleared.csrf)
        assertEquals("", cleared.nickname)
    }
}
