// Atualiza a extensão pelo GitHub, sem nada instalado no Windows:
// o usuário escolhe uma vez a pasta da extensão (o navegador guarda a permissão de edição),
// e o botão baixa só os arquivos que mudaram, grava na pasta e recarrega a extensão.

const DONO = "Eduardo-Henrique-Francisconi", REPO = "baixador", RAMO = "main", PASTA_REPO = "extensao/";
const API = `https://api.github.com/repos/${DONO}/${REPO}`;
const $ = s => document.querySelector(s);
const log = (...a) => console.log("%c[Baixador]", "color:#ff8a3d;font-weight:bold", ...a);

// ---------------------------------------------- guarda a pasta (IndexedDB) --
function db() {
  return new Promise((ok, erro) => {
    const r = indexedDB.open("baixador-atualizacao", 1);
    r.onupgradeneeded = () => r.result.createObjectStore("kv");
    r.onsuccess = () => ok(r.result);
    r.onerror = () => erro(r.error);
  });
}
async function lerPasta() {
  const d = await db();
  return new Promise(ok => { const r = d.transaction("kv").objectStore("kv").get("pasta"); r.onsuccess = () => ok(r.result || null); r.onerror = () => ok(null); });
}
async function salvarPasta(h) {
  const d = await db();
  return new Promise(ok => { const t = d.transaction("kv", "readwrite"); t.objectStore("kv").put(h, "pasta"); t.oncomplete = ok; t.onerror = ok; });
}

// ------------------------------------------------------------- utilidades --
const maior = (a, b) => {
  const x = String(a).split(".").map(Number), y = String(b).split(".").map(Number);
  for (let i = 0; i < Math.max(x.length, y.length); i++) if ((x[i] || 0) !== (y[i] || 0)) return (x[i] || 0) > (y[i] || 0);
  return false;
};
/** Mesmo "sha" que o git usa para um arquivo: SHA-1 de "blob <tamanho>\0" + conteúdo. */
async function shaGit(bytes) {
  const cab = new TextEncoder().encode(`blob ${bytes.length}\0`);
  const tudo = new Uint8Array(cab.length + bytes.length);
  tudo.set(cab); tudo.set(bytes, cab.length);
  const h = await crypto.subtle.digest("SHA-1", tudo);
  return [...new Uint8Array(h)].map(b => b.toString(16).padStart(2, "0")).join("");
}
async function json(url) {
  const r = await fetch(url, { cache: "no-store" });
  if (r.status === 403 || r.status === 429) throw new Error("o GitHub limitou as consultas por agora; tente de novo daqui a uns minutos");
  if (!r.ok) throw new Error(`GitHub respondeu HTTP ${r.status}`);
  return r.json();
}
async function arquivoLocal(raiz, caminho) {
  try {
    const partes = caminho.split("/");
    let dir = raiz;
    for (const p of partes.slice(0, -1)) dir = await dir.getDirectoryHandle(p);
    const f = await (await dir.getFileHandle(partes.at(-1))).getFile();
    return new Uint8Array(await f.arrayBuffer());
  } catch (_) { return null; }
}
async function gravar(raiz, caminho, bytes) {
  const partes = caminho.split("/");
  let dir = raiz;
  for (const p of partes.slice(0, -1)) dir = await dir.getDirectoryHandle(p, { create: true });
  const w = await (await dir.getFileHandle(partes.at(-1), { create: true })).createWritable();
  await w.write(bytes);
  await w.close();
}

// ---------------------------------------------------- confere a pasta certa --
/** Aceita a pasta "extensao" ou a pasta do projeto (aí entra em "extensao"). Confere se é mesmo o Baixador. */
async function pastaDaExtensao(h) {
  const nome = chrome.runtime.getManifest().name;
  const ehEla = async d => {
    try { const m = JSON.parse(await (await (await d.getFileHandle("manifest.json")).getFile()).text()); return m.name === nome; }
    catch (_) { return false; }
  };
  if (await ehEla(h)) return h;
  try { const sub = await h.getDirectoryHandle("extensao"); if (await ehEla(sub)) return sub; } catch (_) {}
  return null;
}

// ------------------------------------------------------------------- tela --
let pasta = null, remota = null;

function mostrarPasta() {
  $("#pasta").textContent = pasta ? pasta.name : "não escolhida";
  $("#trocarPasta").hidden = !pasta;
  $("#dicaPasta").hidden = !!pasta;
}
function status(texto, tipo = "") { const s = $("#status"); s.textContent = texto; s.className = "status " + tipo; }
function item(texto) { const li = document.createElement("li"); li.textContent = texto; $("#lista").append(li); li.scrollIntoView({ block: "nearest" }); }

async function iniciar() {
  const atual = chrome.runtime.getManifest().version;
  $("#atual").textContent = atual;
  pasta = await lerPasta().catch(() => null);
  mostrarPasta();
  try {
    const r = await fetch(`https://raw.githubusercontent.com/${DONO}/${REPO}/${RAMO}/atualizacao.json?t=${Date.now()}`, { cache: "no-store" });
    const j = await r.json();
    remota = j.extensao?.versao || null;
    $("#remota").textContent = remota || "?";
    if (j.extensao?.novidades) { $("#novidades").textContent = j.extensao.novidades; $("#novidades").hidden = false; }
    const nova = remota && maior(remota, atual);
    $("#atualizar").textContent = nova ? `Atualizar para a ${remota}` : "Conferir os arquivos e atualizar";
    if (!nova) $("#remota").textContent += " (você já está na mais nova)";
  } catch (e) {
    $("#remota").textContent = "não consegui consultar o GitHub";
  }
  $("#atualizar").disabled = false;
  if (typeof window.showDirectoryPicker !== "function" && !pasta) {
    $("#progressoCard").hidden = false;
    status(SEM_API, "erro");
  }
}

const SEM_API = "O Brave vem com a edição de pastas desligada. Para ligar (só uma vez): abra brave://flags/#file-system-access-api, " +
  "mude \"File System Access API\" para Enabled, clique em Relaunch e volte aqui.";

async function escolherPasta() {
  if (typeof window.showDirectoryPicker !== "function") throw new Error(SEM_API);
  const h = await window.showDirectoryPicker({ id: "baixador-extensao", mode: "readwrite" });
  const certa = await pastaDaExtensao(h);
  if (!certa) throw new Error(`a pasta "${h.name}" não é a do Baixador. Escolha a pasta "extensao" que você carregou em brave://extensions.`);
  pasta = certa;
  await salvarPasta(certa);
  mostrarPasta();
}

async function atualizar() {
  $("#atualizar").disabled = true; $("#trocarPasta").disabled = true;
  $("#progressoCard").hidden = false; $("#lista").textContent = ""; $("#barra").style.width = "0";
  try {
    if (!pasta) await escolherPasta();
    // a permissão de edição precisa ser confirmada a cada sessão do navegador (o clique no botão vale como confirmação)
    if ((await pasta.queryPermission({ mode: "readwrite" })) !== "granted" &&
        (await pasta.requestPermission({ mode: "readwrite" })) !== "granted") {
      throw new Error("o navegador não deixou editar a pasta. Clique de novo e escolha \"Editar arquivos\".");
    }
    if (!(await pastaDaExtensao(pasta))) throw new Error("essa pasta não tem mais a extensão. Clique em \"Escolher outra pasta\".");

    status("Consultando o GitHub…");
    const commit = await json(`${API}/commits/${RAMO}`);
    const arvore = await json(`${API}/git/trees/${commit.sha}?recursive=1`);
    const remotos = arvore.tree.filter(e => e.type === "blob" && e.path.startsWith(PASTA_REPO))
      .map(e => ({ caminho: e.path.slice(PASTA_REPO.length), sha: e.sha, tamanho: e.size }));
    if (!remotos.some(r => r.caminho === "manifest.json")) throw new Error("não achei a extensão no GitHub");
    log(`GitHub: commit ${commit.sha.slice(0, 7)}, ${remotos.length} arquivos`);

    status("Comparando com os arquivos da pasta…");
    const mudaram = [];
    for (const [i, r] of remotos.entries()) {
      const local = await arquivoLocal(pasta, r.caminho);
      if (!local || local.length !== r.tamanho || (await shaGit(local)) !== r.sha) mudaram.push(r);
      $("#barra").style.width = `${((i + 1) / remotos.length) * 30}%`;
    }
    if (!mudaram.length) {
      $("#barra").style.width = "100%";
      status(`Tudo igual ao GitHub. ${maior(chrome.runtime.getManifest().version, remota || "0") || chrome.runtime.getManifest().version === remota ? "Você já está na versão mais nova." : "Recarregando para entrar na versão nova…"}`, "ok");
      if (remota && maior(remota, chrome.runtime.getManifest().version)) setTimeout(() => chrome.runtime.reload(), 1500);
      return;
    }

    // baixa tudo primeiro e só depois grava (manifest.json por último), para não deixar a pasta pela metade
    const total = mudaram.reduce((s, r) => s + r.tamanho, 0);
    let baixado = 0;
    const prontos = [];
    for (const r of mudaram) {
      status(`Baixando ${r.caminho}…`);
      const resp = await fetch(`https://raw.githubusercontent.com/${DONO}/${REPO}/${commit.sha}/${PASTA_REPO}${r.caminho}`, { cache: "no-store" });
      if (!resp.ok) throw new Error(`não consegui baixar ${r.caminho} (HTTP ${resp.status})`);
      const bytes = new Uint8Array(await resp.arrayBuffer());
      if ((await shaGit(bytes)) !== r.sha) throw new Error(`${r.caminho} veio corrompido; tente de novo`);
      prontos.push([r.caminho, bytes]);
      baixado += r.tamanho;
      $("#barra").style.width = `${30 + (baixado / Math.max(total, 1)) * 60}%`;
      item(`${r.caminho} (${(r.tamanho / 1024).toFixed(0)} KB)`);
    }
    prontos.sort(([a], [b]) => (a === "manifest.json") - (b === "manifest.json"));
    status("Gravando na pasta…");
    for (const [caminho, bytes] of prontos) await gravar(pasta, caminho, bytes);
    $("#barra").style.width = "100%";

    const nova = JSON.parse(new TextDecoder().decode(prontos.find(([c]) => c === "manifest.json")?.[1] || new Uint8Array()) || "{}").version
      || chrome.runtime.getManifest().version;
    await chrome.storage.local.set({ atualizadoPara: { versao: nova, quando: Date.now(), arquivos: prontos.length } });
    status(`Pronto: ${prontos.length} arquivo(s) atualizado(s). Recarregando a extensão na versão ${nova}…`, "ok");
    log(`atualizado para ${nova}: ${prontos.map(([c]) => c).join(", ")}`);
    // recarrega a extensão (esta página fecha junto)
    setTimeout(() => chrome.runtime.reload(), 1500);
  } catch (e) {
    if (e?.name === "AbortError") status("Nenhuma pasta escolhida.");
    else status("Não deu para atualizar: " + (e?.message || e), "erro");
    log("erro na atualização:", e);
    $("#atualizar").disabled = false; $("#trocarPasta").disabled = false;
  }
}

$("#atualizar").onclick = atualizar;
$("#trocarPasta").onclick = async () => {
  try { await escolherPasta(); status("Pasta escolhida.", "ok"); $("#progressoCard").hidden = false; }
  catch (e) { if (e?.name !== "AbortError") { $("#progressoCard").hidden = false; status(e.message, "erro"); } }
};
iniciar();
