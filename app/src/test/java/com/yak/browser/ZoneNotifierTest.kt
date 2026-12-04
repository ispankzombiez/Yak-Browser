package com.yak.browser

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Looper
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.preference.ListPreference
import androidx.preference.PreferenceManager
import com.google.android.material.tabs.TabLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNotificationManager
import org.robolectric.util.ReflectionHelpers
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
            .putBoolean(AppPreferences.KEY_ZONE_NOTIFICATIONS, true)
            .putBoolean(AppPreferences.KEY_BATTLE_NOTIFICATIONS, true)
            // Push alerts ship OFF; the tests below exercise the machinery by
            // turning the master switch on first.
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("stock_predictions", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
    }

    private fun reportTimers(context: Context, at: Long = ShadowSystem.currentTimeMillis() + 600_000L) {
        ZoneNotifier.onArrivalsReported(context, """
            {"farm":{"at":$at,"remaining":600000},
             "battle":{"at":$at,"remaining":600000}}
        """.trimIndent(), true)
    }

    private fun reportStock(context: Context, id: String = "safari", held: Int = 0,
                            now: Long = ShadowSystem.currentTimeMillis()) {
        val residents = (0 until held).joinToString(",")
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":$now,"devTimeScale":1800,"zones":{
                "$id":{"seed":123,"anchor":${now - 16000},
                    "clocks":{"common":${now - 500},"uncommon":${now - 500},"exotic":${now - 500}},
                    "held":{"common":$held,"uncommon":0,"exotic":0},"residents":[$residents]}}},
             "pins":{"$id":{"name":"Clover Meadow","capacity":9}}}
        """.trimIndent(), true)
    }

    private fun fireStock(context: Context, id: String = "safari") {
        val at = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
            .getLong("_stock_$id.trigger", 0)
        ShadowSystemClock.advanceBy(Duration.ofMillis((at - ShadowSystem.currentTimeMillis()).coerceAtLeast(0) + 1))
        ZoneNotifier.notify(context, "_stock_$id")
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
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertEquals("Clover Meadow will be full of Yakkamon soon.",
            notifications.getNotification("_stock_safari".hashCode()).extras.getCharSequence(Notification.EXTRA_TEXT))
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
        ZoneNotifier.resync(context)
        assertEquals(now + 1500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        ShadowSystemClock.advanceBy(Duration.ofMillis(501))
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":${now + 501},"devTimeScale":1800,"zones":{
                "safari":{"seed":123,"anchor":${now - 16000},
                    "clocks":{"common":${now + 500},"uncommon":${now - 500},"exotic":${now - 500}},
                    "held":{"common":1,"uncommon":0,"exotic":0},"residents":[0]}}}}
        """.trimIndent(), true)
        assertEquals(now + 1500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        fireStock(context)
        val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
            .getNotification("_stock_safari".hashCode())
        assertEquals("2 Yakkamon have appeared in Clover Meadow.",
            notification.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        // A duplicate/obsolete broadcast must not report future arrivals.
        ZoneNotifier.notify(context, "_stock_safari")
        assertEquals(now + 3500, shadowOf(alarms).scheduledAlarms.single().triggerAtTime)
        repeat(3) { fireStock(context) }
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val lastNotification = manager.getNotification("_stock_safari".hashCode())
        ZoneNotifier.notify(context, "_stock_safari")
        assertSame(lastNotification, manager.getNotification("_stock_safari".hashCode()))
        ZoneAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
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
    }

    @Test
    fun noCapacityMeansNoGuessAndUnknownOrRemovedZonesCancelPredictions() {
        val context = RuntimeEnvironment.getApplication()
        val now = ShadowSystem.currentTimeMillis()
        ZoneNotifier.onArrivalsReported(context, """
            {"stock":{"serverTime":$now,"devTimeScale":1,"zones":{"safari":{
              "seed":1,"anchor":$now,"clocks":{"common":$now,"uncommon":$now,"exotic":$now},
              "held":{"common":0,"uncommon":0,"exotic":0},"residents":[]}}}}
        """.trimIndent(), true)
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context)
        assertEquals(1, alarms.scheduledAlarms.size)
        ZoneNotifier.onArrivalsReported(context,
            """{"pins":{"safari":{"name":"Clover Meadow","capacity":25}}}""", true)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context)
        assertEquals(1, alarms.scheduledAlarms.size)
        ZoneNotifier.onArrivalsReported(context,
            """{"pins":{"safari":{"name":"Clover Meadow","capacity":9,"held":0,"fullAt":${now + 1000000}}}}""", true)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        reportStock(context)
        assertEquals(1, alarms.scheduledAlarms.size)
        ZoneNotifier.onArrivalsReported(context,
            """{"stock":{"serverTime":${now + 1},"devTimeScale":1,"zones":{}}}""", true)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test
    fun resyncRestoresLostZoneFarmAndBattleAlarmsAtTheirSavedTimesWithoutDuplicates() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadow = shadowOf(alarms)
        val preferences = PreferenceManager.getDefaultSharedPreferences(context)
        for (exact in listOf(false, true)) {
            preferences.edit().putBoolean(AppPreferences.KEY_EXACT_ALARMS, exact).commit()
            reportTimers(context)
            val saved = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all.toMap()
            assertEquals(2, shadow.scheduledAlarms.size)
            shadow.scheduledAlarms.toList().forEach { alarms.cancel(requireNotNull(it.operation)) }
            assertTrue(shadow.scheduledAlarms.isEmpty())
            ZoneNotifier.resync(context)
            assertEquals(2, shadow.scheduledAlarms.size)
            for (alarm in shadow.scheduledAlarms) {
                val operation = requireNotNull(alarm.operation)
                val id = ZoneNotifier.zoneIdOf(shadowOf(operation).savedIntent)!!
                assertEquals(saved["$id.trigger"], alarm.triggerAtTime)
            }
            ZoneNotifier.resync(context)
            assertEquals(2, shadow.scheduledAlarms.size)
            assertEquals(saved, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all)
        }
    }

    @Test
    fun resyncDoesNotRestoreDisabledOrExpiredReminders() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        reportTimers(context)
        shadowOf(alarms).scheduledAlarms.toList().forEach { alarms.cancel(requireNotNull(it.operation)) }
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(AppPreferences.KEY_ZONE_NOTIFICATIONS, false).commit()
        val saved = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
        saved.edit().putLong("_battle_refresh.trigger", ShadowSystem.currentTimeMillis() - 1).commit()
        ZoneNotifier.resync(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        assertFalse(saved.contains("_safari_arrival.at"))
        assertFalse(saved.contains("_farm_reminder.at"))
    }

    @Test
    fun pushSwitchOffCancelsScheduledAlertsAndBlocksEveryNewOne() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        reportTimers(context)
        assertEquals(2, shadowOf(alarms).scheduledAlarms.size)

        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, false).commit()
        ZoneNotifier.resync(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())

        // Neither a fresh report, nor a reminder firing late, nor the test
        // button can produce anything while push alerts are off.
        reportTimers(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        ZoneNotifier.notify(context, "_safari_arrival")
        ZoneNotifier.notify(context, "_battle_refresh")
        assertFalse(ZoneNotifier.sendTest(context))
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test
    fun farmAndBattlesStayIndependentAndObsoleteSafariReportsAreIgnored() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        val at = ShadowSystem.currentTimeMillis() + 600_000L
        reportTimers(context, at)
        val saved = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all.toMap()
        reportTimers(context, at)
        assertEquals(2, alarms.scheduledAlarms.size)
        assertEquals(saved, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all)

        listOf("safari", "bramble", "mistmere", "hollowshade", "emberpeak").forEach {
            ZoneNotifier.notify(context, it)
        }
        assertTrue(notifications.allNotifications.isEmpty())
        alarms.scheduledAlarms.forEach {
            ZoneAlarmReceiver().onReceive(context, shadowOf(requireNotNull(it.operation)).savedIntent)
        }
        assertEquals(2, notifications.allNotifications.size)
        assertEquals(context.getString(R.string.farm_reminder_title),
            notifications.getNotification("_farm_reminder".hashCode()).extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(context.getString(R.string.battle_notification_title),
            notifications.getNotification("_battle_refresh".hashCode()).extras.getCharSequence(Notification.EXTRA_TITLE))

        val nextAt = ShadowSystem.currentTimeMillis() + 1_200_000L
        ZoneNotifier.onArrivalsReported(context,
            """{"zones":{"bramble":{"at":$nextAt,"remaining":1200000}}}""", true)
        assertEquals(2, alarms.scheduledAlarms.size)
        assertEquals(0L, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
            .getLong("_safari_arrival.at", 0L))
    }

    @Test
    fun resyncCancelsObsoleteAreaAlarmsRatherThanUsingOldNaturalCallTimes() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val prefs = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
        val now = ShadowSystem.currentTimeMillis()
        val triggers = mapOf("safari" to now + 600_000L, "bramble" to now + 300_000L,
            "mistmere" to now - 1L)
        val legacyOperations = triggers.map { (id, trigger) ->
            val intent = Intent(context, ZoneAlarmReceiver::class.java)
                .setAction("com.yak.browser.action.ZONE_ARRIVAL")
                .setData(Uri.parse("yakbrowser://zone/$id")).putExtra("zone", id)
            val operation = PendingIntent.getBroadcast(context, id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, operation)
            prefs.edit().putLong("$id.at", trigger + 500L).putLong("$id.trigger", trigger)
                .putBoolean("$id.exact", false).commit()
            operation
        }

        ZoneNotifier.resync(context)
        ZoneNotifier.resync(context)
        assertTrue(shadowOf(alarms).scheduledAlarms.isEmpty())
        assertTrue(legacyOperations.all { shadowOf(it).isCanceled })
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun obsoleteNaturalCallTimersCannotScheduleStockAlerts() {
        val context = RuntimeEnvironment.getApplication()
        val now = ShadowSystem.currentTimeMillis()
        ZoneNotifier.onArrivalsReported(context, """
            {"zones":{"safari":{"at":${now + 600_000},"remaining":600000},
                "bramble":{"at":${now + 300_000},"remaining":300000},
                "mistmere":{"at":${now - 1},"remaining":-1},
                "hollowshade":{"at":${now + 100},"remaining":604800001}}}
        """.trimIndent(), true)
        assertTrue(shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.isEmpty())
    }

    @Test
    @Config(sdk = [24, 33], qualifiers = "en")
    fun savedLanguageAppliesToAllRemindersAndTestAlertsWithoutAnActivity() {
        val context = RuntimeEnvironment.getApplication()
        val activityController = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        try {
            val activity = activityController.get()
            activity.findViewById<TabLayout>(R.id.settingsTabs).getTabAt(2)!!.select()
            val fragment = activity.supportFragmentManager.findFragmentById(R.id.settingsContainer)
                as SettingsActivity.SettingsFragment
            assertTrue(fragment.findPreference<ListPreference>("app_language")!!.callChangeListener("es"))
            if (Build.VERSION.SDK_INT >= 33) {
                // Simulate the OS resource update missing from Robolectric's LocaleManager shadow.
                RuntimeEnvironment.setQualifiers("+es")
            }
            activityController.recreate()
            shadowOf(Looper.getMainLooper()).idle()
        } finally {
            activityController.pause().stop().destroy()
        }
        if (Build.VERSION.SDK_INT < 33) {
            // Simulate process restart: background delivery must read persisted locales.
            ReflectionHelpers.callStaticMethod<Void>(AppCompatDelegate::class.java,
                "resetStaticRequestedAndStoredLocales")
        }
        try {
            reportTimers(context)
            shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.forEach {
                ZoneAlarmReceiver().onReceive(context, shadowOf(requireNotNull(it.operation)).savedIntent)
            }
            assertTrue(ZoneNotifier.sendTest(context))
            val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
            assertEquals(3, notifications.allNotifications.size)
            val expected = mapOf("_farm_reminder" to "Revisa tu granja", "_battle_refresh" to "¡Nuevos desafíos de combate!",
                "test" to "Prueba de YakBrowser")
            for ((id, title) in expected) {
                assertEquals(title, notifications.getNotification(id.hashCode())
                    .extras.getCharSequence(Notification.EXTRA_TITLE))
            }
            if (Build.VERSION.SDK_INT >= 26) {
                val manager = context.getSystemService(NotificationManager::class.java)
                assertEquals("Llegadas de Yakkamon", manager.getNotificationChannel("zone_arrivals").name)
                assertEquals("Desafíos de combate", manager.getNotificationChannel("battle_challenges").name)
            }
        } finally {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            RuntimeEnvironment.setQualifiers("+en")
        }
    }

    @Test
    @Config(shadows = [RevokedNotificationPermissionShadow::class])
    fun testNotificationReportsFailureIfPermissionIsRevokedDuringPosting() {
        assertFalse(ZoneNotifier.sendTest(RuntimeEnvironment.getApplication()))
        assertTrue(ShadowLog.getLogsForTag("ZoneNotifier").any {
            it.msg.contains("Notification permission changed")
        })
    }

    @Implements(NotificationManager::class)
    class RevokedNotificationPermissionShadow : ShadowNotificationManager() {
        @Implementation
        override fun notify(tag: String?, id: Int, notification: Notification) {
            throw SecurityException("Test permission revocation")
        }
    }
}
