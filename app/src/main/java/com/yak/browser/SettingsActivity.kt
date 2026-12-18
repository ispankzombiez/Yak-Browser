package com.yak.browser

import android.Manifest
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.os.LocaleListCompat
import androidx.fragment.app.DialogFragment
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.ListPreference
import androidx.preference.EditTextPreference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.google.android.material.tabs.TabLayout

/**
 * In-app settings page, opened from the gear overlay on the game screen.
 *
 * The app follows dark styling to match the fullscreen black game view, and
 * pads itself with system-bar insets so it works with edge-to-edge enforcement.
 */
class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The legacy "Settings access" toggle had the opposite meaning; convert
        // it before any preference screen below reads its key. This activity
        // can be the first one ever opened (long-press "Settings" shortcut),
        // so the game screen cannot be relied on to have run first.
        AppPreferences.migrateSettingsAccess(this)
        AppPreferences.migrateZoneNotifications(this)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_settings)

        val tabs = findViewById<TabLayout>(R.id.settingsTabs)
        tabs.addTab(tabs.newTab().setText(R.string.settings_main_tab))
        tabs.addTab(tabs.newTab().setText(R.string.settings_notifications_tab))
        tabs.addTab(tabs.newTab().setText(R.string.settings_languages_tab))
        tabs.addTab(tabs.newTab().setText(R.string.about_title))
        tabs.getTabAt(savedInstanceState?.getInt(SELECTED_TAB) ?: 0)?.select()
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) {
                showTab(when (tab.position) {
                    1 -> NOTIFICATIONS_TAB
                    2 -> LANGUAGES_TAB
                    3 -> ABOUT_TAB
                    else -> MAIN_TAB
                })
            }
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })
        if (savedInstanceState == null) showTab(MAIN_TAB)

        val container = findViewById<View>(R.id.settingsRoot)
        ViewCompat.setOnApplyWindowInsetsListener(container) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    private fun showTab(tab: String) {
        val current = supportFragmentManager.findFragmentById(R.id.settingsContainer)
        if (current?.arguments?.getString(TAB_ARGUMENT) == tab) return
        supportFragmentManager.beginTransaction()
            .replace(R.id.settingsContainer, SettingsFragment().apply {
                arguments = Bundle().apply { putString(TAB_ARGUMENT, tab) }
            })
            .commitNow()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(SELECTED_TAB, findViewById<TabLayout>(R.id.settingsTabs).selectedTabPosition)
        super.onSaveInstanceState(outState)
    }

    companion object {
        private const val MAIN_TAB = "main"
        private const val NOTIFICATIONS_TAB = "notifications"
        private const val LANGUAGES_TAB = "languages"
        private const val ABOUT_TAB = "about"
        private const val TAB_ARGUMENT = "settings_tab"
        private const val SELECTED_TAB = "selected_tab"
    }

    class OrientationWarningDialog : DialogFragment() {
        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.orientation_warning_title)
                .setMessage(R.string.orientation_warning_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.orientation_warning_continue) { _, _ ->
                    PreferenceManager.getDefaultSharedPreferences(requireContext()).edit()
                        .putBoolean(AppPreferences.KEY_ORIENTATION_LOCK, true).apply()
                }
                .create()
    }

    class SettingsFragment : PreferenceFragmentCompat(), SharedPreferences.OnSharedPreferenceChangeListener {

        private var testAfterPermission = false

        private val permissionLauncher =
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                if (!granted) showBlockedMessage()
                else if (testAfterPermission) sendTestNotification()
                testAfterPermission = false
                ZoneWidgetProvider.updateAll(requireContext().applicationContext)
                updateNotificationSettings()
            }

        private fun enableNotifications(forTest: Boolean = false) {
            testAfterPermission = forTest
            val context = requireContext()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !ZoneNotifier.hasNotificationPermission(context) &&
                (!AppPreferences.wasNotificationPermissionAsked(context) ||
                    shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
            ) {
                AppPreferences.setNotificationPermissionAsked(context)
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                } else {
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                }
                try {
                    startActivity(intent)
                } catch (e: ActivityNotFoundException) {
                    Log.w("YakBrowser", "Could not open notification settings.", e)
                    Toast.makeText(context, R.string.notification_settings_unavailable, Toast.LENGTH_LONG).show()
                }
            }
        }

        private fun requestExactAlarmPermission() {
            val context = requireContext()
            val intent = Intent(
                Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                Uri.parse("package:${context.packageName}")
            )
            try {
                startActivity(intent)
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(context, R.string.exact_alarm_unavailable, Toast.LENGTH_LONG).show()
            }
        }

        override fun onResume() {
            super.onResume()
            findPreference<ListPreference>(KEY_LANGUAGE)?.value =
                AppCompatDelegate.getApplicationLocales().toLanguageTags()
            PreferenceManager.getDefaultSharedPreferences(requireContext())
                .registerOnSharedPreferenceChangeListener(this)
            rebuildBinPreferences()
            updateNotificationSettings()
            if (testAfterPermission && ZoneNotifier.areNotificationsAllowed(requireContext())) {
                testAfterPermission = false
                sendTestNotification()
            }
            // Back from the permission screen: if it wasn't granted, show the
            // toggle off so it never claims exact timing it can't deliver.
            val exact = findPreference<SwitchPreferenceCompat>(KEY_EXACT_ALARMS)
            if (exact?.isChecked == true && !ZoneNotifier.canUseExactAlarms(requireContext())) {
                exact.isChecked = false
            }
            ZoneNotifier.resync(requireContext().applicationContext)
        }

        override fun onPause() {
            PreferenceManager.getDefaultSharedPreferences(requireContext())
                .unregisterOnSharedPreferenceChangeListener(this)
            super.onPause()
        }

        override fun onSharedPreferenceChanged(preferences: SharedPreferences, key: String?) {
            if (key == AppPreferences.KEY_ORIENTATION_LOCK) {
                findPreference<SwitchPreferenceCompat>(key)?.isChecked =
                    AppPreferences.isOrientationLockEnabled(requireContext())
            }
            if (key == AppPreferences.KEY_CLOCK_TOP_LEFT) {
                findPreference<Preference>(AppPreferences.KEY_CLOCK_SIDE)?.isVisible =
                    AppPreferences.isClockTopLeft(requireContext())
            }
            if (key in listOf(
                    AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED,
                    AppPreferences.KEY_ZONE_ALERT_MODE,
                    AppPreferences.KEY_ZONE_ALERT_COUNT,
                    AppPreferences.KEY_ZONE_ALERT_OFFSET,
                    AppPreferences.KEY_ZONE_ALERT_OFFSET_UNIT
                )) {
                StockNotifier.settingsChanged(requireContext().applicationContext)
                updateNotificationSettings()
            }
            if (key == AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED ||
                key == KEY_EXACT_ALARMS) {
                updateNotificationSettings()
                ZoneNotifier.resync(requireContext().applicationContext)
            }
            if (key == AppPreferences.KEY_ZONE_STATUS_NOTIFICATION) {
                ZoneWidgetProvider.updateAll(requireContext().applicationContext)
                updateNotificationSettings()
            }
            if (key != null && (key.startsWith(BinNotifier.ENABLED_PREFIX) ||
                    key.startsWith(BinNotifier.TARGET_PREFIX))) {
                val id = BinNotifier.idFromKey(key)
                BinNotifier.settingsChanged(requireContext().applicationContext, id)
                updateNotificationSettings()
            }
        }

        /** One switch and an optional custom threshold for each discovered bin. */
        private fun rebuildBinPreferences() {
            val category = findPreference<PreferenceCategory>(KEY_BIN_ALERTS) ?: return
            val context = requireContext()
            category.removeAll()
            val bins = BinNotifier.bins(context)
            if (bins.isEmpty()) {
                category.addPreference(Preference(context).apply {
                    isSelectable = false
                    summary = getString(R.string.bin_alerts_empty)
                })
                return
            }
            category.addPreference(Preference(context).apply {
                isSelectable = false
                summary = getString(R.string.bin_alerts_notice)
            })
            for (bin in bins) {
                category.addPreference(SwitchPreferenceCompat(context).apply {
                    key = BinNotifier.enabledKey(context, bin.id)
                    title = BinNotifier.name(context, bin.kind)
                    setDefaultValue(false)
                })
                category.addPreference(EditTextPreference(context).apply {
                    key = BinNotifier.targetKey(context, bin.id)
                    title = getString(R.string.bin_target_title, BinNotifier.name(context, bin.kind))
                    setDefaultValue("")
                    setOnBindEditTextListener { field ->
                        field.inputType = InputType.TYPE_CLASS_NUMBER
                        field.hint = getString(R.string.bin_target_full_hint, bin.capacity)
                    }
                    summaryProvider = Preference.SummaryProvider<EditTextPreference> { preference ->
                        val value = preference.text?.trim().orEmpty()
                        if (value.isEmpty()) getString(R.string.bin_target_full_summary, bin.capacity)
                        else if (value.toIntOrNull()?.let { it in 1..bin.capacity } != true) getString(R.string.bin_target_invalid, bin.capacity)
                        else getString(R.string.bin_target_custom_summary, value, bin.capacity)
                    }
                    onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
                        val value = (newValue as? String)?.trim().orEmpty()
                        if (value.isNotEmpty() && value.toIntOrNull()?.let { it in 1..bin.capacity } != true) {
                            Toast.makeText(context, getString(R.string.bin_target_invalid, bin.capacity), Toast.LENGTH_LONG).show()
                            false
                        } else true
                    }
                })
            }
        }

        private fun updateNotificationSettings() {
            findPreference<NotificationPermissionPreference>(KEY_NOTIFICATION_PERMISSION)?.refresh()
            findPreference<SwitchPreferenceCompat>(AppPreferences.KEY_ZONE_STATUS_NOTIFICATION)?.summary =
                if (AppPreferences.isZoneStatusNotificationEnabled(requireContext()) &&
                    !ZoneStatusNotification.canPost(requireContext())) {
                    getString(R.string.zone_status_blocked)
                } else null
            val push = AppPreferences.isPushNotificationsEnabled(requireContext())
            findPreference<PreferenceCategory>(KEY_BIN_ALERTS)?.let { category ->
                for (i in 0 until category.preferenceCount) {
                    val preference = category.getPreference(i)
                    val key = preference.key ?: continue
                    when {
                        key.startsWith(BinNotifier.ENABLED_PREFIX) -> preference.isEnabled = push
                        key.startsWith(BinNotifier.TARGET_PREFIX) -> {
                            val id = BinNotifier.idFromKey(key)
                            preference.isEnabled = push && BinNotifier.isEnabled(requireContext(), id)
                        }
                    }
                }
            }
            findPreference<Preference>(KEY_TEST_NOTIFICATION)?.isEnabled = push
            findPreference<Preference>(KEY_EXACT_ALARMS)?.isEnabled = push
            val full = AppPreferences.zoneAlertMode(requireContext()) == AppPreferences.ZONE_MODE_FULL
            findPreference<Preference>(AppPreferences.KEY_ZONE_ALERT_MODE)?.isEnabled = push
            findPreference<Preference>(AppPreferences.KEY_ZONE_ALERT_OFFSET)?.isVisible = full
            findPreference<Preference>(AppPreferences.KEY_ZONE_ALERT_OFFSET_UNIT)?.isVisible = full
            findPreference<Preference>(AppPreferences.KEY_ZONE_ALERT_COUNT)?.isVisible = !full
            for (key in listOf(AppPreferences.KEY_ZONE_ALERT_OFFSET,
                AppPreferences.KEY_ZONE_ALERT_OFFSET_UNIT, AppPreferences.KEY_ZONE_ALERT_COUNT)) {
                findPreference<Preference>(key)?.isEnabled = push
            }
        }

        override fun onSaveInstanceState(outState: Bundle) {
            outState.putBoolean("test_after_permission", testAfterPermission)
            super.onSaveInstanceState(outState)
        }

        private fun sendTestNotification() {
            val context = requireContext()
            if (ZoneNotifier.sendTest(context)) {
                Toast.makeText(context, R.string.test_notification_sent, Toast.LENGTH_SHORT).show()
            } else {
                showBlockedMessage()
            }
        }

        private fun showBlockedMessage() {
            Toast.makeText(requireContext(), R.string.test_notification_blocked, Toast.LENGTH_LONG).show()
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            testAfterPermission = savedInstanceState?.getBoolean("test_after_permission") ?: false
            setPreferencesFromResource(
                when (arguments?.getString(TAB_ARGUMENT)) {
                    NOTIFICATIONS_TAB -> R.xml.notification_preferences
                    LANGUAGES_TAB -> R.xml.language_preferences
                    ABOUT_TAB -> R.xml.about_preferences
                    else -> R.xml.root_preferences
                }, rootKey
            )

            // "Clock side" (Left/Right) only exists while "Move clock" is on;
            // the change listener below keeps it in sync live.
            findPreference<Preference>(AppPreferences.KEY_CLOCK_SIDE)?.isVisible =
                AppPreferences.isClockTopLeft(requireContext())

            for (key in listOf(AppPreferences.KEY_ZONE_ALERT_COUNT, AppPreferences.KEY_ZONE_ALERT_OFFSET)) {
                findPreference<EditTextPreference>(key)?.apply {
                    setOnBindEditTextListener { it.inputType = InputType.TYPE_CLASS_NUMBER }
                    onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
                        val count = key == AppPreferences.KEY_ZONE_ALERT_COUNT
                        val min = if (count) 1 else 0
                        val max = if (count) 28 else (604800 / AppPreferences.zoneAlertOffsetUnit(requireContext())).toInt()
                        val value = (newValue as? String)?.toIntOrNull()
                        if (value == null || value !in min..max) {
                            Toast.makeText(requireContext(), getString(R.string.zone_alert_invalid, min, max),
                                Toast.LENGTH_LONG).show()
                            false
                        } else true
                    }
                }
            }
            findPreference<ListPreference>(AppPreferences.KEY_ZONE_ALERT_OFFSET_UNIT)?.onPreferenceChangeListener =
                Preference.OnPreferenceChangeListener { _, newValue ->
                    val seconds = (newValue as? String)?.toLongOrNull()
                    val amount = AppPreferences.zoneAlertOffsetMs(requireContext()) /
                        (1000 * AppPreferences.zoneAlertOffsetUnit(requireContext()))
                    if (seconds !in listOf(1L, 60L, 3600L) || amount * (seconds ?: 0) > 604800) {
                        Toast.makeText(requireContext(), R.string.zone_alert_unit_invalid, Toast.LENGTH_LONG).show()
                        false
                    } else true
                }

            findPreference<ListPreference>(KEY_LANGUAGE)?.apply {
                value = AppCompatDelegate.getApplicationLocales().toLanguageTags()
                onPreferenceChangeListener = Preference.OnPreferenceChangeListener { _, newValue ->
                    AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(newValue as String))
                    true
                }
            }

            findPreference<Preference>(AppPreferences.KEY_ORIENTATION_LOCK)?.onPreferenceChangeListener =
                Preference.OnPreferenceChangeListener { _, newValue ->
                    if (newValue == true) {
                        if (childFragmentManager.findFragmentByTag(ORIENTATION_WARNING) == null) {
                            OrientationWarningDialog().show(childFragmentManager, ORIENTATION_WARNING)
                        }
                        false
                    } else true
                }

            findPreference<Preference>(KEY_NOTIFICATION_PERMISSION)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    enableNotifications()
                    true
                }

            findPreference<Preference>("zone_status_layout")?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    startActivity(Intent(requireContext(), ZoneLayoutActivity::class.java)
                        .putExtra(ZoneLayoutActivity.EXTRA_NOTIFICATION, true))
                    true
                }

            for (key in listOf(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED,
                AppPreferences.KEY_ZONE_STATUS_NOTIFICATION)) {
                findPreference<Preference>(key)?.onPreferenceChangeListener =
                    Preference.OnPreferenceChangeListener { _, newValue ->
                        if (newValue == true && (!ZoneNotifier.areNotificationsAllowed(requireContext()) ||
                            (key == AppPreferences.KEY_ZONE_STATUS_NOTIFICATION &&
                                !ZoneStatusNotification.canPost(requireContext())))) {
                            enableNotifications()
                        }
                        true
                    }
            }

            // "Exact alarm timing": turning it on without the device-level
            // "Alarms & reminders" permission sends the user to that screen.
            findPreference<Preference>(KEY_EXACT_ALARMS)?.onPreferenceChangeListener =
                Preference.OnPreferenceChangeListener { _, newValue ->
                    if (newValue == true && !ZoneNotifier.canUseExactAlarms(requireContext())) {
                        requestExactAlarmPermission()
                    }
                    true
                }

            // "Send test notification": asks for the permission first if it
            // is missing (Android 13+), then posts a sample alert.
            findPreference<Preference>(KEY_TEST_NOTIFICATION)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    if (ZoneNotifier.areNotificationsAllowed(requireContext())) {
                        sendTestNotification()
                    } else {
                        enableNotifications(forTest = true)
                    }
                    true
                }

            // "Reload game": flag the browser screen and close settings; the
            // screen rebuilds on resume and — because the flag is consumed in
            // onCreate — always lands on the game site (/play), even when the
            // player had opened the sign-in page. The flag-based hand-off
            // works from every entry point (gear, App info row, long-press
            // shortcut).
            findPreference<Preference>(KEY_RELOAD)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    AppPreferences.requestReload(requireContext())
                    requireActivity().finish()
                    true
                }

            // Version, straight from the package (no BuildConfig needed).
            findPreference<Preference>(KEY_VERSION)?.summary = runCatching {
                requireContext().packageManager
                    .getPackageInfo(requireContext().packageName, 0).versionName
            }.getOrNull() ?: getString(R.string.version_unknown)

            findPreference<Preference>(KEY_PRIVACY)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    openUrl(PRIVACY_URL)
                    true
                }

            findPreference<Preference>(KEY_SUPPORT)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:$SUPPORT_EMAIL"))
                    try {
                        startActivity(mail)
                    } catch (e: ActivityNotFoundException) {
                        Toast.makeText(requireContext(), R.string.no_email_app, Toast.LENGTH_SHORT)
                            .show()
                    }
                    true
                }

            // Four external links. The three site links open in a Custom Tab
            // like the privacy row; the Play Store link is handed straight to
            // ACTION_VIEW so the Play Store app (or the browser) resolves it —
            // a Custom Tab cannot render a store listing.
            linkPreference(KEY_DISCORD, DISCORD_URL)
            linkPreference(KEY_DOCS, DOCS_URL)
            linkPreference(KEY_HELPER, HELPER_URL)
            findPreference<Preference>(KEY_PLAY_STORE)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    openStoreUrl(PLAY_STORE_URL)
                    true
                }

            updateNotificationSettings()
        }

        /** Wires [key] to open [url] in a Custom Tab, with a browser fallback. */
        private fun linkPreference(key: String, url: String) {
            findPreference<Preference>(key)?.onPreferenceClickListener =
                Preference.OnPreferenceClickListener {
                    openUrl(url)
                    true
                }
        }

        /**
         * Opens a Play Store listing outside the app: plain ACTION_VIEW so
         * the Play Store app handles it when installed, the browser
         * otherwise. Never a Custom Tab — they have no store UI.
         */
        private fun openStoreUrl(url: String) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            } catch (e: ActivityNotFoundException) {
                Toast.makeText(requireContext(), R.string.no_browser_found, Toast.LENGTH_SHORT)
                    .show()
            }
        }

        /** Opens a URL outside the game, in a Custom Tab (browser fallback). */
        private fun openUrl(url: String) {
            val uri = Uri.parse(url)
            val customTab = CustomTabsHelper.build(requireContext(), uri)
            try {
                startActivity(customTab)
            } catch (e: ActivityNotFoundException) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (e2: ActivityNotFoundException) {
                    Toast.makeText(requireContext(), R.string.no_browser_found, Toast.LENGTH_SHORT)
                        .show()
                }
            }
        }

        companion object {
            private const val KEY_LANGUAGE = "app_language"
            private const val KEY_EXACT_ALARMS = "exact_alarms"
            private const val KEY_TEST_NOTIFICATION = "test_notification"
            private const val KEY_NOTIFICATION_PERMISSION = "notification_permission"
            private const val KEY_BIN_ALERTS = "bin_alerts"
            private const val ORIENTATION_WARNING = "orientation_warning"
            private const val KEY_RELOAD = "reload_game"
            private const val KEY_VERSION = "about_version"
            private const val KEY_PRIVACY = "about_privacy"
            private const val KEY_SUPPORT = "about_support"
            private const val KEY_DISCORD = "about_discord"
            private const val KEY_DOCS = "about_docs"
            private const val KEY_HELPER = "about_helper"
            private const val KEY_PLAY_STORE = "about_play_store"
            private const val PRIVACY_URL = "https://ispankzombiez.github.io/Yak-Browser/privacy.html"
            private const val SUPPORT_EMAIL = "iSPANKapps@gmail.com"
            private const val DISCORD_URL = "https://discord.gg/yakkamon"
            private const val DOCS_URL = "https://docs.yakkamon.com/"
            private const val HELPER_URL = "https://ispankzombiez.github.io/Yak-Helper/"
            private const val PLAY_STORE_URL =
                "https://play.google.com/store/apps/details?id=com.sfl.browser"
        }
    }
}
