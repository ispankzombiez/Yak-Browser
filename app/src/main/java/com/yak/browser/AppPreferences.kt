package com.yak.browser

import android.content.Context
import androidx.preference.PreferenceManager

/** Central access to the app's persisted settings. */
object AppPreferences {

    /**
     * When true, the app ignores the device sensor and stays in the
     * orientation picked by [KEY_ORIENTATION_MODE]. When false (default) it
     * follows the device sensor and the page gets real orientation values.
     */
    const val KEY_ORIENTATION_LOCK = "orientation_lock"

    /**
     * Which way [KEY_ORIENTATION_LOCK] locks the screen:
     * [ORIENTATION_PORTRAIT] (default) locks upright and — because the game
     * only runs in landscape — keeps telling the site it is in landscape;
     * [ORIENTATION_LANDSCAPE] locks sideways, where the site already sees a
     * real landscape viewport, so no spoof is injected. Only meaningful
     * while the lock itself is on.
     */
    const val KEY_ORIENTATION_MODE = "orientation_lock_mode"

    const val ORIENTATION_PORTRAIT = "portrait"
    const val ORIENTATION_LANDSCAPE = "landscape"

    /**
     * When true (default), the floating settings gear shows on the game
     * screen; when false it is hidden and settings are reached through an
     * entry point on the device instead.
     *
     * The key replaced [KEY_SETTINGS_ACCESS] when the toggle's meaning was
     * inverted (it used to read ON = hidden, default OFF); see
     * [migrateSettingsAccess].
     */
    const val KEY_SETTINGS_GEAR_VISIBLE = "settings_gear_visible"

    /**
     * Legacy toggle (v1.0.12 and earlier): ON hid the floating gear.
     * Kept only so [migrateSettingsAccess] can carry the player's choice
     * over to [KEY_SETTINGS_GEAR_VISIBLE]; never read or written otherwise.
     */
    const val KEY_SETTINGS_ACCESS = "settings_access"

    /** Opt-in master switch for zone arrival/full notifications. */
    const val KEY_PUSH_NOTIFICATIONS_ENABLED = "push_notifications_enabled"
    const val KEY_ZONE_STATUS_NOTIFICATION = "zone_status_notification"
    const val KEY_ZONE_ALERT_MODE = "zone_alert_mode"
    const val KEY_ZONE_ALERT_COUNT = "zone_alert_count"
    const val KEY_ZONE_ALERT_OFFSET = "zone_alert_offset"
    const val KEY_ZONE_ALERT_OFFSET_UNIT = "zone_alert_offset_unit"
    const val ZONE_MODE_FULL = "full"
    const val ZONE_MODE_COUNT = "count"

    /**
     * When true, the game screen keeps the device awake while it is
     * in front. When false (default), normal system sleep applies.
     */
    const val KEY_KEEP_SCREEN_ON = "keep_screen_on"

    const val KEY_KEEP_STATUS_BAR_VISIBLE = "keep_status_bar_visible"
    const val KEY_KEEP_NAVIGATION_BAR_VISIBLE = "keep_navigation_bar_visible"

    /**
     * When true, the site's clock group (clock pill + the two icons in the
     * bottom-right corner) is moved to the top-left corner — portrait
     * screens only; landscape is never affected. Default false: the clock
     * stays where the site puts it.
     */
    const val KEY_CLOCK_TOP_LEFT = "clock_top_left"

    /** Enlarges the portrait items bar independently of the clock. Default false. */
    const val KEY_ENLARGE_BOTTOM_BAR = "enlarge_bottom_bar"

    const val KEY_TOP_BOTTOM_BATTLES = "top_bottom_battles"

    /**
     * When true, zone alarms are exact (needs the "Alarms & reminders"
     * permission on Android 12+; falls back to inexact without it). When
     * false (default), they are inexact: Android may delay them to save
     * battery, but no special permission is needed.
     */
    const val KEY_EXACT_ALARMS = "exact_alarms"

    /** Set once the notification permission prompt has been shown. */
    const val KEY_NOTIFICATION_PERMISSION_ASKED = "notification_permission_asked"

    const val KEY_DISCLAIMER_ACKNOWLEDGED = "disclaimer_acknowledged"

    /**
     * One-shot flag set by the "Reload game" actions (settings row or the
     * long-press shortcut); the browser screen peeks it on resume (to
     * rebuild) and consumes it in onCreate, which then always lands on the
     * game site — never restores whatever page the player had open.
     */
    const val KEY_PENDING_RELOAD = "pending_reload"

    /**
     * One-shot URL set by the "Login" settings row: the browser screen
     * loads it in the in-app WebView on resume (same origin as /play, so
     * the session it writes is seen by the beta-access gate).
     */
    const val KEY_PENDING_URL = "pending_url"

    /** Number of app starts; drives when the Play rating prompt fires. */
    const val KEY_SESSION_COUNT = "session_count"

    /** versionName last shown in the What's New dialog. */
    const val KEY_LAST_SEEN_VERSION = "last_seen_version"

    /**
     * Storage-hygiene schema: records that the fresh-install-only wipe
     * policy has been evaluated for this install. Bump when the wipe
     * policy itself changes — note the wipe runs on FRESH INSTALLS only;
     * upgrades are marked without wiping (the player's session and cache
     * are theirs to keep; access control belongs to the website).
     */
    const val KEY_STORAGE_SCHEMA = "storage_schema"

    fun isOrientationLockEnabled(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_ORIENTATION_LOCK, false)

    /** The locked orientation; ignored while [KEY_ORIENTATION_LOCK] is off. */
    fun orientationLockMode(context: Context): String =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_ORIENTATION_MODE, ORIENTATION_PORTRAIT) ?: ORIENTATION_PORTRAIT

    /**
     * One-time conversion of the legacy inverted toggle into
     * [KEY_SETTINGS_GEAR_VISIBLE], run before either screen reads the key:
     * the legacy ON ("hide the gear") becomes the new OFF, so every player
     * keeps the gear exactly as they left it. Safe to call as often as
     * needed — after the first run the new key exists and nothing is
     * touched. A fresh install has neither key and lands on the new default
     * (gear visible).
     */
    fun migrateSettingsAccess(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (prefs.contains(KEY_SETTINGS_GEAR_VISIBLE)) return
        prefs.edit()
            .putBoolean(KEY_SETTINGS_GEAR_VISIBLE, !prefs.getBoolean(KEY_SETTINGS_ACCESS, false))
            .apply()
    }

    /** True while the floating gear button is shown on the game screen. */
    fun isSettingsGearVisible(context: Context): Boolean {
        migrateSettingsAccess(context)
        return PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_SETTINGS_GEAR_VISIBLE, true)
    }

    /** True while zone spawn/full alerts may be scheduled or posted. */
    fun isPushNotificationsEnabled(context: Context): Boolean {
        migrateZoneNotifications(context)
        return PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_PUSH_NOTIFICATIONS_ENABLED, false)
    }

    /** Fold the retired arrival switch into the master without enabling previously disabled alerts. */
    fun migrateZoneNotifications(context: Context) {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.contains("zone_notifications")) return
        val enabled = prefs.getBoolean(KEY_PUSH_NOTIFICATIONS_ENABLED, false) &&
            prefs.getBoolean("zone_notifications", true)
        prefs.edit().putBoolean(KEY_PUSH_NOTIFICATIONS_ENABLED, enabled).remove("zone_notifications").apply()
    }

    fun isZoneStatusNotificationEnabled(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_ZONE_STATUS_NOTIFICATION, false)

    fun isKeepScreenOn(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_KEEP_SCREEN_ON, false)

    fun isKeepStatusBarVisible(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_KEEP_STATUS_BAR_VISIBLE, false)

    fun isKeepNavigationBarVisible(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_KEEP_NAVIGATION_BAR_VISIBLE, false)

    fun isClockTopLeft(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_CLOCK_TOP_LEFT, false)

    fun isEnlargeBottomBar(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_ENLARGE_BOTTOM_BAR, false)

    fun isTopBottomBattles(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_TOP_BOTTOM_BATTLES, false)

    fun zoneAlertMode(context: Context): String =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_ZONE_ALERT_MODE, ZONE_MODE_FULL) ?: ZONE_MODE_FULL

    fun zoneAlertCount(context: Context): Int =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_ZONE_ALERT_COUNT, "1")!!.toInt().coerceIn(1, 28)

    fun zoneAlertOffsetUnit(context: Context): Long =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_ZONE_ALERT_OFFSET_UNIT, "60")!!.toLong()

    fun zoneAlertOffsetMs(context: Context): Long =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_ZONE_ALERT_OFFSET, "0")!!.toLong() * zoneAlertOffsetUnit(context) * 1000

    fun isExactAlarms(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_EXACT_ALARMS, false)

    fun wasNotificationPermissionAsked(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, false)

    fun setNotificationPermissionAsked(context: Context) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().putBoolean(KEY_NOTIFICATION_PERMISSION_ASKED, true).apply()
    }

    fun isDisclaimerAcknowledged(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_DISCLAIMER_ACKNOWLEDGED, false)

    fun acknowledgeDisclaimer(context: Context) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().putBoolean(KEY_DISCLAIMER_ACKNOWLEDGED, true).apply()
    }

    fun requestReload(context: Context) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().putBoolean(KEY_PENDING_RELOAD, true).apply()
    }

    /** True while a reload is pending; consumed later, in onCreate. */
    fun isReloadRequested(context: Context): Boolean =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getBoolean(KEY_PENDING_RELOAD, false)

    /** True exactly once per request; clears the flag when observed. */
    fun consumeReloadRequest(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        if (!prefs.getBoolean(KEY_PENDING_RELOAD, false)) return false
        prefs.edit().putBoolean(KEY_PENDING_RELOAD, false).apply()
        return true
    }

    fun requestOpenUrl(context: Context, url: String) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().putString(KEY_PENDING_URL, url).apply()
    }

    /** The pending URL exactly once; clears it when observed. */
    fun consumeOpenUrlRequest(context: Context): String? {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val url = prefs.getString(KEY_PENDING_URL, null) ?: return null
        prefs.edit().putString(KEY_PENDING_URL, null).apply()
        return url
    }

    /**
     * True if any earlier launch left state behind — i.e. this is an
     * upgrade of an existing install, not a fresh install. Checked before
     * the first-run session counter runs.
     */
    fun hasPriorLaunchState(context: Context): Boolean {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        return prefs.getInt(KEY_SESSION_COUNT, 0) > 0 ||
            prefs.getString(KEY_LAST_SEEN_VERSION, null) != null
    }

    /** Counts one app start and returns the new total. */
    fun incrementSessionCount(context: Context): Int {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val next = prefs.getInt(KEY_SESSION_COUNT, 0) + 1
        prefs.edit().putInt(KEY_SESSION_COUNT, next).apply()
        return next
    }

    fun lastSeenVersion(context: Context): String? =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getString(KEY_LAST_SEEN_VERSION, null)

    fun setLastSeenVersion(context: Context, version: String) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().putString(KEY_LAST_SEEN_VERSION, version).apply()
    }

    fun storageSchema(context: Context): Int =
        PreferenceManager.getDefaultSharedPreferences(context)
            .getInt(KEY_STORAGE_SCHEMA, 0)

    fun setStorageSchema(context: Context, schema: Int) {
        PreferenceManager.getDefaultSharedPreferences(context)
            .edit().putInt(KEY_STORAGE_SCHEMA, schema).apply()
    }
}
