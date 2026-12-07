# Open Clear TV & Projector Kit 📺📱

> 🇧🇷 **[Versão completa em Português](README.md)** · **[Download APKs (Releases)](https://github.com/Lipsandf/open-clear-tv-projector-kit/releases)**

An open-source toolkit to turn **uncertified AOSP projectors / TV boxes** (e.g., HY320 / `t950s_be311`) and **certified Android TV / Google TV devices** (e.g., Xiaomi Mi Stick / Mi TV) into fast, ad-free, phone-controlled setups with Wi-Fi file & APK sharing and GitHub Releases auto-updates.

---

## Real Screenshots (HY320 Projector)

| CleanYourTV Launcher | LocalDrop (Wi-Fi Files & APKs) | Libremote Receiver (AOSP Guide) |
| :---: | :---: | :---: |
| ![CleanYourTV](docs/images/cleanyourtv-home.png) | ![LocalDrop](docs/images/localdrop-tv.png) | ![Libremote Receiver](docs/images/libremote-receiver.png) |

---

## Included Components

- **`localdrop/`** — Jetpack Compose Wi-Fi file & APK sharing + TV category Hub (`Histórico`), background pure-Kotlin **DLNA/UPnP MediaRenderer** (Play/Pause/Seek with Web Video Caster / VLC / BubbleUPnP), zero-copy HTTP media streaming (`Media3 ExoPlayer`), H.264 screen mirroring, and GitHub auto-updater.
- **`libremote-android-tv/`** — Open-source Android TV Remote v2 client & receiver. Preserves Google's native service on certified TVs, and enables full remote control on AOSP projectors (`AccessibilityService` D-pad, mouse trackpad cursor, Droidlogic circular volume OSD, bridge IME + ADB keyboard fallback for YouTube TV/Cobalt).
- **`cleanyourtv/`** — Clean Android TV launcher (`HOME` + `HOME.JM` intents) with reversible HY320 debloat profiles (`hy320-custom-debloat.txt`) and backup/restore tooling.
- **`scripts/`** — ADB setup (`replicar-projetor.ps1`), backup rollback (`restaurar-dispositivo.ps1`), multi-APK release builder (`build-releases.ps1`), and GitHub Release publisher (`publish-release.ps1`).
- **`.agents/skills/tv-projector-kit/`** — Interactive AI setup runbook that inspects the target first, asks for user preferences (launcher, DNS, debloat, remote), backs up before changes, verifies, and checks ADB/release safety.

---

## Tested Devices

| Device | Platform | Status |
| :--- | :--- | :--- |
| **HY320 Projector** (`t950s_be311`) | AOSP (uncertified) | `CleanYourTV`, `LocalDrop`, `Libremote Receiver` (Accessibility + IME + Droidlogic volume OSD + ADB YouTube typing) verified |
| **Xiaomi Mi Stick** (`MiTV-AFMU1`) | Certified Android TV | `LocalDrop` (`v1.6` TV Hub + DLNA verified) + `Libremote Receiver` verified (native Google remote untouched) |
| **Samsung Galaxy S26 Ultra** | Android Phone | `Libremote` (`v1.0.4`) + `LocalDrop` (`v1.5`/`v1.6`) verified |

---

## Quick Start

1. **Prebuilt APKs:** Download `libremote-1.0.4.apk`, `libremote-receiver-1.0.12.apk`, `localdrop-1.6.apk`, and optionally `cleanyourtv-hy320-launcher.apk` from **[Releases](https://github.com/Lipsandf/open-clear-tv-projector-kit/releases)**.
2. **AI-Guided ADB Setup:** Connect ADB (`adb connect <IP>:5555`) and prompt your AI assistant:
   > *"Use the `tv-projector-kit` skill to inspect my TV/projector at `<IP>` and guide me through configuring it."*
3. **Rollback:** Restore packages, launcher, DNS, and animation scales from `cleanyourtv/backup-<IP>/` anytime:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\scripts\restaurar-dispositivo.ps1 -TvHost 10.10.0.XX -DisableWifiAdb
   ```

---

## Permissions & Play Protect Transparency

- `AccessibilityService` (`Libremote Receiver`) is required solely to inject D-pad, Back, and tap events on AOSP devices lacking Google TV Remote Service.
- `SYSTEM_ALERT_WINDOW` renders non-intrusive incoming file prompts on TV/projector screens.
- `REQUEST_INSTALL_PACKAGES` opens Android's standard package installer only when you send an APK or confirm a signed GitHub Release update.

---

## Licenses

- **`libremote-android-tv/`** (and `libremote-*.apk` / `libremote-receiver-*.apk`): **GNU GPLv3** — see [`libremote-android-tv/LICENSE`](libremote-android-tv/LICENSE) (binary APKs are distributed alongside full source code in this repository).
- **`cleanyourtv/`**: **MIT License** — see [`cleanyourtv/LICENSE`](cleanyourtv/LICENSE) (Outfit font under SIL OFL 1.1).
- **`localdrop/`, `scripts/`, `docs/`, `.agents/`**: **MIT License** — see [`LICENSE`](LICENSE).
