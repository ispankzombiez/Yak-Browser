package com.yak.browser

import android.Manifest
import android.content.pm.ActivityInfo
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class MainActivityTest {
    private var controller: ActivityController<MainActivity>? = null

    @Before
    fun prepare() {
        DocumentStartScriptShadow.reset()
        val application = RuntimeEnvironment.getApplication()
        PreferenceManager.getDefaultSharedPreferences(application).edit().clear().commit()
        shadowOf(application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    private fun openApp(): MainActivity {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        shadowOf(Looper.getMainLooper()).idle()
        return controller!!.get()
    }

    /**
     * Answers the one-time first-run account question so the startup
     * chain (what's new, notification permission) can continue.
     */
    private fun answerAccountPrompt(activity: MainActivity, noAccount: Boolean = false) {
        val prompt = activity.supportFragmentManager.findFragmentByTag("startup_account_prompt")
            as MainActivity.StartupAccountPromptDialog
        val button = (prompt.dialog as AlertDialog).getButton(
            if (noAccount) AlertDialog.BUTTON_NEGATIVE else AlertDialog.BUTTON_POSITIVE
        )
        button.performClick()
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Skips the first-run account question, as an existing install would. */
    private fun existingInstall() {
        val application = RuntimeEnvironment.getApplication()
        AppPreferences.acknowledgeDisclaimer(application)
        AppPreferences.markAccountQuestionAnswered(application)
    }

    @Test
    @Config(sdk = [24], qualifiers = "en")
    fun changingLanguageUpdatesNativeViewsWithoutReplacingOrNavigatingTheGame() {
        val activity = openApp()
        val game = activity.findViewById<WebView>(R.id.webView)
        val url = game.url
        try {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("es"))
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(activity.isChangingConfigurations)
            assertSame(game, activity.findViewById<WebView>(R.id.webView))
            assertEquals(url, game.url)
            assertEquals("Ajustes", activity.findViewById<View>(R.id.settingsButton).contentDescription)
            assertEquals("Reintentar", activity.findViewById<Button>(R.id.retryButton).text.toString())
            assertEquals(activity.getString(R.string.error_message),
                activity.findViewById<TextView>(R.id.errorMessage).text.toString())
        } finally {
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.getEmptyLocaleList())
        }
    }

    @Test
    fun initialDisclaimerPrecedesPermissionsAndAcknowledgementPersistsAcrossLaunches() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        val activity = openApp()
        val disclaimer = activity.supportFragmentManager.findFragmentByTag("startup_disclaimer") as MainActivity.StartupDisclaimerDialog
        assertFalse(AppPreferences.isDisclaimerAcknowledged(activity))
        assertFalse(AppPreferences.wasNotificationPermissionAsked(activity))
        (disclaimer.dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        answerAccountPrompt(activity)
        assertTrue(AppPreferences.isDisclaimerAcknowledged(activity))
        assertTrue(AppPreferences.wasNotificationPermissionAsked(activity))
        controller!!.pause().stop().destroy()
        val reopened = openApp()
        assertNull(reopened.supportFragmentManager.findFragmentByTag("startup_disclaimer"))
        assertNull(reopened.supportFragmentManager.findFragmentByTag("startup_account_prompt"))
    }

    @Test
    fun firstRunAccountQuestionIsAskedOnceAndNoOpensTheSignupLink() {
        val application = RuntimeEnvironment.getApplication()
        // An upgrade-shaped install (so the fresh-install storage wipe is
        // already marked and the answer decides the loaded URL directly).
        PreferenceManager.getDefaultSharedPreferences(application).edit()
            .putInt(AppPreferences.KEY_SESSION_COUNT, 1).commit()
        val activity = openApp()
        val disclaimer = activity.supportFragmentManager.findFragmentByTag("startup_disclaimer")
            as MainActivity.StartupDisclaimerDialog
        (disclaimer.dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val prompt = activity.supportFragmentManager.findFragmentByTag("startup_account_prompt")
            as MainActivity.StartupAccountPromptDialog
        assertFalse(AppPreferences.isAccountQuestionAnswered(activity))
        (prompt.dialog as AlertDialog).getButton(AlertDialog.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(AppPreferences.isAccountQuestionAnswered(activity))
        assertEquals(
            "https://yakkamon.com/?code=UQNUGS",
            activity.findViewById<WebView>(R.id.webView).url
        )
        assertNull(activity.supportFragmentManager.findFragmentByTag("startup_account_prompt"))

        // Never asked again, on any later launch.
        controller!!.pause().stop().destroy()
        val reopened = openApp()
        assertNull(reopened.supportFragmentManager.findFragmentByTag("startup_account_prompt"))
        assertNull(reopened.supportFragmentManager.findFragmentByTag("startup_disclaimer"))
        assertTrue(AppPreferences.isAccountQuestionAnswered(reopened))
    }

    @Test
    fun disabledAlertsAndStatusDoNotRequestNotificationPermissionAtStartup() {
        val activity = openApp()
        val disclaimer = activity.supportFragmentManager.findFragmentByTag("startup_disclaimer")
            as MainActivity.StartupDisclaimerDialog
        (disclaimer.dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        answerAccountPrompt(activity)
        assertFalse(AppPreferences.isPushNotificationsEnabled(activity))
        assertFalse(AppPreferences.isZoneStatusNotificationEnabled(activity))
        assertFalse(AppPreferences.wasNotificationPermissionAsked(activity))
    }
    @Test
    fun unacknowledgedDisclaimerSurvivesRecreationWithoutDuplicating() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        openApp()
        controller!!.recreate()
        shadowOf(Looper.getMainLooper()).idle()
        val activity = controller!!.get()
        assertEquals(1, activity.supportFragmentManager.fragments.count { it is MainActivity.StartupDisclaimerDialog })
        assertFalse(AppPreferences.isDisclaimerAcknowledged(activity))
        assertFalse(AppPreferences.wasNotificationPermissionAsked(activity))
        val disclaimer = activity.supportFragmentManager.findFragmentByTag("startup_disclaimer") as MainActivity.StartupDisclaimerDialog
        (disclaimer.dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        answerAccountPrompt(activity)
        assertTrue(AppPreferences.isDisclaimerAcknowledged(activity))
        assertTrue(AppPreferences.wasNotificationPermissionAsked(activity))
        assertNull(activity.supportFragmentManager.findFragmentByTag("startup_disclaimer"))
        assertNull(activity.supportFragmentManager.findFragmentByTag("startup_account_prompt"))
    }

    @Test
    fun updateNotesFollowDisclaimerAndPermissionsWaitForTheirDismissal() {
        PreferenceManager.getDefaultSharedPreferences(RuntimeEnvironment.getApplication()).edit()
            .putBoolean(AppPreferences.KEY_PUSH_NOTIFICATIONS_ENABLED, true).commit()
        AppPreferences.setLastSeenVersion(RuntimeEnvironment.getApplication(), "1.0.10")
        val activity = openApp()
        val disclaimer = activity.supportFragmentManager.findFragmentByTag("startup_disclaimer") as MainActivity.StartupDisclaimerDialog
        assertEquals("1.0.10", AppPreferences.lastSeenVersion(activity))
        (disclaimer.dialog as AlertDialog).getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        answerAccountPrompt(activity)
        val updates = ShadowDialog.getLatestDialog() as AlertDialog
        assertTrue(updates.isShowing)
        assertNull(activity.supportFragmentManager.findFragmentByTag("startup_disclaimer"))
        assertFalse(AppPreferences.wasNotificationPermissionAsked(activity))
        updates.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(AppPreferences.wasNotificationPermissionAsked(activity))
    }

    @Test
    @Config(sdk = [28])
    fun systemBarsDefaultToHiddenAndCanBeEnabledIndependentlyOnReturnAndFocus() {
        existingInstall()
        val activity = openApp()
        val decor = activity.window.decorView
        val hiddenFlags = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
        assertEquals(hiddenFlags, decor.systemUiVisibility and hiddenFlags)
        val webView = activity.findViewById<View>(R.id.webView)
        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        for ((status, navigation) in listOf(true to false, false to true, true to true, false to false)) {
            controller!!.pause()
            preferences.edit()
                .putBoolean(AppPreferences.KEY_KEEP_STATUS_BAR_VISIBLE, status)
                .putBoolean(AppPreferences.KEY_KEEP_NAVIGATION_BAR_VISIBLE, navigation).commit()
            controller!!.resume()
            val expected = (if (status) 0 else View.SYSTEM_UI_FLAG_FULLSCREEN) or
                (if (navigation) 0 else View.SYSTEM_UI_FLAG_HIDE_NAVIGATION)
            assertEquals(expected, decor.systemUiVisibility and hiddenFlags)
            activity.onWindowFocusChanged(false)
            activity.onWindowFocusChanged(true)
            assertEquals(expected, decor.systemUiVisibility and hiddenFlags)
            assertSame(webView, activity.findViewById<View>(R.id.webView))
        }
    }

    @Test
    fun keepScreenOnAppliesInBothDirectionsWhenReturningFromSettingsWithoutReloading() {
        existingInstall()
        val activity = openApp()
        val webView = activity.findViewById<View>(R.id.webView)
        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        assertEquals(0, activity.window.attributes.flags and flag)
        for (enabled in listOf(true, false)) {
            controller!!.pause()
            preferences.edit().putBoolean(AppPreferences.KEY_KEEP_SCREEN_ON, enabled).commit()
            controller!!.resume()
            assertEquals(if (enabled) flag else 0, activity.window.attributes.flags and flag)
            assertSame(webView, activity.findViewById<View>(R.id.webView))
        }
    }

    @Test
    fun orientationLockModeChoosesBetweenPortraitLandscapeAndSensor() {
        val application = RuntimeEnvironment.getApplication()
        existingInstall()
        val preferences = PreferenceManager.getDefaultSharedPreferences(application)
        val cases = listOf(
            Triple(false, AppPreferences.ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR),
            Triple(true, AppPreferences.ORIENTATION_PORTRAIT, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT),
            Triple(true, AppPreferences.ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        )
        for ((lock, mode, expected) in cases) {
            controller?.pause()?.stop()?.destroy()
            controller = null
            preferences.edit()
                .putBoolean(AppPreferences.KEY_ORIENTATION_LOCK, lock)
                .putString(AppPreferences.KEY_ORIENTATION_MODE, mode).commit()
            assertEquals(expected, openApp().requestedOrientation)
        }
    }

    @Test
    fun persistentBarsReserveTheirInsetsButTransientBarsDoNotResizeTheGame() {
        existingInstall()
        val activity = openApp()
        val root = activity.findViewById<View>(R.id.gameRoot)
        val gear = activity.findViewById<View>(R.id.settingsButton)
        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, 24, 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, 48))
            .setVisible(WindowInsetsCompat.Type.systemBars(), true)
            .build()
        val margin = (10 * activity.resources.displayMetrics.density).toInt()
        for (status in listOf(false, true)) {
            for (navigation in listOf(false, true)) {
                preferences.edit()
                    .putBoolean(AppPreferences.KEY_KEEP_STATUS_BAR_VISIBLE, status)
                    .putBoolean(AppPreferences.KEY_KEEP_NAVIGATION_BAR_VISIBLE, navigation).commit()
                val remaining = ViewCompat.dispatchApplyWindowInsets(root, insets)
                assertEquals(if (status) 24 else 0, root.paddingTop)
                assertEquals(if (navigation) 48 else 0, root.paddingBottom)
                assertEquals(margin + if (status) 0 else 24, (gear.layoutParams as ViewGroup.MarginLayoutParams).topMargin)
                assertEquals(if (status) 0 else 24, remaining.getInsets(WindowInsetsCompat.Type.statusBars()).top)
                assertEquals(if (navigation) 0 else 48, remaining.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            }
        }
        val landscape = WindowInsetsCompat.Builder(insets)
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 42, 0))
            .build()
        ViewCompat.dispatchApplyWindowInsets(root, landscape)
        assertEquals(42, root.paddingRight)
        assertEquals(0, root.paddingBottom)
    }

    @Test
    @Config(
        shadows = [DocumentStartFeatureShadow::class, DocumentStartScriptShadow::class],
        instrumentedPackages = ["androidx.webkit"]
    )
    fun portraitSettingsReplaceOldStartupScriptsWithoutReloadingTheGame() {
        val activity = openApp()
        val webView = activity.findViewById<View>(R.id.webView)
        val preferences = PreferenceManager.getDefaultSharedPreferences(activity)
        for (key in listOf(
            AppPreferences.KEY_CLOCK_TOP_LEFT,
            AppPreferences.KEY_ENLARGE_BOTTOM_BAR,
            AppPreferences.KEY_TOP_BOTTOM_BATTLES
        )) {
            for (enabled in listOf(true, false, true)) {
                val old = DocumentStartScriptShadow.portraitScripts().single()
                controller!!.pause()
                preferences.edit().putBoolean(key, enabled).commit()
                controller!!.resume()
                val current = DocumentStartScriptShadow.portraitScripts().single()
                assertTrue(old.removed)
                assertFalse(current.removed)
                assertSame(webView, activity.findViewById<View>(R.id.webView))
                val registrations = DocumentStartScriptShadow.scripts.size
                controller!!.pause().resume()
                assertEquals(registrations, DocumentStartScriptShadow.scripts.size)
            }
        }
        val current = DocumentStartScriptShadow.portraitScripts().single()
        for (attribute in listOf("data-yak-clock-tl", "data-yak-bar-lg", "data-yak-battle-tb")) {
            assertTrue(current.script.contains("setAttribute('$attribute','1')"))
        }
        assertTrue(current.script.contains("setAttribute('data-yak-clock-side','left')"))
        // Changing only the clock side must re-register the script too: the
        // side rides in the same document-start payload as the on/off flag.
        val beforeSide = DocumentStartScriptShadow.scripts.size
        controller!!.pause()
        preferences.edit().putString(AppPreferences.KEY_CLOCK_SIDE, AppPreferences.CLOCK_SIDE_RIGHT).commit()
        controller!!.resume()
        val sided = DocumentStartScriptShadow.portraitScripts().single()
        assertTrue(current.removed)
        assertTrue(sided.script.contains("setAttribute('data-yak-clock-side','right')"))
        assertEquals(beforeSide + 1, DocumentStartScriptShadow.scripts.size)
        assertTrue(DocumentStartScriptShadow.scripts.filterNot { it.isPortraitState }.none { it.removed })
    }

    @Test
    @Config(
        shadows = [DocumentStartFeatureShadow::class, DocumentStartScriptShadow::class],
        instrumentedPackages = ["androidx.webkit"]
    )
    fun failedPortraitReplacementDoesNotLeaveAStaleScriptAndRetriesOnResume() {
        val activity = openApp()
        val old = DocumentStartScriptShadow.portraitScripts().single()
        controller!!.pause()
        PreferenceManager.getDefaultSharedPreferences(activity).edit()
            .putBoolean(AppPreferences.KEY_CLOCK_TOP_LEFT, true).commit()
        DocumentStartScriptShadow.failNextRegistration = true
        controller!!.resume()
        assertTrue(old.removed)
        assertTrue(DocumentStartScriptShadow.portraitScripts().isEmpty())
        controller!!.pause().resume()
        val current = DocumentStartScriptShadow.portraitScripts().single()
        assertTrue(current.script.contains("setAttribute('data-yak-clock-tl','1')"))
    }

    @Implements(value = WebViewFeature::class, isInAndroidSdk = false)
    class DocumentStartFeatureShadow {
        companion object {
            @JvmStatic
            @Implementation
            fun isFeatureSupported(feature: String): Boolean =
                feature == WebViewFeature.DOCUMENT_START_SCRIPT
        }
    }

    @Implements(value = WebViewCompat::class, isInAndroidSdk = false)
    class DocumentStartScriptShadow {
        class Registration(val script: String) : ScriptHandler {
            val isPortraitState = script.startsWith("(function f(){var d=document.documentElement;")
            var removed = false
            override fun remove() { removed = true }
        }

        companion object {
            val scripts = mutableListOf<Registration>()
            var failNextRegistration = false

            fun portraitScripts(): List<Registration> = scripts.filter { it.isPortraitState && !it.removed }

            fun reset() {
                scripts.clear()
                failNextRegistration = false
            }

            @JvmStatic
            @Implementation
            fun addDocumentStartJavaScript(
                webView: android.webkit.WebView,
                script: String,
                allowedOriginRules: Set<String>
            ): ScriptHandler {
                if (failNextRegistration) {
                    failNextRegistration = false
                    throw IllegalStateException("Test registration failure")
                }
                return Registration(script).also { scripts.add(it) }
            }
        }
    }

}
