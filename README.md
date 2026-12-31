# Moto Style Launcher

Part of the RC-Voice-Assistant repository.

A lightweight Android home-screen launcher written in Kotlin. It uses Android's standard launcher APIs and does not include Motorola logos or assets.

## Features

- Register as an Android Home app; choose it as the default Home app in system settings.
- Three clock styles, date, charging/battery pill, battery health and temperature when reported by the device.
- Swipe up for a searchable app drawer and swipe down for quick controls.
- App shortcuts, a four-app dock, up-to-nine-app folders, and persisted launcher preferences.
- Home settings for themed icons, hidden labels, four/five-column grids, and the system wallpaper picker.
- Flashlight, media volume, app information and uninstall actions; Wi-Fi, Bluetooth, and general settings open their Android settings screens.
- Media transport buttons send standard media keys to the active media session.

Android and device makers control availability of some battery metrics and settings panels. Charge cycles are shown only if the device reports them; they are not estimated. Wi-Fi and Bluetooth are routed to system settings because ordinary apps targeting modern Android versions cannot silently toggle those radios. Volume changes apply to media volume. The launcher cannot display or control a media session that does not accept standard media keys.

## Requirements

- Android Studio with Android SDK Platform 35 and a Java 17 JDK
- Android 8.0 (API 26) or newer

## Build and install

1. Open this project in Android Studio and let Gradle sync. The checked-in Gradle wrapper downloads the required Gradle version on first use.
2. Select **Run > Run 'app'** to install it on a connected device, or build a debug APK with `./gradlew :app:assembleDebug` (Windows: `gradlew.bat :app:assembleDebug`).
3. Find the APK at `app/build/outputs/apk/debug/app-debug.apk`. Install it on the device (allowing installation from that source if prompted).
4. Open Android **Settings > Apps > Default apps > Home app** (wording varies by device) and select **Moto Style Launcher**.
5. Long-press the clock or empty home area for launcher settings. Swipe up for apps and down for quick controls.

The GitHub Actions workflow builds the debug APK on pushes, pull requests, and manual runs, then publishes it as the `moto-style-launcher-debug` artifact.
