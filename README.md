# WorkSync Local v0.4 — three tabs / multiple receivers

## Upgrade and build
This archive is a new source revision of the same Android project. Keep your Git repository and
local Gradle wrapper, local.properties and .idea settings. Back up or commit any local edits.
If developing in Android Studio, extract the archive and copy the app/ directory and top-level
Gradle source files over the existing project root (do not delete your local Gradle wrapper files).
Sync Gradle, select app, and Run. Gradle downloads the pinned Bouncy Castle dependency from Maven Central.
For GitHub Actions, if using the ZIP-upload workflow, rename this archive
WorkSync-Local-GitHub-Build.zip and replace the existing archive on main. If building extracted sources,
commit the changed source files instead. The bundled workflow uses setup-android@v4.
The workflow runs unit tests then assembleDebug. Download the APK artifact and install on every phone.
v0.4 uses a new pairing protocol; older versions cannot connect. Cloud debug keys may differ
between builds; if Android reports a signature conflict, uninstall the old debug app (data is lost).

## Sender
- Open Sender. Enable notification access and, when authorized, optionally enable message text.
- Start sender. A fresh six-digit pairing code (including leading zeros) and local IP appear.
- Give that address and code only to authorized receivers. Anyone with the current code and
  network access can connect without a separate approval. Sharing remains visibly active.
- The Connected receivers section shows authenticated clients by IP and connection time, up to eight,
  with independent disconnect controls. Send test notification broadcasts to all connected receivers.
- Stop sender disconnects all devices and invalidates that code; Start again generates a new one.

## Receiver
- Join the same trusted Wi-Fi, open Receiver, enter sender address and six digits, tap Connect.
  The sender and receiver do not need to compare codes or manually approve each pairing.
- Once authenticated, new notifications appear in the inbox and Android notification shade.
  The inbox keeps at most 50 recent items in the current Activity session (no offline backlog,
  no disk history). Disconnect stops delivery. You can clear the inbox.
- Receiver stays connected when switching app tabs; leaving the app disconnects it in this MVP.
- Repeat pairing using the current sender code if disconnected.

## Diagnostics
Separate Diagnostics tab shows Wi-Fi, connection status and up to 60 timestamped events.
Copy or clear the log. Local addresses may be included; PINs and notification content are not logged.
Connection refused usually means incorrect IP or sender not listening. Timeout may indicate
router isolation, VPN or network changes. Restart sender after Wi-Fi changes. If test arrives but
real alerts don't, confirm notification access and any work-device policies permit mirroring.
No cloud, internet relay, Bluetooth, background receiver, durable history or auto reconnect.

## Security / constraints
Six digits alone have limited entropy; the code is generated with SecureRandom for each sender run,
and authenticated with Bouncy Castle J-PAKE (NIST 3072-bit group, mandatory key confirmation).
The code is not transmitted or used directly as a payload encryption key. Fresh per-client key agreement
derives independent directional AES-256-GCM keys; encrypted acknowledgements help remove disconnected clients.
Bounded queues, at most eight simultaneous pending/connected clients and twelve pairing attempts
per rolling minute per sender process limit resource use and online guessing. A legitimate receiver may
temporarily have to wait before retrying. Disconnect removes the current session, but anyone still
knowing the active code may reconnect; Stop/Start to invalidate the old code.
This is an unaudited local prototype; use trusted Wi-Fi only; never port-forward. Keep the code private.
Notification content may contain sensitive work data. Do not share information without authorization or
bypass Android/company restrictions. Message text sharing is optional and disabled by default.
A blocked/slow receiver's queue can drop messages; there is no guarantee of offline delivery.
The app preserves Android's notification visibility restrictions where accessible and doesn't bypass redaction.

## Verification
Source was inspected and archive integrity checked. Android SDK, Gradle, Kotlin compiler and external
dependency are not available in the creation environment; new code was not compiled here.
Tests included for successful and incorrect PIN, six-digit formatting, encrypted tamper rejection and
two simultaneous receivers. Run these in Android Studio or via GitHub Actions before installing.
Test on physical phones on your own Wi-Fi after building. UI is native Android Views (Apply Changes
and Restart Activity, not Compose Live Edit).
