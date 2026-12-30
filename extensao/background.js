// Coordena os downloads: documento offscreen (baixa/junta), gerenciador de downloads do navegador,
// notificações, contador no ícone e menu do botão direito.
const log = (...a) => console.log("%c[Baixador]", "color:#ff8a3d;font-weight:bold", ...a);
const jobs = new Map();              // id -> job (estado mostrado no popup)
const blobDoDownload = new Map();    // downloadId -> blobUrl (para liberar a memória depois)
let criandoOffscreen = null;

// ---------------------------------------------------------------- offscreen --
async function garantirOffscreen() {
  const ctx = await chrome.runtime.getContexts({ contextTypes: ["OFFSCREEN_DOCUMENT"] });
  if (ctx.length) return;
  if (!criandoOffscreen) {
    criandoOffscreen = chrome.offscreen.createDocument({
      url: "offscreen.html",
      reasons: ["BLOBS", "WORKERS"],
      justification: "Baixar vídeos em partes e juntar vídeo e áudio com ffmpeg.",
    }).finally(() => { criandoOffscreen = null; });
  }
  await criandoOffscreen;
}

async function paraOffscreen(msg) {
  await garantirOffscreen();
  return chrome.runtime.sendMessage({ alvo: "offscreen", ...msg });
}

// fecha o documento (e libera a memória do ffmpeg) quando não há mais nada acontecendo
let timerOcioso = null;
let analisando = 0;
function agendarFechamento() {
  clearTimeout(timerOcioso);
  timerOcioso = setTimeout(async () => {
    const ativos = [...jobs.values()].some(j => !["concluido", "erro", "cancelado"].includes(j.status));
    if (ativos || blobDoDownload.size || analisando > 0) return;
    const ctx = await chrome.runtime.getContexts({ contextTypes: ["OFFSCREEN_DOCUMENT"] });
    if (ctx.length) { await chrome.offscreen.closeDocument().catch(() => {}); log("documento offscreen fechado"); }
  }, 90_000);
}

// -------------------------------------------------- User-Agent para o YouTube --
// O fetch não deixa trocar o User-Agent; uma regra de rede faz isso só nos pedidos da própria extensão.
// Só vale para pedidos que não vêm de abas (ou seja, da própria extensão): suas abas do YouTube não são afetadas.
async function definirRede({ ua, cookie, origin }) {
  const soExtensao = { tabIds: [chrome.tabs.TAB_ID_NONE], resourceTypes: ["xmlhttprequest", "other"] };
  const cabYoutube = [];
  if (cookie) cabYoutube.push({ header: "cookie", operation: "set", value: cookie });
  else cabYoutube.push({ header: "cookie", operation: "remove" });
  if (origin) {
    cabYoutube.push({ header: "origin", operation: "set", value: origin }, { header: "referer", operation: "set", value: origin + "/" });
  } else {
    cabYoutube.push({ header: "origin", operation: "remove" }, { header: "referer", operation: "remove" });
  }
  await chrome.declarativeNetRequest.updateSessionRules({
    removeRuleIds: [1, 2],
    addRules: [
      { id: 1, priority: 1, action: { type: "modifyHeaders", requestHeaders: [{ header: "user-agent", operation: "set", value: ua }] },
        condition: { requestDomains: ["youtube.com", "googlevideo.com"], ...soExtensao } },
      // cookies/origem só para o youtube.com (nunca para os servidores de vídeo)
      { id: 2, priority: 1, action: { type: "modifyHeaders", requestHeaders: cabYoutube },
        condition: { requestDomains: ["youtube.com"], ...soExtensao } },
    ],
  });
}

/** Cookies do YouTube: só os do cookies.txt carregado no popup. */
async function cookiesYoutube() {
  const { cookiesTxt } = await chrome.storage.local.get("cookiesTxt");
  return { arquivo: cookiesTxt?.lista || [] };
}

// ------------------------------------------------------------------- estado --
function salvarEstado() {
  const lista = [...jobs.values()].slice(-15).map(({ info, ...resto }) => resto);
  chrome.storage.session.set({ jobs: lista });
  const ativos = lista.filter(j => !["concluido", "erro", "cancelado"].includes(j.status)).length;
  chrome.action.setBadgeBackgroundColor({ color: "#EC5C1E" });
  chrome.action.setBadgeText({ text: ativos ? String(ativos) : "" });
}

function mudar(id, campos) {
  const j = jobs.get(id);
  if (!j) return;
  Object.assign(j, campos);
  salvarEstado();
}

function notificar(titulo, texto) {
  chrome.notifications.create({ type: "basic", iconUrl: "icones/icone128.png", title: titulo, message: texto || "" });
}

async function novoJob(url, escolha, info) {
  const id = Math.random().toString(36).slice(2, 10);
  const job = { id, url, escolha, info, titulo: info?.titulo || null, thumb: info?.thumb || null, status: "iniciando",
                pct: null, texto: "Na fila…", inicio: Date.now(), tipo: escolha.tipo };
  jobs.set(id, job);
  salvarEstado();
  log("novo download", id, url, escolha);
  try {
    await paraOffscreen({ tipo: "baixar", job: { id, url, escolha, info } });
  } catch (e) {
    mudar(id, { status: "erro", erro: e.message, texto: "Erro" });
  }
  return id;
}

// ---------------------------------------------------------------- mensagens --
chrome.runtime.onMessage.addListener((msg, _rem, responder) => {
  if (msg?.alvo !== "sw") return;
  (async () => {
    switch (msg.tipo) {
      case "verificarAtualizacao":
        verificarAtualizacao().catch(() => {}).finally(() => responder({ ok: true }));
        break;
      case "abrirAtualizacao":
        abrirAtualizacao(); responder({ ok: true });
        break;
            case "analisar": {
        analisando++;
        let r;
        try { r = await paraOffscreen({ tipo: "analisar", url: msg.url }); }
        catch (e) { r = { ok: false, erro: e.message }; }
        finally { analisando--; agendarFechamento(); }
        if (ehYoutube(msg.url)) await anotarYoutube(r?.ok, r?.erro);
        responder({ ...r, quebrado: !r?.ok && ehQuebra(r?.erro) });
        break;
      }
      case "baixar":
        responder({ ok: true, id: await novoJob(msg.url, msg.escolha, msg.info) });
        break;
      case "cancelar":
        await paraOffscreen({ tipo: "cancelar", id: msg.id }).catch(() => {});
        mudar(msg.id, { texto: "Cancelando…" });
        responder({ ok: true });
        break;
      case "limpar":
        for (const [id, j] of jobs) if (["concluido", "erro", "cancelado"].includes(j.status)) jobs.delete(id);
        salvarEstado(); responder({ ok: true });
        break;
      case "rede":
        await definirRede(msg.rede); responder({ ok: true });
        break;
      case "cookies":
        responder({ cookies: await cookiesYoutube() });
        break;
      case "progresso":
        mudar(msg.id, { status: msg.fase, pct: msg.pct, texto: msg.texto });
        responder({ ok: true });
        break;
      case "pronto": {
        const j = jobs.get(msg.id);
        mudar(msg.id, { status: "salvando", texto: "Salvando…", pct: 100, titulo: j?.titulo || msg.titulo });
        let ok = 0;
        for (const a of msg.arquivos) {
          try {
            const did = await chrome.downloads.download({ url: a.blobUrl || a.url, filename: a.nome, conflictAction: "uniquify", saveAs: false });
            if (a.blobUrl) blobDoDownload.set(did, a.blobUrl);
            ok++;
          } catch (e) {
            if (a.reserva) {
              try { await chrome.downloads.download({ url: a.reserva, filename: a.nome, conflictAction: "uniquify" }); ok++; continue; } catch (_) {}
            }
            log("falha ao salvar", a.nome, e.message);
          }
        }
        if (ok) {
          if (ehYoutube(j?.url)) await anotarYoutube(true);
          mudar(msg.id, { status: "concluido", texto: ok > 1 ? `${ok} arquivos nos downloads` : "Salvo nos downloads", fim: Date.now() });
          notificar("Download concluído", msg.titulo || "");
        } else {
          mudar(msg.id, { status: "erro", texto: "Erro", erro: "O navegador não conseguiu salvar o arquivo." });
        }
        agendarFechamento();
        responder({ ok: true });
        setTimeout(() => verificarAtualizacao().catch(() => {}), 5000);
        break;
      }
      case "erro":
        if (ehYoutube(jobs.get(msg.id)?.url)) await anotarYoutube(false, msg.erro);
        mudar(msg.id, { status: "erro", texto: "Erro", erro: msg.erro, quebrado: ehQuebra(msg.erro), fim: Date.now() });
        notificar("Não foi possível baixar", msg.erro);
        agendarFechamento();
        responder({ ok: true });
        break;
      case "cancelado":
        mudar(msg.id, { status: "cancelado", texto: "Cancelado", fim: Date.now() });
        agendarFechamento();
        responder({ ok: true });
        break;
    }
  })();
  return true;
});

// libera a memória do arquivo depois que o navegador termina de salvar
chrome.downloads.onChanged.addListener(async (d) => {
  if (!d.state || !blobDoDownload.has(d.id)) return;
  if (d.state.current === "complete" || d.state.current === "interrupted") {
    const blobUrl = blobDoDownload.get(d.id);
    blobDoDownload.delete(d.id);
    await paraOffscreen({ tipo: "liberar", blobUrl }).catch(() => {});
    agendarFechamento();
  }
});

// Pinterest recusa pedidos com origem "chrome-extension://": nos pedidos da extensão, finge vir do próprio site
chrome.declarativeNetRequest.updateSessionRules({
  removeRuleIds: [3],
  addRules: [{
    id: 3, priority: 1,
    action: { type: "modifyHeaders", requestHeaders: [
      { header: "origin", operation: "set", value: "https://www.pinterest.com" },
      { header: "referer", operation: "set", value: "https://www.pinterest.com/" },
    ] },
    condition: { requestDomains: ["pinterest.com", "pinimg.com"], tabIds: [chrome.tabs.TAB_ID_NONE], resourceTypes: ["xmlhttprequest", "other"] },
  }],
}).catch(e => log("regra do Pinterest:", e.message));

// ------------------------------------------ aviso: "o YouTube mudou algo" --
const ehYoutube = u => /youtube\.com|youtu\.be/i.test(u || "");
/**
 * Erros que indicam que o YouTube mudou algo do lado dele (não é culpa do usuário nem do vídeo):
 * links recusados, player que não desembaralha, nenhum formato. Ficam de fora idade, privado, membros etc.
 */
function ehQuebra(erro) {
  const m = String(erro || "");
  if (/idade|privad|membros|rob[ôo]|indispon|removid|ao vivo|estreia|cookies|login|cancelad|internet|Failed to fetch/i.test(m)) return false;
  return /HTTP 4\d\d|desembaralh|player do YouTube|sem links diretos|Nenhuma qualidade|Não consegui ler esse vídeo do YouTube|demorou demais|ffmpeg falhou/i.test(m);
}
/** Guarda se o YouTube está "quebrado" (2 falhas desse tipo seguidas) ou voltou a funcionar. */
async function anotarYoutube(ok, erro) {
  const { ytFalhas = 0 } = await chrome.storage.local.get("ytFalhas");
  if (ok) { await chrome.storage.local.set({ ytFalhas: 0 }); await chrome.storage.local.remove("ytQuebrado"); return; }
  if (!ehQuebra(erro)) return;
  const n = ytFalhas + 1;
  await chrome.storage.local.set({ ytFalhas: n });
  if (n >= 2) {
    await chrome.storage.local.set({ ytQuebrado: { desde: Date.now(), erro: String(erro).slice(0, 200) } });
    log("aviso: o download do YouTube parou de funcionar —", erro);
    verificarAtualizacao().catch(() => {});
  }
}

// ------------------------------------------------- atualização automática --
// De hora em hora a extensão consulta o atualizacao.json do GitHub. Se houver versão nova, mostra uma
// notificação e a faixa azul no popup; o botão "Atualizar" abre a página atualizar.html, que baixa os
// arquivos novos para a pasta da extensão e a recarrega (nada é instalado no Windows).
const URL_ATUALIZACAO = "https://raw.githubusercontent.com/Eduardo-Henrique-Francisconi/baixador/main/atualizacao.json";
const maior = (a, b) => {
  const x = String(a).split(".").map(Number), y = String(b).split(".").map(Number);
  for (let i = 0; i < Math.max(x.length, y.length); i++) { if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0); }
  return false;
};
async function verificarAtualizacao() {
  const atual = chrome.runtime.getManifest().version;
  // 1) os arquivos no disco já foram atualizados pelo git pull? então recarrega (se nada estiver baixando)
  try {
    const noDisco = (await (await fetch(chrome.runtime.getURL("manifest.json"), { cache: "no-store" })).json()).version;
    if (maior(noDisco, atual)) {
      const ocupado = [...jobs.values()].some(j => !["concluido", "erro", "cancelado"].includes(j.status));
      if (!ocupado) { log(`nova versão ${noDisco} no disco: recarregando`); chrome.runtime.reload(); return; }
      log(`nova versão ${noDisco} no disco: recarrego quando os downloads terminarem`);
    }
  } catch (e) { log("não consegui ler o manifest do disco:", e.message); }
  // 2) o que há de novo no GitHub (para o aviso no popup)
  try {
    const r = await fetch(URL_ATUALIZACAO + "?t=" + Date.now(), { cache: "no-store" });
    if (!r.ok) throw new Error("HTTP " + r.status);
    const j = await r.json();
    const versao = j.extensao?.versao;
    const nova = !!versao && maior(versao, atual);
    await chrome.storage.local.set({ remoto: { versao, novidades: j.extensao?.novidades || "", aviso: j.aviso || "", checado: Date.now(), nova } });
    // notificação, uma vez por versão
    const { notificadaVersao } = await chrome.storage.local.get("notificadaVersao");
    if (nova && notificadaVersao !== versao) {
      await chrome.storage.local.set({ notificadaVersao: versao });
      chrome.notifications.create("atualizacao", {
        type: "basic", iconUrl: "icones/icone128.png", priority: 2, requireInteraction: true,
        title: `Baixador: nova versão ${versao} disponível`,
        message: (j.extensao?.novidades || "Correções e melhorias.") + ` (você tem a ${atual})`,
        buttons: [{ title: "Atualizar agora" }],
      });
    }
  } catch (e) { log("não consegui consultar o GitHub:", e.message); }
}
function abrirAtualizacao() { chrome.tabs.create({ url: chrome.runtime.getURL("atualizar.html") }); }
chrome.notifications.onClicked.addListener(id => { if (id === "atualizacao") { chrome.notifications.clear(id); abrirAtualizacao(); } });
chrome.notifications.onButtonClicked.addListener(id => { if (id === "atualizacao") { chrome.notifications.clear(id); abrirAtualizacao(); } });
// avisa depois de uma atualização feita pelo botão
chrome.runtime.onInstalled.addListener(async ({ reason }) => {
  if (reason !== "update") return;
  const { atualizadoPara } = await chrome.storage.local.get("atualizadoPara");
  if (atualizadoPara && Date.now() - atualizadoPara.quando < 10 * 60_000) {
    notificar("Baixador atualizado", `Agora você está na versão ${chrome.runtime.getManifest().version}.`);
    await chrome.storage.local.remove("atualizadoPara");
  }
  await chrome.storage.local.remove("notificadaVersao");
  verificarAtualizacao().catch(() => {});
});
chrome.alarms.create("atualizacao", { periodInMinutes: 60, delayInMinutes: 1 });
chrome.alarms.onAlarm.addListener(a => { if (a.name === "atualizacao") verificarAtualizacao(); });
chrome.runtime.onStartup.addListener(() => verificarAtualizacao());

// ---------------------------------------------------- menu do botão direito --
chrome.runtime.onInstalled.addListener(() => {
  chrome.contextMenus.removeAll(() => {
    const ctx = ["page", "link", "video", "image"];
    chrome.contextMenus.create({ id: "baixar", title: "Baixar com o Baixador", contexts: ctx });
    chrome.contextMenus.create({ id: "mp3", title: "Baixar só o áudio (MP3)", contexts: ctx });
  });
  chrome.storage.session.setAccessLevel?.({ accessLevel: "TRUSTED_CONTEXTS" });
});

chrome.contextMenus.onClicked.addListener(async (info, tab) => {
  const candidatos = [info.linkUrl, info.pageUrl, tab?.url].filter(Boolean);
  const url = candidatos.find(u => /youtube\.com|youtu\.be|x\.com|twitter\.com|pinterest\.|pin\.it/i.test(u));
  if (!url) { notificar("Link não suportado", "Funciona com vídeos do YouTube, posts do X e pins do Pinterest."); return; }
  const pref = await chrome.storage.local.get({ qualidade: 1080, kbps: 192 });
  const escolha = info.menuItemId === "mp3" ? { tipo: "audio", formato: "mp3", kbps: pref.kbps } : { tipo: "video", altura: Number(pref.qualidade) || 1080, padrao: true };
  // para X/Pinterest "vídeo" significa "todas as mídias do post"
  if (!/youtube\.com|youtu\.be/i.test(url)) escolha.tipo = "midia";
  await novoJob(url, escolha, null);
  notificar("Baixando…", url);
});
