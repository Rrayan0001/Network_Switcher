<div align="center">

# Network Switcher

**4G preferred ⇄ 5G enabled · From Android Quick Settings**

![Version](https://img.shields.io/badge/version-1.3.0-7654c4) ![Android](https://img.shields.io/badge/Android-11%2B-167348) ![Flutter](https://img.shields.io/badge/UI-Flutter-0969da) ![Kotlin](https://img.shields.io/badge/Android-Kotlin-7654c4)

[![Download Network Switcher v1.3.0 APK for Android ARM64](https://img.shields.io/badge/Download_APK-v1.3.0-167348?style=for-the-badge&logo=android&logoColor=white)](https://github.com/Rrayan0001/Network_Switcher/releases/download/v1.3.0/Network-Switcher-v1.3.0-arm64.apk)

**ARM64 · Android 11+ · 18.3 MB** · [Release notes & SHA-256](https://github.com/Rrayan0001/Network_Switcher/releases/tag/v1.3.0)

[Set up the tile](#set-up-the-tile) · [How it works](#how-it-works) · [Build an APK](#build-an-apk) · [Troubleshooting](#troubleshooting) · [Developer guide](#developer-guide)

</div>

Network Switcher turns a trip through your SIM settings into a Quick Settings action. Tap **Switch 4G / 5G** and the app reads the current preference, selects the other mode and checks what Android shows afterwards. No root, Shizuku or wireless debugging is required.

**The service can turn itself off after each attempt.** This matters if your payment app refuses to open while an accessibility service is enabled. The next tile tap gives you 45 seconds to re-enable Network Switcher. Once you approve it, the pending switch runs automatically.

> **Tested configuration:** OnePlus 13 · ColorOS on Android 17 · English settings · one active Jio SIM. Android 11 is the minimum install version, not a guarantee that a particular phone's Settings layout is supported. [Device notes and test checklist →](docs/compatibility.md)

## How it works

```mermaid
flowchart TD
    A[Tap the tile or widget] --> B{Service connected?}
    B -- Yes --> C[Open mobile network settings]
    B -- No --> D[Open Accessibility]
    D --> E{Enabled within 45 seconds?}
    E -- Yes --> C
    E -- No --> F[Expire request without switching]
    C --> G[Read the selected network preference]
    G --> H[Choose the other mode and check the result]
    H --> I[With auto-off enabled: disable the service and verify shutdown]
```

Android [restricts direct changes to allowed network types](https://developer.android.com/reference/android/telephony/TelephonyManager#setAllowedNetworkTypesForReason(int,%20long)). Network Switcher instead operates the visible Settings controls. Keep the phone unlocked and let the screens finish moving. If the app cannot identify the setting, it stops rather than guessing from signal bars.

| What you see | What it means |
| --- | --- |
| **4G preferred** | The selected preference excludes 5G. Lower-generation fallback depends on the options offered by your carrier. |
| **5G enabled** | The phone may use 5G when available. LTE can still be the active connection. |
| **Last switch** | The result of the latest attempt, including whether the new selection was visible in Settings. |
| **Accessibility check** | Whether Android confirmed that the app's own service shut down. This is separate from the network result. |

## Build an APK

This repository contains the source and Gradle wrapper. Build output stays local. The project was built with Flutter 3.47.9 (Dart 3.13.7), the Android SDK and Android Studio's bundled JDK.

```sh
git clone https://github.com/Rrayan0001/Network_Switcher.git
cd Network_Switcher
flutter doctor -v
flutter pub get
flutter build apk --debug
```

Install `build/app/outputs/flutter-apk/app-debug.apk` on your test phone, or run `flutter run` with a connected device.

<details>
<summary><strong>Smaller ARM64 APK for personal testing</strong></summary>

On macOS or Linux:

```sh
ORG_GRADLE_PROJECT_localReleaseSigning=true flutter build apk \
  --release --split-per-abi --target-platform android-arm64 --no-tree-shake-icons
```

Output: `build/app/outputs/flutter-apk/app-arm64-v8a-release.apk`.

This opt-in build uses your **local debug certificate**. An in-place update requires the same application ID and signing certificate. For distribution, [configure release signing](https://docs.flutter.dev/deployment/android#sign-the-app) with your own private key. Keep credentials out of Git.

</details>

## Set up the tile

Install [Network-Switcher-v1.3.0-arm64.apk](https://github.com/Rrayan0001/Network_Switcher/releases/download/v1.3.0/Network-Switcher-v1.3.0-arm64.apk) on your phone. This test build is signed with an Android debug certificate.

1. Open **Network Switcher → Setup**. Grant phone access so the app can identify the active SIM and report the cellular connection.
2. Leave **Turn off accessibility after each switch attempt** enabled for on-demand use. The floating Android accessibility shortcut is optional.
3. Under **Shortcuts**, choose **Add Quick Settings tile**. If the prompt is unavailable, edit the Quick Settings panel and drag the tile into your active tiles.
4. Tap **Switch 4G / 5G**. If prompted, enable the service within **45 seconds**. On ColorOS, go to **Accessibility → Downloaded apps → Network Switcher** and approve the main switch. No second tile tap is needed.
5. Wait for the result. Open the **Network** tab to check the last switch and service shutdown separately.

You can also use the home-screen widget. The in-app button guides you through setup, and the pinned launcher shortcut asks for confirmation.

## Permissions and privacy

| Access | Purpose |
| --- | --- |
| Phone state | Identify the active SIM and report the current data connection. Switching requires one active SIM. |
| Accessibility | Read visible Settings controls, tap the SIM card and network option, and navigate back. Android requires you to enable this service yourself. |

The release app requests no internet permission. Screen contents are processed locally and are not saved. Preferences are stored on the device. Diagnostics are shared only when you request them. Review the [service configuration](android/app/src/main/res/xml/switch_service.xml) and [automation code](android/app/src/main/kotlin/com/network_switcher/SwitchService.kt) before granting access.

## Troubleshooting

| Symptom | What to do |
| --- | --- |
| The tile opens Accessibility | Expected with auto-off. Enable Network Switcher before the request expires. If it expires, tap the tile again. |
| Settings stops at the SIM page | Check that one SIM is active and English network settings are visible. Note the exact non-personal label where it stopped. |
| The result says it could not verify 5G | Check the preference manually **before retrying**. It may have changed even if the app could not read it back. |
| A UPI app asks you to turn off accessibility | Check Network Switcher in Android Accessibility, turn it off if necessary and reopen the payment app. This worked on the tested phone; payment app policies vary. |
| Android blocks installation or activation | Respect the device warning. Do not disable Play Protect. Installation policy and support for the Settings layout are separate issues. |

## Developer guide

Flutter and Riverpod render the UI. A method channel sends commands to Kotlin, and an event channel streams state back. The Android tile and widget use the native controller directly.

| Start here | Responsibility |
| --- | --- |
| [Flutter UI](lib/main.dart) · [Bridge](lib/network_bridge.dart) | Network, Setup, Shortcuts and Settings tabs; platform calls and state |
| [Android surfaces](android/app/src/main/kotlin/com/network_switcher/AndroidSurfaces.kt) | Quick Settings, widget, launcher shortcut and activation flow |
| [Pending switch](android/app/src/main/kotlin/com/network_switcher/PendingSwitch.kt) | Single-use in-memory request, cancellation and expiry |
| [Network controller](android/app/src/main/kotlin/com/network_switcher/NetworkController.kt) | SIM selection, connection status and DataStore preferences |
| [Switch service](android/app/src/main/kotlin/com/network_switcher/SwitchService.kt) | Settings navigation, preference checks and service shutdown |

### Run the checks

After the first Flutter build, run these from the repository root:

```sh
flutter analyze
flutter test
./android/gradlew -p android :app:testDebugUnitTest
```

The automated tests cover UI commands and pending-request behavior. Real Settings layouts require [physical-device testing](docs/compatibility.md). When [reporting a device issue](https://github.com/Rrayan0001/Network_Switcher/issues), include the model, Android and OS versions, system language, last visible screen and result message. Omit phone numbers, SIM identifiers and payment details.
