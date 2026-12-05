package com.yak.browser

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.roundToInt

class ZoneLayoutActivity : AppCompatActivity() {
    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var key = ZoneDisplayLayouts.NOTIFICATION
    private var layout = ZoneDisplayLayout()
    private var zones = emptyList<StockNotifier.ZoneProgress>()
    private lateinit var content: LinearLayout
    private lateinit var preview: Preview
    private var notification = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        notification = intent.getBooleanExtra(EXTRA_NOTIFICATION, false)
        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        setResult(RESULT_CANCELED)
        if (!notification && widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            Toast.makeText(this, R.string.zone_layout_unavailable, Toast.LENGTH_LONG).show()
            finish()
            return
        }
        key = if (notification) ZoneDisplayLayouts.NOTIFICATION else ZoneDisplayLayouts.widget(widgetId)
        layout = savedInstanceState?.getString("draft")?.let { ZoneDisplayLayout.decode(it) }
            ?: ZoneDisplayLayouts.read(this, key) ?: ZoneDisplayLayout()
        zones = StockNotifier.progress(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        scroll.addView(content)
        setContentView(scroll)
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        buildEditor()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("draft", layout.encode())
        super.onSaveInstanceState(outState)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun label(text: String) {
        content.addView(TextView(this).apply { this.text = text; setPadding(0, dp(10), 0, dp(4)) })
    }

    private fun selector(title: Int, choices: List<String>, selected: Int, change: (Int) -> Unit) {
        label(getString(title))
        content.addView(Spinner(this).apply {
            adapter = ArrayAdapter(this@ZoneLayoutActivity, android.R.layout.simple_spinner_dropdown_item, choices)
            setSelection(selected)
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    change(position)
                    preview.invalidate()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) = Unit
            }
        })
    }

    private fun button(title: Int, action: () -> Unit) {
        content.addView(Button(this).apply { setText(title); setOnClickListener { action() } })
    }

    private fun buildEditor() {
        content.removeAllViews()
        label(getString(R.string.zone_layout_title))
        label(getString(if (notification) R.string.zone_layout_notification_hint else R.string.zone_layout_drag_hint))
        preview = Preview(this)
        content.addView(preview, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
            dp(if (notification) 160 else 260)))
        selector(R.string.zone_layout_style, resources.getStringArray(R.array.zone_layout_styles).toList(),
            layout.style) { layout = layout.copy(style = it) }
        selector(R.string.zone_layout_placement, resources.getStringArray(R.array.zone_layout_placements).toList(),
            layout.placement) { layout = layout.copy(placement = it) }
        label(getString(R.string.zone_layout_size))
        val sizeValue = TextView(this).apply { text = "${this@ZoneLayoutActivity.layout.size}%" }
        content.addView(sizeValue)
        content.addView(SeekBar(this).apply {
            max = 100
            progress = layout.size - 50
            contentDescription = getString(R.string.zone_layout_size)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    layout = layout.copy(size = progress + 50)
                    sizeValue.text = "${progress + 50}%"
                    preview.invalidate()
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        })
        selector(R.string.zone_layout_columns, (1..4).map { it.toString() }, layout.columns - 1) {
            if (layout.columns != it + 1) layout = layout.copy(columns = it + 1, positions = emptyMap())
        }
        selector(R.string.zone_layout_rows, listOf(getString(R.string.zone_layout_auto)) +
            (1..8).map { it.toString() }, layout.rows) {
            if (layout.rows != it) layout = layout.copy(rows = it, positions = emptyMap())
        }
        content.addView(CheckBox(this).apply {
            setText(R.string.zone_layout_highlight)
            isChecked = this@ZoneLayoutActivity.layout.highlightFull
            setOnCheckedChangeListener { _, checked ->
                this@ZoneLayoutActivity.layout = this@ZoneLayoutActivity.layout.copy(highlightFull = checked)
                preview.invalidate()
            }
        })
        label(getString(R.string.zone_layout_zones))
        val ordered = zones.sortedBy { layout.order.indexOf(it.id).let { n -> if (n < 0) Int.MAX_VALUE else n } }
        ordered.forEachIndexed { index, zone ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(CheckBox(this).apply {
                text = zone.name
                isChecked = zone.id !in this@ZoneLayoutActivity.layout.hidden
                setOnCheckedChangeListener { _, checked ->
                    val current = this@ZoneLayoutActivity.layout
                    this@ZoneLayoutActivity.layout = current.copy(hidden = if (checked) current.hidden - zone.id else current.hidden + zone.id,
                        positions = emptyMap())
                    preview.invalidate()
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            for ((title, direction) in listOf(R.string.zone_layout_up to -1, R.string.zone_layout_down to 1)) {
                row.addView(Button(this).apply {
                    setText(title)
                    isEnabled = index + direction in ordered.indices
                    setOnClickListener {
                        val ids = ordered.map { it.id }.toMutableList()
                        java.util.Collections.swap(ids, index, index + direction)
                        this@ZoneLayoutActivity.layout = this@ZoneLayoutActivity.layout.copy(order = ids, positions = emptyMap())
                        buildEditor()
                    }
                }, LinearLayout.LayoutParams(dp(66), LinearLayout.LayoutParams.WRAP_CONTENT))
            }
            content.addView(row)
        }
        for ((title, preset) in listOf(
            R.string.zone_layout_compact to ZoneDisplayLayout(columns = 2, size = 75),
            R.string.zone_layout_standard to ZoneDisplayLayout(),
            R.string.zone_layout_large to ZoneDisplayLayout(size = 150)
        )) {
            button(title) {
                layout = preset.copy(hidden = layout.hidden, order = layout.order)
                buildEditor()
            }
        }
        button(R.string.zone_layout_reset) { layout = ZoneDisplayLayout(); buildEditor() }
        button(android.R.string.ok) {
            if (!layout.fits(layout.visible(zones).size)) {
                Toast.makeText(this, R.string.zone_layout_grid_small, Toast.LENGTH_LONG).show()
            } else {
                ZoneDisplayLayouts.save(this, key, layout)
                ZoneWidgetProvider.updateAll(applicationContext)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
                finish()
            }
        }
        button(android.R.string.cancel) { finish() }
    }

    private inner class Preview(context: Context) : View(context) {
        private val light = notification &&
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
        private var dragged: String? = null
        private var offsetX = 0f
        private var offsetY = 0f

        init {
            contentDescription = getString(R.string.zone_layout_drag_hint)
            setBackgroundColor(if (light) Color.WHITE else Color.rgb(20, 28, 36))
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            ZoneDisplayRenderer.draw(context, canvas, layout, zones, width.toFloat(), height.toFloat(), light)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val visible = layout.visible(zones)
            val h = (height - 24f * width / 320).coerceAtLeast(1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val selected = visible.indices.reversed().firstOrNull { index ->
                        ZoneDisplayRenderer.bounds(layout, index, visible.size, visible[index].id,
                            width.toFloat(), h).contains(event.x, event.y)
                    } ?: return false
                    dragged = visible[selected].id
                    val rect = ZoneDisplayRenderer.bounds(layout, selected, visible.size,
                        requireNotNull(dragged), width.toFloat(), h)
                    offsetX = event.x - rect.left
                    offsetY = event.y - rect.top
                    parent.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    val id = dragged ?: return false
                    val freeWidth = width * (1f - 1f / layout.columns)
                    val freeHeight = h * (1f - 1f / layout.rowCount(visible.size))
                    val point = ZonePosition(
                        if (freeWidth > 0) ((event.x - offsetX) / freeWidth).coerceIn(0f, 1f) else 0f,
                        if (freeHeight > 0) ((event.y - offsetY) / freeHeight).coerceIn(0f, 1f) else 0f
                    )
                    layout = layout.copy(positions = layout.positions + (id to point))
                    invalidate()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragged = null
                    parent.requestDisallowInterceptTouchEvent(false)
                    if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                }
            }
            return true
        }

        override fun performClick(): Boolean = super.performClick()
    }

    companion object {
        const val EXTRA_NOTIFICATION = "notification_layout"
    }
}
