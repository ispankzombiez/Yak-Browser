package com.yak.browser

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.annotation.StringRes
import org.json.JSONObject
import org.json.JSONException

/**
 * Android alarm delivery for per-zone stock alerts.
 */
object ZoneNotifier {

    private const val PREFS = "zone_alarms"
    private const val CHANNEL_ID = "zone_arrivals"
    private const val ACTION_ARRIVAL = "com.yak.browser.action.ZONE_ARRIVAL"
    private const val EXTRA_ZONE = "zone"
    fun onArrivalsReported(context: Context, json: String) {
        val message = try {
            JSONObject(json)
        } catch (e: JSONException) {
            Log.w("ZoneNotifier", "Ignoring a malformed arrival message.")
            return
        }
        if (message.has("stock") || message.has("pins")) StockNotifier.onReport(context, message)
        if (message.has("bins")) BinNotifier.onReport(context, message)
        if (!message.has("stock") && !message.has("pins") && !message.has("bins")) {
            Log.w("ZoneNotifier", "Ignoring an arrival message without timers.")
            return
        }
    }

    /** True when this device currently lets the app set exact alarms. */
    fun canUseExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()
    }

    /** Exact only when the setting is on AND the device allows it; else inexact. */
    private fun wantExact(context: Context): Boolean =
        AppPreferences.isExactAlarms(context) && canUseExactAlarms(context)

    internal fun schedule(context: Context, zoneId: String, serverAt: Long, triggerAt: Long) {
        // No alarm is ever set while push alerts are off.
        if (!AppPreferences.isPushNotificationsEnabled(context)) return
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val exact = wantExact(context)
        val sameTime = prefs.getLong("$zoneId.at", 0L) == serverAt
        val stillPending = prefs.getLong("$zoneId.trigger", 0L) > System.currentTimeMillis() &&
            pendingIntent(context, zoneId, PendingIntent.FLAG_NO_CREATE) != null
        if (sameTime && stillPending && prefs.getBoolean("$zoneId.exact", false) == exact) return

        if (!setAlarm(context, zoneId, triggerAt, exact)) return
        prefs.edit()
            .putLong("$zoneId.at", serverAt)
            .putLong("$zoneId.trigger", triggerAt)
            .putBoolean("$zoneId.exact", exact)
            .apply()
    }

    private fun setAlarm(context: Context, zoneId: String, triggerAt: Long, exact: Boolean): Boolean {
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(context, zoneId, PendingIntent.FLAG_UPDATE_CURRENT) ?: return false
        try {
            if (exact) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            } else {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
            }
        } catch (e: SecurityException) {
            Log.w("ZoneNotifier", "Exact alarm permission changed; using approximate timing.", e)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
        return true
    }

    /**
     * Re-registers future alarms at their saved times, including alarms lost
     * after a reboot. Android provides no query for whether an alarm still
     * exists; replacing the same PendingIntent does not create duplicates.
     */
    fun resync(context: Context) {
        migrateSafariReminders(context)
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val push = AppPreferences.isPushNotificationsEnabled(context)
        val exact = wantExact(context)
        val now = System.currentTimeMillis()
        val edit = prefs.edit()
        for (id in prefs.all.keys.filter { it.endsWith(".at") }.map { it.removeSuffix(".at") }) {
            // Push alerts off -> this cancels every reminder left behind.
            if (!push) {
                cancelReminder(context, id)
                continue
            }
            val trigger = prefs.getLong("$id.trigger", 0L)
            if (trigger <= now) continue
            if (setAlarm(context, id, trigger, exact)) edit.putBoolean("$id.exact", exact)
        }
        edit.apply()
        StockNotifier.refresh(context)
        BinNotifier.refresh(context)
    }

    private fun migrateSafariReminders(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ids = prefs.all.keys.filter { it.endsWith(".at") }.map { it.removeSuffix(".at") }
        val legacyIds = ids.filter {
            !it.startsWith(StockNotifier.PREFIX) && !it.startsWith(BinNotifier.PREFIX)
        }
        legacyIds.forEach { cancelReminder(context, it) }
        val notifications = NotificationManagerCompat.from(context)
        for (id in listOf("_farm_reminder", "_battle_refresh")) notifications.cancel(id.hashCode())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.getSystemService(NotificationManager::class.java).deleteNotificationChannel("battle_challenges")
        }
    }

    /** Cancels all notification alarms. Widget refresh alarms are independent. */
    fun cancelAll(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val zoneIds = prefs.all.keys.filter { it.endsWith(".at") }
            .map { it.removeSuffix(".at") }
        if (zoneIds.isEmpty()) return
        for (id in zoneIds) {
            cancelAlarm(context, id)
        }
        val edit = prefs.edit()
        for (id in zoneIds) edit.remove("$id.at").remove("$id.trigger").remove("$id.exact")
        edit.apply()
    }

    internal fun cancelReminder(context: Context, id: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!prefs.contains("$id.at")) return
        cancelAlarm(context, id)
        prefs.edit()
            .remove("$id.at")
            .remove("$id.trigger")
            .remove("$id.exact")
            .apply()
    }

    private fun cancelAlarm(context: Context, id: String) {
        pendingIntent(context, id, PendingIntent.FLAG_NO_CREATE)?.let {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(it)
            it.cancel()
        }
    }

    private fun pendingIntent(context: Context, zoneId: String, flag: Int): PendingIntent? {
        val intent = Intent(context, ZoneAlarmReceiver::class.java)
            .setAction(ACTION_ARRIVAL)
            // Distinct data URI = distinct PendingIntent per reminder.
            .setData(Uri.parse("yakbrowser://zone/$zoneId"))
            .putExtra(EXTRA_ZONE, zoneId)
        return PendingIntent.getBroadcast(
            context, zoneId.hashCode(), intent, flag or PendingIntent.FLAG_IMMUTABLE
        )
    }

    internal fun zoneIdOf(intent: Intent): String? = intent.getStringExtra(EXTRA_ZONE)

    internal fun scheduledAt(context: Context, id: String): Long? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return if (prefs.contains("$id.at")) prefs.getLong("$id.at", 0L) else null
    }

    fun hasNotificationPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    fun areNotificationsAllowed(context: Context): Boolean =
        hasNotificationPermission(context) &&
            NotificationManagerCompat.from(context).areNotificationsEnabled()

    internal fun notify(context: Context, zoneId: String) {
        if (!AppPreferences.isPushNotificationsEnabled(context)) return
        if (zoneId.startsWith(StockNotifier.PREFIX)) {
            StockNotifier.notify(context, zoneId)
            return
        }
        if (zoneId.startsWith(BinNotifier.PREFIX)) BinNotifier.notify(context, zoneId)
    }

    /**
     * Sends a sample notification through the same channel and path as a real
     * arrival, ignoring the on/off setting. Returns false when the system
     * would block it (no permission, or notifications turned off for the app).
     */
    fun sendTest(context: Context): Boolean {
        if (!AppPreferences.isPushNotificationsEnabled(context)) return false
        if (!areNotificationsAllowed(context)) return false
        return post(context, "test", R.string.test_notification_sample_text, R.string.test_notification_sample_title)
    }

    private fun post(
        context: Context, key: String, @StringRes text: Int, @StringRes title: Int
    ): Boolean = post(context, key, ContextCompat.getContextForLanguage(context).getString(text), title)

    internal fun post(
        context: Context, key: String, text: String, @StringRes title: Int,
        channelId: String = CHANNEL_ID,
        @StringRes channelName: Int = R.string.arrival_channel_name,
        @StringRes channelDescription: Int = R.string.arrival_channel_description
    ): Boolean = post(context, key, text, ContextCompat.getContextForLanguage(context).getString(title),
        channelId, channelName, channelDescription)

    internal fun post(
        context: Context, key: String, text: String, title: String,
        channelId: String = CHANNEL_ID,
        @StringRes channelName: Int = R.string.arrival_channel_name,
        @StringRes channelDescription: Int = R.string.arrival_channel_description
    ): Boolean {
        if (!hasNotificationPermission(context)) return false
        val localized = ContextCompat.getContextForLanguage(context)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId, localized.getString(channelName),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = localized.getString(channelDescription)
            }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        return try {
            NotificationManagerCompat.from(context).notify(key.hashCode(), notification)
            true
        } catch (e: SecurityException) {
            Log.w("ZoneNotifier", "Notification permission changed before the notification could be posted.", e)
            false
        }
    }
}

/** Fires when a zone's arrival time is reached. */
class ZoneAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            ZoneNotifier.resync(context)
            return
        }
        ZoneNotifier.zoneIdOf(intent)?.let { ZoneNotifier.notify(context, it) }
    }
}
