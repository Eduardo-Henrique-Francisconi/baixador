# Extensão Baixador

Baixa vídeos, músicas e imagens do **YouTube, X e Pinterest** direto pelo navegador, sem programa externo. O arquivo vai para os downloads do navegador, como qualquer outro download.

## Instalar (Brave, Chrome, Edge, Opera)

1. Descompacte o `.zip` numa pasta que você não vá apagar.
2. Abra `brave://extensions` (Chrome: `chrome://extensions`, Edge: `edge://extensions`).
3. Ligue o **Modo do desenvolvedor**, no canto superior direito.
4. Clique em **Carregar sem compactação** e escolha a pasta.
5. Fixe o ícone na barra: clique no quebra-cabeça e depois no alfinete do Baixador.

A loja oficial do Chrome não aceita extensões que baixam do YouTube, por isso a instalação é por esse modo.

## Usar

- Abra um vídeo do YouTube, um post do X ou um pin do Pinterest e clique no ícone do Baixador.
- **YouTube:** na aba **Vídeo**, escolha a qualidade (até 4K, com o tamanho de cada uma). Na aba **Áudio**, escolha MP3 (320, 192 ou 128 kbps) ou M4A original.
- **X e Pinterest:** aparecem as mídias do post (vídeos, GIFs e imagens). Marque as que quiser.
- Clique em **Baixar**. O progresso aparece embaixo, e o arquivo final vai para os downloads do navegador.
- **Botão direito** num link ou página: **Baixar com o Baixador** ou **Baixar só o áudio (MP3)**. Ele usa a última qualidade escolhida.

## Vídeos com restrição de idade

Clique na engrenagem **⚙** no canto da janelinha da extensão (**Login do YouTube**) e escolha uma das opções:

- **Carregar cookies.txt:** exporte com a extensão **Get cookies.txt LOCALLY**, estando no youtube.com logado numa conta 18+. O mesmo arquivo do app e do Baixador do PC funciona aqui.
- ⚠ **Use uma conta secundária.** O YouTube não permite baixar vídeos e, mesmo sendo raro, pode bloquear a conta usada. Crie uma conta só para isso (maior de 18 anos) e exporte o cookies.txt dela.

Com o login, a extensão pede o vídeo como "TV do YouTube" (o mesmo método do yt-dlp). Nesse modo os links vêm embaralhados, e o **yt-dlp-ejs** desembaralha os links dentro de uma página isolada da extensão. O login só é usado nos pedidos que a extensão faz ao youtube.com: suas abas não são afetadas, e os cookies nunca vão para os servidores de vídeo.

Não compartilhe o cookies.txt: ele dá acesso à sua conta. A engrenagem fica verde quando há um login configurado.

## Como funciona

- No YouTube, acima de 360p o vídeo e o áudio vêm separados. A extensão baixa os dois e junta com o **ffmpeg**, que roda dentro do navegador (por isso ela tem cerca de 32 MB). O MP3 também é convertido ali.
- Vídeos muito longos em 4K usam bastante memória ao juntar. Se falhar, escolha 1080p.
- Vídeos privados ou só para membros não baixam. Vídeos com restrição de idade precisam do login (veja acima).

## Se parar de funcionar

O YouTube muda com frequência a forma de entregar os vídeos. Se aparecer um erro em todos os vídeos, abra `brave://extensions` → Baixador → **service worker** / **Inspecionar visualizações** e veja o console (as mensagens começam com `[Baixador]`). A lista de "clientes" do YouTube fica no início de `extratores.js`.

## Atualização automática

Coloque a extensão na pasta **`Downloads\Baixador-extensao`** (a pasta onde o navegador salva os downloads) e carregue essa pasta em `brave://extensions` → **Carregar sem compactação**.

Quando há versão nova no GitHub, a extensão mostra uma **notificação** e uma faixa azul no popup com o botão **Atualizar agora** (também em ⚙ → **Procurar atualização**). O botão baixa do GitHub só os arquivos que mudaram, grava por cima na pasta `Downloads\Baixador-extensao` como downloads normais (que somem da lista de downloads em seguida) e recarrega a extensão. Não precisa ligar nada no navegador nem instalar nada no Windows.

Se aparecer a faixa amarela **"O download do YouTube parou de funcionar"**, o YouTube mudou algo do lado dele: espere a correção chegar pela atualização automática.
