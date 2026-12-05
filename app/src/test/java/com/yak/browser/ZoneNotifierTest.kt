package com.yak.browser

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.preference.PreferenceManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowSystem
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], instrumentedPackages = ["com.yak.browser"])
class ZoneNotifierTest {
    @Before
    fun prepare() {
        android.os.SystemClock.setCurrentTimeMillis(1_796_421_968_506L)
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("stock_predictions", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
    }

    private fun reportStock(context: Context, held: Int = 0, now: Long = ShadowSystem.currentTimeMillis()) {
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":$now,"devTimeScale":1800,"zones":{
                "safari":{"seed":123,"anchor":${now - 16000},
                    "clocks":{"common":${now - 500},"uncommon":${now - 500},"exotic":${now - 500}},
                    "held":{"common":$held,"uncommon":0,"exotic":0},
                    "residents":[${(0 until held).joinToString(",")}]}}},
             "pins":{"safari":{"name":"Clover Meadow","capacity":9}}}
        """.trimIndent())
    }

    private fun fireStock(context: Context) {
        val at = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
            .getLong("_stock_safari.trigger", 0)
        ShadowSystemClock.advanceBy(Duration.ofMillis((at - ShadowSystem.currentTimeMillis()).coerceAtLeast(0) + 1))
        ZoneNotifier.notify(context, "_stock_safari")
    }

    @Test
    fun fullOffsetUsesExactCapacityAndDoesNotRepeatOnResyncOrForAnAlreadyFullZone() {
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(AppPreferences.KEY_ZONE_ALERT_OFFSET, "2")
            .putString(AppPreferences.KEY_ZONE_ALERT_OFFSET_UNIT, "1").commit()
        val now = ShadowSystem.currentTimeMillis()
        reportStock(context, now = now)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        assertEquals(now + 6500, alarms.scheduledAlarms.single().triggerAtTime)
        val saved = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all.toMap()
        ZoneNotifier.resync(context)
        assertEquals(saved, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all)
        fireStock(context)
        assertEquals("Clover Meadow will be full of Yakkamon soon.",
            shadowOf(context.getSystemService(NotificationManager::class.java))
                .getNotification("_stock_safari".hashCode()).extras.getCharSequence(Notification.EXTRA_TEXT))
        ZoneNotifier.resync(context)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context, held = 9)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun countModeRepeatsUntilCapacityAndSurvivesFreshReportsAndRestoredAlarms() {
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(AppPreferences.KEY_ZONE_ALERT_MODE, AppPreferences.ZONE_MODE_COUNT)
            .putString(AppPreferences.KEY_ZONE_ALERT_COUNT, "2").commit()
        val now = ShadowSystem.currentTimeMillis()
        reportStock(context, now = now)
        val alarms = context.getSystemService(AlarmManager::class.java)
        assertEquals(now + 1500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        shadowOf(alarms).scheduledAlarms.toList().forEach { alarms.cancel(requireNotNull(it.operation)) }
        ZoneAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(now + 1500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        ShadowSystemClock.advanceBy(Duration.ofMillis(501))
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":${now + 501},"devTimeScale":1800,"zones":{
                "safari":{"seed":123,"anchor":${now - 16000},
                    "clocks":{"common":${now + 500},"uncommon":${now - 500},"exotic":${now - 500}},
                    "held":{"common":1,"uncommon":0,"exotic":0},"residents":[0]}}}}
        """.trimIndent())
        assertEquals(now + 1500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        fireStock(context)
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertEquals("2 Yakkamon have appeared in Clover Meadow.",
            manager.getNotification("_stock_safari".hashCode()).extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        ZoneNotifier.notify(context, "_stock_safari")
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        repeat(3) { fireStock(context) }
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        val last = manager.getNotification("_stock_safari".hashCode())
        ZoneNotifier.notify(context, "_stock_safari")
        assertSame(last, manager.getNotification("_stock_safari".hashCode()))
        ZoneNotifier.resync(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
    }

    @Test
    fun countModeResetsAfterHuntingAndSettingChangesAndStopsWhenDisabled() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        prefs.edit().putString(AppPreferences.KEY_ZONE_ALERT_MODE, AppPreferences.ZONE_MODE_COUNT)
            .putString(AppPreferences.KEY_ZONE_ALERT_COUNT, "3").commit()
        reportStock(context, held = 4)
        fireStock(context)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context, held = 2)
        assertEquals(1, alarms.scheduledAlarms.size)
        prefs.edit().putString(AppPreferences.KEY_ZONE_ALERT_COUNT, "28").commit()
        StockNotifier.settingsChanged(context)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        prefs.edit().putString(AppPreferences.KEY_ZONE_ALERT_COUNT, "1").commit()
        StockNotifier.settingsChanged(context)
        assertEquals(1, alarms.scheduledAlarms.size)
        prefs.edit().putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, false).commit()
        ZoneNotifier.resync(context)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context)
        ZoneNotifier.notify(context, "_stock_safari")
        assertFalse(ZoneNotifier.sendTest(context))
    }

    @Test
    fun unknownCapacityDisagreementAndRemovedZonesCancelPredictions() {
        val context = RuntimeEnvironment.getApplication()
        val now = ShadowSystem.currentTimeMillis()
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        reportStock(context)
        assertEquals(1, alarms.scheduledAlarms.size)
        ZoneNotifier.onArrivalsReported(context, """{"pins":{"safari":{"name":"Clover Meadow","capacity":25}}}""")
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context)
        ZoneNotifier.onArrivalsReported(context, """
            {"pins":{"safari":{"name":"Clover Meadow","capacity":9,"held":0,"fullAt":${now + 1000000}}}}
        """.trimIndent())
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context)
        ZoneNotifier.onArrivalsReported(context,
            """{"stock":{"serverTime":${now + 1},"devTimeScale":1,"zones":{}}}""")
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun legacyFarmBattleAndSafariAlarmsAreCancelledAndCannotPostOrReschedule() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
        val at = ShadowSystem.currentTimeMillis() + 600000
        val ids = listOf("_farm_reminder", "_battle_refresh", "_safari_arrival", "safari")
        val operations = ids.map { id ->
            val intent = Intent(context, ZoneAlarmReceiver::class.java)
                .setAction("com.yak.browser.action.ZONE_ARRIVAL")
                .setData(Uri.parse("yakbrowser://zone/$id")).putExtra("zone", id)
            val operation = PendingIntent.getBroadcast(context, id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            prefs.edit().putLong("$id.at", at).putLong("$id.trigger", at).commit()
            operation
        }
        ZoneNotifier.resync(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        assertTrue(operations.all { shadowOf(it).isCanceled })
        assertTrue(prefs.all.isEmpty())
        ZoneNotifier.onArrivalsReported(context,
            """{"farm":{"at":$at,"remaining":600000},"battle":{"at":$at,"remaining":600000}}""")
        ids.forEach { ZoneNotifier.notify(context, it) }
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        assertTrue(shadowOf(manager).allNotifications.isEmpty())
    }

    @Test
    @Config(sdk = [24, 33], qualifiers = "es")
    fun zoneAndTestNotificationsUseLocalizedResources() {
        val context = RuntimeEnvironment.getApplication()
        reportStock(context)
        fireStock(context)
        assertTrue(ZoneNotifier.sendTest(context))
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertEquals("Clover Meadow está completamente llena de Yakkamon.",
            manager.getNotification("_stock_safari".hashCode()).extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals("Prueba de YakBrowser",
            manager.getNotification("test".hashCode()).extras.getCharSequence(Notification.EXTRA_TITLE))
    }

    @Test
    @Config(shadows = [RevokedNotificationPermissionShadow::class])
    fun testNotificationReportsFailureIfPermissionIsRevokedDuringPosting() {
        assertFalse(ZoneNotifier.sendTest(RuntimeEnvironment.getApplication()))
        assertTrue(ShadowLog.getLogsForTag("ZoneNotifier").any { it.msg.contains("Notification permission changed") })
    }

    @Implements(NotificationManager::class)
    class RevokedNotificationPermissionShadow : ShadowNotificationManager() {
        @Implementation
        override fun notify(tag: String?, id: Int, notification: Notification) {
            throw SecurityException("Test permission revocation")
        }
    }
}
