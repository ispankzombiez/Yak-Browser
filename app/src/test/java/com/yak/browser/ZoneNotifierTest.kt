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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ZoneNotifierTest {
    @Before
    fun prepare() {
        val context = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear()
            .putBoolean(AppPreferences.KEY_ZONE_NOTIFICATIONS, true)
            .putBoolean(AppPreferences.KEY_BATTLE_NOTIFICATIONS, true)
            // Push alerts ship OFF; the tests below exercise the machinery by
            // turning the master switch on first.
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).edit().clear().commit()
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
    }

    private fun reportTimers(context: Context, at: Long = System.currentTimeMillis() + 600_000L) {
        ZoneNotifier.onArrivalsReported(context, """
            {"zones":{
                "safari":{"at":$at,"remaining":600000},
                "bramble":{"at":$at,"remaining":600000},
                "mistmere":{"at":$at,"remaining":600000},
                "hollowshade":{"at":$at,"remaining":600000},
                "emberpeak":{"at":$at,"remaining":600000}},
             "farm":{"at":$at,"remaining":600000},
             "battle":{"at":$at,"remaining":600000}}
        """.trimIndent(), true)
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
            assertEquals(3, shadow.scheduledAlarms.size)
            shadow.scheduledAlarms.toList().forEach { alarms.cancel(requireNotNull(it.operation)) }
            assertTrue(shadow.scheduledAlarms.isEmpty())
            ZoneNotifier.resync(context)
            assertEquals(3, shadow.scheduledAlarms.size)
            for (alarm in shadow.scheduledAlarms) {
                val operation = requireNotNull(alarm.operation)
                val id = ZoneNotifier.zoneIdOf(shadowOf(operation).savedIntent)!!
                assertEquals(saved["$id.trigger"], alarm.triggerAtTime)
            }
            ZoneNotifier.resync(context)
            assertEquals(3, shadow.scheduledAlarms.size)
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
        saved.edit().putLong("_battle_refresh.trigger", System.currentTimeMillis() - 1).commit()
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
        assertEquals(3, shadowOf(alarms).scheduledAlarms.size)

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
    fun allSafariAreasShareOneAlarmAndNotificationWhileFarmAndBattlesStayIndependent() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))
        val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
        val at = System.currentTimeMillis() + 600_000L
        reportTimers(context, at)
        val saved = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all.toMap()
        reportTimers(context, at)
        assertEquals(3, alarms.scheduledAlarms.size)
        assertEquals(saved, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).all)

        listOf("safari", "bramble", "mistmere", "hollowshade", "emberpeak").forEach {
            ZoneNotifier.notify(context, it)
        }
        assertTrue(notifications.allNotifications.isEmpty())
        alarms.scheduledAlarms.forEach {
            ZoneAlarmReceiver().onReceive(context, shadowOf(requireNotNull(it.operation)).savedIntent)
        }
        assertEquals(3, notifications.allNotifications.size)
        val safari = requireNotNull(notifications.getNotification("_safari_arrival".hashCode()))
        assertEquals("New Yakkamon Have Appeared", safari.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Check Safari for new Yakkamon.", safari.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertEquals(context.getString(R.string.farm_reminder_title),
            notifications.getNotification("_farm_reminder".hashCode()).extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals(context.getString(R.string.battle_notification_title),
            notifications.getNotification("_battle_refresh".hashCode()).extras.getCharSequence(Notification.EXTRA_TITLE))

        val nextAt = System.currentTimeMillis() + 1_200_000L
        ZoneNotifier.onArrivalsReported(context,
            """{"zones":{"bramble":{"at":$nextAt,"remaining":1200000}}}""", true)
        assertEquals(3, alarms.scheduledAlarms.size)
        assertEquals(nextAt, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
            .getLong("_safari_arrival.at", 0L))
    }

    @Test
    fun resyncConsolidatesLegacyAreaAlarmsAtTheEarliestSavedFutureTime() {
        val context = RuntimeEnvironment.getApplication()
        val alarms = context.getSystemService(AlarmManager::class.java)
        val prefs = context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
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
        val alarm = shadowOf(alarms).scheduledAlarms.single()
        assertEquals(now + 300_000L, alarm.triggerAtTime)
        assertEquals("_safari_arrival", ZoneNotifier.zoneIdOf(
            shadowOf(requireNotNull(alarm.operation)).savedIntent))
        assertEquals(now + 300_500L, prefs.getLong("_safari_arrival.at", 0L))
        assertTrue(legacyOperations.all { shadowOf(it).isCanceled })
        assertEquals(setOf("_safari_arrival.at"), prefs.all.keys.filter { it.endsWith(".at") }.toSet())
    }

    @Test
    fun safariUsesTheEarliestValidTimerIfAreasDiffer() {
        val context = RuntimeEnvironment.getApplication()
        val now = System.currentTimeMillis()
        ZoneNotifier.onArrivalsReported(context, """
            {"zones":{"safari":{"at":${now + 600_000},"remaining":600000},
                "bramble":{"at":${now + 300_000},"remaining":300000},
                "mistmere":{"at":${now - 1},"remaining":-1},
                "hollowshade":{"at":${now + 100},"remaining":604800001}}}
        """.trimIndent(), true)
        val alarm = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.single()
        assertTrue(alarm.triggerAtTime in (now + 300_000L)..(System.currentTimeMillis() + 300_000L))
        assertEquals(now + 300_000L, context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE)
            .getLong("_safari_arrival.at", 0L))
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
            assertEquals(4, notifications.allNotifications.size)
            val expected = mapOf("_safari_arrival" to "Han aparecido nuevos Yakkamon",
                "_farm_reminder" to "Revisa tu granja", "_battle_refresh" to "¡Nuevos desafíos de combate!",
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
