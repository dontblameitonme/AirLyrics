package com.andsi.airlyrics.ui.pages.nowplaying

import android.view.View.MeasureSpec
import android.view.ViewGroup
import android.widget.LinearLayout
import com.andsi.airlyrics.R
import com.andsi.airlyrics.app.MainActivity
import com.andsi.airlyrics.testutil.descendants
import com.andsi.airlyrics.ui.model.NowPlayingLineUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class NowPlayingControlsAndLyricsTest {
    @Config(qualifiers = "en-rUS-mdpi")
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test
    fun bottomControlsPlaceAiLeftAndCommentsRight() {
        Robolectric.buildActivity(MainActivity::class.java).setup().visible().use { controller ->
            val activity = controller.get()
            val allViews = descendants(activity.window.decorView)
            val aiLabel = activity.getString(R.string.ui_ai_intro)
            val commentsLabel = activity.getString(R.string.ui_comments)
            val aiView = allViews.firstOrNull { it.contentDescription == aiLabel }
            val commentsView = allViews.firstOrNull { it.contentDescription == commentsLabel }
            assertNotNull("Expected AI button", aiView)
            assertNotNull("Expected comments button", commentsView)

            val controlsRow = allViews.filterIsInstance<LinearLayout>().firstOrNull { row ->
                row.orientation == LinearLayout.HORIZONTAL &&
                    row.childCount == 5 &&
                    descendants(row).contains(aiView) &&
                    descendants(row).contains(commentsView)
            }
            assertNotNull("Expected 5-slot bottom controls bar", controlsRow)
            val slots = (0 until controlsRow!!.childCount).map { controlsRow.getChildAt(it) as ViewGroup }
            assertTrue("AI button should be in leftmost slot 0", descendants(slots[0]).contains(aiView))
            assertTrue("Comments button should be in rightmost slot 4", descendants(slots[4]).contains(commentsView))
        }
    }

    @Test
    fun untimedLyricsStageLeavesTopAndBottomFadeMargins() {
        val context = RuntimeEnvironment.getApplication()
        val stage = LyricsStageView(context)
        val untimedLines = (1..20).map { idx ->
            NowPlayingLineUi(-1L, "Line $idx with enough text to test wrapping and scroll bounds cleanly")
        }
        stage.showLines(untimedLines, attribution = "Provider Credit")
        stage.measure(
            MeasureSpec.makeMeasureSpec(400, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(800, MeasureSpec.EXACTLY)
        )
        stage.layout(0, 0, 400, 800)

        assertTrue("Untimed minScroll should be negative to clear top fade edge", stage.minScroll() < 0f)
        assertTrue(
            "Untimed maxScroll (${stage.maxScroll()}) should allow full scroll beyond minScroll (${stage.minScroll()})",
            stage.maxScroll() > stage.minScroll()
        )
        assertEquals(0, stage.activeIndexForTest())
    }

    private fun LyricsStageView.activeIndexForTest(): Int =
        LyricsStageView.activeLineIndex(listOf(NowPlayingLineUi(0L, "x")), 0L)
}
