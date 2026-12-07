# Checklist de Replicação — Projetor HY320 (`t950s_be311`)

Este checklist documenta a configuração completa aplicada aos projetores HY320 (`Quarto 2` e `Quarto 3`) e como reverter todas as alterações.

> **Exclusões combinadas:** `Paradox Play` (`com.example.paradoxplay`) e `Paradox Music` (`com.example.paradoxmusic`) **não** são incluídos.

## 1. APKs gerados pelo projeto (`releases/`, via `scripts/build-releases.ps1`)
- `cleanyourtv-hy320-launcher.apk` (`com.gathin.tvhome`, launcher leve com dock customizado + suporte a `HOME.JM`)
- `libremote-1.0.4.apk` (`app.libremotetvservice`, controle celular + modo mouse + teclado ADB + auto-updater GitHub)
- `libremote-receiver-1.0.12.apk` (`app.libremotereceiver`, receptor TV/AOSP + Acessibilidade + IME + volume circular + auto-updater GitHub)
- `localdrop-1.6.apk` (`com.felipe.localdrop`, envio de arquivos/APKs + TV Hub + DLNA/Cast + auto-updater GitHub)

## 2. Replicação rápida via script
Para aplicar toda a configuração padrão HY320 em um projetor novo (substituindo IP e nome):
```powershell
.\scripts\replicar-projetor.ps1 -TvHost 10.10.0.XX -DeviceName "HY320 Quarto X" -AllHy320Defaults
```
- Se quiser ativar Private DNS contra anúncios: adicione `-EnableAdGuardDns` (ou `-PrivateDnsHost "seu.dns.aqui"`).
- O script faz backup completo em `cleanyourtv/backup-<ip>/` antes de alterar qualquer coisa.

## 3. O que o perfil HY320 altera e o que há em `hy320-custom-debloat.txt`
1. **Launcher `CleanYourTV`** como padrão (`HOME` e `HOME.JM`) e desativação reversível do launcher original (`com.htc.htclauncherhighenglishd08` via `pm disable-user --user 0`).
2. **Lista `cleanyourtv/hy320-custom-debloat.txt` (todos os itens usam `pm disable-user --user 0`, 100% reversíveis sem root):**
   - **Conflito de Acessibilidade no HY320 (`com.mbox.accessibility` / NetFocus):** serviço proprietário do firmware que desativa outros serviços de Acessibilidade sempre que a Netflix é aberta. Desativar apenas este pacote permite que `Libremote Receiver` e Netflix coexistam; se você não usa Netflix nem controle por Acessibilidade, pode mantê-lo ativo.
   - **Lojas alternativas e launchers extras pré-instalados:** `com.master.apps`, `com.master.tv.market`, `com.overseas.store.appstore`, `cm.aptoide.pt`, `com.jm.jmlauncher`, `com.fb`.
   - **Players / apps redundantes ou com propaganda:** `com.mxtech.videoplayer.ad`, `com.android.chrome`, `com.droidlogic.videoplayer`, `com.droidlogic.imageplayer`, `com.google.android.katniss`, `com.google.android.tvrecommendations`.
   - **Serviços Android sem utilidade em projetor:** printspooler, wallpaperbackup, camera2, hotspot2, soundpicker, htmlviewer, musicfx, calendar/contacts syncadapters, adservices/ondevicepersonalization.
   - **Mantidos de propósito:** Netflix, YouTube, Prime Video, AirScreen, Miracast, RetroArch, ES File Explorer, Play Store/GMS, keystone (`tcorrection`), `htcsettings`, `tvinput`, `updater`.
3. **Otimizações:** escalas de animação em `0.5` e `cached_apps_freezer = enabled` (DNS privado mantido conforme escolha do usuário).
4. **Permissões e serviços:** `SYSTEM_ALERT_WINDOW allow` + `POST_NOTIFICATIONS`, `RemoteAccessibilityService` ativo, `RemoteInputMethodService` padrão e `device_name` configurado.

## 4. Como reverter / restaurar tudo usando o backup
Caso queira desfazer as alterações e voltar exatamente ao estado anterior salvo em `cleanyourtv/backup-<ip>/`:
```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\restaurar-dispositivo.ps1 -TvHost 10.10.0.XX
```
Para HY320 específico sem usar backup salvo, também existe `cleanyourtv/restore-hy320.ps1`. Se quiser desativar o ADB por Wi-Fi ao final, adicione `-DisableWifiAdb`.
