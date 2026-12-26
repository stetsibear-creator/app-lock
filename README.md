# App Lock

Android app that covers the apps you choose until you unlock them.

- Per app, pick any mix of: PIN, thumbprint, phone lock, typed sentence, math, 30-second wait, say why, pick minutes, memory game, walk 30 steps, scan a saved code, copy letters. Combine them with and/or.
- Camera and step permissions are asked only if you pick those ways.
- Locks again when you leave, after 1 minute, or after 5 minutes. Turning the screen off always locks.
- Goes online only to check for a newer version. The PIN is saved only in scrambled form.
- Backup: save every setting except the PIN to one file, and restore it.

## Install

On your phone, open the [newest release](https://github.com/stetsibear-creator/app-lock/releases/latest), download `AppLock.apk` and open it.

Every push builds the app and runs `ci/phone-test.sh` on a virtual phone. Results land on the `ci-results` branch. A release is published only from `main`, and only if every test passed.

The signing key in `app/debug.keystore` is public, so only install App Lock from this page.
