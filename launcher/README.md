# Quiet Launcher

A private home screen for the Pixel 9 Pro (Android 14 and newer). Plain Kotlin on the Android framework, with no third-party libraries in the app.

## Privacy

- **No internet permission.** Android refuses the app any network connection. A test fails the build's test run if that permission ever appears.
- No accounts, ads, analytics or crash reporting. Excluded from Google cloud backup and device transfer.
- Launch counting is off by default. When on, counts stay on the phone and can be cleared.
- Badges keep only a count per app, in memory. Notification text is never read by the code, though Android's notification access would allow it.
- The lock-screen gesture uses an accessibility service that receives no events and cannot read the screen.
- Hidden apps and app locks use the phone's own fingerprint or screen lock. No PIN is stored.
- Screenshots of the home screen are blocked by default (Settings, Privacy).

Limits worth knowing: an app lock applies only when the app is opened from this launcher, not from a notification, recents or another app. Hidden apps are still listed in Android's own settings. Widgets belong to other apps and use those apps' own network access. Web, Play Store and map searches hand your text to the app you tap.

## Moving from Smart Launcher

Quiet Settings, Backup, **Import from Smart Launcher** reads a `.slbk` backup on the phone: home grid, apps, folders, clock, search bar, categories and hidden apps. Other apps' widgets and pinned web shortcuts have to be added again, because Android ties them to the launcher that placed them. The import can be undone from the same page. A `.slbk` file also contains private data such as the last weather location, so don't share it publicly.

## Fonts

IBM Plex Sans and Montserrat are bundled under the SIL Open Font License. The license texts are in `app/src/main/assets/licenses`.

## Install

1. Copy the APK to the phone and open it, or run `adb install quiet-launcher.apk`.
2. Open **Quiet Settings** and tap **Set as default home app**.
3. For lock-screen gestures or badges, Android may block the switch for apps installed from a file. If so: long-press Quiet Settings, App info, three-dot menu, **Allow restricted settings**, then try again.

To go back: Android Settings, Apps, Default apps, Home app.

## Build

Needs JDK 17+, Gradle 8.13+ and the Android SDK (platform 36).

```
gradle testDebugUnitTest      # screenshots land in app/build/screens
QUIET_KEYSTORE=/path/key.jks QUIET_KEYSTORE_PASSWORD=... gradle assembleRelease
```

The key alias must be `quiet`. Updates install over the old version only when signed with the same key. Without those variables the build uses your debug key.

## Not included

Built-in weather and news (they need internet; use a widget), online wallpapers, the flower icon layout, folders and shortcuts inside the app page, popup widgets on icons, and Smart Launcher's finer look controls. Android reserves the recents screen and the swipe-home animation for the phone maker's launcher.
