package com.yak.browser

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.View
import android.widget.ProgressBar
import android.widget.ImageView
import android.widget.TextView
import androidx.preference.PreferenceManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowSystem
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 33], instrumentedPackages = ["com.yak.browser"])
class ZoneWidgetTest {
    private lateinit var context: Application
    private var now = 0L

    @Before
    fun prepare() {
        context = RuntimeEnvironment.getApplication()
        android.os.SystemClock.setCurrentTimeMillis(1_796_421_968_506L)
        now = ShadowSystem.currentTimeMillis()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear().commit()
        context.getSharedPreferences("stock_predictions", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("zone_display_layouts", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
    }

    private fun report(held: Int = 0, time: Long = now, withCapacity: Boolean = true) {
        val pins = if (withCapacity)
            ""","pins":{"safari":{"name":"Clover Meadow","capacity":9}}""" else ""
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":$time,"devTimeScale":1800,"zones":{
              "safari":{"seed":123,"anchor":${now - 16000},
                "clocks":{"common":${time - 500},"uncommon":${time - 500},"exotic":${time - 500}},
                "held":{"common":$held,"uncommon":0,"exotic":0},
                "residents":[${(0 until held).joinToString(",")}]}}}$pins}
        """.trimIndent())
    }

    @Test
    fun countIncreasesAtSpawnsAndStopsAtCapacityWithNotificationsOff() {
        report()
        assertFalse(AppPreferences.isPushNotificationsEnabled(context))
        assertEquals(0, StockNotifier.progress(context, now).single().held)
        assertEquals(0, StockNotifier.progress(context, now + 499).single().held)
        assertEquals(1, StockNotifier.progress(context, now + 500).single().held)
        assertEquals(2, StockNotifier.progress(context, now + 1500).single().held)
        assertEquals(9, StockNotifier.progress(context, now + 8500).single().held)
        assertEquals(9, StockNotifier.progress(context, now + 100000).single().held)
        assertEquals(now + 500, StockNotifier.progress(context, now).single().nextUpdateAt)
        val factory = ZoneWidgetFactory(context)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        factory.onDataSetChanged()
        val row = factory.getViewAt(0).apply(context, null)
        assertEquals("Clover Meadow", row.findViewById<TextView>(R.id.widgetZoneName).text.toString())
        assertEquals("2 / 9", row.findViewById<TextView>(R.id.widgetZoneCount).text.toString())
        assertEquals(2, row.findViewById<ProgressBar>(R.id.widgetZoneProgress).progress)
        assertEquals(9, row.findViewById<ProgressBar>(R.id.widgetZoneProgress).max)
    }

    @Test
    fun freshHuntingSyncResetsProjectionAndUnknownOrExpiredDataDoesNotClaimZeroOrFull() {
        assertTrue(StockNotifier.progress(context, now).isEmpty())
        report(withCapacity = false)
        assertNull(StockNotifier.progress(context, now).single().held)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        report(held = 4, time = now + 1)
        assertEquals(4, StockNotifier.progress(context, now + 1).single().held)
        ShadowSystemClock.advanceBy(Duration.ofMillis(2000))
        report(held = 1, time = now + 2000)
        assertEquals(1, StockNotifier.progress(context).single().held)
        ShadowSystemClock.advanceBy(Duration.ofDays(8))
        assertNull(StockNotifier.progress(context).single().held)
        val factory = ZoneWidgetFactory(context)
        factory.onDataSetChanged()
        val row = factory.getViewAt(0).apply(context, null)
        assertEquals(context.getString(R.string.zone_widget_unknown),
            row.findViewById<TextView>(R.id.widgetZoneCount).text.toString())
        assertEquals(View.INVISIBLE, row.findViewById<ProgressBar>(R.id.widgetZoneProgress).visibility)
    }

    @Test
    fun widgetRefreshAlarmWorksWithoutPermissionsAndRecomputesAfterDelayAndReboot() {
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val id = manager.createWidget(ZoneWidgetProvider::class.java, R.layout.widget_zones)
        assertEquals(View.VISIBLE, manager.getViewFor(id).findViewById<View>(R.id.widgetEmpty).visibility)
        report()
        val alarms = context.getSystemService(AlarmManager::class.java)
        assertEquals(now + 500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        assertEquals(View.GONE, manager.getViewFor(id).findViewById<View>(R.id.widgetEmpty).visibility)
        val first = requireNotNull(shadowOf(alarms).scheduledAlarms.single().operation)
        ShadowSystemClock.advanceBy(Duration.ofMillis(2500))
        ZoneWidgetProvider().onReceive(context, shadowOf(first).savedIntent)
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        alarms.cancel(requireNotNull(shadowOf(alarms).scheduledAlarms.single().operation))
        ZoneAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        ZoneWidgetProvider().onDisabled(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
    }

    @Test
    fun ongoingStatusUpdatesWithoutWidgetOrArrivalAlertsAndSwitchOffRemovesOnlyStatus() {
        report()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val alarms = context.getSystemService(AlarmManager::class.java)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        prefs.edit().putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, true).commit()
        ZoneWidgetProvider.updateAll(context)
        assertFalse(AppPreferences.isPushNotificationsEnabled(context))
        val initial = shadowOf(notifications).allNotifications.single()
        assertTrue(initial.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(Notification.VISIBILITY_PUBLIC, initial.visibility)
        assertNull(initial.sound)
        assertNull(initial.vibrate)
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = notifications.getNotificationChannel(initial.channelId)
            assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
            assertNull(channel.sound)
            assertFalse(channel.shouldVibrate())
        }
        assertTrue(initial.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("0 / 9"))
        ShadowSystemClock.advanceBy(Duration.ofMillis(2500))
        val operation = requireNotNull(shadowOf(alarms).scheduledAlarms.single().operation)
        ZoneWidgetProvider().onReceive(context, shadowOf(operation).savedIntent)
        val updated = shadowOf(notifications).allNotifications.single()
        val expanded = updated.bigContentView.apply(context, null)
        assertEquals("Clover Meadow", expanded.findViewById<TextView>(R.id.statusZoneName).text.toString())
        assertEquals("3 / 9", expanded.findViewById<TextView>(R.id.statusZoneCount).text.toString())
        assertEquals(3, expanded.findViewById<ProgressBar>(R.id.statusZoneProgress).progress)
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        alarms.cancel(requireNotNull(shadowOf(alarms).scheduledAlarms.single().operation))
        ZoneAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        ZoneWidgetProvider().onDisabled(context)
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        assertTrue(ZoneNotifier.post(context, "existing", "Arrival", R.string.zone_widget_title))
        prefs.edit().putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, false).commit()
        ZoneWidgetProvider.updateAll(context)
        assertEquals("Arrival", shadowOf(notifications).allNotifications.single()
            .extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        ZoneWidgetProvider().onReceive(context, shadowOf(operation).savedIntent)
        assertEquals(1, shadowOf(notifications).allNotifications.size)
    }

    @Test
    fun blockedStatusCancelsBackgroundWorkAndExpiredStatusShowsRefreshInsteadOfCounts() {
        report()
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, true).commit()
        val notifications = context.getSystemService(NotificationManager::class.java)
        val alarms = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT < 33) shadowOf(notifications).setNotificationsEnabled(false)
        ZoneWidgetProvider.updateAll(context)
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(notifications).setNotificationsEnabled(true)
        ZoneWidgetProvider.updateAll(context)
        assertEquals(1, shadowOf(notifications).allNotifications.size)
        shadowOf(notifications).setNotificationsEnabled(false)
        ZoneWidgetProvider.updateAll(context)
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        shadowOf(notifications).setNotificationsEnabled(true)
        ShadowSystemClock.advanceBy(Duration.ofDays(8))
        ZoneWidgetProvider.updateAll(context)
        val expired = shadowOf(notifications).allNotifications.single().bigContentView.apply(context, null)
        assertEquals(context.getString(R.string.zone_widget_unknown),
            expired.findViewById<TextView>(R.id.statusZoneCount).text.toString())
        assertEquals(View.GONE, expired.findViewById<ProgressBar>(R.id.statusZoneProgress).visibility)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        shadowOf(AppWidgetManager.getInstance(context)).createWidget(
            ZoneWidgetProvider::class.java, R.layout.widget_zones)
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        report(time = ShadowSystem.currentTimeMillis())
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, false).commit()
        ZoneWidgetProvider.updateAll(context)
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
        assertFalse(shadowOf(alarms).scheduledAlarms.isEmpty())
    }

    @Test
    fun customizedWidgetAndNotificationUseSeparateLayoutsAndKeepProjectedCountsAccessible() {
        report()
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, true).commit()
        val manager = shadowOf(AppWidgetManager.getInstance(context))
        val id = manager.createWidget(ZoneWidgetProvider::class.java, R.layout.widget_zones)
        ZoneDisplayLayouts.save(context, ZoneDisplayLayouts.widget(id), ZoneDisplayLayout(style = 1, columns = 2))
        ZoneDisplayLayouts.save(context, ZoneDisplayLayouts.NOTIFICATION, ZoneDisplayLayout(style = 2))
        ZoneWidgetProvider.updateAll(context)
        val widget = manager.getViewFor(id)
        assertEquals(View.GONE, widget.findViewById<View>(R.id.widgetZones).visibility)
        assertEquals(View.VISIBLE, widget.findViewById<View>(R.id.widgetCanvas).visibility)
        assertNotNull(widget.findViewById<ImageView>(R.id.widgetCanvas).drawable)
        assertEquals("Clover Meadow: 0 / 9", widget.findViewById<View>(R.id.widgetCanvas).contentDescription.toString())
        ShadowSystemClock.advanceBy(Duration.ofMillis(1500))
        ZoneWidgetProvider.updateAll(context)
        val notifications = context.getSystemService(NotificationManager::class.java)
        val expanded = shadowOf(notifications).allNotifications.single().bigContentView.apply(context, null)
        assertEquals(View.VISIBLE, expanded.findViewById<View>(R.id.statusCanvas).visibility)
        assertNotNull(expanded.findViewById<ImageView>(R.id.statusCanvas).drawable)
        assertEquals("Clover Meadow: 2 / 9", expanded.findViewById<View>(R.id.statusCanvas).contentDescription.toString())
        ZoneWidgetProvider().onDeleted(context, intArrayOf(id))
        assertNull(ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.widget(id)))
        assertEquals(2, ZoneDisplayLayouts.read(context, ZoneDisplayLayouts.NOTIFICATION)!!.style)
    }

    @Test
    fun liveCaptureReportImmediatelyDecreasesOngoingCountWithoutReloadOrAlarmDelivery() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, true).commit()
        report(held = 4)
        val notifications = context.getSystemService(NotificationManager::class.java)
        assertTrue(shadowOf(notifications).allNotifications.single().extras
            .getCharSequence(Notification.EXTRA_TEXT).toString().contains("4 / 9"))
        ShadowSystemClock.advanceBy(Duration.ofMillis(1))
        report(held = 3, time = now + 1)
        val updated = shadowOf(notifications).allNotifications.single()
        assertTrue(updated.extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains("3 / 9"))
        assertEquals("3 / 9", updated.bigContentView.apply(context, null)
            .findViewById<TextView>(R.id.statusZoneCount).text.toString())
        assertFalse(AppPreferences.isPushNotificationsEnabled(context))
    }
}
