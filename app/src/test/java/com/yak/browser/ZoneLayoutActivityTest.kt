package com.yak.browser

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.Spinner
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystem
import org.robolectric.shadows.ShadowToast

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 33], instrumentedPackages = ["com.yak.browser"])
class ZoneLayoutActivityTest {
    private lateinit var context: Application

    @Before
    fun prepare() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("zone_display_layouts", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("stock_predictions", Context.MODE_PRIVATE).edit().clear().commit()
        val now = ShadowSystem.currentTimeMillis()
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":$now,"devTimeScale":1800,"zones":{
                "safari":{"seed":123,"anchor":${now - 16000},
                    "clocks":{"common":${now - 500},"uncommon":${now - 500},"exotic":${now - 500}},
                    "held":{"common":0,"uncommon":0,"exotic":0},"residents":[]},
                "bramble":{"seed":123,"anchor":${now - 16000},
                    "clocks":{"common":${now - 500},"uncommon":${now - 500},"exotic":${now - 500}},
                    "held":{"common":0,"uncommon":0,"exotic":0},"residents":[]}}},
                "pins":{"safari":{"name":"Clover Meadow","capacity":9},"bramble":{"name":"Bramble Fields","capacity":9}}}
        """.trimIndent())
    }

    private fun descendants(view: View): List<View> = listOf(view) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { descendants(view.getChildAt(it)) } else emptyList()

    private fun views(activity: ZoneLayoutActivity) = descendants(activity.findViewById(android.R.id.content))

    private fun save(activity: ZoneLayoutActivity) {
        views(activity).filterIsInstance<Button>().single { it.text == activity.getString(android.R.string.ok) }.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun editorSavesSeparateWidgetProfilesAndCancelDoesNotReplaceSavedLayout() {
        val first = ZoneDisplayLayout(style = 1, placement = 3, columns = 2,
            positions = mapOf("safari" to ZonePosition(.5f, .75f)), hidden = setOf("bramble"),
            order = listOf("safari", "bramble"))
        ZoneDisplayLayouts.save(context, ZoneDisplayLayouts.widget(11), first)
        ZoneDisplayLayouts.save(context, ZoneDisplayLayouts.widget(12), ZoneDisplayLayout(style = 2))
        val controller = Robolectric.buildActivity(ZoneLayoutActivity::class.java,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 11)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        controller.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        save(controller.get())
        assertEquals(first, ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.widget(11)))
        assertEquals(2, ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.widget(12))!!.style)
        assertNull(ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.NOTIFICATION))
        controller.pause().stop().destroy()
        val cancel = Robolectric.buildActivity(ZoneLayoutActivity::class.java,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 11)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val spinner = views(cancel.get()).filterIsInstance<Spinner>().first()
        spinner.setSelection(2)
        shadowOf(Looper.getMainLooper()).idle()
        views(cancel.get()).filterIsInstance<Button>()
            .single { it.text == cancel.get().getString(android.R.string.cancel) }.performClick()
        assertEquals(first, ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.widget(11)))
        cancel.pause().stop().destroy()
    }

    @Test
    fun notificationEditorRejectsSmallGridAndPersistsDraggableGroupsAfterResize() {
        val controller = Robolectric.buildActivity(ZoneLayoutActivity::class.java,
            Intent().putExtra(ZoneLayoutActivity.EXTRA_NOTIFICATION, true)).setup()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller.get()
        val spinners = views(activity).filterIsInstance<Spinner>()
        spinners[3].setSelection(1)
        shadowOf(Looper.getMainLooper()).idle()
        save(activity)
        assertNull(ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.NOTIFICATION))
        assertEquals(activity.getString(R.string.zone_layout_grid_small), ShadowToast.getTextOfLatestToast())
        spinners[2].setSelection(1)
        spinners[3].setSelection(2)
        shadowOf(Looper.getMainLooper()).idle()
        val preview = views(activity).single { it.javaClass.simpleName == "Preview" }
        preview.measure(View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY))
        preview.layout(0, 0, 320, 260)
        for ((action, x, y) in listOf(Triple(MotionEvent.ACTION_DOWN, 20f, 30f),
            Triple(MotionEvent.ACTION_MOVE, 150f, 140f), Triple(MotionEvent.ACTION_UP, 150f, 140f))) {
            val event = MotionEvent.obtain(0, 1, action, x, y, 0)
            preview.dispatchTouchEvent(event)
            event.recycle()
        }
        save(activity)
        val saved = ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.NOTIFICATION)!!
        val position = saved.positions.getValue("bramble")
        assertTrue(position.x > 0 && position.y > 0)
        val small = ZoneDisplayRenderer.bounds(saved, 0, 2, "bramble", 320f, 236f)
        val large = ZoneDisplayRenderer.bounds(saved, 0, 2, "bramble", 640f, 472f)
        assertEquals(small.left * 2, large.left, .01f)
        assertEquals(small.top * 2, large.top, .01f)
        assertTrue(large.right <= 640f && large.bottom <= 472f)
        controller.pause().stop().destroy()
    }

    @Test
    @Config(sdk = [33])
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun rendererDrawsDistinctBarAndRingAndTextOnlyDoesNotDrawProgress() {
        val zone = StockNotifier.ZoneProgress("test", "Test zone", 9, 9, null)
        val gold = Color.rgb(229, 183, 69)
        fun coloredBounds(style: Int, highlight: Boolean = true, size: Int = 100): android.graphics.Rect? {
            val bitmap = ZoneDisplayRenderer.bitmap(context,
                ZoneDisplayLayout(style = style, highlightFull = highlight, size = size), listOf(zone), 320, 160, false)
            val points = mutableListOf<Pair<Int, Int>>()
            for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
                if (bitmap.getPixel(x, y) == gold) points.add(x to y)
            }
            bitmap.recycle()
            return if (points.isEmpty()) null else android.graphics.Rect(points.minOf { it.first },
                points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second })
        }
        val bar = requireNotNull(coloredBounds(0))
        val circle = requireNotNull(coloredBounds(1))
        assertTrue(bar.width() > bar.height() * 5)
        assertTrue(kotlin.math.abs(circle.width() - circle.height()) <= 2)
        assertNull(coloredBounds(2))
        assertNull(coloredBounds(0, highlight = false))
        val small = requireNotNull(coloredBounds(0, size = 50))
        val large = requireNotNull(coloredBounds(0, size = 150))
        assertTrue(large.width() > small.width() * 2)
        assertTrue(large.height() > small.height() * 2)
    }
}
