# YakBrowser — Project Notes

App: **YakBrowser** (`com.yak.browser`) — a focused browser whose only in-app page
is <https://yakkamon.com/play>.

## How the app works

| Concern | Implementation |
|---|---|
| Game page | `MainActivity` hosts a single fullscreen `WebView` loading `https://yakkamon.com/play`. |
| Navigation policy | `yakkamon.com` and all subdomains load inside the app. Any other link opens in the user's default browser via a **Chrome Custom Tab**, so the game WebView never navigates away. Other schemes (`javascript:`, `file:`, `intent:`) are blocked. |
| Landscape enforcement | Orientation lock defaults OFF: the activity follows the device sensor and the site receives real orientation. When enabled after a warning, the activity locks to **portrait** and `assets/orientation-override.js` is injected **at document start** (via `WebViewCompat.addDocumentStartJavaScript`), reporting landscape through `window.orientation`, `screen.orientation` and orientation media queries so the landscape-designed game can run in portrait. |
| Immersive fullscreen | System bars hidden with swipe-from-edge reveal by default. Main has independent Keep status bar visible and Keep navigation bar visible toggles, both OFF by default. They apply on return without reloading the game and survive focus changes. The game reserves visible bar insets (including side navigation in landscape), while transient swipe-revealed bars leave the fullscreen viewport unchanged. `FLAG_KEEP_SCREEN_ON` applies only when Keep screen on is enabled (default OFF). |
| Settings page | The floating gear opens `SettingsActivity` with Main and Notifications tabs (AndroidX Preference and Material TabLayout). Every Main toggle defaults OFF; existing saved choices are preserved. Settings access hides the gear when enabled. Changing orientation lock rebuilds the browser screen on return. Reload game uses the existing `pending_reload` hand-off. About contains version, Privacy Policy, and support contact. |
| Settings entry points | Settings stay reachable even with the gear hidden, on every OEM: (1) **static "Settings" + "Reload" long-press shortcuts** on the app icon (`res/xml/shortcuts.xml` + a `src/debug` override carrying the `.debug` applicationId; note the attrs are `android:shortcutShortLabel`/`shortcutLongLabel` — plain `shortLabel`/`longLabel` do not exist in the framework and fail AAPT, and the label attrs require `@string/` references); (2) **`APPLICATION_PREFERENCES` + `NOTIFICATION_PREFERENCES` intent filter** on the exported `SettingsActivity` (same pattern as SFL-Browser) — Samsung One UI shows a **"Configure in &lt;app&gt;"** row on the App info page (under Usage), verified live on device. |
| Robustness | Error panel with Retry on main-frame load failures; WebView renderer crashes handled via `onRenderProcessGone`; DOM storage + autoplay audio enabled for the game. |
| Updates & rating | `WhatsNew.kt` holds per-release bullet notes; on a fresh start the app compares the stored `last_seen_version` against the current versionName and shows a one-time AlertDialog listing everything newer (numeric version compare, so 1.0.10 > 1.0.9; fresh installs just record the version silently). The Play **In-App Review** flow fires on the 5th session and every 10th after that — 8 s after a fresh start, never stacked on the What's New dialog, skipped in debug builds, and a silent no-op on non-Play installs (`com.google.android.play:review:2.0.2`). Add a `WhatsNew` block per release. |

Verified facts about the origin-matching rules used for the injection
(from the androidx.webkit reference): `https://yakkamon.com` matches only the
apex host, `https://*.yakkamon.com` matches subdomains — both are registered.

## Portrait UI overlap — diagnosis (measured via chrome://inspect over adb)

Debug builds enable `WebView.setWebContentsDebuggingEnabled(true)` (gated on
`FLAG_DEBUGGABLE`, never active in release), so the live DOM can be inspected
with Chrome DevTools / raw CDP (`adb forward tcp:9222 localabstract:webview_devtools_remote_<pid>`).
Measured on the real page at 384×832 CSS px:

| What looks overlapped | What it actually is | Handling |
|---|---|---|
| Clock timers half off the right edge, dark pills clipped at the bottom-left, the "SAFARI ZONE" sign behind the left rail | **Canvas-drawn game-world content** (`elementsFromPoint` returns the `<canvas>`) — world-space objects at the edge of the visible map slice. Identical behaviour in normal landscape play. | Inherent to the game; nothing to adjust from the app. |
| Right-side controls overlapping the item bar, or Items clipped off the left edge | **Genuine portrait-only DOM collision**: the centred tray grows from 248 to 304 px when the orb is present. The old fixed `margin-left: -64px` then puts Items at x=-24 on a 384 px viewport. | Fixed in `orientation-override.js` (portrait only): measure the actual tray (including optional enlargement), pin it to the safe HUD left edge, and cap its contents' zoom to leave a 4 px gap before overlapping right-side controls. The right cluster retains its 0.78 zoom. Moved-clock fixed gear and chat buttons are included in the fit; landscape clears the tray overrides. |
| `99+` count badges touching the moon `04:35` timer | The game's own bar layout — identical Tailwind base classes in landscape (the `lg:`/`xl:` variants never trigger at either width). | Their design; left untouched. |
| The overworld's bottom action row — hint bubble plus the Move / Dig up / Done options — with the extra options cut off at the right screen edge | **Genuine portrait-only DOM overflow**: the hint bubble carries the game's landscape `min-width` (266 px) and the options are fixed-width (51/51/65 px), so the row needs ~465 px inside a 348 px content box at 384 px and simply runs off screen. | Fixed in `orientation-override.js` (section **4c**, portrait only): measured in the same pre-paint pass as the tray fit — row gap drops to 8 px, the hint bubble gives up space first (down to a 55% floor, its text re-wraps so the font size never changes), and the options zoom by only what is left over (floor 0.5). Landscape and rows that already fit keep the game's own layout, with every override cleared. |
| The battle's bottom-right settings gear rendering over the centered Fight button | **Portrait-only CSS miss**: the narrow-portrait battle HUD block pins the control row (`right-3 bottom-2`) to the full width and centers its content, but only re-anchored the second child (`:nth-child(2)`), while the live control - the gear - is the row's first child; the absolutely-positioned button therefore kept its auto offsets and fell into the centred slot, right on top of the centred Fight button. | Fixed by pinning **only the settings-gear button** (`[data-yak-battle-hud] > div.absolute.right-3.bottom-2 > :nth-child(1)`) in the shared portrait battle HUD block: `position: absolute; right: 0; bottom: 0; width/height 40px`. No row-level or `> *` rules are emitted, so nothing else — the Fight button or the separate world-overlay "+" markers — can be matched; Fight stays centred, gear bottom-right. |
| The battle's "+" select-a-Yakkamon markers floating off the player's empty dirt spots (and over the enemy line) | **A genuine portrait-only coordinate-space bug in the game, not a gear side-effect**: `syncEmptySpots()` computes each player spot in *world* space (`homeOf("player") - lineStep * slot`, the same space the world overlay projects from) and the HUD paints it straight onto a fixed, unzoomed body-level portal as CSS `left/top`. That only matches the canvas while the world draws 1:1 (landscape); in portrait the world renders at `--yak-world-zoom` (384/640 = 0.6), so the portals kept world coordinates — low and to the right of the spots they mark. | Fixed in `orientation-override.js` (section **4d**, `yakFitSpotMarkers()`, run from the same `yakFitWindows` pass): each `img[class*="animate-spot-plus-hover"]`'s fixed wrapper gets `zoom: var(--yak-world-zoom)` — the exact treatment `[data-yak-world-overlay]` already gets — which scales the portal's anchor point *and* its glyph with the world, landing the marker on the spot that opens "Choose your team". The game still owns `left/top` (never rewritten), landscape (zoom 1) removes the property, and non-portal wrappers are skipped. Verified on device by tapping two projected anchors: both opened "Choose your team". |
| Our settings gear over the currency chips (and near the camera cutout) | Our overlay, anchored `top|end` under the chips. | Moved to `top|start` + inset-aware margins (padded by systemBars/cutout like the game's own HUD). |

Note: CDP `Emulation.setDeviceMetricsOverride` is ignored by this WebView
build, so landscape-baseline comparisons must be done by reasoning about the
anchoring classes (or physically rotating with the lock OFF).

The bottom HUD and popup fitters share one pre-paint mutation dispatcher.
Their own style changes are drained together; separate observers previously
triggered each other indefinitely when a scaled popup and the tray coexisted,
freezing the renderer during Safari transitions. Game mutations, resource
loads, viewport changes, and portrait HUD setting changes still refit both.
Changing a portrait HUD/battle setting replaces the previous document-start
settings script instead of accumulating registrations. Failed replacements
are logged and retried on resume; current-page settings still apply live.
Keep screen on also reapplies on resume, without reloading the game.
Returning to the app re-registers future saved reminders at their original
times, including alarms cleared by a reboot; recovery requires reopening the
app. Disabled and expired reminders are not restored. Notification permission
changes during posting are logged, and a failed test alert is reported as blocked.

## App languages

The Languages settings tab offers System default, English, Spanish, Simplified
Chinese, Japanese, and Dutch. AndroidX AppCompat per-app locales persist the
choice on Android 7–12; Android 13+ uses the platform app-language setting.
System default follows the device locale with English as the fallback.
MainActivity handles locale changes in place, refreshing native labels and
dialogs without rebuilding or navigating the WebView. The game is not translated.
Settings recreate in the chosen language and preserve the selected tab.

All native interface text, release notes, and reminder/channel text use Android
resources. Notification delivery resolves a localized context through
`ContextCompat.getContextForLanguage`, including when only the alarm receiver is
running. Future notifications use the current choice, not the language in effect
when their alarm was scheduled. Existing posted notifications are not rewritten.
Keep every supported translation complete when adding user-visible resources.

## Email-code login

Inside YakBrowser, `email-code-login.js` hides the Google sign-in alternative
and its OR separator before first paint, for both signup and login. Users use
the site's existing emailed-code input and verification/back controls instead.
The override keeps the expected Google placeholder markup intact so the
site's scripts do not fail; it does not change the authentication API or
existing saved sessions. It applies only to the app's injected pages, not
the website in a normal browser. The unsuccessful native Google integration
and its dependencies have been removed.

## Arrival alerts

The WebSocket watcher reads `state.hunting.grounds[id].naturalCallAt` using
`serverTime`. All Safari areas share one saved alarm and one notification:
**New Yakkamon Have Appeared**. If reported timers differ, the earliest valid
future arrival is used. Reopening the app consolidates older per-area alarms
at their earliest saved future trigger time and cancels the old alarms; stale
per-area broadcasts cannot post extra notifications.

Tentative farm reminders use `state.hunting.arrivals.schedule.dueAt`. This is
an opportunity to spawn a visitor, not a guarantee: the notification says
**Check your farm** rather than claiming a Yakkamon arrived. A standing visitor,
removed schedule, or elapsed due time cancels the saved farm reminder when the
next state arrives. The farm timer has its own reserved alarm ID and is
deduplicated independently from the shared Safari timer.

Both kinds use **Yakkamon arrival alerts** and the same notification channel
and exact/approximate alarm setting. Opening the game learns/resyncs timers;
already-scheduled reminders can fire after the game closes, but cannot learn
subsequent server changes without a connection. Approximate alarms may be late.

Run the focused watcher tests with Node.js:
`node --test app\src\test\js\zone-alerts.test.cjs`.

## TODO — Push notifications (phase 2)

> The API at <https://api.yakkamon.com/> has no real data yet, so this whole
> section is parked. Revisit when the site owners publish the API contract.

Planned design (nothing implemented yet):

1. **Transport**: Firebase Cloud Messaging (FCM). The app registers a token and
   sends it to the Yakkamon API (`POST /devices` or similar — TBD).
2. **Delivery**: If the site can push to FCM directly → data messages handled by
   `FirebaseMessagingService`. If not → fallback to WorkManager polling the API
   every N minutes and posting local notifications.
3. **Permission**: Android 13+ requires the runtime `POST_NOTIFICATIONS` consent
   — request it on first launch only after a user action (Play policy).
4. **Click routing**: notification payload should deep-link to
   `https://yakkamon.com/play` (or a specific in-game path) via an intent-filter
   on `MainActivity`.
5. **Dependencies to add later**: `com.google.firebase:firebase-messaging`,
   Google Services Gradle plugin, `google-services.json`.

Questions to ask the Yakkamon team when the API is ready:

- [ ] Auth model: how does the app identify a user/device (account, device token, session cookie)?
- [ ] Endpoints: registration, notification feed, unread counts.
- [ ] Push transport: server-side FCM, or polling-only REST?
- [ ] Rate limits and payload schema for notifications.
- [ ] Is there a websocket/live-update option on the play page instead of native push?

## TODO — Google Play Store checklist

- [x] **Signing**: release signing wired via `signing.properties` (gitignored,
      template committed as `signing.properties.template`). Upload keystore:
      `C:\Users\caleb\Documents\keystores\yakbrowser-release.jks`
      (alias `yakbrowser`; base64 copy for CI secrets:
      `C:\Users\caleb\Documents\keystores\RELEASE_KEYSTORE.base64.txt`).
      **Never** commit either file — both are outside the repo / gitignored.
- [ ] **App identity**: package `com.yak.browser` is **immutable** once published.
- [ ] **Target API**: `targetSdk = 36` (meets current Play requirements).
- [x] **Store listing assets — icon + feature graphic**: generated from the
      owl Yakkamon pixel art into `play-store/`:
      - `play-store/icon-512.png` (512×512 icon)
      - `play-store/feature-graphic-1024x500.png` (1024×500 feature graphic)
      Source art: `C:\Users\caleb\Documents\Yakkamon Fan art\pngs\owl.png`
      (generator script: `%TEMP%\opencode\yak\make-play-assets.ps1`).
- [x] **In-app launcher icon**: also the owl now — adaptive icon with
      `drawable-nodpi/ic_launcher_foreground.png` (432×432 canvas), a purple
      gradient `drawable/ic_launcher_background.xml`, and a `monochrome`
      layer for Android 13 themed icons.
- [ ] **Screenshots + store descriptions**: still TODO (see below).
- [ ] **Privacy policy URL** (required — the app has internet access; also needed
      for the Data Safety form).
- [ ] **Data Safety form**: declare that no data is collected/shared for now
      (update when FCM lands — FCM collects device/usage data on Google's behalf).
- [ ] **Content rating questionnaire** (game-adjacent browser app).
- [ ] **Closed testing**: new personal accounts need 12 testers opted in for
      14 days before production access (current Play policy).
- [ ] **Do**: verify the app works with the site's ToS — if Yakkamon has terms
      about third-party clients, get a nod from the site owners. Also confirm
      WebView-based apps with you are fine under Play's "browser" category
      policies (ours does not wrap other apps or obscure its browsing nature).

## Distribution — GitHub + Google Play (mirrors the SFL-Browser setup)

| Piece | Where |
|---|---|
| Repo | <https://github.com/ispankzombiez/Yak-Browser> (public, `main` branch) |
| Website (GitHub Pages) | `docs/index.html`, served from **main /docs** → <https://ispankzombiez.github.io/Yak-Browser/> (also hosts the privacy policy URL for Play) |
| Release CI | `.github/workflows/android-release.yml` — manual trigger (`workflow_dispatch`); serialized runs; JDK 17; decodes keystore from secrets; builds `assembleRelease`; renames APK to `yakbrowser-v[version]-build[versionCode].apk`; publishes a fresh `v[version]-build[versionCode]` release at the workflow commit and marks it Latest. Historical releases, including the old `latest` tag, are not replaced. |
| Versioning | Increment `versionCode` for each new released build; change `versionName` when changing the display version. The workflow reads both from `app/build.gradle.kts` and rejects any version code that already has a build-release tag, preserving its publication date and APK. |
| CI secrets (Settings → Secrets → Actions) | `RELEASE_KEYSTORE` (base64 of the .jks — copy from `C:\Users\caleb\Documents\keystores\RELEASE_KEYSTORE.base64.txt`), `KEYSTORE_PASSWORD`, `KEY_ALIAS` (= `yakbrowser`), `KEY_PASSWORD` |
| Play upload | Build locally: `.\gradlew.bat bundleRelease` → `app\build\outputs\bundle\release\app-release.aab` (signed with the same upload key). **Always upload that file straight from the build outputs folder** — no copy or rename; Play identifies builds by versionCode, not filename. AAB = "Android App Bundle" (not OBB). |

Release checklist per version: bump versions → push → run the workflow →
download the APK from the `latest` release → build + upload the AAB to Play.

**Status (2026-10-19): v1.0.2 shipped.** ✅ 4 Actions secrets set; `v1.0.0`
released (v1.0.0's versionCode 1 was already taken on Play, so version codes
kept climbing per app — v1.0.1 = 2, v1.0.2 = 3). v1.0.2 fixes the wide game
windows (Workshop/Shop/Squad/Quests) in portrait: section 5 of
`orientation-override.js` reveals the game's `sm:`-hidden detail column and
fits each modal via design-width + transform. Signing cert SHA-256
`84bb69a7…d9ed4` = the local upload key everywhere. Pages live. Remaining:
the Play Console submission itself (AAB + store listing + screenshots).

**Status (2026-10-19, later): v1.0.3 (versionCode 4) in progress.** New since
v1.0.2 — (1) floating button is now a proper **gear icon** (Material cog,
white fill + dark outline, alpha 0.65, layout tint removed); (2) **"Settings
access"** toggle hides the floating gear (default OFF); (3) two universal
settings entry points so the gear can be safely hidden: the **static
long-press "Settings" shortcut** (all launchers) and the **"Configure in
&lt;app&gt;"** row on Samsung's App info page via `APPLICATION_PREFERENCES`
(proven SFL-Browser pattern — full round-trip verified on device:
gear → settings → toggle ON → gear hidden → App info row → settings →
toggle OFF → gear returns). Gotcha hit on the way: framework attrs are
`android:shortcutShortLabel`/`shortcutLongLabel`.

**Status (2026-10-19, later still): v1.0.4 (versionCode 5).** New since
v1.0.3 — (1) **"Reload game"**: settings row + a second static long-press
**"Reload"** shortcut (`com.yak.browser.action.RELOAD` → `onNewIntent` →
`webView.reload()`; the settings row sets `pending_reload`, consumed by
`onResume` → `recreate()`, so it works from every entry point) — freeze
recovery without killing the app; (2) **About section**: version
(`PackageManager`), Privacy Policy (Custom Tab), support (`mailto:`);
(3) **"Keep screen on"** toggle (default ON); (4) **generic window-fit
safety net** — section 6 of `orientation-override.js`: any full-viewport
overlay section 5 doesn't claim that overflows portrait gets scale-to-fit.
Critical detail: the fit is **self-correcting** (scale → re-measure the
visual rect → shift to centre) because the game scroll-locks layers around
its own modals, which offsets fixed-position children — a single-pass
translate computed from layout metrics landed a synthetic 340×1900 overlay
at y = −298 px; the two-step version lands it exactly centred
(`{l:118, t:4, w:147, h:824}` on the 384×832 viewport, verified via CDP).
The user live-tested the release during verification (flipped "Settings
access" ON themselves — the hidden-gear flow worked without prompting).

**Status (2026-10-19, latest): v1.0.5 (versionCode 6).** (1) **In-App
Review**: fires on session 5 then every 10th (8 s after a fresh start, never
on top of the What's New dialog, skipped in debug; silent no-op off Play —
it cannot be exercised on the sideloaded debug build, verify from a Play
install). (2) **What's New sheet**: `WhatsNew.kt` changelog (add a block per
release), one-time dialog after an update listing everything since the
stored `last_seen_version`; fresh installs record the version silently.
Testing trick: `run-as com.yak.browser.debug sed -i` the prefs file's
`last_seen_version` back a version, force-stop, relaunch — the dialog
appears, then verify it does not reappear on the next launch.

**Status (2026-10-19, latest): v1.0.6 (versionCode 7) — portrait-native
window rewrite.** Section 5 of `orientation-override.js` no longer forces
the 640px design width + scale for known windows. New flow per modal:
(1) **stack** — if the shell has the game's `max-w-4xl` wrapper with a
`hidden … sm:flex` detail pane, set `flex-direction: column` on the wrapper,
reveal the pane at `display:flex`, pin the surviving column to `width:100%`
and give the modal `overflow-y:auto` (refs stored on `modal.__yakStack`);
(2) **measure** — content may end exactly on the screen edge (a full-bleed
shell's content column does: right == vw); only real spill past
`vw + 4px` counts, cards keep the old `vw - 4` breathing rule; (3) if it
fits → mark `native` (stacked windows **and** full-bleed mobile shells —
section 6 leaves `native` alone); if not → revert the stack exactly and
fall back to the old 640-width + scale path (mark `s=…`). A guard
re-runs the flow when React replaces our styled node while the mark
sticks (`document.contains(modal.__yakStack.wrapper)`). Section 5b
(`@media (max-width: 639.98px)`, `#yak-portrait-polish` style): the game
has **no portrait design for some landscape rows** — Dojo challenge cards
crush their text to ~50px (sprite + button eat the row), so cards get
`flex-wrap` + full-width + description on its own line; header tab strips
get their own row because each tab computed to ~43px while "Achievements"
needs ~63px (pills overlapped at 360). Header result: title top-left,
close X pinned top-right (`margin-left:auto`), tab pills in a full-width
row below. Gotcha baked into a code comment: the close wrapper's token
is `mr-1.5` and a `.mr-1.5` class selector is a CSS **parse error** (a
dot mid-identifier silently kills the whole rule) — use
`[class*="mr-1.5"]`.
**Privacy policy**: canonical page is `docs/privacy.html` (linked from the
About section via `PRIVACY_URL` in `SettingsActivity.kt`, and the Play
Console data-safety form should use the same URL);
`docs/index.html` still carries a copy of the policy text — update both
if the policy ever changes.
Result on the S8 test device (360×740, DPR 3): all five windows
`mark=native scale=1`, minTap 12.6–20px, minFont 8–9.5px (was
`s=0.550`, 6.9px, 4.4px). Everything verified per-window with CDP
inventory (`data-yak-fit` mark + rect + min tap/font). Notes: Trade does
not respond to any click (likely API-gated, API down); the game ships an
in-app "new version ready" dialog (small dialog → `noscale` ✓, accept it
to reload the game — a fresh load also picks up new game code, which is
why the S8's game build differed from the older device's).

**Status (2026-10-20): v1.0.7 (versionCode 8) — clean-slate launch (the
app always lands on the site's public "Thank you for trying the Project II
beta" page).** Full root-cause chain of the returning alpha, established
with CDP on the S8 plus raw fetches from a PC:
(1) the site's `/play` HTML is byte-identical everywhere (sha256
`11562017…`, 25081 B) — even the service worker's copy matches the live
network bytes; (2) the boot script `assets/play-BHDsZFFI.js` decides:
`I() || x() ? E() : (poke + $())` where `I()` is always false (hardcoded
non-empty API URL) and `x()` = `matchMedia('(display-mode:
fullscreen|standalone)')`; (3) **Android WebView reports `display-mode:
fullscreen = true`** (Chrome tabs report `browser`), so every in-app visit
took `E()` — which deletes all `[data-beta]` nodes (the entire thanks
page) and mounts the defunct game client, which then registered the
service worker and re-created the zombie cache loop. The app-side fix:
**`assets/beta-guard.js`**, installed as an always-on document-start
script (independent of the orientation lock, `installBetaGuard()` with an
`onPageStarted` eval fallback) that shims `window.matchMedia` so any
`display-mode` query answers like a normal browser tab — and that is ALL
it does. **Cache policy (user decision, clarified 2026-10-20 — final):**
caching is the SITE's call, always: HTTP cache headers honored as-is and
a service worker the site itself installs is never touched (an earlier
always-on SW-unregister/caches.delete in the guard was removed for this
reason — the zombie loop was caused by the display-mode mount, not by
caching itself). The only cache intervention is a **fresh-install-only**
first-run wipe (+ `allowBackup="false"` blocking backup restores): a
fresh install must start empty so no pre-filled cache can show pages
before the site would, while **upgrades are never wiped** — the player's
session and cache are kept, and if they lack access *the website*
blocks them, not the app (`hasPriorLaunchState()` distinguishes the two:
any prior `session_count`/`last_seen_version` → mark the schema and keep
everything). Plus the fresh-install storage purge (schema 4): native `clearCache` +
`removeAllCookies` + `WebStorage.deleteAllData`, then a JS-free
`https://yakkamon.com/robots.txt` probe (the site **root** still serves
the alpha shell — never use it as a probe) whose page finish runs
`PURGE_FINALIZE` (await unregister + cache deletes → `location.replace`
home). Manifest got `android:allowBackup="false"` +
`fullBackupContent="false"` so a restore can never re-introduce filled
WebView storage. Verified on the S8: `fullscreen:false browser:true`,
`bodyClass:""` + `betaNodes:6` + `reactChildren:0`, `swCount:0`,
localStorage/cookies empty, DOM text = "Thank you for trying the Project
II beta…", screenshot pixel-correct in portrait.

**Login row + reload semantics (same release):** settings gained a
"Login" row (key `login`) that hands
`AppPreferences.requestOpenUrl(LOGIN_URL = "https://yakkamon.com")` to
MainActivity (flag consumed in `onResume`, https-only) — the sign-in page
loads in the app WebView, same origin as /play, so a session written
there is seen by the site's own gate on the next /play load (`$()` →
`fetch /auth/beta-access` — API verified alive: HTTP 401 on a bad
token). The site root is a plain static login page (no display-mode
checks, no React mount, no SW registration), so the beta-guard is inert
there and the login UI works normally. **"Reload game" always lands on
/play**: the pending-reload flag is now consumed in `onCreate`, which
skips `restoreState` and loads `HOME_URL` (before, `recreate()` restored
whatever page was open — reloading after login stayed on yakkamon.com
root); `onResume` only peeks (`isReloadRequested`) to trigger the
rebuild, and the long-press shortcut's raw `webView.reload()` was routed
through the same flag+recreate path so every entry point agrees.

**Removed (v1.0.17):** the "Login" settings row and its one-shot URL
hand-off are gone — `KEY_PENDING_URL`, `requestOpenUrl`,
`consumeOpenUrlRequest`, the `login` preference and its four localized
titles/summaries were dropped in `8446665`. The reload semantics above
still apply; the sign-in page is reached by the site itself, not by a
settings row. The 1.0.8 "What's New" bullet advertising the row was
removed from all five locales at the same time. `email-code-login.js`
(which hides the site's Google sign-in alternative inside the app) is
unrelated to that row and is still injected.

**Status (2026-10-20, later): v1.0.8 (versionCode 9) — the Play release.**
v1.0.7 (versionCode 8) was never published (no GitHub release exists), so
everything since v1.0.6 ships as 1.0.8: display-mode guard + Login row +
reload-to-/play + fresh-install-only purge + site-owned caching, one
build. WhatsNew split accordingly: the "official Yakkamon page" bullet
stays under 1.0.7, the Login/reload/clean-slate bullets live under 1.0.8
— a 1.0.6 updater sees all four bullets, each exactly once. *(The Login
bullet itself was later removed from all five locales when the settings
row went away in v1.0.17; the other three remain.)*

**Same day, later: minSdk 26 → 24 (Android 7.0).** Two more test devices
(Verizon SM-N920V Note 5 and SM-G930V S7) run stock Android 7.0 / API 24
and reject minSdk-26 builds with `INSTALL_FAILED_OLDER_SDK`. Audit was
clean: no API>24 usage anywhere in app source (no `Build.VERSION`,
`java.time`, or notification channels; the `onRenderProcessGone` override
is dead-but-harmless pre-26 — the framework never dispatches it — and
`setWebContentsDebuggingEnabled` is API 19); every dependency declares
minSdk ≤21, so the manifest merger passes. 1.0.8 (VC9) AAB rebuilt with
minSdk 24 and verified visually on all three phones — thanks page,
gear, parade, portrait layout correct on 7.0, 9, and the S24's 16.
Caveat: those two 2017 phones carry WebView 61/63 (never updated since
2017); install Play's Android System WebView update before judging the
site's own modern JS on them — the server-rendered thanks page is fine.

**Portrait monster-popup fix (presentation-only, app-injected).** The
monster info card ("Spudling" popup: name, type, task, stamina, View
details, red ✕s) was nearly unreadable/untappable on phones. Root cause
in the game bundle (`main-CMZkoge-.js`, constants `Es`/`E0`/`Iq`): the
anchored-card system applies Tailwind `scale-[0.45] md:scale-100`, so
every viewport under 768px — i.e. all phones — gets cards at 45%
desktop scale; the w-6 (24px) round red buttons (card close + inline
cancel-job) shrink to ~11px. Fix ships as
`assets/portrait-popup-fix.js`, injected always-on alongside the beta
guard (document-start, `onPageStarted` fallback). Tailwind v4 compiles
that arbitrary scale to the NATIVE `scale` property (separate from
`transform` = the `info-pop-in` entrance, and `translate` = the
above/below anchor), so the fix is one portrait-scoped rule:
`[class*="scale-[0.45]"] { scale: 1 !important; }` (the `!important`
beats the equal-specificity site rule, which loads after ours) — this
gives phones the exact desktop card. Second rule widens only buttons
inside these cards via `min-width: 32px` (min-width so wider buttons
like "View details" are unaffected). Landscape keeps the site's own
behavior. The collapsed (i) button also gets `width: 36px` (its class
substring `p-2 active:translate-y-0.5` is unique in the bundle; round
art + glyph are %-sized off the inner span, so one width scales it all)
— first cut was 48px/2x, trimmed 25% after a look on device: 36px
(1.5x original) stays proportionate to the sprite. Verified on the S24
Ultra: card renders at desktop size in portrait, both ✕s easy to tap,
(i) open → card → close → reopen cycle works. When the site ships its
own responsive popup fix, delete the asset + the three MainActivity
references.

**Scaled-window placement fix (wrong spot / wrong size, intermittent).**
User screenshot: the catch/"{name} joined your team!" celebration modal
sat bottom-left, clipped off-screen left, and visibly smaller than
intended. Mechanism (orientation-override.js section 5):
- The celebration uses the standard modal shell (`Vt` backdrop =
  `flex items-center justify-center`, `Wt` = `w-full max-w-[32rem]
  animate-modal-in`), NOT the `max-w-4xl` two-column windows section 5a
  was built for, so nothing stacks and — on the pass that claimed it —
  the mount-time measurement reported overflow (its contents FLIP in via
  WAAPI over ~600 ms; rects measured mid-flight are garbage) → section
  5c claimed it one-shot: `width: 640px !important` (clamped by
  max-w-[32rem] to 512) + `translate(tx,ty) scale(s)`.
- 5c's math assumed the layout box starts at (0,0): `tx = (vw−640·s)/2`
  and `ty = (vh−naturalH·s)/2`. But the backdrop flex-centres the box at
  a NEGATIVE offset (≈−92px at 512 width), and `items-center` had
  already centred it vertically — so the translate double-centred:
  visual left = −92+4 (clipped), visual top = layoutTop+ty (pushed to
  the bottom), and the scale was computed against 640 while the actual
  box was 512 (too small). Section 6 had the layout-rect correction step
  since day one; 5c never got it. The user saw it "sometimes" because
  only false-overflow claims (animation-timing dependent) reach 5c.
- Fix: shared helpers in the outer IIFE. `yakPlaceScaled(modal,vw,vh)`
  clears the transform, reads the pure layout rect, then centres/scales
  (min of width/height ratios, clamped to 1) from that rect — correct at
  any layout offset; both section 5c and section 6 now use it. Both
  sections re-place `s=`/`generic-s=`-marked windows on EVERY pass
  (idempotent), so a mid-animation claim self-corrects once settled and
  viewport changes are followed. The original bounded animation wait
  has since been replaced by the pre-paint fitting described below.
- Follow-up on the caught/celebration popup: the generic fit still waited
  for the entrance animation, visibly shrank the card after it appeared,
  and failed to reserve space for its negatively offset close button.
  Section 4b now identifies this card by its info-column and nickname-input
  structure (not English text), claims it as `native` in a document-start
  MutationObserver before paint, and applies scoped portrait CSS.
  The viewport-bounded card stacks info above skills at native text size,
  keeps a scrollable body and skills list, and puts the nickname field
  and action buttons on separate footer rows. Close-button clearance is
  reserved outside the card. Its outer entrance scaling is suppressed;
  decorative child reveals remain. The fixed, viewport-capped height
  avoids recentring as content animations complete. The sprite panel
  reserves top padding and grows for taller sprites, with sprite width
  capped so stacking the info column cannot push the creature into the
  title. Close-button height and nickname-label space are reserved even
  before images/fonts load. Landscape restores the game's original
  layout; other windows retain the shared fitter.

**Pre-paint menu and popup fitting (follow-up).** Sections 5 and 6 no
longer wait for entrance animations or run on 800 ms polls/60 ms delayed
observers. A shared document-start MutationObserver watches the document,
including a React root mounted later, and runs both fit passes before
paint. ResizeObserver, resource events and font events handle subsequent
content changes; our own style writes are drained to avoid feedback.
Finite entrance/FLIP animations that change geometry are finished before
measurement, while opacity-only fades, decorative loops and the catch
card's own reveals remain intact. Outer-window geometry transitions are
disabled so fitting itself cannot animate; child control transitions
remain unchanged. A window whose images or fonts are
still loading is hidden until it can be fitted and shown at its final
size; a logged three-second timeout prevents stalled resources from
permanently hiding the UI. Genuine full-viewport shells retain native
scrolling; oversized plain cards are not misclassified as full-bleed
merely because they exceed the viewport. Squad's previous settled layout
is preserved, but its columns and controls now use that layout from their
first visible frame.

**Battle scene alignment (follow-up).** The widened camera renders a
460 px logical scene into a 384 px phone viewport, but battle health bars
and placement markers were still using unscaled scene coordinates.
Additionally, the generic popup fitter mistook a right-edge health bar
for an overflowing dialog and recentered it at a different size.
World-coordinate `pointer-events-none fixed` layers are now excluded
from modal fitting and zoomed using the canvas's current logical width.
Their original positions remain untouched, and any previous generic fit
is removed. The existing document-start observer updates this projection
before paint when scene nodes or renderer dimensions change; screen-space
HUD, menu backdrops and menu titles are not projected.
In narrow portrait battle HUDs, the placement instruction gets its own
row below the timer/speed controls, Fight is centered at the bottom,
and settings stays at the right. Landscape retains the game's layout.
These changes affect presentation only, not battle placements or actions.
World layers are recognized by pixel-positioned, horizontally centered
flex anchors rather than their stacking level. Opening the Yakkamon
picker lowers the battle layers from `z-50` to `z-30`; this must not
remove their projection or let the dialog fitter claim health bars again.

**Three-per-side battle camera fit (follow-up).** Six positions spaced
96 logical pixels apart put the outer centres at -10 and 470 in the old
460 px viewport. Battle scenes now use a 640 px minimum logical width,
with proportional height, retaining the game's below-768 art tier.
The document-start camera script hooks Phaser's public
`Scenes.Systems.start` lifecycle when its namespace is exported, and
resizes the renderer before `DuelBattleScene` creates its sprites.
The farm and safari restore their previous 460 px minimum; starting the
separate React UI scene does not change the active world's camera.
Landscape is unchanged. DOM world overlays continue to use the canvas's
logical width, keeping health bars, effectiveness labels, and picker
markers aligned. No battle lineup, combat, or saved zoom settings change.

**Optional top-vs-bottom battles.** The default-off `top_bottom_battles`
setting puts enemies in an upper horizontal row and the player's team
in a lower row in portrait. This mode uses the actual viewport rather
than the extra battle camera widening, so sprites and health controls
remain at native size. Native slot order, empty-slot picking, dragging,
combat targeting, and home anchors are retained. The ground lanes and
backdrop move with the rows; melee movement uses the vertical axis, and
ranged flight planning uses vertical separation without changing damage
or orders. Sprites and controls remain upright.
The saved preference is published at document start alongside the HUD
settings. Changing it applies immediately in preparation, without a
reload or lineup changes. Once combat starts, the current formation is
kept until the next battle. Landscape and farm layouts remain unchanged;
turning it off restores the side-by-side battle camera.

**Settings tabs and next battle challenge alerts.** Settings now separates
Main from Notifications, retaining all existing preference keys and values.
Arrival alerts, the default-off `battle_notifications` toggle, exact timing,
and the sample notification are all in Notifications. Exact timing remains
available when either arrival or battle alerts are enabled.
`battle-alerts.js` reads the Battles view's committed React timer model
(`nextBoardAt` and server-adjusted `now`) rather than parsing countdown text
or duplicating the site's daily-refresh rules. Open Battles to learn the next
refresh. A single persisted Android alarm can notify while the app is closed;
the receiver does not schedule further refreshes. New battle timer reports
are accepted only while MainActivity is resumed, so a background WebView
cannot silently chain tomorrow's alarm. Open Battles again to learn and arm
the next refresh. When Battles reports a finished catalogue or no timer, it
cancels the reminder; leaving the menu does not. Battle alerts have their own Android
notification channel and do not depend on arrival alerts. Approximate timing
can be delayed by Android; exact timing requires the existing alarm permission.

**Defaults, portrait warning, and permission control.** Main toggles default
off in both the preference XML and AppPreferences; notification defaults are
unchanged. Upgrades do not reset saved selections. Switching orientation lock
from off to on requires confirmation that forcing portrait may have unforeseen
effects for which the development team is not responsible. Cancel/back leaves
the setting off; Continue enables it. The warning is a DialogFragment so it
survives activity recreation.
Notifications includes a Grant notification permission row with an Enable
button while permission or app-level notifications are blocked. Granted is
disabled and faded when Android allows notifications. State refreshes after
permission results and returning from system settings. Previously denied
permissions and app-level blocking route to Android notification settings;
Android 7 uses App info. This control does not change alert toggle selections.
Focused Android UI tests use Robolectric without changing device permissions:
`.\gradlew.bat testDebugUnitTest --tests com.yak.browser.SettingsActivityTest`.

**Initial unofficial-app disclaimer.** MainActivity shows the existing
unofficial/independent-community, no-affiliation/no-endorsement
disclaimer until the user presses I understand. A persisted acknowledgement
suppresses it on subsequent launches, including upgrades; existing installs
without that acknowledgement see it once too. A DialogFragment preserves the
unacknowledged popup across recreation. Update notes, notification permission
requests, and the rating timer start only after acknowledgement.
Test startup sequencing and settings together with
`.\gradlew.bat testDebugUnitTest --tests com.yak.browser.MainActivityTest --tests com.yak.browser.SettingsActivityTest`.

**PvP See all lists.** Leaderboard, Rivals, and History share a fixed-width
list/detail wrapper that left only 32 px for the detail card on a 384 px
phone. The portrait shell fitter now recognizes that wrapper while loading
and after details arrive. It stacks a full-width, internally scrolling list
above a full-width, internally scrolling detail card, wraps the filter/rank
controls, and gives an empty/loading list the full available height.
The existing pre-paint/resource settling applies; no extra scaling, timers,
or changes to leaderboard, rivalry, battle, or replay actions are introduced.
Landscape retains the site's side-by-side layout.

### Portrait gym/battle camera fit — leftmost Yakkamon cut off (v1.0.9)

- Symptom: on the gym challenge screen (farmhouse → Find Gyms → visit →
  Challenge), the player's bench column — unplaced team members, stacked
  left of the battle field — rendered partly or fully off-screen at the
  left edge; the user's leftmost monster was cut in half.
- Mechanism (bundle `main-CMZkoge-.js`): the game boots Phaser with
  `scale: {mode: NONE, width: innerWidth*Se, height: innerHeight*Se,
  zoom: 1/Se}` (Se = `Clamp(round(dpr),2,4)`, i.e. 3 on a 1080p/450dpi
  phone) — so the camera slice is exactly `innerWidth x innerHeight`
  CSS px, fixed at boot. The battle layout `Tp({width,height,safe},
  field, rosterLen, trayKinds, enemyReserves)` CENTRES the field in the
  safe width and puts the player bench to the LEFT
  (`p = r - D2 - L2*y`, odd roster indices one more `OW` further left).
  At the portrait width (384 CSS px on the S24 Ultra) the field eats
  the width and the bench goes negative-x (measured: girl's HP bar
  clipped at screen x=0, world x≈-15). Landscape phones (768–832) fit
  by design — this is a portrait-only failure.
- Live resize does NOT re-run the battle layout in practice on this
  engine (`t()` → `scale.resize` fires, but the net effect observed via
  CDP was only the canvas box changing, not a re-layout), so the fix
  targets the BOOT path: the whole scene is created from the values the
  page sees at boot.
- Fix (`assets/orientation-override.js`, new first section, portrait +
  orientation-lock only): JS readers of `innerWidth`/`innerHeight` are
  told the viewport is at least **460 CSS px** wide, with the height
  scaled in exact proportion (`460/realW`) so the canvas downscale
  stays uniform (~83% on the 384 px phone, ~89% on narrower ones). The
  decision is made **lazily per read** from
  `documentElement.clientWidth/Height` — at document-start the layout
  isn't done (clientWidth is 0, and the pre-parse fallback width is
  980), so an eager check sees "wide enough" and silently skips the
  spoof; before layout the captured pre-parse size is reported
  unchanged. A `canvas { width:100%!important; height:100%!important }`
  rule (appended on first read) pins the canvas back over the real
  viewport; Phaser's inline canvas style loses to `!important`. Tap
  mapping stays correct because Phaser maps input through
  `getBoundingClientRect` (verified live: taps hit the right buttons).
- All of this script's own fit sections (4/5/5b/6) now read the REAL
  viewport via `documentElement.clientWidth/Height` instead of
  `innerWidth` — they would otherwise have seen 460 and computed every
  window fit ~15% oversized.
- Tuning: 442 (k≈1.15) = girl visible but ~4 CSS px from the edge;
  480 (k=1.25) = comfortable 23 px margin but noticeably zoomed out;
  **460** chosen: ~13 CSS px margin on the S24 (~18 px on narrower
  phones) at ~83% zoom. `rh(460)=1` keeps the art tier at 1 (must stay
  below the 768 tier boundary).
- QA: `assets/debug-camera-test.js` (injected only on FLAG_DEBUGGABLE
  builds via `MainActivity.installOrientationOverride()`, never in the
  release app) mirrors the same spoof with a tunable factor in
  `localStorage['yak_k']`; it no-ops when the shipped spoof is already
  active. Note `Page.addScriptToEvaluateOnNewDocument` silently no-ops
  on these old WebViews — test scripts must be app-injected.

### Portrait HUD settings - independent clock position and bottom-bar size

Two independent, opt-in, portrait-only settings: **Move clock** moves the
clock into a top corner (Left or Right, chosen in a sub-option shown while
the toggle is on); **Enlarge bottom bar** controls item-bar enlargement. Both dormant CSS assets
are injected with the beta guard (`betaGuardEffective()` in MainActivity)
and use separate `data-yak-clock-tl` (+ `data-yak-clock-side`) / `data-yak-bar-lg` attributes on `<html>`.
MainActivity applies both saved values at document-start and updates them on
resume without reloading. Both default to **false**; landscape is unchanged.
The bar setting reuses `enlarge_bottom_bar`, preserving any previously saved
independent value rather than inheriting the clock setting.

**Move clock** (`assets/portrait-clock-fix.js`, attrs
`data-yak-clock-tl` + `data-yak-clock-side`, prefs `clock_top_left` + `clock_side`)

- Structure: GROUP = `div.absolute.bottom-3.right-3.flex.items-center`;
  children = INNER `div.flex.items-center` (clock pill + the two icon
  imgs) and the site's gear `BUTTON.pointer-events-auto.-m-2.p-2`.
- Two gotchas baked into the constants:
  1. `position: fixed` inside a transformed ancestor anchors to THAT
     ancestor - putting `transform: scale()` on GROUP made the fixed gear
     resolve against the scaled box and dragged it into the clock
     cluster (measured [72,3,53,52]). Fix: GROUP gets `position: fixed`
     (screen space - the right pill row is screen-stable while the HUD
     frame drifts with safe-area changes), the scale lives on INNER only,
     gear stays viewport-anchored bottom-right.
  2. The app applies `zoom: 0.78 !important` in document-start CSS for the
     portrait group (including the moved clock). The old two-second JS poll
     applied it after the HUD was already visible, causing a size/position
     jump. All lengths are in GROUP's LOCAL units (screen px / 0.78).
- Geometry (S24 Ultra, CSS 384x832), validated live over CDP:
  - GROUP fixed top 17.95, left or right 5.13 -> renders y=14 / x=4 from
    the anchored edge: the top row, level with the location title
    (panel y=14..63). Left mode nests the cluster top-left while section
    4e of orientation-override.js slides the title cluster right
    (`right: 36px`); right mode mirrors it (title slides to `left: 36px`,
    clock owns the top-right above the resource stack, which 4e drops to
    y=72 in both modes). The side attribute is missing-safe (defaults to
    the base left placement).
  - INNER `scale(1.2)` with transform-origin following the anchored
    corner (top left / top right): natural ~23px row -> 28px, level with
    the home/inbox buttons (27). A fixed origin grows the scaled row past
    the screen edge in right mode (measured: rain icon to x=398 > 384),
    hence the per-side origin.
  - Gear BUTTON keeps the chat bubble's footprint: width/height
    62.82/61.54 (renders 49x48), padding 15.38 (12), img 32.05x30.77
    (25x24), right 5.13 (4), bottom 10.26 (8) -> box at x331 = chat's x
    (centered under it), glyph bottom 812 = its original height from the
    screen edge.
- Caveats: if "Settings access" ever shows the app's native floating
  gear (window top-left) it overlaps the moved clock row - that toggle
  is off on the reference device. Constants are S24-specific; on other
  phones re-measure (the site's zoom factor could differ too).

**Enlarge bottom bar** (`assets/portrait-bottom-bar-fix.js`,
attr `data-yak-bar-lg`, pref `enlarge_bottom_bar`)

- Tray = `div[class*="absolute bottom-0 left-1/2"]` (Items button + the
  row of useable-item slots), natural `[4, 761, 248, 58.64]`.
- `transform: scale(1.18)` origin `left bottom` (left edge pinned, grows
  rightward/upward): -> `[4, 751, 292.6, 69.2]`, right edge 252 -> 297;
  the right-side chat/gear column sits at x=331, so ~34px clearance is
  kept. Tailwind v4 compiles this tray's sizing to native width/height
  (h-13.5 etc), and the tray carries no site transform of its own, so
  the added transform layers cleanly.
- Verified over CDP: OFF = 58.64 (original), ON = 69.2, survives
  `location.reload()` (attribute re-applied in onPageStarted), OFF again
  reverts. Enlargement and clock position can be switched independently.
- These are reference measurements for the older 248 px tray. The portrait
  orientation script now caps the contents' zoom using the measured available
  space, including the orb and the current clock position; enlargement is
  retained only where it fits without clipping or overlapping other controls.
- HUD styles are installed at document-start. The portrait tray is left-anchored
  in CSS and remains invisible only until its first successful measurement.
  A MutationObserver fits it at React mount before paint; external-control
  ResizeObserver notifications, resource/font loads, and viewport changes
  keep it fitted without a two-second polling delay. The fitter discards its
  own DOM mutation records and does not resize its ResizeObserver targets.

## Material bin alerts

Bin alerts are opt-in per installed bin under Notifications. An empty target
means the bin's current capacity; a custom whole-number target is constrained
to that bin's capacity. The global push switch and Android notification
permission still apply. Bins and targets are separated per player using a
SHA-256 account identifier computed locally; raw account identifiers and bin
data are not sent to YakBrowser servers.

`bin-alerts.js` reads the game's live client store without dispatching actions.
It locates the already-loaded game module and validates the shapes of the
game's bin-list and capacity functions before calling them. If a site update
changes those adapters, the feature fails closed rather than inventing a
capacity. The watcher reports only the bin IDs, kinds, total amounts, capacities,
observation time, and hashed player identifier over the existing local bridge.

The game does not expose a full-at clock. `BinNotifier` estimates from at least
three observations spanning a minute, using a rolling 30-minute window. A bin
must be increasing; a collection or upgrade clears its production history.
Alerts use the bin name as their title and say *Estimated: [target] reached*,
because resting, hauling, consumption, changing workers,
and other game activity can change the rate while the app is closed. One alert
is sent per target until the amount drops or the target changes. Android may
delay inexact alarms, and estimates are limited to seven days. The site's
production rules can stop a crop harvest with some capacity still unused, so
the numeric capacity target is not a guarantee of reaching that amount.

## About tab links

The About tab (its own settings tab, `about_preferences.xml`) carries four
external rows in addition to version / privacy / support:

| Row | Key | URL |
| --- | --- | --- |
| Official Discord | `about_discord` | `https://discord.gg/yakkamon` |
| Official Docs | `about_docs` | `https://docs.yakkamon.com/` |
| Yak-Helper | `about_helper` | `https://ispankzombiez.github.io/Yak-Helper/` |
| SFL-Browser | `about_play_store` | `https://play.google.com/store/apps/details?id=com.sfl.browser` |

The three site rows reuse the privacy row's Custom-Tab `openUrl()` path
(browser fallback, `no_browser_found` toast). The Play Store row deliberately
does **not**: a Custom Tab cannot render a store listing, so it fires a plain
`ACTION_VIEW` (`openStoreUrl`) and lets the Play Store app — or the browser —
resolve `com.sfl.browser`.

## First-run account question

On the first open of a fresh install the startup chain is
**disclaimer → account question → What's New → notification permission**:

- `StartupAccountPromptDialog` asks *"Do you already have a Yakkamon
  Account?"* with **Yes** / **No**. Non-cancelable, like the disclaimer.
- Answered exactly once per install: `AppPreferences.KEY_ACCOUNT_QUESTION_ANSWERED`
  is set by either button, so the question never returns (including for
  installs that upgrade into this version — they get asked once too).
- **Yes** just closes and the chain continues into the game as normal.
- **No** loads `https://yakkamon.com/?code=UQNUGS` (the referral signup page)
  in the app's own WebView.
- The answer travels as a fragment result (`account_prompt_answered`, with an
  `account_prompt_no` boolean), which is also what re-enters
  `continueStartupDialogs()` — the `startupDialogsContinued` guard is only set
  once the question is out of the way, so What's New can never race in front
  of it.
- Corner case: if the fresh-install storage wipe is still in flight when **No**
  is tapped, the wipe's finalize step picks the destination, so
  `startupUrlOverride` feeds `window.__yakStartupDestination` into
  `PURGE_FINALIZE` instead of the usual `/play`.

## Build / run

```powershell
# From the repo root (Windows):
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug        # -> app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat assembleRelease      # signed via signing.properties (if present)
.\gradlew.bat bundleRelease        # -> app\build\outputs\bundle\release\app-release.aab (the Play deliverable; upload it straight from that folder — never copy/rename it elsewhere)
```

Or open the project folder in **Android Studio** and press Run. Note: Android
Studio ships its own Gradle/JDK, so no extra install is needed there.
