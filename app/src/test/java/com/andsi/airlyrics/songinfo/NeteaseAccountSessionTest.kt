package com.andsi.airlyrics.songinfo

import android.app.Dialog
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.settings.store.NeteaseAccountSettings
import com.andsi.airlyrics.settings.store.NowPlayingSettingsStore
import com.andsi.airlyrics.ui.pages.nowplaying.showNeteaseLoginSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
class NeteaseAccountSessionTest {
    @Test
    fun settingsStorePersistsAndClearsNeteaseSession() {
        Robolectric.buildActivity(MainActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            NowPlayingSettingsStore.clearNeteaseAccount(activity)
            assertNull(NowPlayingSettingsStore.getNeteaseAccount(activity))

            val saved = NeteaseAccountSettings(
                musicU = "music_u_value",
                cookies = "MUSIC_U=music_u_value; __csrf=abc",
                deviceId = "device-uuid-1",
                accessToken = "open_api_tok",
                refreshToken = "refresh_tok",
                expireTimeMs = 1_900_000_000_000L
            )
            NowPlayingSettingsStore.setNeteaseAccount(activity, saved)
            assertEquals(saved, NowPlayingSettingsStore.getNeteaseAccount(activity))
            assertTrue(activity.graph.uiHost.neteaseAccountStatus().loggedIn)
            assertTrue(activity.graph.uiHost.neteaseAccountStatus().hasOpenApiToken)

            activity.graph.uiHost.logoutNeteaseAccount()
            assertNull(NowPlayingSettingsStore.getNeteaseAccount(activity))
            assertFalse(activity.graph.uiHost.neteaseAccountStatus().loggedIn)
        }
    }

    @Test
    fun neteaseLoginSheetOpensAndCleansUpOnDismiss() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            val host = activity.graph.uiHost
            showNeteaseLoginSheet(host, activity)
            val dialog: Dialog? = ShadowDialog.getLatestDialog()
            assertNotNull(dialog)
            assertTrue(dialog!!.isShowing)
            dialog.dismiss()
            assertFalse(dialog.isShowing)
        }
    }
}
