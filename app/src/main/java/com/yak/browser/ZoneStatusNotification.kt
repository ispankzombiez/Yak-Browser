package com.yak.browser

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/** Silent stock dashboard, independently enabled from arrival/full alerts. */
internal object ZoneStatusNotification {
    private const val CHANNEL_ID = "zone_status"
    private const val NOTIFICATION_ID = 0x79616b

    fun canPost(context: Context): Boolean =
        ZoneNotifier.areNotificationsAllowed(context) &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
                context.getSystemService(NotificationManager::class.java)
                    .getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE)

    /** Returns whether status is active and needs continued stock refreshes. */
    fun update(context: Context, zones: List<StockNotifier.ZoneProgress>): Boolean {
        val notifications = NotificationManagerCompat.from(context)
        if (!AppPreferences.isZoneStatusNotificationEnabled(context)) {
            notifications.cancel(NOTIFICATION_ID)
            return false
        }
        val localized = ContextCompat.getContextForLanguage(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, localized.getString(R.string.zone_status_title),
                    NotificationManager.IMPORTANCE_LOW).apply {
                    description = localized.getString(R.string.zone_status_on)
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
                }
            )
        }
        if (!canPost(context)) {
            notifications.cancel(NOTIFICATION_ID)
            Log.w("ZoneStatusNotification", "Ongoing zone status is enabled but notifications are blocked.")
            return false
        }
        val expanded = RemoteViews(context.packageName, R.layout.notification_zones)
        expanded.removeAllViews(R.id.statusZones)
        expanded.setTextViewText(R.id.statusHint,
            localized.getString(if (zones.isEmpty()) R.string.zone_widget_empty else R.string.zone_status_hint))
        val layout = ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.NOTIFICATION)
        val visible = layout?.visible(zones) ?: zones
        val lines = visible.map { zone ->
            val count = if (zone.held == null || zone.capacity == null)
                localized.getString(R.string.zone_widget_unknown)
            else localized.getString(R.string.zone_widget_count, zone.held, zone.capacity)
            val row = RemoteViews(context.packageName, R.layout.notification_zone_row)
            row.setTextViewText(R.id.statusZoneName, zone.name)
            row.setTextViewText(R.id.statusZoneCount, count)
            row.setProgressBar(R.id.statusZoneProgress, zone.capacity ?: 1, zone.held ?: 0, false)
            row.setViewVisibility(R.id.statusZoneProgress, if (zone.held == null) View.GONE else View.VISIBLE)
            expanded.addView(R.id.statusZones, row)
            "${zone.name}: $count"
        }
        if (layout != null) {
            expanded.setViewVisibility(R.id.statusZones, View.GONE)
            expanded.setViewVisibility(R.id.statusHint, View.GONE)
            expanded.setViewVisibility(R.id.statusCanvas, View.VISIBLE)
            expanded.setImageViewBitmap(R.id.statusCanvas, ZoneDisplayRenderer.bitmap(context, layout, zones,
                480, 240, context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES))
            expanded.setContentDescription(R.id.statusCanvas, ZoneDisplayRenderer.summary(localized, visible, zones.isNotEmpty()))
        }
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(localized.getString(R.string.zone_widget_title))
            .setContentText(lines.joinToString("; ").ifEmpty {
                localized.getString(if (zones.isEmpty()) R.string.zone_widget_empty else R.string.zone_layout_none)
            })
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomBigContentView(expanded)
            .setContentIntent(open)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setShowWhen(false)
            .build()
        return try {
            notifications.notify(NOTIFICATION_ID, notification)
            true
        } catch (e: SecurityException) {
            Log.w("ZoneStatusNotification", "Notification permission changed before status could be posted.", e)
            false
        }
    }
}
