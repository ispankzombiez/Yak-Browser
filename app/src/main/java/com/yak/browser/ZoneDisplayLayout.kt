package com.yak.browser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.text.TextUtils
import android.text.TextPaint
import android.util.Log
import androidx.core.content.ContextCompat
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.min

internal data class ZonePosition(val x: Float, val y: Float)

internal data class ZoneDisplayLayout(
    val style: Int = 0,
    val placement: Int = 0,
    val size: Int = 100,
    val columns: Int = 1,
    val rows: Int = 0,
    val highlightFull: Boolean = true,
    val hidden: Set<String> = emptySet(),
    val order: List<String> = emptyList(),
    val positions: Map<String, ZonePosition> = emptyMap()
) {
    fun visible(zones: List<StockNotifier.ZoneProgress>): List<StockNotifier.ZoneProgress> =
        zones.filter { it.id !in hidden }.sortedBy { order.indexOf(it.id).let { n -> if (n < 0) Int.MAX_VALUE else n } }

    fun rowCount(count: Int): Int = if (rows == 0) ceil(count.toDouble() / columns).toInt().coerceAtLeast(1) else rows

    fun fits(count: Int): Boolean = rows == 0 || columns * rows >= count

    fun encode(): String = JSONObject().apply {
        put("style", style)
        put("placement", placement)
        put("size", size)
        put("columns", columns)
        put("rows", rows)
        put("highlight", highlightFull)
        put("hidden", org.json.JSONArray(hidden.toList()))
        put("order", org.json.JSONArray(order))
        put("positions", JSONObject().apply {
            positions.forEach { (id, point) ->
                put(id, JSONObject().put("x", point.x.toDouble()).put("y", point.y.toDouble()))
            }
        })
    }.toString()

    companion object {
        fun decode(text: String): ZoneDisplayLayout {
            val json = JSONObject(text)
            fun strings(key: String): List<String> {
                val array = json.getJSONArray(key)
                return (0 until array.length()).map { array.getString(it) }
            }
            val points = json.getJSONObject("positions")
            return ZoneDisplayLayout(
                json.getInt("style"), json.getInt("placement"), json.getInt("size"),
                json.getInt("columns"), json.getInt("rows"), json.getBoolean("highlight"),
                strings("hidden").toSet(), strings("order"), points.keys().asSequence().associateWith { id ->
                    val point = points.getJSONObject(id)
                    ZonePosition(point.getDouble("x").toFloat(), point.getDouble("y").toFloat())
                }
            ).also {
                require(it.style in 0..2 && it.placement in 0..3 && it.size in 50..150 &&
                    it.columns in 1..4 && it.rows in 0..8 &&
                    it.positions.values.all { point -> point.x in 0f..1f && point.y in 0f..1f })
            }
        }
    }
}

internal object ZoneDisplayLayouts {
    const val NOTIFICATION = "notification"
    fun widget(id: Int): String = "widget_$id"
    private fun preferences(context: Context) = context.getSharedPreferences("zone_display_layouts", Context.MODE_PRIVATE)

    fun read(context: Context, key: String): ZoneDisplayLayout? {
        val text = preferences(context).getString(key, null) ?: return null
        return try {
            ZoneDisplayLayout.decode(text)
        } catch (e: JSONException) {
            Log.w("ZoneDisplayLayouts", "Invalid saved zone layout; using the standard display.", e)
            null
        } catch (e: IllegalArgumentException) {
            Log.w("ZoneDisplayLayouts", "Saved zone layout is out of range; using the standard display.", e)
            null
        }
    }

    fun save(context: Context, key: String, layout: ZoneDisplayLayout) {
        preferences(context).edit().putString(key, layout.encode()).apply()
    }

    fun remove(context: Context, key: String) {
        preferences(context).edit().remove(key).apply()
    }
}

/** Shared canvas keeps circle/grid/free placement identical in the editor and RemoteViews. */
internal object ZoneDisplayRenderer {
    fun bounds(layout: ZoneDisplayLayout, index: Int, count: Int, id: String, width: Float, height: Float): RectF {
        val columns = layout.columns
        val rows = layout.rowCount(count)
        val w = width / columns
        val h = height / rows
        val position = layout.positions[id]
        val x = position?.let { it.x * (width - w) } ?: (index % columns) * w
        val y = position?.let { it.y * (height - h) } ?: (index / columns) * h
        return RectF(x, y, x + w, y + h)
    }

    fun bitmap(context: Context, layout: ZoneDisplayLayout, zones: List<StockNotifier.ZoneProgress>,
               width: Int, height: Int, light: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(width.coerceIn(1, 480), height.coerceIn(1, 480), Bitmap.Config.ARGB_8888)
        draw(context, Canvas(bitmap), layout, zones, bitmap.width.toFloat(), bitmap.height.toFloat(), light)
        return bitmap
    }

    fun summary(context: Context, zones: List<StockNotifier.ZoneProgress>, hasKnownZones: Boolean = false): String {
        val localized = ContextCompat.getContextForLanguage(context)
        return zones.joinToString("; ") { "${it.name}: ${count(localized, it)}" }
            .ifEmpty { localized.getString(if (hasKnownZones) R.string.zone_layout_none else R.string.zone_widget_empty) }
    }

    private fun count(context: Context, zone: StockNotifier.ZoneProgress): String =
        if (zone.held == null || zone.capacity == null) context.getString(R.string.zone_widget_unknown)
        else context.getString(R.string.zone_widget_count, zone.held, zone.capacity)

    fun draw(context: Context, canvas: Canvas, layout: ZoneDisplayLayout, zones: List<StockNotifier.ZoneProgress>,
             width: Float, height: Float, light: Boolean) {
        val localized = ContextCompat.getContextForLanguage(context)
        val visible = layout.visible(zones)
        val scale = width / 320f
        val footerHeight = 24f * scale
        val contentHeight = (height - footerHeight).coerceAtLeast(1f)
        val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = if (light) Color.BLACK else Color.WHITE }
        val shown = visible.take(layout.columns * layout.rowCount(visible.size))
        shown.forEachIndexed { index, zone ->
            val rect = bounds(layout, index, visible.size, zone.id, width, contentHeight)
            val checkpoint = canvas.save()
            canvas.clipRect(rect)
            val padding = 5f * scale
            val inner = RectF(rect).apply { inset(padding, padding) }
            val font = min(13f * scale * layout.size / 100, inner.height() / 4).coerceAtLeast(1f)
            text.textSize = font
            fun label(value: String, x: Float, y: Float, available: Float) {
                canvas.drawText(TextUtils.ellipsize(value, text, available.coerceAtLeast(0f),
                    TextUtils.TruncateAt.END).toString(), x, y, text)
            }
            val indicator = RectF(inner)
            val beside = layout.placement >= 2 && layout.style != 2
            if (beside) {
                val labelWidth = inner.width() * .55f
                val x = if (layout.placement == 2) inner.right - labelWidth else inner.left
                label(zone.name, x, inner.centerY() - 2f * scale, labelWidth)
                label(count(localized, zone), x, inner.centerY() + font + 2f * scale, labelWidth)
                if (layout.placement == 2) indicator.right = x - padding
                else indicator.left = x + labelWidth + padding
            } else {
                val y = if (layout.placement == 1 && layout.style != 2)
                    inner.bottom - font * 1.5f else inner.top + font
                label(zone.name, inner.left, y, inner.width())
                label(count(localized, zone), inner.left, y + font * 1.3f, inner.width())
                if (layout.placement == 1) indicator.bottom = y - font - padding
                else indicator.top = y + font * 1.3f + padding
            }
            if (layout.style != 2 && zone.held != null && zone.capacity != null &&
                indicator.width() > 0 && indicator.height() > 0) {
                val full = zone.held >= zone.capacity
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(85, 100, 112) }
                val fraction = (zone.held.toFloat() / zone.capacity).coerceIn(0f, 1f)
                val fill = if (full && layout.highlightFull) Color.rgb(229, 183, 69) else Color.rgb(111, 185, 65)
                if (layout.style == 0) {
                    val h = min(indicator.height(), 8f * scale * layout.size / 100)
                    val w = min(indicator.width(), indicator.width() * .65f * layout.size / 100)
                    val bar = RectF(indicator.centerX() - w / 2, indicator.centerY() - h / 2,
                        indicator.centerX() + w / 2, indicator.centerY() + h / 2)
                    canvas.drawRoundRect(bar, h / 2, h / 2, paint)
                    paint.color = fill
                    val filled = RectF(bar).apply { right = left + width() * fraction }
                    canvas.drawRoundRect(filled, h / 2, h / 2, paint)
                } else {
                    val diameter = min(min(indicator.width(), indicator.height()), 56f * scale * layout.size / 100)
                    paint.style = Paint.Style.STROKE
                    paint.strokeWidth = min(5f * scale, diameter / 5)
                    val r = (diameter - paint.strokeWidth) / 2
                    val ring = RectF(indicator.centerX() - r, indicator.centerY() - r,
                        indicator.centerX() + r, indicator.centerY() + r)
                    canvas.drawArc(ring, -90f, 360f, false, paint)
                    paint.color = fill
                    canvas.drawArc(ring, -90f, 360f * fraction, false, paint)
                }
            }
            canvas.restoreToCount(checkpoint)
        }
        text.textSize = 10f * scale
        val hint = when {
            visible.isEmpty() -> localized.getString(if (zones.isEmpty()) R.string.zone_widget_empty else R.string.zone_layout_none)
            shown.size < visible.size -> localized.getString(R.string.zone_layout_overflow, visible.size - shown.size)
            else -> localized.getString(R.string.zone_status_hint)
        }
        canvas.drawText(TextUtils.ellipsize(hint, text, width, TextUtils.TruncateAt.END).toString(),
            0f, height - 4f * scale, text)
    }
}
