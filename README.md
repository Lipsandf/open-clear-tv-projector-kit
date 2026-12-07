# Open Clear TV & Projector Kit 📺📱

> 🌐 **[English Summary](README.en.md)** · **[Baixar APKs (Releases)](https://github.com/Lipsandf/open-clear-tv-projector-kit/releases)**

Um kit **100% open source** para transformar **projetores AOSP / TV Boxes antigos** (como HY320 / `t950s_be311`) e **Android TVs / Google TVs certificadas** (como Xiaomi Mi Stick / Mi TV) em aparelhos rápidos, limpos, sem propagandas, controlados pelo celular, com envio instantâneo de arquivos/APKs pelo Wi-Fi e **atualização automática direto pelo GitHub Releases**.

> [!TIP]
> **Novo por aqui?** Você pode configurar tudo automaticamente usando uma **Inteligência Artificial** (Antigravity, Claude Code, Codex, Cursor, etc.) — ela analisa sua TV/projetor primeiro e **pergunta passo a passo o que você quer instalar, manter ou remover** — ou simplesmente baixar os APKs prontos na aba [Releases](https://github.com/Lipsandf/open-clear-tv-projector-kit/releases).

---

## Como fica na prática (Telas reais no projetor HY320)

<table>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/cleanyourtv-home.png" alt="Launcher CleanYourTV no projetor HY320" />
      <br />
      <b>1. Launcher CleanYourTV</b><br />
      <sub>Tela inicial limpa, leve, sem banners de anúncios e focada apenas nos seus apps e entradas HDMI/Miracast.</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/localdrop-tv.png" alt="LocalDrop Hub na TV com Enviar/Receber, DLNA/Cast e categorias" />
      <br />
      <b>2. LocalDrop TV Hub (Arquivos, APKs &amp; DLNA/Cast)</b><br />
      <sub>Tela inicial pensada para controle remoto com Enviar/Receber, Enviar App, DLNA/Cast em espera e categorias (Vídeos, Imagens, Música, APK e Documentos).</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/localdrop-ajustes.png" alt="Ajustes do LocalDrop com DLNA/WebCast e atualização automática pelo GitHub" />
      <br />
      <b>3. LocalDrop (DLNA, Espelhamento &amp; Auto-Update)</b><br />
      <sub>Receptor DLNA/UPnP em espera com consumo mínimo (~0% CPU parado), inicia ao ligar a TV e atualiza direto pelas Releases do GitHub.</sub>
    </td>
    <td align="center" width="50%">
      <img src="docs/images/libremote-receiver-settings.png" alt="Libremote Receiver com controle por Acessibilidade e atualização automática" />
      <br />
      <b>4. Libremote Receiver (Controle Total no Projetor)</b><br />
      <sub>Permite controlar direcional, mouse, volume circular na tela (Droidlogic) e teclado do celular até em projetores antigos sem Android TV nativo.</sub>
    </td>
  </tr>
</table>

<details>
<summary>Ver mais uma tela: Tela inicial do Libremote Receiver aguardando conexão</summary>
<br />
<p align="center">
  <img src="docs/images/libremote-receiver.png" alt="Tela inicial do Libremote Receiver pronta para receber arquivos do celular" width="80%" />
</p>
</details>

---

## O que vem neste repositório

| Componente | Pasta | Para que serve |
| :--- | :--- | :--- |
| **LocalDrop** | [`localdrop/`](localdrop/) | Envio de **arquivos e APKs pelo Wi-Fi**, novo **TV Hub por categorias** (`Histórico`), **receptor DLNA/UPnP** em espera (compatível com Web Video Caster / VLC / BubbleUPnP), streaming HTTP local ao compartilhar vídeos/links (`Media3 ExoPlayer`) e espelhamento de tela H.264. |
| **Libremote (Celular + Receiver)** | [`libremote-android-tv/`](libremote-android-tv/) | Controle remoto via Wi-Fi com **D-pad, trackpad de mouse, teclado do celular no YouTube TV/Cobalt e controle de volume**. Em TVs certificadas (Mi Stick / Google TV) preserva o serviço nativo do Google; em projetores AOSP antigos (HY320), usa o Receiver com Acessibilidade + fallback ADB + OSD circular de volume Droidlogic. |
| **CleanYourTV (Launcher & Debloat)** | [`cleanyourtv/`](cleanyourtv/) | Launcher leve estilo Google TV limpa (com suporte aos intents `HOME` e `HOME.JM` de projetores chineses), scripts seguros para desativar apps chineses inúteis e restauração rápida se precisar. |
| **Scripts de Automação** | [`scripts/`](scripts/) | [`replicar-projetor.ps1`](scripts/replicar-projetor.ps1) (configuração via ADB), [`restaurar-dispositivo.ps1`](scripts/restaurar-dispositivo.ps1) (desfazer a partir do backup) e [`build-releases.ps1`](scripts/build-releases.ps1) / [`publish-release.ps1`](scripts/publish-release.ps1). |
| **Guia Técnico HY320** | [`docs/`](docs/) | Documentação passo a passo de ajustes testados no projetor HY320 (`docs/CHECKLIST-HY320.md`). |
| **Skill Interativa para IA** | [`.agents/skills/tv-projector-kit/`](.agents/skills/tv-projector-kit/) | Manual interativo para qualquer agente de IA conduzir a instalação perguntando suas preferências antes de alterar a TV ou o projetor. |

---

## Opção 1 — Configurar usando uma IA (Mais fácil e dinâmico ⭐)

Ideal se você nunca mexeu com ADB e quer personalizar o que entra e o que sai na sua TV/projetor:

1. **Ative a Depuração USB / ADB** na sua TV ou projetor e descubra o IP dele na rede Wi-Fi (ex.: `10.10.0.33`).
2. **Clone ou baixe** este repositório e abra a pasta em seu assistente de IA (Antigravity, Claude Code, Codex, Cursor, etc.).
3. Conecte no ADB pelo terminal:
   ```powershell
   adb connect IP_DA_SUA_TV:5555
   ```
4. Envie este comando para a IA:
   > **"Use a skill `tv-projector-kit` para inspecionar meu aparelho em `IP_DA_SUA_TV:5555` e me guie na configuração."**

### O que a IA vai fazer (sem sair alterando nada sem permissão)
Antes de aplicar qualquer mudança, a IA analisa se o aparelho é um **projetor/box AOSP** ou uma **Android TV / Google TV certificada** e pergunta o que **você** prefere:

- **Launcher:** manter a tela original ou trocar pelo **CleanYourTV**?
- **Controle pelo celular:** instalar **Libremote Phone + Receiver** completo (mouse, teclado no YouTube TV e volume) ou manter só o protocolo nativo do Google TV?
- **Envio de arquivos/APKs:** instalar o **LocalDrop** com inicialização automática na TV e no celular?
- **Bloqueio de anúncios (DNS):** ativar DNS Privado do AdGuard (`dns.adguard-dns.com`), usar seu DNS próprio ou **não mexer no DNS** (ideal para quem já tem Pi-hole / AdGuard Home no roteador)?
- **Limpeza e velocidade (Debloat):** reduzir animações para `0.5x`, ativar `cached_apps_freezer`, dar um nome amigável ao aparelho na rede (ex.: `Projetor Quarto`) e corrigir o bug de Acessibilidade que trava com Netflix em projetores HY320.

---

## Opção 2 — Instalar manualmente os APKs prontos (Sem programar)

Se você só quer os aplicativos prontos para usar no dia a dia:

1. Acesse a aba **[Releases](https://github.com/Lipsandf/open-clear-tv-projector-kit/releases)** e baixe os APKs da versão mais recente:
   - **No celular:** instale `libremote-1.0.4.apk` (controle remoto) e `localdrop-1.6.apk` (enviar arquivos/APKs, streaming e espelhamento).
   - **Na TV ou Projetor:** instale `localdrop-1.6.apk`, `libremote-receiver-1.0.12.apk` e (opcional, se quiser trocar a tela inicial) `cleanyourtv-hy320-launcher.apk`.
2. **Como jogar os primeiros APKs para a TV/projetor sem pen drive?**
   - Se já tiver ADB conectado: `adb install localdrop-1.6.apk`
   - Depois que o **LocalDrop** estiver na TV, você nunca mais precisa de pen drive ou cabo: basta abrir o LocalDrop no celular e clicar em **Enviar App (APK)** para mandar qualquer novo aplicativo direto pelo Wi-Fi!

---

## Atualização automática pelos próprios apps 🔄

Todos os três aplicativos principais verificam atualizações automaticamente em `releases/latest` deste repositório:

| App | Arquivo na Release | Como atualizar |
| :--- | :--- | :--- |
| **Libremote (Celular)** | `libremote-<versao>.apk` | Verifica automaticamente ao abrir e também pode enviar a atualização do Receiver direto para a TV pareada. |
| **Libremote Receiver (TV)** | `libremote-receiver-<versao>.apk` | No menu **Settings → Check for updates** dentro do app ou enviado pelo Libremote do celular. |
| **LocalDrop (Celular e TV)** | `localdrop-<versao>.apk` | Verifica automaticamente a cada 24h ou na hora pela aba **Ajustes → Verificar atualização**. |

---

## Compilar do zero (Para desenvolvedores)

Requisitos: **JDK 17+** e **Android SDK** (`compileSdk` 35/36).

```powershell
# Compila CleanYourTV, Libremote Phone, Libremote Receiver e LocalDrop para a pasta ./releases/
.\scripts\build-releases.ps1
```

> [!IMPORTANT]
> **Nota de segurança para forks:** Caso faça um fork e compile com a sua própria chave de assinatura (`.jks`), configure a variável `RELEASE_CERT_SHA256` (`-Plibremote.releaseCert=<seu_sha256>`) e aponte `libremote.updateUrl` / `LocalDrop UPDATE_URL` para o seu repositório. Arquivos de keystore privados (`*.jks`, `keystore.properties`, `keystore/`) são bloqueados pelo `.gitignore` e nunca devem ser enviados ao Git.

---

## Aparelhos testados e compatibilidade

| Aparelho | Tipo / Sistema | O que foi testado e funciona | Observações |
| :--- | :--- | :--- | :--- |
| **Projetor HY320** (`t950s_be311`) | AOSP (sem certificação Google TV) | `CleanYourTV` (`HOME`/`HOME.JM`), `LocalDrop`, `Libremote Receiver` (Acessibilidade D-pad + trackpad + teclado + volume OSD circular Droidlogic), YouTube TV via ADB | Requer desativar `com.mbox.accessibility` (NetFocus) se usar Netflix + Acessibilidade; Google Cast oficial não funciona por falta de chaves certificadas |
| **Xiaomi Mi Stick** (`MiTV-AFMU1`) | Android TV / Google TV certificada | `LocalDrop` (envio/recebimento Wi-Fi) + `Libremote Receiver` (recebimento criptografado) + controle nativo do Google TV preservado | `TvRemoteFallbackService` fica inativo automaticamente para não interferir no controle nativo do Google |
| **Samsung Galaxy S26 Ultra** (`SM_S948B`) | Celular Android | `Libremote` (D-pad, mouse, teclado normal + fallback ADB para YouTube TV) e `LocalDrop` (envio de arquivos/APKs + auto-update) | — |

---

## Como desfazer tudo (Restauração via backup) 🔄

O fluxo da skill e do `replicar-projetor.ps1` sempre salva antes um snapshot em `cleanyourtv/backup-<IP>/` (`packages-disabled.txt`, `settings.txt`, `getprop.txt`). Para reverter os pacotes desativados, voltar o launcher original e restaurar DNS/animações:

```powershell
powershell -ExecutionPolicy Bypass -File .\scripts\restaurar-dispositivo.ps1 -TvHost 10.10.0.XX
```

- Adicione `-DisableWifiAdb` se quiser desligar a porta ADB Wi-Fi (`5555`) ao final (recomendado em redes compartilhadas caso não precise de digitação ADB no YouTube TV).

---

## Transparência, Permissões e Google Play Protect 🛡️

Por funcionarem fora da Play Store (e em projetores sem serviços do Google), algumas permissões sensíveis do Android precisam ser concedidas e podem gerar avisos do Play Protect:

| App | Permissão | Por que é necessária |
| :--- | :--- | :--- |
| **Libremote Receiver** | `Acessibilidade` (`RemoteAccessibilityService`) | Permite simular D-pad, Voltar e cliques em projetores AOSP que não possuem o serviço de controle do Google TV. |
| **Libremote Receiver & LocalDrop** | `Sobrepor outros apps` (`SYSTEM_ALERT_WINDOW`) | Exibe avisos rápidos de arquivo recebido por cima de filmes/launchers e mantém o serviço de espera confiável na TV. |
| **Libremote Receiver & LocalDrop** | `Instalar apps desconhecidos` | Só abre o instalador oficial do Android quando você envia um APK ou baixa uma atualização confirmada por você no GitHub Releases. |

Todo o código-fonte dos aplicativos está 100% aberto neste repositório e as atualizações oficiais verificam assinatura do certificado + hash SHA-256 antes de abrir o instalador.

---

## Créditos e Licenças (Projetos Base)

Este repositório combina componentes com licenças distintas e compatíveis:

- **Libremote** (`libremote-android-tv/`, incluindo `libremote-*.apk` e `libremote-receiver-*.apk`): Baseado em [`sonalder-darlene/libremote-android-tv`](https://github.com/sonalder-darlene/libremote-android-tv) — licenciado sob **GNU GPLv3** (veja [`libremote-android-tv/LICENSE`](libremote-android-tv/LICENSE)). A distribuição dos APKs nas Releases segue a GPLv3 porque o código-fonte completo acompanha este repositório.
- **CleanYourTV** (`cleanyourtv/`, incluindo `cleanyourtv-hy320-launcher.apk`): Baseado em [`Gathin23/cleanyourtv`](https://github.com/Gathin23/cleanyourtv) — licenciado sob **MIT** ([`cleanyourtv/LICENSE`](cleanyourtv/LICENSE)), com fonte Outfit sob SIL OFL 1.1.
- **LocalDrop, scripts, documentação e skill** (`localdrop/`, `scripts/`, `docs/`, `.agents/skills/`): Licenciados sob **MIT** ([`LICENSE`](LICENSE)).
