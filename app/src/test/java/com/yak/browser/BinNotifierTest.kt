package com.yak.browser

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.preference.PreferenceManager
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystem
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], instrumentedPackages = ["com.yak.browser"])
class BinNotifierTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val player = "a".repeat(64)
    private val other = "b".repeat(64)
    private val wood = "bin:wood"

    @Before
    fun prepare() {
        android.os.SystemClock.setCurrentTimeMillis(1_797_000_000_000L)
        PreferenceManager.getDefaultSharedPreferences(context).edit().clear()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        context.getSharedPreferences("bin_predictions", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("bin_prediction_meta", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("zone_alarms", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
    }

    private fun report(amount: Int, capacity: Int = 100, account: String = player, second: Boolean = false) {
        val now = ShadowSystem.currentTimeMillis()
        val berry = if (second) ", {\"id\":\"bin:berry\",\"kind\":\"berry\",\"amount\":0,\"capacity\":50}" else ""
        ZoneNotifier.onArrivalsReported(context, """
            {"bins":{"player":"$account","observedAt":$now,"items":[
              {"id":"bin:wood","kind":"wood","amount":$amount,"capacity":$capacity}$berry
            ]}}
        """.trimIndent())
    }

    private fun enable(id: String = wood, target: String = "") {
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(BinNotifier.enabledKey(context, id), true)
            .putString(BinNotifier.targetKey(context, id), target).commit()
        BinNotifier.settingsChanged(context, id)
    }

    private fun advance(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))
    private fun alarmAt(id: String = wood): Long? = ZoneNotifier.scheduledAt(context, BinNotifier.PREFIX + id)

    @Test
    fun discoveredBinsDefaultOffAndUseActualPerBinCapacities() {
        report(4, capacity = 1600, second = true)
        assertEquals(listOf("bin:berry", wood), BinNotifier.bins(context).map { it.id })
        assertEquals(1600, BinNotifier.bins(context).single { it.id == wood }.capacity)
        assertFalse(BinNotifier.isEnabled(context, wood))
        assertNull(alarmAt())
    }

    @Test
    fun estimatedCustomTargetUsesObservedProductionAndRecalculatesAfterCollection() {
        report(0)
        enable(target = "100")
        advance(30_000); report(10)
        assertNull(alarmAt())
        advance(30_000); report(20)
        val expected = ShadowSystem.currentTimeMillis() + 240_000L
        assertEquals(expected, alarmAt())
        ZoneNotifier.resync(context)
        assertEquals(expected, alarmAt())
        advance(15_000); report(3)
        assertNull(alarmAt())
        advance(30_000); report(8)
        advance(30_000); report(13)
        assertNotNull(alarmAt())
    }

    @Test
    fun alertsUseBinNameAndTargetAndAreOnlyDeliveredOncePerCycle() {
        report(95)
        enable(target = "90")
        advance(2)
        ZoneNotifier.notify(context, BinNotifier.PREFIX + wood)
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val first = manager.getNotification((BinNotifier.PREFIX + wood).hashCode())
        assertEquals("Wood bin", first.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Estimated: 90 reached", first.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(alarmAt())
        ZoneNotifier.resync(context)
        assertNull(alarmAt())

        advance(15_000); report(0)
        advance(30_000); report(10)
        advance(30_000); report(20)
        val fireAt = requireNotNull(alarmAt())
        advance(fireAt - ShadowSystem.currentTimeMillis() + 1)
        ZoneNotifier.notify(context, BinNotifier.PREFIX + wood)
        val estimated = manager.getNotification((BinNotifier.PREFIX + wood).hashCode())
        assertEquals("Wood bin", estimated.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Estimated: 90 reached",
            estimated.extras.getCharSequence(Notification.EXTRA_TEXT))
        assertNull(alarmAt())
    }

    @Test
    fun fullBinUsesItsOwnCapacityInNotification() {
        report(1600, capacity = 1600)
        enable()
        advance(2)
        ZoneNotifier.notify(context, BinNotifier.PREFIX + wood)
        val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
            .getNotification((BinNotifier.PREFIX + wood).hashCode())
        assertEquals("Wood bin", notification.extras.getCharSequence(Notification.EXTRA_TITLE))
        assertEquals("Estimated: 1,600 reached", notification.extras.getCharSequence(Notification.EXTRA_TEXT))
    }

    @Test
    fun staleTargetsDisabledBinsAndInvalidDataDoNotScheduleOrDestroyGoodState() {
        report(0, second = true)
        enable(target = "101")
        advance(30_000); report(10, second = true)
        advance(30_000); report(20, second = true)
        assertNull(alarmAt())
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putString(BinNotifier.targetKey(context, wood), "50").commit()
        BinNotifier.settingsChanged(context, wood)
        assertNotNull(alarmAt())
        val now = ShadowSystem.currentTimeMillis()
        ZoneNotifier.onArrivalsReported(context, """
            {"bins":{"player":"$player","observedAt":${now + 1},"items":[
              {"id":"bin:wood","kind":"wood","amount":1.5,"capacity":100}]}}
        """.trimIndent())
        assertEquals(2, BinNotifier.bins(context).size)
        PreferenceManager.getDefaultSharedPreferences(context).edit()
            .putBoolean(BinNotifier.enabledKey(context, wood), false).commit()
        BinNotifier.settingsChanged(context, wood)
        assertNull(alarmAt())
    }

    @Test
    fun accountSwitchCancelsOldAlertsAndKeepsSettingsPerPlayer() {
        report(20)
        enable(target = "20")
        assertNotNull(alarmAt())
        advance(1); report(0, account = other)
        assertNull(alarmAt())
        assertFalse(BinNotifier.isEnabled(context, wood))
        assertNull(BinNotifier.customTarget(context, wood))
        advance(1); report(0, account = player)
        assertTrue(BinNotifier.isEnabled(context, wood))
        assertEquals(20, BinNotifier.customTarget(context, wood))
    }

    @Test
    fun enablingOneBinDoesNotEnableTheOtherAndQuietBinsAreNotEstimated() {
        report(4, second = true)
        enable("bin:berry", "25")
        advance(30_000); report(8, second = true)
        advance(30_000); report(12, second = true)
        assertNull(alarmAt(wood))
        assertNull(alarmAt("bin:berry"))
        assertFalse(BinNotifier.isEnabled(context, wood))
        assertTrue(BinNotifier.isEnabled(context, "bin:berry"))
    }

    @Test
    fun aLongGapDoesNotRepeatAnAlertUntilTheBinIsEmptied() {
        report(100); enable()
        advance(2); ZoneNotifier.notify(context, BinNotifier.PREFIX + wood)
        assertNull(alarmAt())
        advance(31 * 60_000L); report(100)
        assertNull(alarmAt())
        advance(1); report(0)
        advance(30_000); report(10)
        advance(30_000); report(20)
        assertNotNull(alarmAt())
    }

    @Test
    fun rebootResyncKeepsBinAlarmWithoutDeletingItAsLegacy() {
        report(0); enable(target = "100")
        advance(30_000); report(10)
        advance(30_000); report(20)
        val expected = requireNotNull(alarmAt())
        val alarms = context.getSystemService(AlarmManager::class.java)
        shadowOf(alarms).scheduledAlarms.toList().forEach { alarms.cancel(requireNotNull(it.operation)) }
        ZoneAlarmReceiver().onReceive(context, Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(expected, alarmAt())
        assertEquals(1, shadowOf(alarms).scheduledAlarms.size)
    }
}
