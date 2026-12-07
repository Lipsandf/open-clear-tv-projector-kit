# Open Clear TV & Projector Kit 📺📱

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
      <img src="docs/images/localdrop-tv.png" alt="LocalDrop na TV enviando e recebendo arquivos pelo Wi-Fi" />
      <br />
      <b>2. LocalDrop (Envio de Arquivos & APKs)</b><br />
      <sub>Descubra celulares, TVs e projetores na mesma rede Wi-Fi e envie filmes, fotos ou APKs em segundos com um clique.</sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <img src="docs/images/localdrop-ajustes.png" alt="Ajustes do LocalDrop com atualização automática pelo GitHub" />
      <br />
      <b>3. LocalDrop (Auto-Update & Modo Espera)</b><br />
      <sub>Fica em espera no fundo, inicia ao ligar a TV e verifica atualizações direto nas Releases do GitHub.</sub>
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
| **LocalDrop** | [`localdrop/`](localdrop/) | App rápido para enviar e receber **arquivos e APKs pelo Wi-Fi** entre Celular, Android TV e Projetor. Tem navegação por controle remoto (D-pad), modo espera em segundo plano e janela flutuante ao receber arquivos. |
| **Libremote (Celular + Receiver)** | [`libremote-android-tv/`](libremote-android-tv/) | Controle remoto via Wi-Fi com **D-pad, trackpad de mouse, teclado do celular no YouTube TV/Cobalt e controle de volume**. Em TVs certificadas (Mi Stick / Google TV) preserva o serviço nativo do Google; em projetores AOSP antigos (HY320), usa o Receiver com Acessibilidade + fallback ADB + OSD circular de volume Droidlogic. |
| **CleanYourTV (Launcher & Debloat)** | [`cleanyourtv/`](cleanyourtv/) | Launcher leve estilo Google TV limpa (com suporte aos intents `HOME` e `HOME.JM` de projetores chineses), scripts seguros para desativar apps chineses inúteis e restauração rápida se precisar. |
| **Scripts de Automação** | [`scripts/`](scripts/) | [`replicar-projetor.ps1`](scripts/replicar-projetor.ps1) (configuração via ADB no Windows) e [`build-releases.ps1`](scripts/build-releases.ps1) (gera os 4 APKs assinados de uma vez). |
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
   - **No celular:** instale `libremote-1.0.4.apk` (controle remoto) e `localdrop-1.5.apk` (enviar arquivos/APKs).
   - **Na TV ou Projetor:** instale `localdrop-1.5.apk`, `libremote-receiver-1.0.12.apk` e (opcional, se quiser trocar a tela inicial) `cleanyourtv-hy320-launcher.apk`.
2. **Como jogar os primeiros APKs para a TV/projetor sem pen drive?**
   - Se já tiver ADB conectado: `adb install localdrop-1.5.apk`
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

## Créditos e Licenças (Projetos Base)

Este repositório reúne integrações, correções e aplicativos próprios apoiados em excelentes projetos open source:

- **Libremote** (`libremote-android-tv/`): Baseado em [`sonalder-darlene/libremote-android-tv`](https://github.com/sonalder-darlene/libremote-android-tv) — licença em [`libremote-android-tv/LICENSE`](libremote-android-tv/LICENSE). Estendido com servidor de fallback para projetores AOSP, cursor de mouse estilo trackpad, controle proporcional de volume + OSD circular Droidlogic no HY320, fallback de digitação via ADB para YouTube TV/Cobalt e atualização via GitHub Releases no monorepo.
- **CleanYourTV** (`cleanyourtv/`): Baseado em [`Gathin23/cleanyourtv`](https://github.com/Gathin23/cleanyourtv) — licença em [`cleanyourtv/LICENSE`](cleanyourtv/LICENSE). Customizado com suporte ao intent `HOME.JM` de projetores HY320, perfis seguros de debloat/restore e mitigação do conflito de Acessibilidade (`com.mbox.accessibility`).
- **LocalDrop** (`localdrop/`): Aplicativo em Jetpack Compose criado neste projeto para transferência local de arquivos/APKs com foco completo para controle remoto D-pad de TV e auto-atualização via GitHub Releases.
- Demais arquivos do kit: Licença MIT em [`LICENSE`](LICENSE).
