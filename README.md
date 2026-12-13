# FocusLock — App timer & 24-hour blocker for Android

FocusLock helps you stop endless scrolling. Pick an app (for example Instagram), give it a daily time limit, and when the time is up FocusLock closes the app and keeps it locked for 24 hours.

## Features
- **Login** with email + password (Firebase Authentication REST API), phone number saved with the profile. Works offline when no Firebase key is set.
- **All installed apps** listed with icons and a search box.
- **Per-app daily timer**: 15 min to 2 hours.
- **Auto close**: when time is up the app is sent to the background and a "Time is up" screen appears.
- **24-hour lock**: opening a locked app closes it again immediately.
- **Warnings** at 5 minutes and 1 minute left.
- **Strict mode**: a locked timer cannot be changed; removing or raising a timer requires typing a commitment sentence.
- **Parent mode** (for kids' phones): a PIN locks timer changes and logout; Settings screens that mention FocusLock (accessibility switch, app info, uninstall dialog) are closed unless the parent enters the PIN; parents can unlock a locked app early.
- **Clock-change protection**: moving the phone clock forward pushes locks forward too.
- Counts time only while the screen is on and unlocked; the keyboard and notification shade do not stop the count.

## How it works
| Part | Android API |
|---|---|
| Detect the app in front | `AccessibilityService` (`TYPE_WINDOW_STATE_CHANGED` events only, no screen content read) |
| Close the app | `performGlobalAction(GLOBAL_ACTION_HOME)` + full-screen `BlockedActivity` |
| List apps | `PackageManager.queryIntentActivities` with a `<queries>` launcher filter |
| Parent guard | Window content check (`findAccessibilityNodeInfosByText`) on Settings / package installer screens, only when Parent mode is on |
| Storage | `SharedPreferences` (timers, usage, lock times) |
| Login | Firebase Identity Toolkit REST (`accounts:signUp`, `accounts:signInWithPassword`) |

Tech: Kotlin, AndroidX, Material 3, minSdk 26 (Android 8), targetSdk 34.

## Build
- **GitHub Actions** (no setup needed): every push to `main` builds `FocusLock.apk` and publishes it under **Releases → latest**.
- **Android Studio**: open the folder, press Run.
- Optional online login: add a repository secret `FIREBASE_API_KEY` (Firebase console → Project settings → Web API key, with Email/Password sign-in enabled).

## Family dashboard
Every phone logged in to the same family account sends, about every 5 minutes, the time spent per app, open counts, timers and locks to Firestore (`users/{uid}/devices/{deviceId}/days/{yyyy-mm-dd}`). Only app names and durations are sent.
The web dashboard in `docs/` (GitHub Pages: https://sudheer898.github.io/focuslock/) shows every phone, today's total, a 7-day chart, per-app time and current locks.

Firestore rules:
```
rules_version = '2';
service cloud.firestore {
  match /databases/{database}/documents {
    match /users/{uid}/{document=**} {
      allow read, write: if request.auth != null && request.auth.uid == uid;
    }
  }
}
```

## Install on the phone
1. Download `FocusLock.apk` from Releases and install it (allow "install unknown apps" for your browser).
2. Open FocusLock → create an account.
3. Tap **Turn on blocker** → Installed apps → FocusLock blocker → On.
   On Android 13+ the switch may be grey: App info → ⋮ → **Allow restricted settings**, then try again.
4. Tap Instagram → choose a time. Done.

## Signing
Builds are signed with `keystore/focuslock-debug.jks` (a shared debug key, password `focuslock`) so new versions install as updates. It is a demo key: do not use it for a Play Store release.

## Roadmap
- Web dashboard synced with Firestore (view usage and set timers from a laptop)
- Phone number OTP login
- Block website versions (instagram.com in the browser)
- Weekly usage charts
