[🌐 Visit the Project Website](https://ispankzombiez.github.io/Yak-Browser/)

# YakBrowser

An unofficial Android app for [Yakkamon](https://yakkamon.com/) built with Kotlin and Android WebView. It offers **optional portrait play**, improved portrait layouts, and configurable game settings. By default, the app follows your phone's rotation; enable **Lock orientation** to play upright.

## 🚀 Features in the Current Source

- **Optional portrait mode**: Enable Lock orientation after a confirmation about possible layout issues; leave it off to follow your phone's sensor without orientation spoofing
- **Portrait-friendly layouts**: Improved menus, caught-Yakkamon popups, PvP "See all" lists, and battle framing that fits your team on screen
- **Expandable Squad details**: Expand the selected Yakkamon card beneath the tabs in portrait, then return to the split view
- **Top vs bottom battles**: An optional portrait layout places your team below the enemy team; changes apply during preparation or the next battle if combat has started
- **Tabbed settings**: Main contains display/game options; Notifications contains alert controls; Languages selects the app language
- **App languages**: English, Spanish, Simplified Chinese, Japanese, Dutch, or System default for YakBrowser menus, dialogs, and notifications; the game language is unchanged
- **Customizable portrait HUD**: Optional Move clock (top-left or top-right) and Enlarge bottom bar settings
- **Independent Android bars**: Keep the status bar, navigation bar, both, or neither visible; both toggles default off, with swipe-to-reveal in fullscreen
- **Optional Keep screen on**: Prevent the screen from sleeping during play when enabled
- **Notification controls**: Opt-in master switch, per-zone "Only full" alerts with a seconds/minutes/hours advance offset, or repeating "Only X number" arrival alerts; permission status, optional exact alarm timing, and a test notification. Farm and battle reminders are no longer sent.
- **Home-screen and supported lock-screen widget**: Scrollable per-zone count/max progress bars using the same saved spawn predictions as notifications, even with notifications off
- **Smart link handling**: Yakkamon pages open in-app; any other link opens in your default browser
- **Settings access**: Use the corner gear, or the app icon's long-press Settings shortcut on Android 7.1+ with a supported launcher
- **Completely open-source and community maintained**

All Main switches default **off** on a fresh installation; previously saved choices are preserved. Notifications are controlled separately in the Notifications tab.

Before hiding the gear, confirm your device offers the Settings shortcut or an App info settings entry. The App info option depends on the device.

Enable notifications in Settings, then open the game and Map to learn stock clocks, exact zone capacities and area names. "Only full" defaults to no advance offset; an offset already within its window alerts immediately. "Only X number" repeats after each X actual new arrivals (1-28), stopping if fewer than X spaces remain. Counting starts when enabled/learned and restarts after hunting removes residents or zone alert settings change. Full or locked tiers do not count as new arrivals.

Common spawns are every 30 minutes at normal game speed. Uncommon and exotic spawns are staggered within seeded 8-hour bands (two uncommon and one exotic per band), not a single uniform interval. Predictions use the last learned tier capacities and stock; reopen Map after unlocks, VIP or day/night availability changes. Predictions expire after seven days without a stock sync. Alarms and remaining count batches persist while the app is closed and are restored after reboot; Android force-stop blocks delivery until the app is opened again.

Android may delay alerts unless exact timing is enabled and permitted. Delayed count alerts do not replay a backlog of missed batches. Upgrades cancel previously scheduled farm/battle reminders.

**Enable spawn/full alerts** is the only switch for arrival/full notifications; the former **Yakkamon arrival alerts** switch has been merged into it. Upgrades keep alerts off if either old switch was off. **Ongoing zone status** remains independently controlled.

While the game is open, the stock bridge also observes the current client store: captures/removals update widget and ongoing-notification counts without reloading, even when the server acknowledges an action without sending a full state. Server-clock updates anchor those reports; unchanged client stock is not repeatedly reported. Observation never sends game actions.

### Home-screen and lock-screen widget

Open the game and Map once, then long-press your home screen, choose **Widgets**, and add **Yakkamon zones** under YakBrowser. Resize it as needed; scroll the zone list to see more areas. Tap its title or footer to open the game.

On devices whose native lock-screen widget picker supports third-party Android widgets, choose **Yakkamon zones** there to use the same zone bars and updates. Availability and placement depend on the device manufacturer and Android version; the app cannot enable a missing lock-screen widget host. Zone counts and names are visible without unlocking once you add it, but opening the game still requires unlocking.

Each bar displays the estimated current number of Yakkamon from 0 to that zone's learned capacity. Counts increase in whole Yakkamon at predicted spawn times, not continuously between spawns. The widget reads the same saved stock clocks and capacities as notifications; it makes no separate game requests and needs neither notification nor exact-alarm permission. Game syncs refresh it immediately. While the app is closed, inexact alarms target the next predicted spawn and Android also requests periodic refreshes (at least 30 minutes apart); battery restrictions can delay either. After a delay, it recomputes the current estimate instead of replaying updates.

Reopen the game and Map after hunting on another device, changing accounts, unlocks, VIP or day/night availability changes. Unknown or expired data (seven days without a stock sync) displays a refresh prompt rather than a misleading empty/full bar.

### Ongoing zone-status notification

In **Settings → Notifications**, enable **Ongoing zone status** for a silent count/max dashboard with per-zone progress bars in the expanded notification. It defaults off and is independent of **Enable spawn/full alerts**. Turning it off immediately removes the notification; normal arrival/full alerts are unaffected.

It shares the widget's saved predictions and next-spawn refresh alarm, including when no widget is installed. It needs notification permission, but not exact-alarm permission or a continuously running game/service. Android battery restrictions can delay updates. Reboot restores it when enabled. Missing or expired data prompts you to open Map.

Lock-screen appearance, expansion, and privacy depend on Android/Samsung settings; allow lock-screen notification content to see zone names and counts. Tapping opens the game after unlocking. Android may let you dismiss the notification; a later stock refresh can bring it back while the toggle remains on. Disable the toggle to stop it completely.

### Customize zone displays

Tap **Customize layout** at the bottom of an individual widget (or use the launcher's widget edit action). For the ongoing notification, use **Settings → Notifications → Customize layout**. Each widget saves its own layout, separately from the notification. Existing displays retain their scrollable/standard layout until you save a customization.

Choose bars, circular progress, or text only; put labels above, below, left, or right of the indicator; adjust element size from 50% to 150%; and select 1–4 columns and automatic or 1–8 rows. Drag whole zone groups within the preview for free placement; overlaps are allowed, so use presets/reset to restore a grid. Counts remain whole Yakkamon estimates, including with circles.

Select visible zones, reorder them with Up/Down, highlight full zones, or apply compact/standard/large presets. Changing the grid, visibility or order clears dragged positions. Presets retain visibility/order; Reset defaults restores everything. Insufficient grid space prevents saving. If new zones later exceed a fixed grid, the display shows an overflow notice; increase the grid or use automatic rows.

Customized views fit a single canvas rather than scrolling. Very dense grids shrink/ellipsize labels to fit; enlarge the widget or reduce rows/columns for readability. The notification editor has a bounded-height preview for its expanded content; Android still controls its outer size, expansion and lock-screen placement. Estimated/stale-data prompts stay visible, and accessible descriptions retain zone names and count/max values.

## 📱 Android Compatibility

- **Minimum Android version: Android 7.0 (API 24)**.
- Keep **Android System WebView** updated to the latest version available for your device.
- The game and some features depend on WebView capabilities. Older WebView versions may behave differently, and this latest build has not yet been verified on Android 7 hardware.

## 📱 Screenshots

*Screenshots coming soon*

## 🔗 Download

**Current source/build:** version **1.0.16**, Android **version code 18**.

🔗 Download the latest APK directly from GitHub Releases: **[Go to Latest Release Page](https://github.com/ispankzombiez/Yak-Browser/releases/latest)**

New release APKs are named <code>yakbrowser-v[version]-build[versionCode].apk</code> and are available on the latest release page.

The published APK may lag behind the source features described above. Pushing source changes or building an AAB does not update the GitHub APK; a new APK must be published through the release workflow.

📲 Google Play release planned — watch the GitHub Releases page for announcements.

## 🛠️ Prerequisites

Before building the app, make sure you have:

- **Android Studio** (recommended) — or a JDK 17 + Android SDK setup
- **Android emulator** or physical device for testing

## 🏗️ Project Structure

```
├── app/                    # Android app source (Kotlin + WebView)
├── docs/                   # GitHub Pages website
├── .github/workflows/      # Automated release builds
└── NOTES.md                # Design notes and Play Store checklist
```

## 🚀 Quick Start

### 1. Clone the Repository

```bash
git clone https://github.com/ispankzombiez/Yak-Browser.git
cd Yak-Browser
```

### 2. Configure Signing (for release builds)

Copy the signing template and add your credentials:

```bash
cp signing.properties.template signing.properties
```

Edit `signing.properties` with your keystore details:

```properties
RELEASE_STORE_FILE=path/to/your/keystore.jks
RELEASE_STORE_PASSWORD=your_store_password
RELEASE_KEY_ALIAS=your_key_alias
RELEASE_KEY_PASSWORD=your_key_password
```

### 3. Build and Run

```powershell
# Windows (from the repo root):
$env:JAVA_HOME = "C:\Program Files\Android\Android Studio\jbr"
.\gradlew.bat assembleDebug        # -> app\build\outputs\apk\debug\app-debug.apk
.\gradlew.bat installDebug         # build + install on a connected device
```

Or open the project folder in **Android Studio** and press Run.

## 🔧 Releasing a New Version

1. Increment `versionCode` for every new released build in `app/build.gradle.kts`; update `versionName` when changing the display version.
2. Commit and push to `main`.
3. In GitHub, go to **Actions → Android Release Build → Run workflow**.
4. The workflow builds a signed APK and publishes:
   - A new build release: `v[version]-build[versionCode]` with the APK `yakbrowser-v[version]-build[versionCode].apk`
   - GitHub's **Latest** designation on that release, so the latest-release link points to the new post with its actual publication date

Already-published version codes are rejected instead of replacing their APKs. Existing releases remain in the history. The old release tagged `latest` is no longer updated; use [GitHub's latest-release link](https://github.com/ispankzombiez/Yak-Browser/releases/latest) instead.

## 🛡️ Security

- Signing credentials are kept in `signing.properties` (not committed to git)
- The release keystore and its passwords live only on the maintainer's machine and in GitHub Actions secrets
- All release builds are signed with the same upload key (required for Google Play updates)

## 📄 License

This project is licensed under the MIT License - see the [LICENSE](LICENSE) file for details.

## ⚠️ Disclaimer

This is an **unofficial** app and is not affiliated with, endorsed by, or connected to Yakkamon or its developers. Use at your own risk.

## 🐛 Issues & Support

If you encounter any issues:

1. Check the [Issues](https://github.com/ispankzombiez/Yak-Browser/issues) page
2. Create a new issue with detailed information
3. Include device info, Android version, and error logs

## 🙏 Acknowledgments

- [Yakkamon](https://yakkamon.com/) - The amazing game this app is built for
- [Android WebView](https://developer.android.com/develop/web-apps/webview) - The rendering engine that makes it possible
