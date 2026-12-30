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
- **Extensão:** de hora em hora (e sempre que você abre o popup) ela consulta o GitHub. Se houver versão nova, aparece uma **notificação** e uma faixa azul no popup com o botão **Atualizar agora**. O botão abre a página de atualização: na primeira vez você escolhe a pasta `extensao` (a mesma carregada em `brave://extensions`) e permite que a extensão edite essa pasta. A partir daí ela baixa do GitHub só os arquivos que mudaram, confere cada um e se recarrega sozinha. Nada é instalado no Windows. Também dá para abrir a página por ⚙ → **Procurar atualização**.

### Aviso "o YouTube mudou algo"

Quando o YouTube muda o funcionamento dele, os downloads começam a falhar com erros como `HTTP 403` ou "não consegui desembaralhar". Depois de duas falhas desse tipo seguidas, o app e a extensão mostram uma faixa amarela **"O download do YouTube parou de funcionar"**. O app já atualiza o yt-dlp sozinho na hora. A faixa some no primeiro download do YouTube que der certo.

Erros que não são mudança do YouTube (vídeo com restrição de idade, privado, removido, sem internet, verificação de robô) não acionam o aviso.

Para avisar todo mundo de um problema conhecido, preencha o campo `"aviso"` do `atualizacao.json`: o texto aparece no app e na extensão.

### Publicar uma versão nova

1. Mude as versões no `android/app/build.gradle.kts` (`versionCode` e `versionName`), no `extensao/manifest.json` e no `atualizacao.json`. A extensão se atualiza assim que o `atualizacao.json` com a versão nova chega ao GitHub; o app precisa também do APK na página de Releases.
2. Compile o APK assinado e coloque na pasta `release/` (fora do git) o APK com o nome que está no `atualizacao.json`, o zip da extensão e um `NOTAS.md` com as novidades.
3. Rode `publicar.bat`: ele faz o commit, o push e cria a versão na página de Releases. Ele se recusa a enviar a chave de assinatura ou um `cookies.txt`.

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
