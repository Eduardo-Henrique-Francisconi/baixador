# Baixador

Baixe vídeos, músicas e imagens do **YouTube, X (Twitter) e Pinterest**, e de outros sites suportados pelo [yt-dlp](https://github.com/yt-dlp/yt-dlp). O projeto tem três partes:

- **Baixador para PC** (`baixador_web.py`): interface web local, com vários links de uma vez e fila com progresso.
- **App Android** (`android/`): baixa no próprio celular e tem um menu no "Compartilhar" do YouTube, X e Pinterest.
- **Extensão de navegador** (`extensao/`): baixa sozinha pelo navegador (Brave, Chrome, Edge), sem programa externo, com escolha de qualidade e MP3.

**Baixar sem compilar nada:** o APK do Android e a extensão (.zip) ficam na página de [versões (Releases)](https://github.com/Eduardo-Henrique-Francisconi/baixador/releases/latest).

![Tela do Baixador](docs/screenshot.png)

## Recursos

- **Vários links de uma vez:** cole um por linha. Links repetidos são ignorados.
- **Fila com downloads simultâneos:** escolha de 1 a 6 downloads ao mesmo tempo.
- **Vídeo em MP4**, com limite de qualidade (de 4K a 360p), ou **só o áudio em MP3**.
- **Playlists inteiras** e **legendas** (pt / en), se quiser.
- **Progresso detalhado:** miniatura, título, porcentagem, velocidade e tempo restante.
- **Ações por item:** cancelar, tentar de novo e abrir a pasta.
- **Logs completos** no terminal e no arquivo `baixador.log`.
- **X e Pinterest:** vídeos e GIFs passam pelo yt-dlp, e posts só com imagem são baixados em resolução original. Links curtos `pin.it` também funcionam.
- **Extensão de navegador** independente: escolhe a qualidade, junta vídeo e áudio e converte para MP3 com ffmpeg dentro do navegador (veja [extensao/LEIAME.md](extensao/LEIAME.md)).
- **Suporte a cookies**, para vídeos com restrição de idade ou que pedem login.
- **Dicas na tela** quando algo dá errado, como a falta do ffmpeg ou do Deno.
- **Só local:** o servidor escuta apenas em `127.0.0.1` e recusa pedidos vindos de outros sites.

## Requisitos

| O quê | Para quê | Obrigatório? |
|---|---|---|
| Python 3.9+ | Rodar o programa | Sim |
| [yt-dlp](https://github.com/yt-dlp/yt-dlp) | Fazer os downloads | Sim |
| [Deno](https://deno.com) (ou Node.js) | Resolver os desafios de JavaScript do YouTube | Sim, para o YouTube |
| [ffmpeg](https://ffmpeg.org) | Juntar vídeo e áudio em alta qualidade e gerar MP3 | Recomendado |

Sem o **Deno**, o YouTube costuma dar o erro `Requested format is not available`. Sem o **ffmpeg**, a qualidade fica limitada (geralmente 360p a 720p) e o áudio não é convertido para MP3.

## Instalação

```bash
git clone https://github.com/Eduardo-Henrique-Francisconi/baixador.git
cd baixador
pip install -r requirements.txt
```

Instale o Deno e o ffmpeg:

**Windows**
```powershell
winget install DenoLand.Deno
winget install ffmpeg
```

**macOS**
```bash
brew install deno ffmpeg
```

**Linux (Debian/Ubuntu)**
```bash
curl -fsSL https://deno.land/install.sh | sh
sudo apt install ffmpeg
```

Depois de instalar, **feche e abra o terminal de novo** para ele encontrar os programas.

## Uso

### Interface web

```bash
python baixador_web.py
```

O navegador abre sozinho em `http://127.0.0.1:8765`. Se essa porta estiver ocupada, o programa usa a próxima livre.

1. Cole os links na caixa de texto, um por linha.
2. Escolha o formato, a qualidade, quantos downloads simultâneos e a pasta de destino.
3. Clique em **Baixar** (ou aperte `Ctrl + Enter`).

Por padrão, os arquivos vão para `~/Downloads/Baixador`.

Para ver também o debug completo do yt-dlp:

```bash
python baixador_web.py --verbose
```

### Linha de comando

Para algo rápido, sem interface:

```bash
python baixar_youtube.py URL [URL ...]
python baixar_youtube.py URL --audio              # só o áudio, em mp3
python baixar_youtube.py URL --qualidade 720      # no máximo 720p
python baixar_youtube.py URL --legendas           # baixa legendas pt/en
python baixar_youtube.py URL --pasta "C:/Videos"  # pasta de destino
```

## Vídeos com restrição de idade (cookies)

Alguns vídeos só abrem para uma conta logada e maior de 18 anos. Para baixar esses vídeos:

1. No navegador, instale a extensão **Get cookies.txt LOCALLY**.
2. Abra o **youtube.com** logado numa conta 18+.
3. Clique na extensão e em **Export**, que salva um `cookies.txt`.
4. No Baixador, clique em **Carregar cookies.txt** e escolha o arquivo.

O arquivo é validado, salvo como `cookies.txt` ao lado do script (fora do git) e usado nos próximos downloads. Quando os cookies expirarem, exporte e carregue de novo. **Não compartilhe esse arquivo:** ele dá acesso à sua conta.

O Baixador também consegue ler os cookies direto do navegador. No Windows, porém, o Chrome, o Brave e o Edge costumam travar ou criptografar esses cookies, por isso o cookies.txt é o caminho mais confiável.

## App Android

O código fica em `android/`. Para compilar, use o Android SDK (API 35) e o JDK 17:

```bash
cd android
gradle assembleRelease
```

Os APKs ficam em `android/app/build/outputs/apk/release/`, um por arquitetura (`arm64-v8a` serve para a maioria dos celulares).

Para gerar atualizações que instalem por cima, assine sempre com a mesma chave: `android/baixador.jks` + `android/keystore.properties`. Esses dois arquivos ficam fora do git, então guarde-os bem.

## Extensão de navegador

Veja [extensao/LEIAME.md](extensao/LEIAME.md). Em resumo: `brave://extensions` (ou `chrome://extensions`) → Modo do desenvolvedor → **Carregar sem compactação** → pasta `extensao`. Ela funciona sozinha, sem o `baixador_web.py`.

Para vídeos com restrição de idade, carregue o `cookies.txt` de uma **conta secundária** em ⚙ Login do YouTube. O YouTube não permite baixar vídeos e, mesmo sendo raro, pode bloquear a conta usada.

## Atualização automática

O app e a extensão procuram versões novas neste repositório (arquivo [`atualizacao.json`](atualizacao.json)):

- **App Android:** ao abrir (no máximo a cada 6 horas) ele consulta o GitHub. Se houver versão nova, mostra uma faixa azul e uma notificação; toque em **Baixar e instalar** e confirme na tela do Android. Nenhum app pode se instalar sem essa confirmação. O yt-dlp de dentro do app também se atualiza sozinho a cada 12 horas.
- **Extensão:** com a extensão na pasta `Downloads\Baixador-extensao`, ela consulta o GitHub de hora em hora (e sempre que você abre o popup). Se houver versão nova, aparece uma **notificação** e uma faixa azul no popup com o botão **Atualizar agora**, que baixa só os arquivos que mudaram, grava por cima nessa pasta (como downloads normais, que somem da lista em seguida) e recarrega a extensão. Nada é instalado no Windows e não é preciso ligar nenhuma opção do navegador.

### Aviso "o YouTube mudou algo"

Quando o YouTube muda o funcionamento dele, os downloads começam a falhar com erros como `HTTP 403` ou "não consegui desembaralhar". Depois de duas falhas desse tipo seguidas, o app e a extensão mostram uma faixa amarela **"O download do YouTube parou de funcionar"**. O app já atualiza o yt-dlp sozinho na hora. A faixa some no primeiro download do YouTube que der certo.

Erros que não são mudança do YouTube (vídeo com restrição de idade, privado, removido, sem internet, verificação de robô) não acionam o aviso.

Para avisar todo mundo de um problema conhecido, preencha o campo `"aviso"` do `atualizacao.json`: o texto aparece no app e na extensão.

### Publicar uma versão nova

1. Mude as versões no `android/app/build.gradle.kts` (`versionCode` e `versionName`), no `extensao/manifest.json` e no `atualizacao.json`. A extensão se atualiza assim que o `atualizacao.json` com a versão nova chega ao GitHub; o app precisa também do APK na página de Releases.
2. Compile o APK assinado e coloque na pasta `release/` (fora do git) o APK com o nome que está no `atualizacao.json`, o zip da extensão e um `NOTAS.md` com as novidades.
3. Rode `publicar.bat`: ele faz o commit, o push e cria a versão na página de Releases. Ele se recusa a enviar a chave de assinatura ou um `cookies.txt`.

## Continuar o projeto em outro chat de IA

Para pedir mudanças a outra IA (ou num chat novo), copie e cole a mensagem abaixo no começo da conversa. Depois descreva o que quer mudar.

```text
Estou continuando o projeto "Baixador": https://github.com/Eduardo-Henrique-Francisconi/baixador
(público). Leia o README.md inteiro, principalmente a seção "Continuar o projeto em outro chat de IA",
antes de mudar qualquer coisa. Responda em português do Brasil.
```

### O que é cada parte

| Parte | Onde | Tecnologia | Versão atual |
|---|---|---|---|
| Baixador para PC | `baixador_web.py`, `baixar_youtube.py` | Python + yt-dlp, servidor local em `127.0.0.1:8765` | — |
| App Android "Baixar Vídeos" | `android/` | Kotlin + Jetpack Compose, yt-dlp embutido (youtubedl-android 0.18.1) | 1.7.1 (versionCode 12) |
| Extensão de navegador | `extensao/` | Manifest V3, sem programa externo; ffmpeg.wasm e yt-dlp-ejs embutidos | 2.7.1 |
| Atualizações | `atualizacao.json` | lido pelo app e pela extensão no GitHub (raw) | — |

### Arquivos principais

**Extensão (`extensao/`)**
- `manifest.json`: versão e permissões. Toda versão nova precisa subir o `version` aqui **e** no `atualizacao.json`.
- `background.js`: service worker. Fila de downloads, regras de rede (declarativeNetRequest para trocar User-Agent/Cookie/Origin só nos pedidos da própria extensão), menu do botão direito, aviso "o YouTube mudou algo" (`ehQuebra`, `anotarYoutube`) e checagem de versão nova com notificação (`verificarAtualizacao`, de hora em hora e ao abrir o popup).
- `extratores.js`: **a parte que mais quebra quando os sites mudam.** Lê os links de vídeo/áudio/imagem:
  - YouTube sem login: cliente **VISIONOS** da InnerTube, com `visitorData` tirado da página do vídeo (os clientes ANDROID_VR e iOS passaram a exigir PO token e davam HTTP 403 no download).
  - YouTube com login (restrição de idade): cliente **TVHTML5** na ordem do yt-dlp (`tv_downgraded` 5.x primeiro, depois Samsung, e a versão 7 por último, porque ela recebe o modo SABR, sem links). Usa os cookies do `cookies.txt` (só ele; o login do navegador foi removido de propósito), cabeçalho `Authorization` SAPISIDHASH com o ID da sessão (`_u`) e player `player_ias_tcl`. Os links vêm embaralhados e são resolvidos pelo **yt-dlp-ejs** dentro de `sandbox.html`. A sandbox é recriada a cada uso, porque trava quando é reaproveitada.
  - X: API pública `api.fxtwitter.com`, com o endpoint `cdn.syndication.twimg.com` de reserva (esse passou a responder 403).
  - Pinterest: API interna `PinResource` (`X-Pinterest-PWS-Handler: www/[username].js`). Pins de vídeo que só têm HLS (CMAF `.cmfv`/`.cmfa`) são baixados e juntados com ffmpeg.
- `offscreen.html` / `offscreen.js`: documento oculto que baixa (pedaços de 10 MB no googlevideo), junta vídeo+áudio e converte para MP3 com **ffmpeg.wasm 0.12** (sem `classWorkerURL`, senão quebra).
- `popup.html/css/js`: a janela da extensão. Abas Vídeo/Áudio, qualidades, lista de downloads, ⚙ Login do YouTube (cookies.txt, com aviso para usar conta secundária) e as faixas amarela ("YouTube mudou") e azul ("nova versão").
- `atualizar.html/js`: página do botão **Atualizar agora**. Compara cada arquivo com o GitHub pelo hash do git, baixa só o que mudou e grava por cima com `chrome.downloads` (`conflictAction: "overwrite"`) em `Downloads\Baixador-extensao`. Por isso a extensão **tem que estar nessa pasta**.
- `sandbox.html`, `sandbox.js`, `sandbox_shim.js`, `ejs/`: o desembaralhador do yt-dlp (yt-dlp-ejs 0.9.0), numa página isolada que pode usar `eval`.

**App Android (`android/app/src/main/java/com/baixador/app/`)**
- `Fila.kt`: fila de downloads com yt-dlp, opções, erros e dicas (`diagnostico`).
- `Motor.kt`: inicia e atualiza o yt-dlp embutido (sozinho a cada 12 h).
- `Atualizacao.kt`: lê o `atualizacao.json`, baixa o APK da página de Releases e abre o instalador (`FileProvider` + `REQUEST_INSTALL_PACKAGES`). Também tem o objeto `Quebra`, o aviso "o YouTube mudou algo", que já atualiza o yt-dlp na primeira falha.
- `ShareActivity.kt`: o menu que aparece em "Compartilhar → Baixar vídeo".
- `Tela.kt`: tela principal e faixas de aviso. `Midia.kt`: X e Pinterest sem vídeo (imagens). `Notificacoes.kt`, `DownloadService.kt`, `Salvar.kt` (salva em `Download/Baixador`), `Cookies.kt`.
- Testes: `MidiaTest`, `QuebraTest` e `TelasTest` (capturas com Paparazzi).

### Regras que não podem ser quebradas

- **Chave de assinatura do APK:** `android/baixador.jks` + `android/keystore.properties`. **Nunca vão para o GitHub** (estão no `.gitignore` e o `publicar.bat` se recusa a enviá-las). Sem ela, versões novas não instalam por cima da atual. Hoje ela está só no PC, em `OneDrive\Documentos\baixador\android`; guarde uma cópia.
- **`cookies.txt` nunca vai para o GitHub:** ele dá acesso à conta.
- O repositório precisa continuar **público**: o app e a extensão leem o `atualizacao.json` e o APK sem login.
- Na extensão, o login do YouTube é **só por cookies.txt** (de uma conta secundária). Não voltar a usar a conta logada do navegador.
- Nada de tarefa agendada ou programa instalado no Windows para atualizar a extensão.
- Scripts `.bat` precisam de fim de linha Windows (CRLF); o `.gitattributes` cuida disso.

### Como publicar uma versão nova

1. **Só a extensão:** suba o `version` em `extensao/manifest.json` e o `extensao.versao` (com as `novidades`) em `atualizacao.json`, e faça o push. Em até 1 hora a extensão mostra a notificação; o usuário clica em **Atualizar agora**.
2. **O app:** suba `versionCode` e `versionName` em `android/app/build.gradle.kts`, compile assinado (`gradle assembleRelease`), crie a versão na página de Releases com o APK `Baixar-Videos-<versão>-arm64.apk` e atualize `apk.versionCode`, `apk.versao`, `apk.novidades` e `apk.arquivos` em `atualizacao.json`. Os APKs usam ABI split (arm64-v8a, armeabi-v7a, x86_64); o celular do dono é arm64.
3. Para avisar um problema conhecido para todos, preencha `"aviso"` no `atualizacao.json`.

### Onde estão as coisas no PC do dono

- Projeto (cópia de trabalho): `%USERPROFILE%\OneDrive\Documentos\baixador`. **Atenção:** o atalho "Documentos" do Windows aponta para o OneDrive, e não para `%USERPROFILE%\Documents`.
- Extensão carregada no Brave: `%USERPROFILE%\Downloads\Baixador-extensao` (precisa ser essa pasta, por causa do botão Atualizar).
- Navegador: Brave no Windows. Ele bloqueia `showDirectoryPicker` por padrão, e foi por isso que o botão passou a usar `chrome.downloads`.

### Quando o YouTube quebrar de novo

1. Veja o que o yt-dlp mais novo mudou (clientes e versões em `yt_dlp/extractor/youtube/_base.py`, regras de player e PO token em `_video.py`) e copie a mesma ideia para `extratores.js`.
2. Para ver o erro na extensão: `brave://extensions` → Baixador → **offscreen.html** (as linhas que começam com `[Baixador]`). O **service worker** só mostra a fila.
3. Suba a versão da extensão e o `atualizacao.json`, e faça o push. O app normalmente se resolve sozinho com a atualização automática do yt-dlp.

## Problemas comuns

| Erro | Solução |
|---|---|
| `Requested format is not available` | Instale o Deno e o ffmpeg, e depois rode `pip install -U "yt-dlp[default]"`. |
| `No supported JavaScript runtime` | Instale o Deno (ou Node.js) e reabra o terminal. |
| `HTTP Error 403` | Atualize o yt-dlp: `pip install -U "yt-dlp[default]"`. |
| `Sign in to confirm your age` | Carregue um `cookies.txt` de uma conta 18+ (veja acima). |
| `Sign in to confirm you're not a bot` | Carregue um `cookies.txt`, espere um pouco e baixe menos vídeos ao mesmo tempo. |
| Post do X que exige login (conteúdo sensível) | Não baixa sem conta; abra no navegador logado. |
| Imagem do Pinterest não baixa | Use o link completo do pin (`pinterest.com/pin/...`) ou o link curto `pin.it`. |
| Faixa amarela "o download do YouTube parou de funcionar" | O YouTube mudou algo. O app atualiza o yt-dlp sozinho; espere a versão nova chegar pela atualização automática. |
| `Could not copy Chrome cookie database` | Feche o navegador totalmente ou use o `cookies.txt`. |
| Indicador "sem ffmpeg" na página | Instale o ffmpeg e reinicie o programa. |

O YouTube muda com frequência. Quando algo parar de funcionar, o primeiro passo é sempre atualizar o yt-dlp.

Se o problema continuar, rode com `--verbose` e veja o arquivo `baixador.log`.

## Aviso

Use este programa apenas para baixar conteúdo que você tem o direito de baixar, como vídeos seus, conteúdo com licença livre ou casos em que o autor permite. Respeite os direitos autorais e os termos de uso de cada site.
