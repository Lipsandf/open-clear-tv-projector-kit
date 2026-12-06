# Open TV & Projector Kit

An open-source toolkit to turn **AOSP projectors/TV boxes** (such as HY320 / `t950s_be311`) and **certified Android TV / Google TV devices** (such as Xiaomi Mi Stick / Mi TV) into fast, ad-free, phone-controlled setups with local file & APK sharing and built-in GitHub Releases auto-updates.

---

## What is included

| Component | Path | Purpose |
| :--- | :--- | :--- |
| **LocalDrop** | `localdrop/` | Fast local Wi-Fi file & APK sharing between Phone, Android TV, and AOSP Projectors (with background standby service, TV D-pad UI, and floating receive prompts). Includes GitHub Releases self-updater. |
| **Libremote (Phone + Receiver)** | `libremote-android-tv/` | Open-source Android TV Remote v2 client & receiver. Preserves Google's native remote service on certified TVs (`Mi Stick` / `Google TV`), and provides a full fallback server on AOSP devices (`Accessibility` D-pad, mouse trackpad cursor, volume OSD integration, bridge IME + phone ADB keyboard for YouTube TV/Cobalt). Both Phone and Receiver check GitHub Releases for updates. |
| **CleanYourTV Launcher & Debloat** | `cleanyourtv/` | Lightweight Android TV launcher (with `HOME` + `HOME.JM` intent support and customizable app dock/library) and safe debloat profiles + backup/restore scripts. |
| **Automation Scripts** | `scripts/` | Parameterized PowerShell ADB setup (`replicar-projetor.ps1`) and multi-APK release builder (`build-releases.ps1`). |
| **AI Setup Skill** | `.agents/skills/tv-projector-kit/` | Step-by-step interactive skill so any AI coding agent (Antigravity, Claude Code, Codex, Cursor, etc.) can inspect your TV/projector, **ask you what you want to keep/change**, apply only chosen tweaks safely, and verify everything. |

---

## Quick Start with an AI Agent (Recommended)

1. Clone this repository and open it with your AI assistant.
2. Connect your TV or projector via ADB (`adb connect <DEVICE_IP>:5555`).
3. Ask the assistant:
   > *"Use the `tv-projector-kit` skill to inspect my TV/projector at `<IP>` and guide me through configuring it."*
4. The assistant will **inspect the device first**, then **ask what you want** before touching anything:
   - Keep current launcher or switch to `CleanYourTV`
   - Install `Libremote` (full AOSP remote/mouse/keyboard vs keeping certified Google TV remote untouched)
   - Install `LocalDrop` for Wi-Fi file/APK transfer
   - Enable AdGuard Private DNS (`dns.adguard-dns.com`), custom DNS, or leave your existing router/network DNS untouched
   - Safe debloat & performance tweaks (`0.5x` animations, `cached_apps_freezer`, neutralizing HY320 `com.mbox.accessibility` Netflix conflict)
   - Friendly device name (`Settings.Global.DEVICE_NAME`)

---

## Downloading Prebuilt APKs & Auto-Updates

Prebuilt signed APKs are published in the **[Releases](https://github.com/Lipsandf/open-tv-projector-kit/releases)** tab (never inside git commits).

All three apps support **in-app updates via GitHub Releases** (`releases/latest`) using consistent asset filenames:
- `libremote-<X.Y.Z>.apk` — Libremote Phone app (also pushes updates to Libremote Receiver on paired TVs)
- `libremote-receiver-<X.Y.Z>.apk` — Libremote Receiver (can update both via phone and directly from TV Settings)
- `localdrop-<X.Y>.apk` — LocalDrop (24h auto-check + manual check in Settings)

> **Security note for forks:** If you build from source with your own signing key, set `RELEASE_CERT_SHA256` (`-Plibremote.releaseCert=<your_sha256>`) and point `libremote.updateUrl` / `LocalDrop`'s `UPDATE_URL` to your fork's repository. Private keystores (`*.jks`, `keystore.properties`, `keystore/`) are strictly excluded via `.gitignore`.

---

## Building from Source

Requirements: JDK 17+ and Android SDK (compileSdk 35/36).

```powershell
# Builds Libremote Phone, Libremote Receiver, LocalDrop, and CleanYourTV into ./releases/
.\scripts\build-releases.ps1
```

---

## Upstream Credits & Licenses

- **Libremote** (`libremote-android-tv/`): Based on [`sonalder-darlene/libremote-android-tv`](https://github.com/sonalder-darlene/libremote-android-tv) — see [libremote-android-tv/LICENSE](libremote-android-tv/LICENSE). Extended with an AOSP fallback remote server, mouse trackpad cursor support, proportional projector volume control + Droidlogic circular OSD trigger, ADB keyboard fallback, and monorepo release asset matching.
- **CleanYourTV** (`cleanyourtv/`): Based on [`Gathin23/cleanyourtv`](https://github.com/Gathin23/cleanyourtv) — see [cleanyourtv/LICENSE](cleanyourtv/LICENSE). Customized with `HOME.JM` launcher intent support, HY320 debloat/restore scripts, and `com.mbox.accessibility` mitigation.
- **LocalDrop** (`localdrop/`): Custom Jetpack Compose local Wi-Fi file/APK transfer app with TV D-pad focus navigation and GitHub Releases self-updater.
