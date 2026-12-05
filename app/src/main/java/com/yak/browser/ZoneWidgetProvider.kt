package com.yak.browser

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.content.ContextCompat

/** A scrollable stock view; its refresh alarm also updates optional ongoing zone status. */
class ZoneWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = updateAll(context)

    override fun onAppWidgetOptionsChanged(
        context: Context, manager: AppWidgetManager, id: Int, options: Bundle
    ) = updateAll(context)

    override fun onDeleted(context: Context, ids: IntArray) {
        ids.forEach { ZoneDisplayLayouts.remove(context, ZoneDisplayLayouts.widget(it)) }
        updateAll(context)
    }

    override fun onDisabled(context: Context) {
        if (AppPreferences.isZoneStatusNotificationEnabled(context)) updateAll(context)
        else cancelRefresh(context)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) updateAll(context)
        else super.onReceive(context, intent)
    }

    companion object {
        private const val ACTION_REFRESH = "com.yak.browser.action.WIDGET_REFRESH"

        private fun refreshIntent(context: Context, flag: Int): PendingIntent? =
            PendingIntent.getBroadcast(context, 0,
                Intent(context, ZoneWidgetProvider::class.java).setAction(ACTION_REFRESH),
                flag or PendingIntent.FLAG_IMMUTABLE)

        private fun cancelRefresh(context: Context) {
            refreshIntent(context, PendingIntent.FLAG_NO_CREATE)?.let {
                context.getSystemService(AlarmManager::class.java).cancel(it)
                it.cancel()
            }
        }

        fun updateAll(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, ZoneWidgetProvider::class.java))
            val progress = StockNotifier.progress(context)
            val statusActive = ZoneStatusNotification.update(context, progress)
            if (ids.isEmpty() && !statusActive) {
                cancelRefresh(context)
                return
            }
            val localized = ContextCompat.getContextForLanguage(context)
            val open = PendingIntent.getActivity(context, 0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            for (id in ids) {
                val views = RemoteViews(context.packageName, R.layout.widget_zones)
                views.setTextViewText(R.id.widgetTitle, localized.getString(R.string.zone_widget_title))
                views.setTextViewText(R.id.widgetHint, localized.getString(R.string.zone_widget_hint))
                views.setTextViewText(R.id.widgetEmpty, localized.getString(R.string.zone_widget_empty))
                views.setViewVisibility(R.id.widgetEmpty, if (progress.isEmpty()) View.VISIBLE else View.GONE)
                views.setRemoteAdapter(R.id.widgetZones, Intent(context, ZoneWidgetService::class.java))
                views.setOnClickPendingIntent(R.id.widgetTitle, open)
                views.setOnClickPendingIntent(R.id.widgetHint, open)
                views.setOnClickPendingIntent(R.id.widgetEmpty, open)
                views.setTextViewText(R.id.widgetCustomize, localized.getString(R.string.zone_layout_title))
                val configure = PendingIntent.getActivity(context, id,
                    Intent(context, ZoneLayoutActivity::class.java)
                        .setData(android.net.Uri.parse("yakbrowser://layout/$id"))
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                views.setOnClickPendingIntent(R.id.widgetCustomize, configure)
                val layout = ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.widget(id))
                if (layout != null) {
                    val options = manager.getAppWidgetOptions(id)
                    val width = (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 280) - 24).coerceAtLeast(80)
                    val height = (options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 240) - 90).coerceAtLeast(60)
                    val ratio = minOf(1f, 480f / width, 480f / height)
                    views.setImageViewBitmap(R.id.widgetCanvas, ZoneDisplayRenderer.bitmap(context, layout,
                        progress, (width * ratio).toInt(), (height * ratio).toInt(), false))
                    views.setContentDescription(R.id.widgetCanvas,
                        ZoneDisplayRenderer.summary(context, layout.visible(progress), progress.isNotEmpty()))
                    views.setViewVisibility(R.id.widgetCanvas, View.VISIBLE)
                    views.setViewVisibility(R.id.widgetZones, View.GONE)
                    views.setViewVisibility(R.id.widgetEmpty, View.GONE)
                    views.setOnClickPendingIntent(R.id.widgetCanvas, open)
                }
                manager.updateAppWidget(id, views)
            }
            if (ids.isNotEmpty()) manager.notifyAppWidgetViewDataChanged(ids, R.id.widgetZones)
            val next = progress.mapNotNull { it.nextUpdateAt }.minOrNull()
            if (next == null) cancelRefresh(context)
            else {
                val operation = requireNotNull(refreshIntent(context, PendingIntent.FLAG_UPDATE_CURRENT))
                // Widget updates need no exact-alarm or notification permission.
                context.getSystemService(AlarmManager::class.java)
                    .setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, operation)
            }
        }
    }
}

class ZoneWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = ZoneWidgetFactory(applicationContext)
}

internal class ZoneWidgetFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private var zones = emptyList<StockNotifier.ZoneProgress>()

    override fun onCreate() {
        onDataSetChanged()
    }

    override fun onDataSetChanged() {
        zones = StockNotifier.progress(context)
    }

    override fun onDestroy() {
        zones = emptyList()
    }

    override fun getCount(): Int = zones.size
    override fun getViewAt(position: Int): RemoteViews {
        val zone = zones[position]
        val localized = ContextCompat.getContextForLanguage(context)
        return RemoteViews(context.packageName, R.layout.widget_zone_row).apply {
            setTextViewText(R.id.widgetZoneName, zone.name)
            setTextViewText(R.id.widgetZoneCount,
                if (zone.held == null || zone.capacity == null) localized.getString(R.string.zone_widget_unknown)
                else localized.getString(R.string.zone_widget_count, zone.held, zone.capacity))
            setProgressBar(R.id.widgetZoneProgress, zone.capacity ?: 1, zone.held ?: 0, false)
            setViewVisibility(R.id.widgetZoneProgress, if (zone.held == null) View.INVISIBLE else View.VISIBLE)
        }
    }

    override fun getLoadingView(): RemoteViews? = null
    override fun getViewTypeCount(): Int = 1
    override fun getItemId(position: Int): Long = zones[position].id.hashCode().toLong()
    override fun hasStableIds(): Boolean = true
}
