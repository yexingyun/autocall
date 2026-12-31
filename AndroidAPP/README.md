# AutoCall Android App

This is a native Android implementation of the WeChat phone-number matching and calling
flow from `autocall.js`; the Hamibot JavaScript runtime is not required.

The accessibility service listens only to WeChat UI and notification events. Tapping a
phone number in WeChat is handled as an explicit call request and does not require a
keyword. Automatic scanning looks for a mainland China mobile number
(`1[3-9]xxxxxxxxx`) and one of the configured keywords in the same notification line or
individual accessibility text node, and is controlled by the app's automatic-call switch. Exclusion keywords take priority, and messages containing multiple distinct phone numbers are skipped. The settings screen provides a no-call rule tester. Matching normalizes full-width characters and letter case. Conservative node and line boundaries may miss messages that WeChat splits across fields. The app
hands numbers directly to Android Telecom with `TelecomManager.placeCall`; if the system
rejects the request, it falls back to `ACTION_DIAL` so the user can confirm in the system
dialer. Repeated automatic matches for the same number are suppressed for 60 seconds across notification and window events; a later notification can trigger the same number again. WeChat notifications must expose their message content for matching to work. The cooldown is in memory and resets when the accessibility service restarts. Explicit calls have no phone-number cooldown. A handled phone action sheet is
remembered across service reconnects and is re-armed after the sheet is confirmed absent,
so returning from a call does not dial the same still-visible sheet again.

When the clicked accessibility node itself exposes a phone number, AutoCall calls it
immediately without waiting for WeChat's dialog. Otherwise it scans the WeChat window
for the number dialog. While a WeChat chat page is active, it refreshes the window every
200 ms; other WeChat pages are checked once per second. It stops polling when the active
window is outside WeChat, while WeChat window updates are coalesced for 30 ms. The service
logs a number-masked summary for each WeChat click event so missing click events can be
distinguished from number parsing failures.

When WeChat's window content changes, AutoCall looks for its “可能是一个电话号码”
sheet, reads the number shown there, and calls it directly with `TelecomManager.placeCall`
and the selected SIM. A new explicit number click still calls immediately, including the
same number; the duplicate guard only suppresses repeat processing of the same visible
sheet. This detection does not depend on receiving a click event. It does not activate
WeChat's own “呼叫” option.

An optional floating log window is drawn by the accessibility service itself. It has no
separate "draw over other apps" permission, can be moved by dragging its title, and logs
the click/match/call handoff flow. Use its close button to hide it; the app's floating-log
switch can show it again. Drag it toward a screen edge to fold it into a narrow handle;
tap the handle or drag it back onto the screen to restore the log window. Tapping the
title toggles the compact and expanded log layouts. Phone numbers are masked to their
last four digits.

To start automatic calling, turn on the home-screen service switch. The app guides the
user through the required `CALL_PHONE` runtime permission and AutoCall accessibility
service in sequence; the service stays off until both steps are complete and the user
confirms. **权限检查** opens a separate checklist to review or resume authorization.
The accessibility permission is sensitive; the service is restricted to the WeChat
package and performs text matching locally.

The home screen also exposes **通知提醒** as an independent optional feature. Its
switch enables the persistent run-status notification and boot startup; use that card's
settings shortcut to manage notification access. The **自动打电话** card has its own
shortcut for matching keywords, SIM selection, and optional battery-optimization
exemption. Use the top-right **导出日志** action to share diagnostic logs.

SIM selection is optional. In the **自动打电话** card's settings, refresh the SIM list to grant
`READ_PHONE_STATE` and, where required, `READ_PHONE_NUMBERS`, then choose a card. The
selection is saved by SIM slot and passed to Telecom for each call so the system SIM
chooser is skipped. If no SIM is selected or the SIM account cannot be read, AutoCall
submits the call without an explicit account, allowing Android to use its default
outgoing line or ask the user to select one. Notification access is requested only when
the user enables **通知提醒**; battery-optimization exemption remains optional in
**自动打电话设置**.

## Account and license

The launcher is a Kotlin + Jetpack Compose account screen. Users can confirm
**本机自动注册 / 登录** to create an account with a device signing key created in Android
Keystore. The account receives the trial duration configured by the server (48 hours by
default). If the device is already registered, the app signs in with that key instead of
creating another account or granting another trial. Existing username-and-password
accounts can still use the manual login flow. Device replacement remains administrator
controlled and does not reset trial or paid time.

The app checks license status with the server before entering the AutoCall screen and
again whenever that screen resumes. An expired license can be renewed by entering a
card key from the proxy. The license cache and access token are AES-GCM encrypted with
an Android Keystore key; a bounded 24-hour offline grace is used only when the server
cannot be reached. The accessibility service checks this cached authorization before
handing a number to Android Telecom.

Debug builds default to `http://10.0.2.2:8080` for an Android emulator. For a USB-connected
physical device using a local API server, forward the API port with `adb reverse tcp:8080
tcp:8080` and build with `-PautocallApiBaseUrl=http://127.0.0.1:8080`; keep the USB
connection active while using the app. Set the `autocallApiBaseUrl` Gradle property for
another development server. Release builds require an explicitly configured HTTPS API
base URL:

Debug builds use the separate package ID `com.autocall.app.debug`, so they can be
installed alongside a signed production build without replacing its app data.

```sh
./gradlew assembleRelease -PautocallApiBaseUrl=https://api.example.com
```

## Diagnostic logs

Open **Settings** from the top-right of the original home screen to find **Export logs**.
AutoCall asynchronously stores its operational event log in app-private internal storage,
retaining the current and previous 2 MB log files. Export creates a copy and opens Android's
system share sheet; the user chooses the recipient. Logs mask phone-number text and include
only the last four digits in call-flow summaries.

## Background operation

The optional background-protection switch starts a user-visible foreground service.
Its ongoing notification includes a stop action, and the service is restored after
`BOOT_COMPLETED` only while the switch remains enabled. Android 13 and later require
notification permission for this feature. AutoCall does not use account sync or hidden
background wakeups.

AutoCall does not request battery-optimization exemption automatically. The home screen
provides an optional button to request it when background restrictions cause missed work.
The exemption and foreground service are best-effort: Android force-stop and manufacturer-specific
autostart restrictions can still stop the app, and AutoCall cannot silently re-enable
the accessibility service if the user or system disables it. Direct battery-exemption
requests are subject to Android and Google Play eligibility policies.

## Build

Open this directory in Android Studio and sync Gradle, or run:

```sh
./gradlew testDebugUnitTest assembleDebug
```

Release APKs use the `autocallReleaseStoreFile`, `autocallReleaseStorePassword`,
`autocallReleaseKeyAlias`, and `autocallReleaseKeyPassword` properties from the local
Gradle user properties file; do not commit the keystore or its passwords.

The project uses application ID `com.autocall.app`, minimum Android API 26, and Java 17.
