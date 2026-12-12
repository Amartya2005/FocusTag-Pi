# FocusTag student app (Android, Kotlin + Jetpack Compose)

Applies the zone app policy sent by the FocusTag hub (Raspberry Pi).

- **Primary mode: Accessibility** (student-owned phones, see `docs/adr/ADR-009`).
  When a restricted app opens, the student is sent home and shown a calm
  "paused in <room>" screen.
- **Optional mode: Device Owner** (institution-managed phones, PRD §11). The
  app uses `DevicePolicyManager.setPackagesSuspended()`.

## Build

Requirements: Android Studio (Ladybug or newer) / JDK 17, Android SDK 35.

1. Generate the site certificates on the Pi (once per site):
   `python tools/gen_site_ca.py --out backend/data/tls --ip <PI_IP> --dns focustag-edge.local`
2. Copy the **public** CA cert into the app:
   `cp backend/data/tls/ca.pem android/app/src/main/res/raw/focustag_ca.pem`
   The build fails without it on purpose. The app only trusts this CA and
   never uses plain HTTP (PRD §4.4).
3. `cd android && ./gradlew assembleDebug` (or open the folder in Android Studio).

> This code has **not been compiled yet**. The environment it was written in
> could not reach Google's Maven or SDK hosts. Expect a first-build pass to fix
> any minor API or version mismatches.

## Student flow

1. **Consent screen.** Explains the Accessibility permission and what the
   institution can see (PRD §11.2, §15.3).
2. **Pairing.** The admin creates a pairing code in the dashboard. Scanning the
   QR (`focustag://enroll?server=…&code=…`) with the camera opens the app
   prefilled; typing the hub address and code also works.
3. **Setup.** Turn on *FocusTag zone app policy* in Accessibility settings. On
   Android 13+ for sideloaded installs, first use *App info → ⋮ → Allow
   restricted settings*. Allow background use.
4. **Status.** Shows the current room, restricted apps, hub connection and last
   sync. The **Apps** tab lists per-package results; **Help** shows diagnostics
   and a support code.

## How it maps to the PRD

| PRD | Where |
|---|---|
| 7.4 apply algorithm (signature → sequence → capability → diff → apply → persist → ACK) | `enforce/EnforcementEngine.kt` |
| Command signature (ECDSA P-256, pinned at enrollment) | `enforce/CommandVerifier.kt` ↔ `backend/app/security.py` |
| 11.3 keep last policy offline; reconcile after reboot | `EnforcementEngine.reassert()`, `FocusTagApp`, `BootReceiver` |
| 11.6 WSS channel + durable reconcile | `net/CommandChannel.kt`, `work/ReconcileWorker.kt` |
| 13.4 / 13.5 command + ACK contracts | `data/Models.kt` |
| 15.1 device token in protected storage | `data/SecureStore.kt` (Android Keystore AES-GCM) |
| 7.3 package inventory (launchable apps only) | `enforce/Inventory.kt` |

## Testing without a phone

`tools/sim_device.py` speaks the same protocol (enroll, HELLO, verify the
signature, ACK). See the root README.
