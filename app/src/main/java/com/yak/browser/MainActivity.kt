package com.yak.browser

import android.annotation.SuppressLint
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import android.content.ActivityNotFoundException
import android.content.Intent
import android.app.Dialog
import android.content.pm.ApplicationInfo
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.Toast
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.DialogFragment
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.google.android.play.core.review.ReviewManagerFactory

/**
 * The whole app: a single fullscreen WebView pointed at the Yakkamon game.
 *
 * Orientation note: with the orientation lock ON, the activity is locked to
 * the orientation picked in Settings — **portrait** (held one-handed, with
 * [ORIENTATION_SCRIPT] injected at document start to tell the site the
 * device is in **landscape**, because the game refuses to run in portrait
 * and must be told a white lie) or **landscape** (the orientation the game
 * was designed for, so the site sees the truth and no spoof is installed).
 * With the lock OFF (default) the app follows the device sensor and the
 * page receives real orientation values (no spoof is installed).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var errorPanel: View

    /** Set when the document-start injection succeeded; enables the fallback path. */
    private var documentStartInstalled = false

    /** Set when the always-on beta-guard document-start script is installed. */
    private var betaGuardInstalled = false

    /**
     * The exact portrait-state script last registered as document-start
     * (null = none). Compared by [installPortraitState] so the state is
     * re-registered only when the HUD toggles actually change.
     */
    private var portraitStateRegistered: String? = null
    private var portraitStateHandler: ScriptHandler? = null

    /**
     * True during the first load of a storage-purge install: that load may
     * still render from the (just-cleared) stale cache, so it is reloaded
     * once from the network, and its injected script also clears DOM storage.
     */
    private var purgeFirstLoad = false

    /**
     * Set when the first-run "No" answer lands while the storage purge is
     * still in flight: the purge's finalize step navigates to this URL
     * instead of the usual game page.
     */
    private var startupUrlOverride: String? = null

    /**
     * True while an orientation lock is active: controls both the activity
     * orientation and whether the landscape spoof is injected at all. Captured
     * at onCreate and re-checked in onResume to detect settings changes.
     */
    private var orientationLockEnabled = false

    /**
     * The locked orientation captured at onCreate ([AppPreferences.ORIENTATION_PORTRAIT]
     * or [AppPreferences.ORIENTATION_LANDSCAPE]); compared in onResume so a
     * mode change rebuilds the screen like an on/off change does.
     */
    private var orientationLockMode = AppPreferences.ORIENTATION_PORTRAIT

    /** True when the spoof should be injected (lock on), regardless of method. */
    private var spoofDesired = false

    /** The currently showing What's New dialog, if any. */
    private var whatsNewDialog: AlertDialog? = null
    private var whatsNewFromVersion: String? = null
    private var startupDialogsContinued = false
    /** Remembered while the first-run account question is on screen. */
    private var startupShowUpdates = false
    private var reviewSessions: Int? = null

    private val emailCodeLoginScript: String by lazy {
        assets.open("email-code-login.js").bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /** Cached copy of the orientation override script (injected per navigation as fallback). */
    private val orientationScript: String by lazy {
        assets.open(ORIENTATION_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Cached copy of the always-on beta guard: shims display-mode so the
     * site sees a regular browser tab (its own gate then decides who gets
     * the game). Caching after first run is left entirely to the site —
     * the guard never touches service workers or caches.
     */
    private val betaGuardScript: String by lazy {
        assets.open(BETA_GUARD_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Cached copy of the portrait popup readability fix: the site scales
     * its anchored info cards (the monster popup included) to 45% below
     * the md breakpoint -- every phone. This restores full scale and
     * bigger tap targets for the red buttons, portrait only.
     */
    private val portraitPopupScript: String by lazy {
        assets.open(PORTRAIT_POPUP_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Cached copy of the portrait bottom-bar sizing fix (see
     * assets/portrait-bottom-bar-fix.js): grows the bottom HUD items bar
     * ~18% for easier one-handed taps when "Enlarge bottom bar" is enabled,
     * portrait only.
     */
    private val portraitBottomBarScript: String by lazy {
        assets.open(PORTRAIT_BOTTOM_BAR_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Cached copy of the optional clock-group move (see
     * assets/portrait-clock-fix.js): installs the dormant portrait-only
     * CSS; the app activates it by setting an attribute on <html>.
     */
    private val portraitClockScript: String by lazy {
        assets.open(PORTRAIT_CLOCK_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /**
     * Cached copy of the arrival watcher (see assets/zone-alerts.js):
     * reports hunting-zone stock clocks and live capture changes over [ZONE_BRIDGE].
     */
    private val zoneAlertsScript: String by lazy {
        assets.open(ZONE_ALERTS_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    /** Read-only per-bin observations for local notification estimates. */
    private val binAlertsScript: String by lazy {
        assets.open(BIN_ALERTS_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Debug-only QA script (see assets/debug-camera-test.js); never shipped. */
    private val cameraTestScript: String by lazy {
        assets.open(CAMERA_TEST_SCRIPT).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportFragmentManager.setFragmentResultListener(DISCLAIMER_RESULT, this) { _, _ ->
            window.decorView.post { continueStartupDialogs(showUpdates = true) }
        }
        supportFragmentManager.setFragmentResultListener(ACCOUNT_PROMPT_RESULT, this) { _, args ->
            if (args.getBoolean(ACCOUNT_NO_KEY, false)) openAccountSignupUrl()
            window.decorView.post { continueStartupDialogs(showUpdates = startupShowUpdates) }
        }

        // Let Chrome DevTools (chrome://inspect) attach to this app's WebView in
        // debug builds — used to diagnose page layout issues on a real device.
        // Never active in release builds.
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            WebView.setWebContentsDebuggingEnabled(true)
        }

        // Keep the screen on while the game is in front (toggleable in
        // settings), and apply the saved system bar visibility.
        applyKeepScreenOn()
        applySystemBars()

        setContentView(R.layout.activity_main)
        webView = findViewById(R.id.webView)
        errorPanel = findViewById(R.id.errorPanel)

        findViewById<Button>(R.id.retryButton).setOnClickListener {
            errorPanel.visibility = View.GONE
            webView.loadUrl(HOME_URL)
        }

        val settingsButton = findViewById<ImageView>(R.id.settingsButton)
        settingsButton.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        applySettingsAccess()
        val gameRoot = findViewById<View>(R.id.gameRoot)
        ViewCompat.setOnApplyWindowInsetsListener(gameRoot) { v, insets ->
            val bars = insets.getInsets(visibleSystemBarTypes())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            val safe = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val margin = (10 * resources.displayMetrics.density).toInt()
            (settingsButton.layoutParams as ViewGroup.MarginLayoutParams).apply {
                setMargins(
                    (safe.left - bars.left).coerceAtLeast(0) + margin,
                    (safe.top - bars.top).coerceAtLeast(0) + margin,
                    margin,
                    margin
                )
            }
            settingsButton.requestLayout()
            // Children receive only the safe area not already reserved by the root.
            insets.inset(bars.left, bars.top, bars.right, bars.bottom)
        }
        ViewCompat.requestApplyInsets(gameRoot)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })

        configureWebView()
        installZoneBridge()
        // Register the current toggle state as document-start FIRST, so the
        // clock/bar attributes are on <html> before the beta-guard injects
        // the dormant CSS that references them — eliminates any attribute
        // selector flash on the very first style evaluation.
        installPortraitState()

        // Always-on site guard: must be registered before ANY load so the
        // first frame of yakkamon.com already answers display-mode like a
        // normal browser tab — otherwise the site replaces its public page
        // with the defunct game client, bypassing its own access gate.
        installBetaGuard()

        // One-time storage wipe (first run after this version): the alpha
        // test left a service worker + cache behind on testers' devices that
        // kept serving the old client from storage. Run it BEFORE the
        // orientation script is installed so the first load also carries the
        // DOM-storage clear.
        runStoragePurgeIfNeeded()

        // Apply the saved orientation setting, then register the document-start
        // spoof BEFORE any loadUrl() call, so the very first frame of
        // yakkamon.com already sees a landscape viewport. When the lock is off
        // — or is locking to landscape — no spoof is installed and the page
        // receives real orientation values.
        orientationLockEnabled = AppPreferences.isOrientationLockEnabled(this)
        orientationLockMode = AppPreferences.orientationLockMode(this)
        applyOrientationLock(orientationLockEnabled, orientationLockMode)
        if (orientationLockEnabled && orientationLockMode == AppPreferences.ORIENTATION_PORTRAIT) {
            installOrientationOverride()
        }

        // "Reload game" (settings row / long-press shortcut): consume the
        // flag HERE so this creation always lands on the game site (/play).
        // Saved state would resurrect the previous page, so a pending reload
        // skips the restore.
        val reloadPending = AppPreferences.consumeReloadRequest(this)

        if (savedInstanceState != null && !reloadPending) {
            webView.restoreState(savedInstanceState)
            // A pending purge wins over restored state: the probe load must run.
            if (purgeFirstLoad) webView.loadUrl(PURGE_PROBE_URL)
        } else {
            webView.loadUrl(if (purgeFirstLoad) PURGE_PROBE_URL else HOME_URL)

            // Fresh start: count the session, announce updates once, and
            // schedule the (Play-throttled) rating ask for after the game
            // has had time to load. A reload recreates with saved state, so
            // it never reaches this block (it isn't a new session).
            if (savedInstanceState == null) {
                reviewSessions = AppPreferences.incrementSessionCount(this)
            }
        }
        if (!AppPreferences.isDisclaimerAcknowledged(this)) {
            if (supportFragmentManager.findFragmentByTag(DISCLAIMER_TAG) == null) {
                StartupDisclaimerDialog().show(supportFragmentManager, DISCLAIMER_TAG)
            }
        } else {
            continueStartupDialogs(showUpdates = savedInstanceState == null)
        }
    }

    class StartupDisclaimerDialog : DialogFragment() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            isCancelable = false
        }

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.disclaimer_title)
                .setMessage(R.string.disclaimer_message)
                .setPositiveButton(R.string.disclaimer_acknowledge) { _, _ ->
                    AppPreferences.acknowledgeDisclaimer(requireContext())
                    parentFragmentManager.setFragmentResult(DISCLAIMER_RESULT, Bundle())
                }
                .create()
    }

    /**
     * First-run question, asked exactly once per install: "Do you already
     * have a Yakkamon Account?". Yes continues into the game as normal;
     * No sends the player to the site with the referral code so they can
     * sign up. Non-cancelable, like the disclaimer before it — it sits in
     * the startup chain and its result re-enters [continueStartupDialogs].
     */
    class StartupAccountPromptDialog : DialogFragment() {
        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            isCancelable = false
        }

        override fun onCreateDialog(savedInstanceState: Bundle?): Dialog =
            AlertDialog.Builder(requireContext())
                .setTitle(R.string.account_prompt_title)
                .setPositiveButton(R.string.account_prompt_yes) { _, _ -> answer(noAccount = false) }
                .setNegativeButton(R.string.account_prompt_no) { _, _ -> answer(noAccount = true) }
                .create()

        private fun answer(noAccount: Boolean) {
            AppPreferences.markAccountQuestionAnswered(requireContext())
            parentFragmentManager.setFragmentResult(
                ACCOUNT_PROMPT_RESULT,
                Bundle().apply { putBoolean(ACCOUNT_NO_KEY, noAccount) }
            )
        }
    }

    private fun continueStartupDialogs(showUpdates: Boolean) {
        if (startupDialogsContinued || isFinishing || isDestroyed) return
        startupShowUpdates = showUpdates
        if (accountQuestionPending()) {
            // Asked once; the dialog's own result brings us back here.
            if (supportFragmentManager.findFragmentByTag(ACCOUNT_PROMPT_TAG) == null) {
                StartupAccountPromptDialog().show(supportFragmentManager, ACCOUNT_PROMPT_TAG)
            }
            return
        }
        startupDialogsContinued = true
        runStartupDialogs()
    }

    /** True until the one-time account question has been answered. */
    private fun accountQuestionPending(): Boolean =
        !AppPreferences.isAccountQuestionAnswered(this)

    private fun runStartupDialogs() {
        if (startupShowUpdates) maybeShowWhatsNew()
        val updates = whatsNewDialog
        if (updates?.isShowing == true) {
            updates.setOnDismissListener { maybeAskNotificationPermission() }
        } else {
            maybeAskNotificationPermission()
        }
        reviewSessions?.let { sessions ->
            window.decorView.postDelayed({ maybeAskForReview(sessions) }, REVIEW_DELAY_MS)
        }
    }

    /**
     * "No" on the first-run question: land on the site's signup page with
     * the referral code. If the first-install storage wipe is still in
     * flight, its finalize step chooses the destination — hand it ours
     * instead of the usual /play.
     */
    private fun openAccountSignupUrl() {
        if (purgeFirstLoad) {
            startupUrlOverride = ACCOUNT_SIGNUP_URL
        } else {
            webView.loadUrl(ACCOUNT_SIGNUP_URL)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            // Let the game start audio/video without a tap (autoplay).
            mediaPlaybackRequiresUserGesture = false
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(false)
            builtInZoomControls = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            // The app only ever loads remote web content; keep local file access off.
            allowFileAccess = false
            allowContentAccess = false
        }

        webView.webViewClient = object : WebViewClient() {

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                errorPanel.visibility = View.GONE
                // Fallback injection: if the document-start API wasn't available
                // (very old WebView provider), inject as early as we can. The
                // scripts are idempotent, so this is harmless otherwise.
                if (!betaGuardInstalled) {
                    view?.evaluateJavascript(betaGuardEffective(), null)
                }
                if (spoofDesired && !documentStartInstalled) {
                    view?.evaluateJavascript(effectiveScript(), null)
                }
                // Fresh document: (re-)apply the independent portrait HUD attributes
                // — a redundant same-value no-op when document-start state
                // is installed (it was already applied before the first
                // paint), the actual path on providers without it. The
                // script retries until <html> exists, so it can no longer
                // die silently mid-parse and strand the UI until onResume.
                applyPortraitState(view)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                if (purgeFirstLoad) {
                    // The probe page (outside the stale service worker's
                    // scope) has loaded from the network: finish the purge
                    // in-page — unregister every service worker, delete every
                    // cache, wait for both to settle, then navigate to the
                    // home URL, which now comes straight from the network.
                    purgeFirstLoad = false
                    startupUrlOverride?.let { destination ->
                        view?.evaluateJavascript(
                            "window.__yakStartupDestination='$destination';", null
                        )
                    }
                    view?.evaluateJavascript(PURGE_FINALIZE, null)
                }
            }

            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                return handleUri(uri)
            }

            override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    errorPanel.visibility = View.VISIBLE
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                // The renderer crashed (rare). Rebuild this screen instead of the
                // whole app dying. Returning true is mandatory here.
                recreate()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            private var customView: View? = null
            private var customViewCallback: CustomViewCallback? = null

            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress >= 100 && errorPanel.visibility == View.VISIBLE) {
                    // Loading finished cleanly after an earlier error.
                    errorPanel.visibility = View.GONE
                }
            }

            override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                if (customView != null) {
                    callback?.onCustomViewHidden()
                    return
                }
                customView = view
                customViewCallback = callback
                (webView.parent as? FrameLayout)?.addView(
                    view,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT
                    )
                )
                webView.visibility = View.GONE
            }

            override fun onHideCustomView() {
                (webView.parent as? FrameLayout)?.removeView(customView)
                customView = null
                customViewCallback?.onCustomViewHidden()
                customViewCallback = null
                webView.visibility = View.VISIBLE
            }
        }
    }

    /**
     * Fresh-install-only storage wipe (policy clarified 2026-10-20):
     *
     * - FRESH INSTALL → wipe once, so the app can never start on a
     *   pre-filled cache that shows pages before the site would (backup
     *   restore is blocked separately via allowBackup=false): clears the
     *   HTTP cache, cookies and DOM storage natively, then loads
     *   robots.txt — a JS-free page where nothing can re-register a
     *   service worker — and finishes in-page by unregistering every
     *   service worker and deleting every cache before navigating to the
     *   real home URL.
     * - UPGRADE → never wipe. The player may already be signed in and
     *   hold beta access; their session and cache are theirs to keep.
     *   Access control belongs to the website (its own session +
     *   /auth/beta-access gate), not this app — the site blocks whoever
     *   it blocks; we just honor its caching either way.
     *
     * Guarded by a schema number so the policy is evaluated exactly once
     * per policy version (upgrades get marked without wiping).
     */
    private fun runStoragePurgeIfNeeded() {
        if (AppPreferences.storageSchema(this) == STORAGE_SCHEMA) return
        // Upgrade of an existing install: mark the policy as evaluated and
        // keep everything (session, cookies, cache).
        if (AppPreferences.hasPriorLaunchState(this)) {
            AppPreferences.setStorageSchema(this, STORAGE_SCHEMA)
            return
        }
        webView.clearCache(true)
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        WebStorage.getInstance().deleteAllData()
        purgeFirstLoad = true
        AppPreferences.setStorageSchema(this, STORAGE_SCHEMA)
    }

    /**
     * The always-on scripts actually injected: the beta guard, the
     * portrait popup fix, the dormant clock-group move, and — while a
     * purge's first load is pending — a DOM-storage clear (same origin
     * as the home URL, so it wipes the game's saved session too).
     */
    private fun betaGuardEffective(): String {
        val guard = if (purgeFirstLoad) {
            "$FIRST_RUN_WIPE\n$betaGuardScript"
        } else {
            betaGuardScript
        }
        return "$emailCodeLoginScript\n$guard\n$portraitPopupScript\n$portraitBottomBarScript\n$portraitClockScript\n$zoneAlertsScript\n$binAlertsScript"
    }

    /**
     * Receives zone stock clocks and map capacities from the page. The listener is
     * restricted to yakkamon.com origins and the main frame; the payload is
     * untrusted page input and is validated in [ZoneNotifier].
     */
    private fun installZoneBridge() {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            Log.w("YakBrowser", "This WebView does not support the notification bridge.")
            return
        }
        try {
            WebViewCompat.addWebMessageListener(
                webView,
                ZONE_BRIDGE,
                setOf("https://yakkamon.com", "https://*.yakkamon.com")
            ) { _, message, _, isMainFrame, _ ->
                val data = message.data
                if (isMainFrame && data != null) {
                    ZoneNotifier.onArrivalsReported(applicationContext, data)
                }
            }
        } catch (e: RuntimeException) {
            Log.w("YakBrowser", "Could not install the notification bridge.", e)
        }
    }

    /** Asks once for the Android 13+ notification permission. */
    private fun maybeAskNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (!AppPreferences.isPushNotificationsEnabled(this) &&
            !AppPreferences.isZoneStatusNotificationEnabled(this)) return
        if (AppPreferences.wasNotificationPermissionAsked(this)) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            == PackageManager.PERMISSION_GRANTED
        ) return
        AppPreferences.setNotificationPermissionAsked(this)
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /**
     * The orientation script actually injected at document start (the
     * landscape spoof; the storage/display-mode concerns live in the
     * beta guard, which is installed for every launch).
     */
    private fun effectiveScript(): String = orientationScript

    /**
     * Registers the always-on beta guard as a document-start script for
     * yakkamon.com frames — runs before any of the page's own JS, on every
     * launch, with or without the orientation lock. Falls back to evaluating
     * it in onPageStarted when the provider doesn't support document-start
     * scripts.
     */
    private fun installBetaGuard() {
        betaGuardInstalled = try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    betaGuardEffective(),
                    setOf("https://yakkamon.com", "https://*.yakkamon.com")
                )
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * Portrait layout settings as a self-applying script: sets or removes
     * clock, enlargement and battle attributes on <html>, synchronously when the document
     * element already exists (the document-start path — before the first paint) and
     * through an immediate retry loop otherwise (the onPageStarted fallback,
     * where the parser may not have created <html> yet — a bare eval there
     * used to throw silently and leave the UI in the wrong state until the
     * next onResume). The values are baked in from the prefs at build time.
     */
    private fun portraitStateScript(): String {
        val clock = AppPreferences.isClockTopLeft(this)
        val clockSide = AppPreferences.clockSide(this)
        val bar = AppPreferences.isEnlargeBottomBar(this)
        val battles = AppPreferences.isTopBottomBattles(this)
        return (
            "(function f(){var d=document.documentElement;" +
                "if(!d){setTimeout(f,0);return;}" +
                "try{" +
                (if (clock) "d.setAttribute('data-yak-clock-tl','1');d.setAttribute('data-yak-clock-side','$clockSide');"
                else "d.removeAttribute('data-yak-clock-tl');d.removeAttribute('data-yak-clock-side');") +
                (if (bar) "d.setAttribute('data-yak-bar-lg','1');" else "d.removeAttribute('data-yak-bar-lg');") +
                (if (battles) "d.setAttribute('data-yak-battle-tb','1');" else "d.removeAttribute('data-yak-battle-tb');") +
                "}catch(e){console.warn('[YakBrowser] Could not apply portrait settings:',e);}})();"
            )
    }

    /**
     * Registers [portraitStateScript] as document-start so every document
     * created AFTER registration loads with the attributes already applied —
     * the page simply renders in its final state, no flash or jump. Called
     * at startup and again from onResume whenever a HUD/battle toggle has changed
     * since the last registration (document-start scripts are registered as
     * a fixed string, so the old registration is removed before replacing it).
     * Failed registrations are retried on the next resume. The
     * live flip on the CURRENT document is applyPortraitState().
     */
    private fun installPortraitState() {
        val script = portraitStateScript()
        if (script == portraitStateRegistered) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        try {
            portraitStateHandler?.remove()
            portraitStateHandler = null
            portraitStateRegistered = null
            portraitStateHandler = WebViewCompat.addDocumentStartJavaScript(
                webView,
                script,
                setOf("https://yakkamon.com", "https://*.yakkamon.com")
            )
            portraitStateRegistered = script
        } catch (e: RuntimeException) {
            Log.w("YakBrowser", "Could not replace the portrait settings startup script; will retry on resume.", e)
        }
    }

    /**
     * Injects the landscape override into yakkamon.com frames before any of the
     * page's own JS runs. Falls back to evaluating the script in onPageStarted
     * when the WebView provider doesn't support document-start scripts.
     */
    private fun installOrientationOverride() {
        documentStartInstalled = false
        spoofDesired = true
        documentStartInstalled = try {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    effectiveScript(),
                    setOf("https://yakkamon.com", "https://*.yakkamon.com")
                )
                if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
                    runCatching {
                        WebViewCompat.addDocumentStartJavaScript(
                            webView,
                            cameraTestScript,
                            setOf("https://yakkamon.com", "https://*.yakkamon.com")
                        )
                    }
                }
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * yakkamon.com stays in the app WebView. Everything else (support links,
     * external profiles, mailto:, etc.) opens in the user's default browser via
     * a Chrome Custom Tab, so the game WebView is never navigated away.
     */
    private fun handleUri(uri: Uri): Boolean {
        when (uri.scheme) {
            "http", "https" -> {
                if (isYakkamonHost(uri.host)) {
                    return false // let the WebView load it
                }
            }
            "mailto", "tel", "sms", "market" -> {
                // Handled by the system below.
            }
            else -> {
                return true // block everything else (javascript:, file:, intent:, ...)
            }
        }
        openExternally(uri)
        return true
    }

    private fun isYakkamonHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.lowercase()
        return normalized == YAKKAMON_HOST || normalized.endsWith(".$YAKKAMON_HOST")
    }

    private fun openExternally(uri: Uri) {
        val customTab = CustomTabsHelper.build(this, uri)
        try {
            startActivity(customTab)
        } catch (e: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (e2: ActivityNotFoundException) {
                Toast.makeText(this, R.string.no_browser_found, Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Orientation lock OFF (default) -> follow the device sensor; the page
     * then receives real orientation values (no spoof is installed).
     * Orientation lock ON -> pin the activity to the chosen mode: portrait
     * locks upright while the injected script still tells the site it is in
     * landscape (which bypasses the game's "rotate your phone to landscape"
     * gate so it is playable in portrait); landscape locks sideways, where
     * the site natively sees landscape and needs no spoof at all.
     */
    private fun applyOrientationLock(enabled: Boolean, mode: String) {
        requestedOrientation = when {
            !enabled -> ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            mode == AppPreferences.ORIENTATION_LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
    }

    private fun visibleSystemBarTypes(): Int {
        var types = 0
        if (AppPreferences.isKeepStatusBarVisible(this)) types = types or WindowInsetsCompat.Type.statusBars()
        if (AppPreferences.isKeepNavigationBarVisible(this)) types = types or WindowInsetsCompat.Type.navigationBars()
        return types
    }

    private fun applySystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val visible = visibleSystemBarTypes()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars() and visible.inv())
            if (visible != 0) show(visible)
            systemBarsBehavior = if (visible ==
                (WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars())
            ) {
                WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            } else {
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        ViewCompat.requestApplyInsets(window.decorView)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        findViewById<View>(R.id.settingsButton).contentDescription = getString(R.string.settings_title)
        findViewById<TextView>(R.id.errorMessage).setText(R.string.error_message)
        findViewById<Button>(R.id.retryButton).setText(R.string.retry)
        val disclaimer = (supportFragmentManager.findFragmentByTag(DISCLAIMER_TAG) as? StartupDisclaimerDialog)
            ?.dialog as? AlertDialog
        disclaimer?.apply {
            setTitle(R.string.disclaimer_title)
            setMessage(getString(R.string.disclaimer_message))
            getButton(AlertDialog.BUTTON_POSITIVE)?.setText(R.string.disclaimer_acknowledge)
        }
        val accountPrompt = (supportFragmentManager.findFragmentByTag(ACCOUNT_PROMPT_TAG) as? StartupAccountPromptDialog)
            ?.dialog as? AlertDialog
        accountPrompt?.apply {
            setTitle(R.string.account_prompt_title)
            getButton(AlertDialog.BUTTON_POSITIVE)?.setText(R.string.account_prompt_yes)
            getButton(AlertDialog.BUTTON_NEGATIVE)?.setText(R.string.account_prompt_no)
        }
        whatsNewDialog?.takeIf { it.isShowing }?.apply {
            setTitle(getString(R.string.whats_new_title, AppPreferences.lastSeenVersion(this@MainActivity)))
            setMessage(WhatsNew.notesSince(this@MainActivity, whatsNewFromVersion).joinToString("\n") { "•  $it" })
            getButton(AlertDialog.BUTTON_POSITIVE)?.setText(android.R.string.ok)
        }
    }

    override fun onResume() {
        super.onResume()
        applyKeepScreenOn()
        applySystemBars()
        webView.onResume()

        // Coming back from the settings page: if the orientation lock (or the
        // way it locks) changed, rebuild so the spoof is installed (or removed)
        // for the next load and the activity pins to the new orientation.
        val nowEnabled = AppPreferences.isOrientationLockEnabled(this)
        val nowMode = AppPreferences.orientationLockMode(this)
        if (nowEnabled != orientationLockEnabled || nowMode != orientationLockMode) {
            recreate()
        }

        // The "Settings access" toggle hides/shows the floating gear; settings
        // remain reachable from the device's App info page either way.
        applySettingsAccess()

        // Portrait HUD/battle settings: re-register the
        // document-start state if the prefs changed (so future documents
        // load already-correct), then flip the attributes on the CURRENT
        // document live — no reloading the game.
        installPortraitState()
        applyPortraitState()

        // Resync both independent alert types, including permission changes,
        // and cancel reminders whose settings have been turned off.
        ZoneNotifier.resync(applicationContext)
        // "Reload game" (settings row / long-press shortcut): rebuild the
        // screen; onCreate consumes the flag and lands on /play regardless
        // of what page is currently open.
        if (AppPreferences.isReloadRequested(this)) {
            recreate()
        }

    }

    /** Applies the "Settings access" toggle to the floating gear button. */
    private fun applySettingsAccess() {
        findViewById<ImageView>(R.id.settingsButton).visibility =
            if (AppPreferences.isSettingsGearVisible(this)) View.VISIBLE else View.GONE
    }

    /**
     * Applies the independent portrait HUD and battle settings to the current document
     * using [portraitStateScript]. Called from onPageStarted (fresh document —
     * a redundant same-value re-assert when document-start state is
     * installed, the actual path on providers without it) and from
     * onResume (the live flip when a toggle changed in Settings). The
     * script retries until <html> exists, so it can no longer die silently
     * mid-parse and strand the UI in the wrong state until the next resume.
     */
    private fun applyPortraitState(view: WebView? = webView) {
        view?.evaluateJavascript(portraitStateScript(), null)
    }

    /** Applies the "Keep screen on" toggle (default OFF). */
    private fun applyKeepScreenOn() {
        if (AppPreferences.isKeepScreenOn(this)) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // Long-press "Reload" shortcut while the app is already running:
        // same path as the settings row — rebuild so the landing page is
        // always /play, never whatever page (e.g. the sign-in page) is open.
        if (intent.action == ACTION_RELOAD) {
            AppPreferences.requestReload(this)
            recreate()
        }
    }

    /**
     * After an update, shows a one-time "What's New" dialog listing everything
     * shipped since the version the user last saw. A fresh install just
     * records the version silently — nothing is "new" to someone just
     * arriving.
     */
    private fun maybeShowWhatsNew() {
        val current = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: return
        val lastSeen = AppPreferences.lastSeenVersion(this)
        AppPreferences.setLastSeenVersion(this, current)
        val notes = WhatsNew.notesSince(this, lastSeen)
        if (notes.isEmpty()) return
        whatsNewFromVersion = lastSeen
        whatsNewDialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.whats_new_title, current))
            .setMessage(notes.joinToString("\n") { "•  $it" })
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    /**
     * Asks for a Play rating on the 5th launch and every 10th after that.
     * Play throttles the actual dialog on its own; debug builds are skipped,
     * and non-Play installs fail silently (the task never succeeds).
     */
    private fun maybeAskForReview(sessions: Int) {
        if (isFinishing || isDestroyed) return
        if (whatsNewDialog?.isShowing == true) {
            // Don't stack the system review flow on top of our dialog.
            window.decorView.postDelayed({ maybeAskForReview(sessions) }, 5000L)
            return
        }
        if (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) return
        if (sessions < REVIEW_FIRST_SESSION) return
        if ((sessions - REVIEW_FIRST_SESSION) % REVIEW_REPEAT_EVERY != 0) return
        try {
            val manager = ReviewManagerFactory.create(this)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (task.isSuccessful && !isFinishing && !isDestroyed) {
                    manager.launchReviewFlow(this, task.result)
                }
            }
        } catch (t: Throwable) {
            // Play services / store missing — nothing to ask.
        }
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onDestroy() {
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        private const val DISCLAIMER_TAG = "startup_disclaimer"
        private const val DISCLAIMER_RESULT = "disclaimer_acknowledged"
        private const val ACCOUNT_PROMPT_TAG = "startup_account_prompt"
        private const val ACCOUNT_PROMPT_RESULT = "account_prompt_answered"
        private const val ACCOUNT_NO_KEY = "account_prompt_no"
        private const val ACCOUNT_SIGNUP_URL = "https://yakkamon.com/?code=UQNUGS"
        private const val HOME_URL = "https://yakkamon.com/play"
        private const val YAKKAMON_HOST = "yakkamon.com"
        private const val ORIENTATION_SCRIPT = "orientation-override.js"
        private const val BETA_GUARD_SCRIPT = "beta-guard.js"
        private const val PORTRAIT_POPUP_SCRIPT = "portrait-popup-fix.js"
        private const val PORTRAIT_BOTTOM_BAR_SCRIPT = "portrait-bottom-bar-fix.js"
        private const val PORTRAIT_CLOCK_SCRIPT = "portrait-clock-fix.js"
        private const val ZONE_ALERTS_SCRIPT = "zone-alerts.js"
        private const val BIN_ALERTS_SCRIPT = "bin-alerts.js"
        private const val ZONE_BRIDGE = "YakZoneBridge"
        private const val CAMERA_TEST_SCRIPT = "debug-camera-test.js"
        private const val ACTION_RELOAD = "com.yak.browser.action.RELOAD"
        private const val REVIEW_FIRST_SESSION = 5
        private const val REVIEW_REPEAT_EVERY = 10
        private const val REVIEW_DELAY_MS = 8_000L

        /** Runs once during a purge's first load, before the page's own JS. */
        private const val FIRST_RUN_WIPE = "try { localStorage.clear(); sessionStorage.clear(); } catch (e) {}"

        /**
         * First load of a purge goes to robots.txt: same origin (so our
         * injected script and in-page eval apply), but a static text file —
         * it can execute no JS, so nothing (least of all the old alpha
         * client, which the site root still serves) can re-register a
         * service worker while the cleanup runs. The site ROOT is NOT safe
         * as a probe: it still serves the alpha shell.
         */
        private const val PURGE_PROBE_URL = "https://yakkamon.com/robots.txt"

        /**
         * Runs on the probe page to finish the purge deterministically:
         * unregister every service worker, delete every Cache Storage entry,
         * wait for both to settle, then navigate to the home URL — which now
         * (no registration left) comes straight from the network.
         */
        private const val PURGE_FINALIZE = """
            (function () {
              var go = function () {
                location.replace(window.__yakStartupDestination || 'https://yakkamon.com/play');
              };
              var a = (navigator.serviceWorker && navigator.serviceWorker.getRegistrations)
                ? navigator.serviceWorker.getRegistrations().then(function (rs) {
                    return Promise.all(rs.map(function (r) { return r.unregister(); }));
                  }).catch(function () {})
                : Promise.resolve();
              var b = (window.caches && caches.keys)
                ? caches.keys().then(function (ks) {
                    return Promise.all(ks.map(function (k) { return caches.delete(k); }));
                  }).catch(function () {})
                : Promise.resolve();
              Promise.all([a, b]).then(go, go);
            })();
        """

        /**
         * Marks that the wipe policy has been evaluated (exactly once per
         * policy version). The wipe itself runs on FRESH INSTALLS ONLY —
         * upgrades are marked without wiping, keeping the player's session
         * and cache (access control belongs to the website).
         * 4: fresh-install wipe (HTTP cache + cookies + DOM storage via the
         *     robots.txt probe) + always-on display-mode guard.
         */
        private const val STORAGE_SCHEMA = 4
    }
}
