const $ = s => document.querySelector(s);
let urlAtual = null, info = null, aba = "video", escolhaVideo = null, escolhaAudio = null, midiasMarcadas = new Set();

const AUDIOS = [
  { formato: "mp3", kbps: 320, nome: "MP3", det: "320 kbps · melhor" },
  { formato: "mp3", kbps: 192, nome: "MP3", det: "192 kbps · recomendado" },
  { formato: "mp3", kbps: 128, nome: "MP3", det: "128 kbps · menor" },
  { formato: "m4a", kbps: 0, nome: "M4A", det: "original, sem reconverter" },
];

const tamanho = b => {
  if (!b) return "";
  const mb = b / 1048576;
  return mb >= 1024 ? (mb / 1024).toFixed(2).replace(".", ",") + " GB" : (mb < 10 ? mb.toFixed(1) : mb.toFixed(0)).replace(".", ",") + " MB";
};
const duracao = s => !s ? "" : s >= 3600 ? `${Math.floor(s / 3600)}:${String(Math.floor(s % 3600 / 60)).padStart(2, "0")}:${String(s % 60).padStart(2, "0")}` : `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`;
const rotulo = h => h >= 2160 ? "4K" : h >= 1440 ? "2K" : h >= 1080 ? "Full HD" : h >= 720 ? "HD" : "";

function mostrar(qual) { for (const id of ["nada", "carregando", "falhou", "info"]) $("#" + id).hidden = id !== qual; }

function el(tag, cls, texto) { const e = document.createElement(tag); if (cls) e.className = cls; if (texto != null) e.textContent = texto; return e; }

function opcao(titulo, selo, det, ligado, aoClicar) {
  const o = el("div", "op" + (ligado ? " on" : ""));
  o.append(el("b", null, titulo));
  if (selo) o.append(el("span", "selo", selo));
  o.append(el("span", "sp"), el("span", "det", det || ""), el("i"));
  o.onclick = aoClicar;
  return o;
}

function tamanhoAudio(a) {
  if (!info) return 0;
  if (a.formato === "m4a") return info.audioBytes;
  return info.duracao ? Math.round(info.duracao * a.kbps * 1000 / 8) : 0;
}

function desenharOpcoes() {
  const box = $("#opcoes");
  box.replaceChildren();
  document.querySelectorAll("#abas button").forEach(b => b.classList.toggle("on", b.dataset.v === aba));
  if (aba === "video") {
    for (const v of info.videos) {
      box.append(opcao(`${v.altura}p${v.fps > 30 ? v.fps : ""}`, rotulo(v.altura), tamanho(v.bytes), escolhaVideo === v.altura,
        () => { escolhaVideo = v.altura; chrome.storage.local.set({ qualidade: v.altura }); desenharOpcoes(); }));
    }
    const v = info.videos.find(x => x.altura === escolhaVideo);
    $("#baixar").textContent = "⬇ Baixar" + (v?.bytes ? " · " + tamanho(v.bytes) : "");
  } else {
    for (const a of AUDIOS) {
      const t = tamanhoAudio(a);
      box.append(opcao(a.nome, null, a.det + (t ? " · ~" + tamanho(t) : ""), escolhaAudio === a,
        () => { escolhaAudio = a; chrome.storage.local.set({ audio: AUDIOS.indexOf(a), kbps: a.kbps || 192 }); desenharOpcoes(); }));
    }
    const t = tamanhoAudio(escolhaAudio);
    $("#baixar").textContent = "⬇ Baixar " + escolhaAudio.nome + (t ? " · ~" + tamanho(t) : "");
  }
}

function desenharMidias() {
  const g = $("#midias");
  g.replaceChildren();
  info.midias.forEach((m, i) => {
    const d = el("div", "mid" + (midiasMarcadas.has(i) ? " on" : ""));
    const img = el("img"); img.src = m.thumb || m.url; img.referrerPolicy = "no-referrer";
    d.append(img, el("span", "tp", m.tipo === "imagem" ? "IMG" : m.tipo === "gif" ? "GIF" : "VÍDEO" + (m.qualidade ? " " + m.qualidade : "")), el("span", "ck", midiasMarcadas.has(i) ? "✓" : ""));
    d.onclick = () => { midiasMarcadas.has(i) ? midiasMarcadas.delete(i) : midiasMarcadas.add(i); desenharMidias(); };
    g.append(d);
  });
  const n = midiasMarcadas.size, total = info.midias.length;
  $("#midiasTxt").textContent = total > 1 ? `${total} mídias neste post · ${n} marcada${n === 1 ? "" : "s"}` : "Toque para escolher o que baixar:";
  $("#marcarTodas").hidden = total < 2;
  $("#marcarTodas").textContent = n === total ? "Desmarcar todas" : "Marcar todas";
  $("#zipLinha").hidden = n < 2;
  const zip = n > 1 && $("#zipMidias").checked;
  $("#baixar").disabled = n === 0;
  $("#baixar").textContent = n === 0 ? "Escolha pelo menos uma" : n === 1 ? "⬇ Baixar" : zip ? `⬇ Baixar ${n} arquivos em .zip` : `⬇ Baixar ${n} arquivos`;
}

async function analisar() {
  $("#etapa").textContent = "Lendo o vídeo…";
  mostrar("carregando");
  const r = await chrome.runtime.sendMessage({ alvo: "sw", tipo: "analisar", url: urlAtual }).catch(e => ({ ok: false, erro: e.message }));
  if (!r?.ok) {
    $("#falhouMsg").textContent = (r?.erro || "Erro desconhecido.") +
      (r?.quebrado ? "\n\nIsso costuma acontecer quando o YouTube muda algo do lado dele. A extensão se atualiza sozinha quando sair a correção." : "");
    $("#irLogin").hidden = !/login|cookies|idade/i.test(r?.erro || "");
    mostrar("falhou"); return;
  }
  info = r.info;
  $("#thumb").src = info.thumb || "";
  $("#dur").textContent = duracao(info.duracao);
  $("#site").textContent = info.site;
  $("#titulo").textContent = info.titulo;
  $("#autor").textContent = info.autor || "";
  const ehYt = info.site === "YouTube";
  $("#blocoYt").hidden = !ehYt;
  $("#blocoMidias").hidden = ehYt;
  $("#baixar").disabled = false;
  if (ehYt) {
    const pref = await chrome.storage.local.get({ qualidade: 1080, audio: 1, aba: "video" });
    aba = pref.aba;
    escolhaAudio = AUDIOS[pref.audio] || AUDIOS[1];
    const alts = info.videos.map(v => v.altura);
    escolhaVideo = alts.includes(Number(pref.qualidade)) ? Number(pref.qualidade) : (alts.find(h => h <= pref.qualidade) || alts[alts.length - 1]);
    if (!info.videos.length) aba = "audio";
    desenharOpcoes();
  } else {
    midiasMarcadas = new Set(info.midias.map((_, i) => i));
    desenharMidias();
  }
  mostrar("info");
}

document.querySelectorAll("#abas button").forEach(b => b.onclick = () => {
  aba = b.dataset.v; chrome.storage.local.set({ aba }); desenharOpcoes();
});
$("#tentarDeNovo").onclick = analisar;
$("#limpar").onclick = () => chrome.runtime.sendMessage({ alvo: "sw", tipo: "limpar" });

$("#baixar").onclick = async () => {
  let escolha;
  if (info.site !== "YouTube") escolha = { tipo: "midia", indices: [...midiasMarcadas].sort((a, b) => a - b),
                                           zip: midiasMarcadas.size > 1 && $("#zipMidias").checked };
  else if (aba === "video") escolha = { tipo: "video", altura: escolhaVideo };
  else escolha = { tipo: "audio", formato: escolhaAudio.formato, kbps: escolhaAudio.kbps };
  $("#baixar").disabled = true;
  await chrome.runtime.sendMessage({ alvo: "sw", tipo: "baixar", url: urlAtual, escolha, info });
  $("#baixar").textContent = "✓ Baixando… acompanhe abaixo";
  setTimeout(() => { $("#baixar").disabled = false; info.site === "YouTube" ? desenharOpcoes() : desenharMidias(); }, 1500);
};

// --------------------------------------------------------------- fila ---
function desenharFila(jobs) {
  const lista = $("#lista");
  $("#limpar").hidden = !jobs.some(j => ["concluido", "erro", "cancelado"].includes(j.status));
  if (!jobs.length) { lista.innerHTML = '<div class="vazio">Nenhum download ainda.</div>'; return; }
  lista.replaceChildren(...jobs.slice().reverse().map(j => {
    const it = el("div", "item " + j.status);
    const img = el("img"); if (j.thumb) img.src = j.thumb; img.referrerPolicy = "no-referrer";
    const c = el("div", "c");
    c.append(el("div", "n", j.titulo || j.url));
    const bar = el("div", "bar" + (j.pct == null && !["concluido", "erro", "cancelado"].includes(j.status) ? " ind" : ""));
    const i = el("i"); if (j.pct != null) i.style.width = j.pct + "%"; bar.append(i);
    c.append(bar, el("div", "s", j.status === "erro" ? (j.erro || "Erro") : (j.texto || "")));
    it.append(img, c);
    if (!["concluido", "erro", "cancelado", "salvando"].includes(j.status)) {
      const x = el("button", "x", "✕"); x.title = "Cancelar";
      x.onclick = () => chrome.runtime.sendMessage({ alvo: "sw", tipo: "cancelar", id: j.id });
      it.append(x);
    }
    return it;
  }));
}
chrome.storage.session.get({ jobs: [] }).then(d => desenharFila(d.jobs));
chrome.storage.onChanged.addListener((m, area) => { if (area === "session" && m.jobs) desenharFila(m.jobs.newValue || []); });

// --------------------------------------------------------- login (cookies) --
async function mostrarLogin() {
  const { cookiesTxt } = await chrome.storage.local.get("cookiesTxt");
  const st = $("#lstatus");
  $("#removerCookies").hidden = !cookiesTxt;
  $("#carregarCookies").textContent = cookiesTxt ? "Trocar cookies.txt" : "Carregar cookies.txt";
  const dias = cookiesTxt?.expira ? Math.floor((cookiesTxt.expira * 1000 - Date.now()) / 86400000) : null;
  const txt = cookiesTxt ? `cookies.txt (${cookiesTxt.youtube} cookies do YouTube` + (dias != null ? `, expira em ${dias} dia${dias === 1 ? "" : "s"})` : ")") : "";
  if (cookiesTxt) {
    st.className = "lstatus ok";
    st.textContent = `✓ Usando o ${txt}`;
  } else {
    st.className = "lstatus"; st.textContent = "Nenhum cookies.txt carregado";
  }
  $("#abrirLogin").classList.toggle("on", !!cookiesTxt);
}
$("#abrirLogin").onclick = () => { $("#login").hidden = !$("#login").hidden; };
$("#fecharLogin").onclick = () => { $("#login").hidden = true; };
$("#irLogin").onclick = () => { $("#login").hidden = false; window.scrollTo(0, 0); };
$("#ajudaCookies").onclick = () => { $("#passos").hidden = !$("#passos").hidden; };
$("#carregarCookies").onclick = () => $("#arqCookies").click();
$("#arqCookies").onchange = async (e) => {
  const f = e.target.files[0]; e.target.value = "";
  if (!f) return;
  try {
    const r = Cookies.analisar(await f.text());
    await chrome.storage.local.set({ cookiesTxt: r });
    console.log("[Baixador] cookies.txt carregado:", r.youtube, "cookies do YouTube");
  } catch (err) {
    $("#lstatus").className = "lstatus bad"; $("#lstatus").textContent = err.message; return;
  }
  mostrarLogin();
};
$("#removerCookies").onclick = async () => { await chrome.storage.local.remove("cookiesTxt"); mostrarLogin(); };
mostrarLogin();

// --------------------------------------------------------------- início --
(async () => {
  const [tab] = await chrome.tabs.query({ active: true, currentWindow: true });
  urlAtual = tab?.url || "";
  if (!Extratores.site(urlAtual)) { mostrar("nada"); return; }
  analisar();
})();

// mostra em que passo a leitura do vídeo está (vem do documento offscreen)
chrome.runtime.onMessage.addListener((msg) => {
  if (msg?.tipo === "etapa") { const e = document.getElementById("etapa"); if (e) e.textContent = msg.texto; }
});

// ---------------------------------------------- avisos: quebra e versão nova --
async function mostrarAvisos() {
  const { ytQuebrado, remoto } = await chrome.storage.local.get(["ytQuebrado", "remoto"]);
  $("#quebrado").hidden = !ytQuebrado;
  if (ytQuebrado) {
    const d = new Date(ytQuebrado.desde);
    $("#quebradoDesde").textContent = `Desde ${d.toLocaleDateString("pt-BR")} ${d.toLocaleTimeString("pt-BR", { hour: "2-digit", minute: "2-digit" })}. Último erro: ${ytQuebrado.erro}`;
  }
  const atual = chrome.runtime.getManifest().version;
  const nova = remoto?.nova && remoto.versao !== atual;
  $("#novaVersao").hidden = !nova;
  if (nova) {
    $("#novaTit").textContent = `Nova versão ${remoto.versao} disponível (você tem a ${atual})`;
    $("#novaTxt").textContent = remoto.novidades || "Correções e melhorias.";
  }
  $("#avisoRemoto").hidden = !remoto?.aviso;
  if (remoto?.aviso) $("#avisoRemotoTxt").textContent = remoto.aviso;
}
mostrarAvisos();
chrome.storage.onChanged.addListener((m, area) => { if (area === "local" && (m.ytQuebrado || m.remoto)) mostrarAvisos(); });

$("#versaoAtual").textContent = "Versão " + chrome.runtime.getManifest().version;
$("#atualizarAgora").onclick = () => chrome.runtime.sendMessage({ alvo: "sw", tipo: "abrirAtualizacao" });
$("#procurarAtualizacao").onclick = () => chrome.runtime.sendMessage({ alvo: "sw", tipo: "abrirAtualizacao" });
// ao abrir o popup, confere o GitHub (a faixa azul aparece sozinha se houver versão nova)
chrome.runtime.sendMessage({ alvo: "sw", tipo: "verificarAtualizacao" }).catch(() => {});

$("#marcarTodas").onclick = () => {
  midiasMarcadas = midiasMarcadas.size === info.midias.length ? new Set() : new Set(info.midias.map((_, i) => i));
  desenharMidias();
};

// preferência do .zip (lembrada entre aberturas)
chrome.storage.local.get("zipMidias").then(({ zipMidias }) => { $("#zipMidias").checked = !!zipMidias; if (info?.midias) desenharMidias(); });
$("#zipMidias").onchange = e => { chrome.storage.local.set({ zipMidias: e.target.checked }); desenharMidias(); };
