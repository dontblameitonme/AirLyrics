package com.andsi.airlyrics.app.host

import com.andsi.airlyrics.app.host.MainNowPlayingSession.WatchdogAction
import com.andsi.airlyrics.lyrics.NowPlayingLyricsStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class MainNowPlayingSessionWatchdogTest {
    @Test
    fun waitsDuringServiceGraceWhenEntryIsNullOrLoading() {
        assertEquals(
            WatchdogAction.WAIT,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = null,
                manualSearchActive = false,
                waitedMs = 400L,
                sawLoading = false
            )
        )
        assertEquals(
            WatchdogAction.WAIT,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = NowPlayingLyricsStatus.LOADING,
                manualSearchActive = false,
                waitedMs = 1_200L,
                sawLoading = true
            )
        )
    }

    @Test
    fun takesOverWhenNullAfterGraceOrStalledInLoading() {
        assertEquals(
            WatchdogAction.TAKE_OVER,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = null,
                manualSearchActive = false,
                waitedMs = MainNowPlayingSession.SERVICE_GRACE_MS,
                sawLoading = false
            )
        )
        assertEquals(
            WatchdogAction.TAKE_OVER,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = NowPlayingLyricsStatus.LOADING,
                manualSearchActive = false,
                waitedMs = MainNowPlayingSession.STALLED_LOOKUP_MS,
                sawLoading = true
            )
        )
    }

    @Test
    fun deliversResolvedStatusAndPausesDuringManualSearch() {
        assertEquals(
            WatchdogAction.DELIVER_AND_STOP,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = NowPlayingLyricsStatus.AVAILABLE,
                manualSearchActive = true,
                waitedMs = 400L,
                sawLoading = true
            )
        )
        assertEquals(
            WatchdogAction.DELIVER_AND_STOP,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = NowPlayingLyricsStatus.UNAVAILABLE,
                manualSearchActive = false,
                waitedMs = 400L,
                sawLoading = true
            )
        )
        assertEquals(
            WatchdogAction.PAUSE_FOR_MANUAL,
            MainNowPlayingSession.evaluateWatchdog(
                entryStatus = NowPlayingLyricsStatus.LOADING,
                manualSearchActive = true,
                waitedMs = MainNowPlayingSession.STALLED_LOOKUP_MS,
                sawLoading = true
            )
        )
    }
}
