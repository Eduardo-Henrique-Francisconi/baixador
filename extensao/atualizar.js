// Atualiza a extensão pelo GitHub, sem nada instalado no Windows e sem opções escondidas do navegador:
// a extensão fica em Downloads\Baixador-extensao, e o botão grava os arquivos que mudaram "como downloads"
// (chrome.downloads com conflictAction: "overwrite") direto nessa pasta, apaga as entradas da lista de
// downloads e recarrega a extensão.

const DONO = "Eduardo-Henrique-Francisconi", REPO = "baixador", RAMO = "main", PASTA_REPO = "extensao/";
const PASTA_LOCAL = "Baixador-extensao";   // dentro da pasta de downloads do navegador
const API = `https://api.github.com/repos/${DONO}/${REPO}`;
const $ = s => document.querySelector(s);
const log = (...a) => console.log("%c[Baixador]", "color:#ff8a3d;font-weight:bold", ...a);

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
/** Lê um arquivo da própria extensão direto do disco. */
async function arquivoLocal(caminho) {
  try {
    const r = await fetch(chrome.runtime.getURL(caminho) + "?t=" + Date.now(), { cache: "no-store" });
    return r.ok ? new Uint8Array(await r.arrayBuffer()) : null;
  } catch (_) { return null; }
}

/** Grava um arquivo em Downloads\Baixador-extensao\<caminho> (substituindo). Devolve o id do download. */
async function gravarSemLimpar(caminho, bytes) {
  const blobUrl = URL.createObjectURL(new Blob([bytes], { type: "application/octet-stream" }));
  try {
    const id = await chrome.downloads.download({
      url: blobUrl, filename: `${PASTA_LOCAL}/${caminho}`, conflictAction: "overwrite", saveAs: false,
    });
    await new Promise((ok, erro) => {
      const fim = setTimeout(() => { chrome.downloads.onChanged.removeListener(ouvir); erro(new Error(`demorou demais para gravar ${caminho}`)); }, 60_000);
      async function conferir() {
        const [d] = await chrome.downloads.search({ id });
        if (!d) return;
        if (d.state === "complete") { clearTimeout(fim); chrome.downloads.onChanged.removeListener(ouvir); ok(); }
        else if (d.state === "interrupted") { clearTimeout(fim); chrome.downloads.onChanged.removeListener(ouvir); erro(new Error(`o navegador não gravou ${caminho} (${d.error})`)); }
        else if (d.danger && !["safe", "accepted"].includes(d.danger)) {
          // o Windows trata alguns tipos (como .js) como "perigosos": o navegador pede confirmação para manter
          chrome.downloads.acceptDanger(id).catch(() => {});
        }
      }
      function ouvir(delta) { if (delta.id === id) conferir(); }
      chrome.downloads.onChanged.addListener(ouvir);
      conferir();
    });
    return id;
  } finally {
    URL.revokeObjectURL(blobUrl);
  }
}
/** Grava e tira da lista de downloads (o arquivo fica na pasta). */
async function gravar(caminho, bytes) {
  const id = await gravarSemLimpar(caminho, bytes);
  await chrome.downloads.erase({ id }).catch(() => {});
}

/** Confere se a extensão está mesmo em Downloads\Baixador-extensao: grava um arquivo de teste, lê de volta e apaga. */
async function conferirPasta() {
  const marca = `teste-${Date.now()}-${Math.random().toString(36).slice(2)}`;
  const nome = "teste-atualizacao.txt";
  const id = await gravarSemLimpar(nome, new TextEncoder().encode(marca));
  const lido = await arquivoLocal(nome);
  await chrome.downloads.removeFile(id).catch(() => {});
  await chrome.downloads.erase({ id }).catch(() => {});
  return !!lido && new TextDecoder().decode(lido) === marca;
}

// ------------------------------------------------------------------- tela --
let remota = null;
function status(texto, tipo = "") { const s = $("#status"); s.textContent = texto; s.className = "status " + tipo; }
function item(texto) { const li = document.createElement("li"); li.textContent = texto; $("#lista").append(li); li.scrollIntoView({ block: "nearest" }); }

async function iniciar() {
  const atual = chrome.runtime.getManifest().version;
  $("#atual").textContent = atual;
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
}

async function atualizar() {
  $("#atualizar").disabled = true;
  $("#progressoCard").hidden = false; $("#lista").textContent = ""; $("#barra").style.width = "0";
  try {
    status("Conferindo a pasta da extensão…");
    if (!(await conferirPasta())) {
      throw new Error(`a extensão precisa estar na pasta Downloads\\${PASTA_LOCAL} (a pasta onde o navegador salva os downloads). ` +
        `Mova a pasta para lá, carregue de novo em brave://extensions → Carregar sem compactação e tente outra vez.`);
    }

    status("Consultando o GitHub…");
    const commit = await json(`${API}/commits/${RAMO}`);
    const arvore = await json(`${API}/git/trees/${commit.sha}?recursive=1`);
    const remotos = arvore.tree.filter(e => e.type === "blob" && e.path.startsWith(PASTA_REPO))
      .map(e => ({ caminho: e.path.slice(PASTA_REPO.length), sha: e.sha, tamanho: e.size }));
    if (!remotos.some(r => r.caminho === "manifest.json")) throw new Error("não achei a extensão no GitHub");
    log(`GitHub: commit ${commit.sha.slice(0, 7)}, ${remotos.length} arquivos`);

    status("Comparando com os arquivos da extensão…");
    const mudaram = [];
    for (const [i, r] of remotos.entries()) {
      const local = await arquivoLocal(r.caminho);
      if (!local || local.length !== r.tamanho || (await shaGit(local)) !== r.sha) mudaram.push(r);
      $("#barra").style.width = `${((i + 1) / remotos.length) * 30}%`;
    }
    const atual = chrome.runtime.getManifest().version;
    if (!mudaram.length) {
      $("#barra").style.width = "100%";
      if (remota && maior(remota, atual)) { status("Arquivos já atualizados. Recarregando…", "ok"); setTimeout(() => chrome.runtime.reload(), 1500); }
      else status("Tudo igual ao GitHub. Você já está na versão mais nova.", "ok");
      return;
    }

    // baixa tudo primeiro (na memória) e só depois grava, com o manifest.json por último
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
      $("#barra").style.width = `${30 + (baixado / Math.max(total, 1)) * 40}%`;
    }
    prontos.sort(([a], [b]) => (a === "manifest.json") - (b === "manifest.json"));
    for (const [i, [caminho, bytes]] of prontos.entries()) {
      status(`Gravando ${caminho}…`);
      await gravar(caminho, bytes);
      item(`${caminho} (${(bytes.length / 1024).toFixed(0)} KB)`);
      $("#barra").style.width = `${70 + ((i + 1) / prontos.length) * 30}%`;
    }

    const nova = JSON.parse(new TextDecoder().decode(prontos.find(([c]) => c === "manifest.json")?.[1] || new Uint8Array()) || "{}").version || atual;
    await chrome.storage.local.set({ atualizadoPara: { versao: nova, quando: Date.now(), arquivos: prontos.length } });
    status(`Pronto: ${prontos.length} arquivo(s) atualizado(s). Recarregando a extensão na versão ${nova}…`, "ok");
    log(`atualizado para ${nova}: ${prontos.map(([c]) => c).join(", ")}`);
    setTimeout(() => chrome.runtime.reload(), 1500);   // esta página fecha junto
  } catch (e) {
    status("Não deu para atualizar: " + (e?.message || e), "erro");
    log("erro na atualização:", e);
    $("#atualizar").disabled = false;
  }
}

$("#atualizar").onclick = atualizar;
iniciar();
