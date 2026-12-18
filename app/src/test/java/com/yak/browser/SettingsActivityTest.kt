package com.yak.browser

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Build
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Button
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.preference.ListPreference
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.tabs.TabLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class SettingsActivityTest {
    private lateinit var application: Application
    private var controller: ActivityController<SettingsActivity>? = null

    @Before
    fun prepare() {
        application = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(application).edit().clear().commit()
        application.getSharedPreferences("bin_predictions", Application.MODE_PRIVATE).edit().clear().commit()
        application.getSharedPreferences("bin_prediction_meta", Application.MODE_PRIVATE).edit().clear().commit()
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(application.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
    }

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    private fun openSettings(notifications: Boolean = false): SettingsActivity.SettingsFragment {
        val activityController = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        controller = activityController
        val activity = activityController.get()
        if (notifications) activity.findViewById<TabLayout>(R.id.settingsTabs).getTabAt(1)!!.select()
        shadowOf(Looper.getMainLooper()).idle()
        return activity.supportFragmentManager.findFragmentById(R.id.settingsContainer) as SettingsActivity.SettingsFragment
    }

    private fun permissionButton(fragment: SettingsActivity.SettingsFragment): Button {
        val preference = fragment.findPreference<NotificationPermissionPreference>("notification_permission")!!
        val inflater = LayoutInflater.from(fragment.requireContext())
        val row = inflater.inflate(preference.layoutResource, null)
        inflater.inflate(preference.widgetLayoutResource, row.findViewById<ViewGroup>(android.R.id.widget_frame))
        preference.onBindViewHolder(PreferenceViewHolder.createInstanceForTests(row))
        return row.findViewById(R.id.notificationPermissionButton)
    }

    @Test
    fun notificationMasterEnablesModeControlsAndValidatesCountAndOffsetUnits() {
        val fragment = openSettings(notifications = true)
        val prefs = PreferenceManager.getDefaultSharedPreferences(application)
        val master = fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED)!!
        val mode = fragment.findPreference<ListPreference>(AppPreferences.KEY_ZONE_ALERT_MODE)!!
        val count = fragment.findPreference<EditTextPreference>(AppPreferences.KEY_ZONE_ALERT_COUNT)!!
        val offset = fragment.findPreference<EditTextPreference>(AppPreferences.KEY_ZONE_ALERT_OFFSET)!!
        val unit = fragment.findPreference<ListPreference>(AppPreferences.KEY_ZONE_ALERT_OFFSET_UNIT)!!
        assertFalse(master.isChecked)
        assertNull(fragment.findPreference<Preference>("zone_notifications"))
        assertNull(fragment.findPreference<Preference>("battle_notifications"))
        assertFalse(mode.isEnabled)
        prefs.edit().putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(mode.isEnabled)
        assertTrue(offset.isVisible)
        assertFalse(count.isVisible)
        mode.value = AppPreferences.ZONE_MODE_COUNT
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(count.isVisible)
        assertFalse(offset.isVisible)
        for (invalid in listOf("", "0", "-1", "29", "1.5", "9999999999999")) {
            assertFalse(count.callChangeListener(invalid))
        }
        assertTrue(count.callChangeListener("28"))
        mode.value = AppPreferences.ZONE_MODE_FULL
        assertTrue(offset.callChangeListener("10080"))
        assertFalse(offset.callChangeListener("10081"))
        offset.text = "200"
        assertFalse(unit.callChangeListener("3600"))
        offset.text = "2"
        assertTrue(unit.callChangeListener("3600"))
        unit.value = "3600"
        assertEquals(7_200_000L, AppPreferences.zoneAlertOffsetMs(application))
    }

    @Test
    fun discoveredBinsHaveIndependentOptInAndOptionalBoundedTargets() {
        val now = System.currentTimeMillis()
        ZoneNotifier.onArrivalsReported(application, """
            {"bins":{"player":"${"a".repeat(64)}","observedAt":$now,"items":[
              {"id":"bin:wood","kind":"wood","amount":10,"capacity":1600},
              {"id":"bin:berry","kind":"berry","amount":4,"capacity":50}]}}
        """.trimIndent())
        val fragment = openSettings(notifications = true)
        val wood = fragment.findPreference<SwitchPreferenceCompat>(BinNotifier.enabledKey(application, "bin:wood"))!!
        val berry = fragment.findPreference<SwitchPreferenceCompat>(BinNotifier.enabledKey(application, "bin:berry"))!!
        val target = fragment.findPreference<EditTextPreference>(BinNotifier.targetKey(application, "bin:wood"))!!
        assertFalse(wood.isChecked)
        assertFalse(berry.isChecked)
        assertFalse(wood.isEnabled)
        assertFalse(target.isEnabled)
        PreferenceManager.getDefaultSharedPreferences(application).edit()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(wood.isEnabled)
        wood.isChecked = true
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(target.isEnabled)
        assertFalse(berry.isChecked)
        assertTrue(target.callChangeListener(""))
        assertTrue(target.callChangeListener("1"))
        assertTrue(target.callChangeListener("1600"))
        for (invalid in listOf("0", "-1", "1601", "1.5", "999999999999")) {
            assertFalse(target.callChangeListener(invalid))
        }
    }

    @Test
    fun clockSideChoiceShowsOnlyWhileMoveClockIsOn() {
        val fragment = openSettings()
        val prefs = PreferenceManager.getDefaultSharedPreferences(application)
        val clock = fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_CLOCK_TOP_LEFT)!!
        val side = fragment.findPreference<ListPreference>(AppPreferences.KEY_CLOCK_SIDE)!!
        assertFalse(clock.isChecked)
        assertFalse("side choice must hide while Move clock is off", side.isVisible)
        prefs.edit().putBoolean(AppPreferences.KEY_CLOCK_TOP_LEFT, true).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue("side choice must show once Move clock is on", side.isVisible)
        side.value = AppPreferences.CLOCK_SIDE_RIGHT
        assertEquals(AppPreferences.CLOCK_SIDE_RIGHT, AppPreferences.clockSide(application))
        prefs.edit().putBoolean(AppPreferences.KEY_CLOCK_TOP_LEFT, false).commit()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(side.isVisible)
    }

    @Test
    fun mergedAlertSwitchPreservesLegacyDisabledChoicesAndCanEnableWithoutHiddenGate() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(application)
        for (oldMaster in listOf(false, true)) for (oldArrival in listOf(false, true)) {
            controller?.pause()?.stop()?.destroy()
            controller = null
            prefs.edit().clear()
                .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, oldMaster)
                .putBoolean("zone_notifications", oldArrival)
                .putBoolean(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION, true).commit()
            val fragment = openSettings(notifications = true)
            val master = fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED)!!
            assertEquals(oldMaster && oldArrival, master.isChecked)
            assertEquals(master.isChecked, AppPreferences.isPushNotificationsEnabled(application))
            assertFalse(prefs.contains("zone_notifications"))
            assertNull(fragment.findPreference<Preference>("zone_notifications"))
            assertTrue(fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION)!!.isChecked)
            master.isChecked = true
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(AppPreferences.isPushNotificationsEnabled(application))
            assertTrue(fragment.findPreference<ListPreference>(AppPreferences.KEY_ZONE_ALERT_MODE)!!.isEnabled)
            AppPreferences.migrateZoneNotifications(application)
            assertTrue(AppPreferences.isPushNotificationsEnabled(application))
            master.isChecked = false
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(AppPreferences.isPushNotificationsEnabled(application))
            assertTrue(AppPreferences.isZoneStatusNotificationEnabled(application))
        }
    }

    @Test
    fun ongoingStatusToggleIsIndependentPersistsAndRemovesItsNotificationImmediately() {
        val fragment = openSettings(notifications = true)
        val status = fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION)!!
        val notifications = application.getSystemService(NotificationManager::class.java)
        assertFalse(status.isChecked)
        assertTrue(status.isEnabled)
        AppPreferences.setNotificationPermissionAsked(application)
        status.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(status.isChecked)
        assertTrue(status.summary.toString().contains("blocking"))
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            shadowOf(controller!!.get()).nextStartedActivity.action)
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
        controller!!.pause()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        controller!!.resume()
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, shadowOf(notifications).allNotifications.size)
        assertFalse(AppPreferences.isPushNotificationsEnabled(application))
        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = controller!!.get().supportFragmentManager.findFragmentById(R.id.settingsContainer)
            as SettingsActivity.SettingsFragment
        val restoredStatus = restored.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION)!!
        assertTrue(restoredStatus.isChecked)
        restoredStatus.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(AppPreferences.isZoneStatusNotificationEnabled(application))
        assertTrue(shadowOf(notifications).allNotifications.isEmpty())
    }

    @Test
    fun freshMainSettingsAreOffWithoutChangingExistingChoices() {
        val fragment = openSettings()
        val keys = listOf(
            AppPreferences.KEY_ORIENTATION_LOCK,
            AppPreferences.KEY_KEEP_SCREEN_ON, AppPreferences.KEY_CLOCK_TOP_LEFT,
            AppPreferences.KEY_KEEP_STATUS_BAR_VISIBLE, AppPreferences.KEY_KEEP_NAVIGATION_BAR_VISIBLE,
            AppPreferences.KEY_ENLARGE_BOTTOM_BAR, AppPreferences.KEY_TOP_BOTTOM_BATTLES
        )
        for (key in keys) assertFalse(fragment.findPreference<SwitchPreferenceCompat>(key)!!.isChecked)
        // "Settings access" is the one Main toggle that starts ON: the gear shows.
        assertTrue(fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_SETTINGS_GEAR_VISIBLE)!!.isChecked)
        assertNull(fragment.findPreference<Preference>("login"))
        assertTrue(AppPreferences.isSettingsGearVisible(application))
        assertFalse(AppPreferences.isOrientationLockEnabled(application))
        assertFalse(AppPreferences.isKeepScreenOn(application))
        PreferenceManager.getDefaultSharedPreferences(application).edit()
            .putBoolean(AppPreferences.KEY_ORIENTATION_LOCK, true)
            .putBoolean(AppPreferences.KEY_SETTINGS_GEAR_VISIBLE, false)
            .putBoolean(AppPreferences.KEY_KEEP_SCREEN_ON, true)
            .putBoolean(AppPreferences.KEY_KEEP_STATUS_BAR_VISIBLE, true)
            .putBoolean(AppPreferences.KEY_KEEP_NAVIGATION_BAR_VISIBLE, true).commit()
        controller!!.recreate()
        assertTrue(AppPreferences.isOrientationLockEnabled(application))
        assertFalse(AppPreferences.isSettingsGearVisible(application))
        assertTrue(AppPreferences.isKeepScreenOn(application))
        val restored = controller!!.get().supportFragmentManager.findFragmentById(R.id.settingsContainer) as SettingsActivity.SettingsFragment
        assertTrue(restored.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ORIENTATION_LOCK)!!.isChecked)
        assertFalse(restored.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_SETTINGS_GEAR_VISIBLE)!!.isChecked)
        assertTrue(restored.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_KEEP_SCREEN_ON)!!.isChecked)
        assertTrue(restored.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_KEEP_STATUS_BAR_VISIBLE)!!.isChecked)
        assertTrue(restored.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_KEEP_NAVIGATION_BAR_VISIBLE)!!.isChecked)
    }

    @Test
    fun legacySettingsAccessChoiceSurvivesTheToggleInversion() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(application)
        // The old toggle read ON = gear hidden, OFF = gear shown; the new one
        // means the opposite, so a stored choice must be carried over.
        prefs.edit().putBoolean(AppPreferences.KEY_SETTINGS_ACCESS, true).commit()
        assertFalse(AppPreferences.isSettingsGearVisible(application))
        prefs.edit().clear().putBoolean(AppPreferences.KEY_SETTINGS_ACCESS, false).commit()
        assertTrue(AppPreferences.isSettingsGearVisible(application))
        // Nothing stored at all = fresh install: the new default (visible) wins.
        prefs.edit().clear().commit()
        assertTrue(AppPreferences.isSettingsGearVisible(application))
    }

    @Test
    fun aboutIsItsOwnTabAndNoLongerSitsInsideMain() {
        val fragment = openSettings()
        assertNull(fragment.findPreference<Preference>("about_version"))
        val tabs = controller!!.get().findViewById<TabLayout>(R.id.settingsTabs)
        assertEquals(4, tabs.tabCount)
        tabs.getTabAt(3)!!.select()
        shadowOf(Looper.getMainLooper()).idle()
        val about = controller!!.get().supportFragmentManager.findFragmentById(R.id.settingsContainer)
            as SettingsActivity.SettingsFragment
        assertNotNull(about.findPreference<Preference>("about_version"))
        assertNotNull(about.findPreference<Preference>("about_privacy"))
        assertNotNull(about.findPreference<Preference>("about_support"))
        assertNotNull(about.findPreference<Preference>("about_discord"))
        assertNotNull(about.findPreference<Preference>("about_docs"))
        assertNotNull(about.findPreference<Preference>("about_helper"))
        assertNotNull(about.findPreference<Preference>("about_play_store"))
        assertNull(about.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_KEEP_SCREEN_ON))
    }

    @Test
    fun portraitModeNeedsConfirmationAndCancelKeepsItOff() {
        val fragment = openSettings()
        val orientation = fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ORIENTATION_LOCK)!!
        orientation.performClick()
        fragment.childFragmentManager.executePendingTransactions()
        val warning = fragment.childFragmentManager.findFragmentByTag("orientation_warning") as SettingsActivity.OrientationWarningDialog
        assertFalse(orientation.isChecked)
        (warning.dialog as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(AppPreferences.isOrientationLockEnabled(application))
        orientation.performClick()
        fragment.childFragmentManager.executePendingTransactions()
        val accepted = fragment.childFragmentManager.findFragmentByTag("orientation_warning") as SettingsActivity.OrientationWarningDialog
        (accepted.dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(orientation.isChecked)
        assertTrue(AppPreferences.isOrientationLockEnabled(application))
        orientation.performClick()
        assertFalse(AppPreferences.isOrientationLockEnabled(application))
    }

    @Test
    fun permissionButtonChangesFromEnableToDisabledGrantedAfterPermissionReturn() {
        val fragment = openSettings(notifications = true)
        val denied = permissionButton(fragment)
        assertTrue(denied.isEnabled)
        assertTrue(denied.isClickable)
        assertEquals("Enable", denied.text.toString())
        controller!!.pause()
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        controller!!.resume()
        val granted = permissionButton(fragment)
        assertFalse(granted.isEnabled)
        assertFalse(granted.isClickable)
        assertTrue(granted.alpha < denied.alpha)
        assertEquals("Granted", granted.text.toString())
        granted.performClick()
        assertNull(shadowOf(controller!!.get()).nextStartedActivity)
    }

    @Test
    fun systemBlockedNotificationsOfferEnableAndOpenAppNotificationSettings() {
        shadowOf(application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        shadowOf(application.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        val fragment = openSettings(notifications = true)
        val button = permissionButton(fragment)
        assertTrue(button.isEnabled)
        assertEquals("Enable", button.text.toString())
        button.performClick()
        val intent = shadowOf(controller!!.get()).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
        assertEquals(application.packageName, intent.getStringExtra(Settings.EXTRA_APP_PACKAGE))
    }

    @Test
    fun previouslyDeniedPermissionCanBeEnabledThroughSystemSettings() {
        AppPreferences.setNotificationPermissionAsked(application)
        val fragment = openSettings(notifications = true)
        permissionButton(fragment).performClick()
        val intent = shadowOf(controller!!.get()).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, intent.action)
    }

    @Test
    fun pendingPortraitWarningSurvivesActivityRecreationWithoutEnablingTheLock() {
        val fragment = openSettings()
        fragment.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ORIENTATION_LOCK)!!.performClick()
        fragment.childFragmentManager.executePendingTransactions()
        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val restored = controller!!.get().supportFragmentManager.findFragmentById(R.id.settingsContainer) as SettingsActivity.SettingsFragment
        assertTrue(restored.childFragmentManager.findFragmentByTag("orientation_warning") is SettingsActivity.OrientationWarningDialog)
        assertFalse(AppPreferences.isOrientationLockEnabled(application))
    }

    @Test
    @Config(sdk = [24, 33], qualifiers = "en")
    fun languageSelectionUpdatesSettingsAndSurvivesReopeningAndSystemDefault() {
        openSettings()
        val expected = mapOf("en" to "Settings", "es" to "Ajustes", "zh-Hans" to "设置",
            "ja" to "設定", "nl" to "Instellingen")
        try {
            for ((language, title) in expected) {
                var activity = controller!!.get()
                activity.findViewById<TabLayout>(R.id.settingsTabs).getTabAt(2)!!.select()
                val fragment = activity.supportFragmentManager.findFragmentById(R.id.settingsContainer)
                    as SettingsActivity.SettingsFragment
                assertTrue(fragment.findPreference<ListPreference>("app_language")!!.callChangeListener(language))
                if (Build.VERSION.SDK_INT >= 33) {
                    // LocaleManager's shadow records the choice but does not dispatch the OS resource update.
                    RuntimeEnvironment.setQualifiers("+${if (language == "zh-Hans") "b+zh+Hans" else language}")
                }
                controller!!.recreate()
                shadowOf(Looper.getMainLooper()).idle()
                activity = controller!!.get()
                assertEquals(language, AppCompatDelegate.getApplicationLocales().toLanguageTags())
                assertEquals(title, activity.getString(R.string.settings_title))
                assertEquals(2, activity.findViewById<TabLayout>(R.id.settingsTabs).selectedTabPosition)
                val restored = activity.supportFragmentManager.findFragmentById(R.id.settingsContainer)
                    as SettingsActivity.SettingsFragment
                assertEquals(language, restored.findPreference<ListPreference>("app_language")!!.value)
                activity.findViewById<TabLayout>(R.id.settingsTabs).getTabAt(0)!!.select()
                val main = activity.supportFragmentManager.findFragmentById(R.id.settingsContainer)
                    as SettingsActivity.SettingsFragment
                assertEquals(activity.getString(R.string.keep_screen_on_title),
                    main.findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_KEEP_SCREEN_ON)!!.title)
            }
            controller!!.get().findViewById<TabLayout>(R.id.settingsTabs).getTabAt(2)!!.select()
            val fragment = controller!!.get().supportFragmentManager.findFragmentById(R.id.settingsContainer)
                as SettingsActivity.SettingsFragment
            // Restore the device locale: Robolectric shares recreated Activity resources with Application.
            RuntimeEnvironment.setQualifiers("+en")
            assertTrue(fragment.findPreference<ListPreference>("app_language")!!.callChangeListener(""))
            controller!!.recreate()
            assertTrue(AppCompatDelegate.getApplicationLocales().isEmpty)
            assertEquals("Settings", controller!!.get().getString(R.string.settings_title))
            RuntimeEnvironment.setQualifiers("+nl")
            controller!!.recreate()
            assertEquals("Instellingen", controller!!.get().getString(R.string.settings_title))
        } finally {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
            RuntimeEnvironment.setQualifiers("+en")
        }
    }
}
