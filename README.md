# WorkSync Local v0.3.0 — diagnostic update

## Upgrade the existing GitHub build
The prior repository workflow expects the source archive named WorkSync-Local-GitHub-Build.zip.
Replace that existing archive with this version (rename this downloaded archive to WorkSync-Local-GitHub-Build.zip before uploading).
Do not leave duplicate old/new archives. Commit to main, then open the newest Actions run.
If you use the extracted project instead, replace its files with these, including the workflow.
The bundled workflow uses setup-android@v4 with platform-tools, which avoids the obsolete tools package.
Download the WorkSync-Local-debug-apk artifact, extract app-debug.apk and install it on both phones.
Fresh hosted builds can use different debug signing keys: if Android reports a signature mismatch,
uninstall the previous debug APK first (this clears app settings and history).
This protocol is incompatible with v0.2; both phones must use v0.3.

## Pairing
1. Connect both phones to the same trusted private Wi-Fi (not an isolated guest network).
2. Work phone: open WorkSync, enable notification access if authorized, and start Wi-Fi sender.
3. Personal phone: enter the work phone's displayed Wi-Fi IPv4 address, then Connect receiver.
4. Both screens show a fresh six-digit verification code. Compare the two codes in person. Only
   if they match, tap the appropriate Codes match / approve button on both phones within 60 seconds.
   Reject any unexpected pairing or different code. Approval is needed for every new session.
5. Sender can now tap Send test notification. The personal phone should display Connection test.
6. Optionally enable notification text on sender if authorized; default is app name only.
7. Keep receiver screen open; it disconnects in the background. Stop sender explicitly when done.
No cloud, no stored pairing password, no Bluetooth. The foreground sender stays visible.

## Diagnostics
Tap View connection diagnostics. Logs list listening IP+port, connection attempts, TCP results,
pairing status and timeouts, listener permission status, queued and received notifications.
Use Copy diagnostics to share logs for troubleshooting. Logs include local IP addresses and
times, but not pairing codes, message text or app names. Clear diagnostics deletes the in-memory log.
- No private Wi-Fi IPv4: connect both devices to the same trusted Wi-Fi; mobile data alone won't work.
- TCP connection refused: confirm sender is running and IP is correct.
- TCP timeout: check IP, router client isolation, VPN and network policy. Restart sender after Wi-Fi changes.
- Pairing mismatch: reject; install same app version on both phones and try again.
- Test arrives but real alerts don't: check notification listener access, Android and work-profile policies.
- Only app names arrive: notification text is disabled by default.
Some managed devices do not permit notification mirroring; do not bypass restrictions.

## Security
The fresh six-digit value is for human comparison, not an encryption key. New ephemeral P-256
ECDH key pairs and random nonces are committed before being revealed. HMAC-SHA256 derives
session material; both local human approvals and peer confirmation are required before the
sender opens the notification queue. Payloads use AES-256-GCM with per-session counters.
Compare the code directly on both screens; do not approve unknown requests or send codes over
a separate chat. Verification has a finite (six-digit) security margin and the protocol is a
prototype, not independently audited. Use approved devices and trusted Wi-Fi only; never port-forward.
Logs/history are in memory. No offline queue, reconnect automation, background receiver, or durable history.
The test notification does not depend on Android notification listener callbacks; it tests transport.
The Android SDK and Kotlin compiler are not installed in the creation environment. Archive and source
structure checked; GitHub Actions must compile and run the protocol tests. Device tests have not been run.
