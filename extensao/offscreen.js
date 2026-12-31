// Documento invisível: baixa as partes, junta vídeo+áudio / converte para MP3 com ffmpeg.wasm
// e devolve um link (blob) para o background entregar ao gerenciador de downloads do navegador.
const log = (...a) => console.log("%c[Baixador]", "color:#ff8a3d;font-weight:bold", ...a);
const PARTE = 10 * 1024 * 1024;          // o YouTube limita a velocidade de pedidos grandes: baixa de 10 em 10 MB
const cancelados = new Set();
const blobs = new Map();                 // blobUrl -> Blob (liberado depois que o navegador termina de salvar)
let ffmpeg = null;

const avisar = (id, fase, pct, texto) => chrome.runtime.sendMessage({ alvo: "sw", tipo: "progresso", id, fase, pct, texto }).catch(() => {});
// ---- recursos que o extrator usa (ver Extratores.analisar) -------------------------------------
const pedirRede = rede => chrome.runtime.sendMessage({ alvo: "sw", tipo: "rede", rede });
const pedirCookies = async () => (await chrome.runtime.sendMessage({ alvo: "sw", tipo: "cookies" }))?.cookies || { navegador: [], arquivo: [] };

// página isolada (sandbox.html) com o desembaralhador do yt-dlp-ejs
let sandbox = document.getElementById("sandbox");
const pendentes = new Map();
let sandboxPronta;
let esperarSandbox = new Promise(r => { sandboxPronta = r; });
/** Troca a página isolada por uma nova (se o desembaralhador travar, a antiga fica presa para sempre). */
function novaSandbox() {
  esperarSandbox = new Promise(r => { sandboxPronta = r; });
  const nova = document.createElement("iframe");
  nova.src = "sandbox.html"; nova.style.display = "none";
  sandbox.replaceWith(nova);
  sandbox = nova;
}
window.addEventListener("message", (ev) => {
  if (ev.source !== sandbox.contentWindow) return;
  if (ev.data?.pronto) { sandboxPronta(); return; }
  const p = pendentes.get(ev.data?.id);
  if (!p) return;
  pendentes.delete(ev.data.id);
  ev.data.ok ? p.resolve(ev.data.resultado) : p.reject(new Error("desembaralhador: " + ev.data.erro));
});
function pedirDesafios(entrada) {
  const id = Math.random().toString(36).slice(2);
  return new Promise((resolve, reject) => {
    pendentes.set(id, { resolve, reject });
    sandbox.contentWindow.postMessage({ id, entrada }, "*");
    setTimeout(() => { if (pendentes.delete(id)) reject(new Error("desembaralhador demorou demais")); }, 30_000);
  });
}
let sandboxUsada = false;
async function resolverDesafios(entrada) {
  // o desembaralhador trava se a mesma página for usada duas vezes: uma página nova a cada leitura
  if (sandboxUsada) novaSandbox();
  sandboxUsada = true;
  await Promise.race([esperarSandbox, new Promise(r => setTimeout(r, 5000))]);
  try {
    return await pedirDesafios(entrada);
  } catch (e) {
    if (!/demorou/.test(e.message)) throw e;
    // travou: começa com uma página nova e tenta mais uma vez
    novaSandbox();
    await Promise.race([esperarSandbox, new Promise(r => setTimeout(r, 5000))]);
    return pedirDesafios(entrada);
  }
}
const CTX = {
  rede: pedirRede, cookies: pedirCookies, desafios: resolverDesafios,
  etapa: (texto) => { log(texto); chrome.runtime.sendMessage({ tipo: "etapa", texto }).catch(() => {}); },
};
// limite geral: a análise nunca fica "Lendo o vídeo…" para sempre
function comLimite(promessa, ms, msg) {
  let t;
  return Promise.race([promessa, new Promise((_, rej) => { t = setTimeout(() => rej(new Error(msg)), ms); })]).finally(() => clearTimeout(t));
}

async function carregarFfmpeg(id) {
  if (ffmpeg) return ffmpeg;
  avisar(id, "preparando", null, "Preparando o ffmpeg…");
  const f = new FFmpegWASM.FFmpeg();
  f.on("log", ({ message }) => { if (/error|invalid/i.test(message)) log("ffmpeg:", message); });
  await f.load({
    coreURL: chrome.runtime.getURL("ffmpeg/ffmpeg-core.js"),
    wasmURL: chrome.runtime.getURL("ffmpeg/ffmpeg-core.wasm"),
    // sem classWorkerURL: o worker clássico (ffmpeg/814.ffmpeg.js, achado pelo caminho do ffmpeg.js) carrega o núcleo UMD
  });
  log("ffmpeg carregado");
  return (ffmpeg = f);
}

/** Baixa um link inteiro (em partes quando o tamanho é conhecido), com progresso. */
async function baixarPartes(id, url, total, rotulo, base = 0, totalGeral = 0) {
  const pedacos = [];
  let recebido = 0;
  const progresso = () => {
    const geral = totalGeral || total;
    const pct = geral ? ((base + recebido) / geral) * 100 : null;
    avisar(id, "baixando", pct, `${rotulo}${pct != null ? " " + pct.toFixed(0) + "%" : ""}`);
  };
  const ehYoutube = /googlevideo\.com/.test(url);
  if (ehYoutube && total) {
    for (let ini = 0; ini < total; ini += PARTE) {
      if (cancelados.has(id)) throw new Error("cancelado");
      const fim = Math.min(ini + PARTE, total) - 1;
      let tentativa = 0, r;
      while (true) {
        r = await fetch(`${url}&range=${ini}-${fim}`);
        if (r.ok) break;
        if (++tentativa >= 3) throw new Error(`o servidor do vídeo respondeu HTTP ${r.status}`);
        await new Promise(s => setTimeout(s, 800 * tentativa));
      }
      const b = new Uint8Array(await r.arrayBuffer());
      pedacos.push(b); recebido += b.length; progresso();
    }
  } else {
    const r = await fetch(url);
    if (!r.ok) throw new Error(`HTTP ${r.status}`);
    total = total || Number(r.headers.get("content-length")) || 0;
    const leitor = r.body.getReader();
    while (true) {
      if (cancelados.has(id)) { leitor.cancel(); throw new Error("cancelado"); }
      const { done, value } = await leitor.read();
      if (done) break;
      pedacos.push(value); recebido += value.length; progresso();
    }
  }
  const tudo = new Uint8Array(recebido);
  let p = 0;
  for (const b of pedacos) { tudo.set(b, p); p += b.length; }
  return tudo;
}

function entregar(id, dados, nome, tipo) {
  const blob = new Blob([dados], { type: tipo });
  const blobUrl = URL.createObjectURL(blob);
  blobs.set(blobUrl, blob);
  return { blobUrl, nome };
}

const mimeDe = n => n.endsWith(".mp3") ? "audio/mpeg" : n.endsWith(".m4a") ? "audio/mp4" : n.endsWith(".webm") ? "video/webm"
  : n.endsWith(".mkv") ? "video/x-matroska" : n.endsWith(".mp4") ? "video/mp4" : "application/octet-stream";
const extDe = f => (f.mimeType || "").includes("webm") ? "webm" : (f.mimeType || "").startsWith("audio/") ? "m4a" : "mp4";
const tamDe = f => Number(f.contentLength) || 0;

async function rodarFfmpeg(id, entradas, args, saida, rotulo) {
  const f = await carregarFfmpeg(id);
  const ouvir = ({ progress }) => avisar(id, "processando", Math.max(0, Math.min(100, progress * 100)), rotulo);
  f.on("progress", ouvir);
  try {
    for (const [nome, dados] of entradas) await f.writeFile(nome, dados);
    avisar(id, "processando", null, rotulo);
    const codigo = await f.exec(args);
    if (codigo !== 0) throw new Error("o ffmpeg falhou (código " + codigo + ")");
    return await f.readFile(saida);
  } finally {
    f.off("progress", ouvir);
    for (const [nome] of entradas) await f.deleteFile(nome).catch(() => {});
    await f.deleteFile(saida).catch(() => {});
  }
}

async function baixarYoutube(job, info) {
  const id = job.id, e = job.escolha;
  const nome = Extratores.nomeArquivo(info.titulo);
  await pedirRede({ ua: info.cliente.ua });   // os links do vídeo só funcionam com o mesmo "app" que os pediu

  if (e.tipo === "audio") {
    const a = info.audio;
    if (!a) throw new Error("Esse vídeo não tem áudio disponível.");
    const dados = await baixarPartes(id, a.url, tamDe(a), "Baixando áudio");
    if (e.formato === "m4a" && extDe(a) === "m4a") return [entregar(id, dados, nome + ".m4a", "audio/mp4")];
    const ent = "entrada." + extDe(a);
    const saida = e.formato === "m4a" ? "saida.m4a" : "saida.mp3";
    const args = e.formato === "m4a"
      ? ["-i", ent, "-vn", "-c:a", "aac", "-b:a", "192k", saida]
      : ["-i", ent, "-vn", "-c:a", "libmp3lame", "-b:a", `${e.kbps || 192}k`, "-metadata", `title=${info.titulo}`, "-metadata", `artist=${info.autor}`, saida];
    const out = await rodarFfmpeg(id, [[ent, dados]], args, saida, e.formato === "m4a" ? "Convertendo áudio…" : "Convertendo para MP3…");
    return [entregar(id, out, nome + "." + saida.split(".")[1], mimeDe(saida))];
  }

  // vídeo
  // a qualidade pedida ou, se o vídeo não tiver, a maior abaixo dela
  const op = info.videos.find(v => v.altura === e.altura) || info.videos.find(v => v.altura <= (e.altura || 99999)) || info.videos[info.videos.length - 1];
  if (!op) throw new Error("Nenhuma qualidade de vídeo disponível.");
  if (!op.juntar) {
    const dados = await baixarPartes(id, op.video.url, tamDe(op.video), `Baixando ${op.altura}p`);
    return [entregar(id, dados, `${nome} (${op.altura}p).${extDe(op.video)}`, mimeDe("." + extDe(op.video)))];
  }
  const tv = tamDe(op.video), ta = op.audio ? tamDe(op.audio) : 0;
  const v = await baixarPartes(id, op.video.url, tv, `Baixando ${op.altura}p`, 0, tv + ta);
  const a = op.audio ? await baixarPartes(id, op.audio.url, ta, `Baixando ${op.altura}p`, tv, tv + ta) : null;
  if (!a) return [entregar(id, v, `${nome} (${op.altura}p).${extDe(op.video)}`, "video/" + extDe(op.video))];
  const ev = "video." + extDe(op.video), ea = "audio." + extDe(op.audio);
  const container = extDe(op.audio) === "m4a" ? "mp4" : (extDe(op.video) === "webm" ? "webm" : "mkv");
  const saida = "saida." + container;
  const out = await rodarFfmpeg(id, [[ev, v], [ea, a]],
    ["-i", ev, "-i", ea, "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", ...(container === "mp4" ? ["-movflags", "+faststart"] : []), saida],
    saida, "Juntando vídeo e áudio…");
  return [entregar(id, out, `${nome} (${op.altura}p).${container}`, mimeDe(saida))];
}

/** Baixa os arquivos de uma playlist HLS (vídeo e, se separado, áudio) e junta num MP4. */
async function baixarHls(id, master, nome) {
  return entregar(id, await baixarHlsBytes(id, master), nome, "video/mp4");
}

async function baixarHlsBytes(id, master) {
  const h = await Extratores.resolverHls(master);
  const juntarPartes = async (urls, rotulo) => {
    const partes = [];
    for (let i = 0; i < urls.length; i++) {
      if (cancelados.has(id)) throw new Error("cancelado");
      partes.push(await baixarPartes(id, urls[i], 0, `${rotulo} ${urls.length > 1 ? `(${i + 1}/${urls.length})` : ""}`.trim()));
    }
    const tudo = new Uint8Array(partes.reduce((s, p) => s + p.length, 0));
    let pos = 0; for (const p of partes) { tudo.set(p, pos); pos += p.length; }
    return tudo;
  };
  const v = await juntarPartes(h.video, "Baixando vídeo");
  const a = h.audio ? await juntarPartes(h.audio, "Baixando áudio") : null;
  const ent = a ? [["v.mp4", v], ["a.mp4", a]] : [["v.mp4", v]];
  const args = a ? ["-i", "v.mp4", "-i", "a.mp4", "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", "-movflags", "+faststart", "saida.mp4"]
                 : ["-i", "v.mp4", "-c", "copy", "-movflags", "+faststart", "saida.mp4"];
  return rodarFfmpeg(id, ent, args, "saida.mp4", "Juntando vídeo e áudio…");
}

async function baixarMidias(job, info) {
  // X e Pinterest: os links diretos são arquivos prontos e o próprio navegador baixa;
  // vídeos que só vêm em HLS (alguns pins) são baixados e juntados aqui
  const escolhidas = job.escolha.indices?.length ? job.escolha.indices.map(i => info.midias[i]).filter(Boolean) : info.midias;
  const base = Extratores.nomeArquivo(info.titulo);
  const nomeDe = (m, i) => `${base}${escolhidas.length > 1 ? ` (${i + 1})` : ""}.${m.ext || (m.tipo === "imagem" ? "jpg" : "mp4")}`;
  if (job.escolha.zip && escolhidas.length > 1) {
    // baixa tudo aqui e entrega um .zip só
    const conteudo = [];
    for (const [i, m] of escolhidas.entries()) {
      if (cancelados.has(job.id)) throw new Error("cancelado");
      const rotulo = `Baixando ${i + 1}/${escolhidas.length}`;
      let dados;
      if (m.hls) dados = await baixarHlsBytes(job.id, m.hls);
      else {
        try { dados = await baixarPartes(job.id, m.url, 0, rotulo); }
        catch (e) { if (!m.reserva || /cancelado/.test(e.message)) throw e; dados = await baixarPartes(job.id, m.reserva, 0, rotulo); }
      }
      conteudo.push({ nome: nomeDe(m, i), dados });
    }
    avisar(job.id, "processando", null, "Juntando no .zip…");
    return [entregar(job.id, Zip.criar(conteudo), `${base}.zip`, "application/zip")];
  }
  const arquivos = [];
  for (const [i, m] of escolhidas.entries()) {
    const nome = nomeDe(m, i);
    if (m.hls) arquivos.push(await baixarHls(job.id, m.hls, nome));
    else arquivos.push({ url: m.url, reserva: m.reserva, nome });
  }
  return arquivos;
}

chrome.runtime.onMessage.addListener((msg, _rem, responder) => {
  if (msg?.alvo !== "offscreen") return;
  (async () => {
    try {
      if (msg.tipo === "analisar") {
        responder({ ok: true, info: await comLimite(Extratores.analisar(msg.url, CTX), 150_000,
          "Demorou demais para ler o vídeo. Tente de novo; se continuar, me mande as linhas [Baixador] do service worker.") });
      } else if (msg.tipo === "baixar") {
        responder({ ok: true });
        const job = msg.job;
        try {
          avisar(job.id, "iniciando", null, "Lendo o link…");
          const info = job.info?.videos || job.info?.midias ? job.info : await Extratores.analisar(job.url, CTX);
          const arquivos = info.site === "YouTube" ? await baixarYoutube(job, info) : await baixarMidias(job, info);
          chrome.runtime.sendMessage({ alvo: "sw", tipo: "pronto", id: job.id, arquivos, titulo: info.titulo });
        } catch (e) {
          const texto = (e && e.message) || String(e) || "erro desconhecido";
          const cancel = cancelados.has(job.id) || texto === "cancelado";
          log("erro no job", job.id, e);
          chrome.runtime.sendMessage({ alvo: "sw", tipo: cancel ? "cancelado" : "erro", id: job.id, erro: texto });
        } finally { cancelados.delete(job.id); }
      } else if (msg.tipo === "cancelar") {
        cancelados.add(msg.id); responder({ ok: true });
      } else if (msg.tipo === "liberar") {
        if (blobs.has(msg.blobUrl)) { URL.revokeObjectURL(msg.blobUrl); blobs.delete(msg.blobUrl); }
        responder({ ok: true, restantes: blobs.size });
      } else if (msg.tipo === "ocioso") {
        responder({ ok: true, blobs: blobs.size });
      }
    } catch (e) {
      responder({ ok: false, erro: (e && e.message) || String(e) });
    }
  })();
  return true;
});
log("documento offscreen pronto");
