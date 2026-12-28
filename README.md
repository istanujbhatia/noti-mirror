# WorkSync Local — Wi-Fi MVP
Android 8.0+ (API 26). One APK for two Android phones; no Firebase, Bluetooth or cloud relay.

## Build on an Android phone (no PC)
Use your existing private GitHub repository. The simplest upload method is to upload this entire ZIP, rather than trying to upload directories from a mobile file picker.

1. Download WorkSync-Local-GitHub-Build.zip and keep an unmodified copy on your phone.
2. In your repository on github.com, use Add file → Upload files. Upload the ZIP itself into the root (do not rename it). Commit to the default branch. If the repository is empty, use the upload link on its setup page.
3. Extract a separate copy of the ZIP in your file manager. Open BUILD-WORKFLOW.txt with a plain-text editor, select all and copy.
4. On GitHub choose Add file → Create new file. In the filename box type .github/workflows/build-apk.yml (with the leading dot). Paste the copied workflow text into the editor, and commit to the default branch.
5. Open Actions → Build WorkSync Local APK. The push to main may already have started a build. Otherwise use Run workflow (if the mobile browser hides controls, switch to Desktop site). If Actions is disabled, enable it in repository settings.
6. Wait for a successful run. Open the run summary, scroll to Artifacts, and download WorkSync-Local-debug-apk.
7. Extract the artifact ZIP and install app-debug.apk on both phones. Android may require allowing the file manager to install apps from that source. Do not circumvent restrictions set by a device administrator.
8. If the build fails, open the red failed step and share its error output, not your pairing key.

Alternative: upload the actual extracted directory contents (including .github/workflows/build-apk.yml) to the repository root via Git or a GitHub client; the same workflow builds that structure directly.
The hosted workflow uses JDK 17, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, Android SDK 35, tests, and assembleDebug. It downloads build tooling; GitHub Actions usage is subject to your account limits. The output is a debug APK, not a Play Store release. A fresh cloud debug keystore may differ between builds; upgrading can require uninstalling the old debug APK, which clears local settings.

## Use the APK
1. Connect the phones to the same trusted Wi-Fi (private IPv4). Guest Wi-Fi may isolate devices.
2. Work phone: open WorkSync, create/show the pairing key, note the Wi-Fi IP address, enable the app's Notification Access in Android Settings if permitted, return to WorkSync, and optionally check Include notification titles and text. Sharing only app name is the default.
3. Work phone: tap Start Wi-Fi sender, grant notification permission if prompted, and explicitly confirm. The sender runs with a visible ongoing notification and a Stop action. Android can still terminate it.
4. Personal phone: open WorkSync, enter the displayed IPv4 address and full pairing key. Transfer the key privately in person (avoid public messaging, screenshots, or shared clipboards). Tap Connect receiver, granting notification permission if requested. If prompted, tap Connect again.
5. Confirm the receiver says Connected. Send a harmless test notification to the work phone; the personal phone should display both an in-app entry and an Android alert.
6. Keep the receiver's app screen open; when it leaves the foreground it disconnects. Re-enter the key and reconnect when you return. Use the sender's Stop action to end sharing. Clear history on the receiver when finished.
7. To revoke pairing, stop the sender, reset its key, and start it again. Old keys no longer work.

## Security and limits
- The app reads only notifications accessible through Android's user-enabled NotificationListenerService, excludes its own notifications, group summaries and SECRET visibility notifications. It does not bypass hidden/managed-profile/OS restrictions. Use only on devices and work data you are authorized to share. Employer policy may prohibit mirroring.
- A 256-bit randomly generated bearer key is shared out of band. Pairing uses fresh client/server nonces and HMAC-SHA256 proofs; the secret itself never travels over the socket. Per-session AES-256-GCM encrypts notification payloads with authenticated counters. The listener binds to the detected private Wi-Fi address and only accepts private addresses; the receiver's socket is bound to Wi-Fi. Do not forward the listening port to the internet. One connected receiver at a time; anyone with the key and network access can pair, so reset the key if exposed. This is a prototype protocol, not independently audited.
- The sender stores the pairing key in its private Android preferences (not hardware-backed key storage); backups are disabled. The receiver stores only the last IP; the key is held in memory while using the screen, not intentionally persisted. History is limited to the current Activity session; Android itself may retain posted notifications according to its settings.
- Notification text is optional and may contain sensitive data. Test with non-sensitive messages. Some app notifications don't expose title/text; no images, attachments, reply actions or remote dismissal. No retroactive sync, offline delivery or durable history; new notifications are dropped if no receiver is connected or if the short queue fills.
- No automatic Wi-Fi discovery or reconnect. If the work phone's IP/network changes, stop/start the sender and reconnect with the new IP. Routers with client isolation won't work. Sender foreground-service behavior and notification access vary by Android/OEM.
- No Bluetooth, internet relay or background receiver in this MVP.
- Source and workflow were packaged and statically checked. A full Android build, the included JVM tests, GitHub Actions execution, installation and two-device tests were not run in the creation environment (Android SDK/Gradle not installed). The cloud workflow runs the included tests before building. Do not treat the APK as verified until the workflow and physical-phone tests succeed.

## Files
- app/src/main/java/com/worksynclocal: Kotlin UI, sender service, listener, Wi-Fi transport and crypto.
- app/src/test: JVM protocol tests.
- .github/workflows/build-apk.yml: cloud build workflow.
- BUILD-WORKFLOW.txt: same workflow, easier to copy from an Android file manager.
