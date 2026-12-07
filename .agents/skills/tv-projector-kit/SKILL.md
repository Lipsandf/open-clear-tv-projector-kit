---
name: tv-projector-kit
description: >-
  Interactive setup, optimization, debloating, remote-control, and LocalDrop deployment
  workflow for both certified Android TV / Google TV devices (e.g. Mi Stick, Mi TV) and
  AOSP projectors or TV boxes (e.g. HY320 t950s_be311). Use whenever the user wants to
  configure a TV or projector via ADB, replicate a projector setup, customize what apps/DNS/
  launcher/remote features to apply, or build and publish updated APKs to GitHub Releases.
---

# TV & Projector Interactive Setup Skill

Follow this interactive runbook whenever configuring a TV or projector with this repository.
**Never apply destructive or opinionated changes silently** — always inspect the device first,
ask the user what they want, back up before changing anything, and verify every step.

## Phase 1: Connect & Inspect (Read-Only)

1. Connect via ADB (`adb connect <IP>:5555` or USB/mDNS).
2. Read device characteristics without changing anything:
   ```powershell
   adb -s <TARGET> shell "getprop ro.product.model; getprop ro.product.manufacturer; getprop ro.build.version.release; getprop ro.product.cpu.abi; settings get global device_name; settings get global private_dns_mode; settings get global private_dns_specifier; pm path com.google.android.tv.remote.service; pm path com.mbox.accessibility; pm path com.droidlogic.miracast; cmd package resolve-activity -c android.intent.category.HOME -a android.intent.action.MAIN"
   ```
3. List installed third-party and user-facing apps (`pm list packages -3`) and system vendor bloat candidates.
4. Classify the target clearly:
   - **Certified Android TV / Google TV** (`com.google.android.tv.remote.service` present): Google's built-in remote service already works natively everywhere. Keep it untouched!
   - **AOSP Projector / TV Box** (`com.google.android.tv.remote.service` absent): Needs `Libremote Receiver` fallback (`AccessibilityService` + `RemoteInputMethodService` + mouse cursor + optional phone ADB keyboard injection).

## Phase 2: Ask the User Before Changing Anything

Present what was detected on the device, then ask the user's preferences (using structured questions or concise choices) across these 6 areas:

1. **Device Name (`Settings.Global.DEVICE_NAME`):**
   - Suggest a clear friendly name (e.g., `HY320 Living Room`, `Mi Stick Bedroom`) so `LocalDrop` and `Libremote` distinguish multiple devices cleanly.
2. **Launcher (`CleanYourTV` vs keep existing):**
   - Ask if they want to keep their current launcher (often recommended on certified Google TV) or replace a cluttered/ad-filled AOSP stock launcher with `CleanYourTV`.
   - If using `CleanYourTV`, confirm which apps should appear in `dock_apps` / `library_apps` (e.g., YouTube, Netflix, Prime Video, Miracast, LocalDrop, Libremote, RetroArch, etc.).
3. **Remote Control (`Libremote`):**
   - Ask whether to install `Libremote Receiver` (and `Libremote` on their phone).
   - **On Certified Android TV:** Only install if they want Wi-Fi file receiving via Libremote (`TvRemoteFallbackService` automatically stays inactive so Google's native remote service is never affected).
   - **On AOSP Projectors:** Confirm enabling `RemoteAccessibilityService`, `RemoteInputMethodService`, `SYSTEM_ALERT_WINDOW`, and (if `ro.adb.secure` is unset) ADB-over-Wi-Fi for YouTube TV / Cobalt keyboard fallback.
4. **File & APK Sharing (`LocalDrop`):**
   - Ask whether to install `LocalDrop` on TV/projector and phone, and enable background standby + boot auto-start + floating popup overlay over videos.
5. **Private DNS (Ad Blocking):**
   - **Do NOT assume!** Ask whether they:
     - Already run network-wide ad blocking (Pi-hole, AdGuard Home, router DNS) -> **leave Private DNS untouched**
     - Want AdGuard Private DNS (`dns.adguard-dns.com`) enabled (`private_dns_mode=hostname`)
     - Want a different custom DoT hostname
6. **Debloat & Performance Tweaks:**
   - Show which manufacturer stores / unused apps were found on the device (`pm list packages -3` / `cleanyourtv/hy320-custom-debloat.txt`).
   - Ask which apps to **keep** vs **disable** (`pm disable-user --user 0`, reversible anytime — never uninstall system apps unless requested).
   - On HY320 / AOSP devices with `/system/app/NetFocus` (`com.mbox.accessibility`): strongly recommend disabling `com.mbox.accessibility`, because it overwrites `enabled_accessibility_services` whenever Netflix opens and breaks remote accessibility controls.
   - Ask whether to apply `0.5x` animation scales (`window`, `transition`, `animator`) and `cached_apps_freezer = enabled`.

## Phase 3: Mandatory Pre-Change Backup (and Rollback Path)

Before installing, disabling, or editing any system setting, save a complete backup under `cleanyourtv/backup-<device_id>/`:
- `packages.txt` (`pm list packages -f`)
- `packages-disabled.txt` (`pm list packages -d`)
- `getprop.txt` (`getprop`)
- `settings.txt` (`settings list global; settings list system; settings list secure`)

If the user ever wants to undo changes later, use `scripts/restaurar-dispositivo.ps1 -TvHost <IP>` (which restores disabled packages, launcher, DNS, and animation scales from `cleanyourtv/backup-<device_id>/`, or `cleanyourtv/restore-hy320.ps1` for HY320 defaults).

## Phase 4: Execute Selected Steps

Run either targeted ADB commands matching the user's choices, or `scripts/replicar-projetor.ps1` with explicit switches (`-TvHost`, `-DeviceName`, `-InstallLauncher`, `-InstallLibremote`, `-InstallLocalDrop`, `-ApplyDebloat`, `-ApplyOptimizations`, `-EnableAdGuardDns` / `-PrivateDnsHost`).

Key rules while applying:
- **Never disable the stock launcher until the replacement launcher is verified installed (`pm path com.gathin.tvhome`) and set as Home (`cmd package set-home-activity`).**
- If `com.droidlogic` is present (`HY320`), `Libremote Receiver` (`v1.0.9+`) automatically triggers `com.droidlogic/.tvvolume.VolumeService` with `KeyEvent` extra and proportional steps (`5%` on `0..100` scales).
- Check `AppOps` (`SYSTEM_ALERT_WINDOW allow`) and runtime permissions (`POST_NOTIFICATIONS`) on Android 13+ so background overlays and notifications work without manual UI hunting (note some HY320 `com.android.tv.settings` builds crash on Settings exit).

## Phase 5: Verification Checklist

Always verify live on the device after applying changes:
1. Services running (`pidof app.libremotereceiver`, `pidof com.felipe.localdrop`, `pidof com.gathin.tvhome` if installed).
2. On AOSP devices: `dumpsys accessibility` shows `RemoteAccessibilityService` in **both** `Bound services` and `Enabled services`, with `Crashed services:{}`; `default_input_method` is `app.libremotereceiver/.RemoteInputMethodService` (or user's chosen keyboard); if Netflix is installed, confirm `com.mbox.accessibility` is disabled.
3. Confirm `device_name`, `window_animation_scale`, `cached_apps_freezer`, and `private_dns_mode` match exactly what the user chose.
4. Return the device cleanly to its Home screen (`input keyevent 3`).
5. **Security check — Wireless ADB (`5555`):** Ask the user whether to **disable Wireless ADB now** or keep it enabled:
   - Explain that leaving ADB over TCP (`5555`) active lets any device on the same Wi-Fi control the TV/projector.
   - Note the tradeoff on AOSP devices (`HY320`): `Libremote`'s built-in ADB keyboard fallback for YouTube TV / Cobalt uses ADB over Wi-Fi; if the user wants that or future quick tweaks on a trusted home network, they may keep it on, otherwise turn it off (`settings put global adb_wifi_enabled 0; setprop service.adb.tcp.port -1`, or toggle Debugging off in Developer Options).

## Phase 6: Building & Releasing Updates for Auto-Updater

Whenever code is fixed or updated:
1. Bump `versionCode` + `versionName` in the modified module(s):
   - `libremote-android-tv/app/build.gradle.kts` (`libremote-<X.Y.Z>.apk`)
   - `libremote-android-tv/tv/build.gradle.kts` (`libremote-receiver-<X.Y.Z>.apk`)
   - `localdrop/app/build.gradle.kts` (`localdrop-<X.Y>.apk`)
2. Ensure release keystores exist locally (never committed to git) and run:
   ```powershell
   .\scripts\build-releases.ps1
   ```
3. **Ask for explicit confirmation first** before committing/pushing or publishing a public GitHub Release (since releases are public and immediately picked up by installed apps). Once confirmed, publish with `.\scripts\publish-release.ps1 -Tag vX.Y.Z` attaching the APKs from `./releases/` (`libremote-X.Y.Z.apk`, `libremote-receiver-X.Y.Z.apk`, `localdrop-X.Y.apk`, `cleanyourtv-hy320-launcher.apk`).
