# Checklist de Replicação — Projetor HY320 (`t950s_be311`)

Este checklist documenta a configuração completa aplicada aos projetores HY320 (`Quarto 2` e `Quarto 3`).

> **Exclusões combinadas:** `Paradox Play` (`com.example.paradoxplay`) e `Paradox Music` (`com.example.paradoxmusic`) **não** são incluídos.

## 1. APKs gerados pelo projeto (`releases/`, via `scripts/build-releases.ps1`)
- `cleanyourtv-hy320-launcher.apk` (`com.gathin.tvhome`, launcher leve com dock customizado + suporte a `HOME.JM`)
- `libremote-1.0.3.apk` (`app.libremotetvservice`, controle celular + modo mouse + teclado ADB + auto-updater GitHub)
- `libremote-receiver-1.0.11.apk` (`app.libremotereceiver`, receptor TV/AOSP + Acessibilidade + IME + volume circular + auto-updater GitHub)
- `localdrop-1.4.apk` (`com.felipe.localdrop`, envio de arquivos/APKs + auto-updater GitHub)

## 2. Replicação rápida via script
Para aplicar toda a configuração padrão HY320 em um projetor novo (substituindo IP e nome):
```powershell
.\scripts\replicar-projetor.ps1 -TvHost 10.10.0.XX -DeviceName "HY320 Quarto X" -AllHy320Defaults
```
- Se quiser ativar Private DNS contra anúncios: adicione `-EnableAdGuardDns` (ou `-PrivateDnsHost "seu.dns.aqui"`).
- O script faz backup completo em `cleanyourtv/backup-<ip>/` antes de alterar qualquer coisa.

## 3. O que é configurado no HY320
1. **Launcher `CleanYourTV`** como padrão (`HOME` e `HOME.JM`) e desativação do launcher original (`com.htc.htclauncherhighenglishd08`).
2. **Debloat seguro (`cleanyourtv/hy320-custom-debloat.txt`):** inclui desativar `com.mbox.accessibility` (**NetFocus**, que desligava a Acessibilidade ao abrir a Netflix).
3. **Otimizações:** escalas de animação em `0.5` e `cached_apps_freezer = enabled` (DNS privado mantido conforme escolha do usuário).
4. **Permissões e serviços:** `SYSTEM_ALERT_WINDOW allow` + `POST_NOTIFICATIONS`, `RemoteAccessibilityService` ativo, `RemoteInputMethodService` padrão e `device_name` configurado.
