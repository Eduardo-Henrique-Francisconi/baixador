// Descobre os links reais de vídeo/áudio/imagem no YouTube, X e Pinterest.
// Roda no documento offscreen (tem acesso à rede pelos host_permissions do manifest).

const Extratores = (() => {
  // nenhum pedido pode ficar esperando para sempre
  const fetch = (url, opt = {}) => globalThis.fetch(url, { signal: AbortSignal.timeout(opt.limite || 25_000), ...opt })
    .catch(e => { throw e?.name === "TimeoutError" ? new Error(`o YouTube demorou demais para responder (${new URL(url).pathname})`) : e; });
  let etapa = () => {};
  const log = (...a) => console.log("%c[Baixador]", "color:#ff8a3d;font-weight:bold", ...a);

  // ------------------------------------------------------------------ sites --
  const RE_YT = /(?:youtube\.com\/(?:watch\?(?:.*&)?v=|shorts\/|live\/|embed\/)|youtu\.be\/|music\.youtube\.com\/watch\?(?:.*&)?v=)([\w-]{11})/i;
  const RE_TWEET = /(?:twitter|x|fxtwitter|vxtwitter|fixupx)\.com\/([^/?#]+)\/status(?:es)?\/(\d+)/i;
  const RE_PIN = /pinterest\.[a-z.]+\/pin\/(?:[^/?#]*--)?(\d+)/i;

  function site(url) {
    if (!url) return null;
    if (RE_YT.test(url)) return "YouTube";
    if (RE_TWEET.test(url)) return "X";
    if (/(pinterest\.[a-z.]+\/pin\/|pin\.it\/)/i.test(url)) return "Pinterest";
    return null;
  }

  function nomeArquivo(t) {
    return (t || "download").replace(/[\\/:*?"<>|\u0000-\u001f]+/g, " ").replace(/\s+/g, " ").trim().slice(0, 120) || "download";
  }

  // --------------------------------------------------------------- YouTube --
  // Clientes do app do YouTube que devolvem links diretos (sem a "cifra" do site).
  // Se o YouTube mudar algo, é aqui que se ajusta (mesma estratégia do yt-dlp).
  // ANDROID_VR e iOS passaram a exigir "PO token" (o download era cortado com HTTP 403).
  // visionOS é o cliente sem login que o yt-dlp usa hoje: links diretos, sem token e sem desembaralhar.
  // Precisa do visitorData (identificação de visitante) que vem da página do YouTube.
  const CLIENTES = [
    {
      nome: "VISIONOS", id: 101, versao: "1.02",
      ua: "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
      extra: { deviceMake: "Apple", deviceModel: "RealityDevice17,1", osName: "visionOS", osVersion: "26.5.23O471" },
    },
  ];

  // visitorData de visitante (sem login), guardado por 30 minutos
  let visitante = null;
  async function visitorAnonimo(id, ctx) {
    if (visitante && Date.now() - visitante.t < 30 * 60_000) return visitante.v;
    await ctx.rede({ ua: navigator.userAgent, cookie: null, origin: null });
    const html = await (await fetch(`https://www.youtube.com/watch?v=${id}`)).text();
    const v = lerYtcfg(html).VISITOR_DATA || null;
    if (v) visitante = { v, t: Date.now() };
    return v;
  }

  // Cliente de TV: é o que funciona com login (vídeos com restrição de idade). Os links vêm
  // embaralhados e são desembaralhados pelo yt-dlp-ejs na página isolada (sandbox.html).
  // Mesmos valores do yt-dlp (clientes "tv" e "tv_downgraded"); o YouTube recusa versões antigas
  // com "A página precisa ser atualizada".
  // Ordem igual à do yt-dlp com login: "tv_downgraded" primeiro. A versão 7 do app de TV recebe o modo
  // SABR (qualidades altas sem link), então só é tentada no fim.
  const TVS = [
    { nome: "TVHTML5", id: 7, versao: "5.20260707", ua: "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version" },
    { nome: "TVHTML5", id: 7, versao: "5.20260707",
      ua: "Mozilla/5.0 (SMART-TV; Linux; Tizen 2.4.0) AppleWebKit/538.1 (KHTML, like Gecko) Version/2.4.0 TV Safari/538.1",
      extra: { deviceMake: "Samsung", deviceModel: "UKS9800", osName: "Tizen", osVersion: "2.4.0" } },
    { nome: "TVHTML5", id: 7, versao: "7.20260707.07.00",
      ua: "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold (unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)" },
  ];
  // o cliente de TV usa a variante "tcl" do player, cujo signatureTimestamp tem 8 dígitos (sufixo 001)
  const PLAYER_TV = "player_ias_tcl.vflset/en_US/base.js";
  const ORIGEM = "https://www.youtube.com";
  const ehIdade = m => /confirm your age|age-restricted|inappropriate|impr[óo]pri|confirme (sua|a sua) idade|restri[çc][ãa]o de idade/i.test(m || "");

  /**
   * ctx.rede({ua, cookie, origin}): o background troca cabeçalhos que o fetch não deixa (User-Agent, Cookie, Origin)
   * ctx.cookies(): cookies do YouTube (do cookies.txt carregado pelo usuário)
   * ctx.desafios(entrada): roda o yt-dlp-ejs na página isolada
   */
  async function youtube(url, ctx) {
    const id = url.match(RE_YT)[1];
    let ultimoErro = "não consegui ler o vídeo";
    let precisaLogin = false;
    etapa("Lendo o vídeo…");
    const vd0 = await visitorAnonimo(id, ctx).catch(e => { log("sem visitorData:", e.message); return null; });
    for (const c of CLIENTES) {
      try {
        await ctx.rede({ ua: c.ua, cookie: null, origin: null });
        const r = await fetch("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "X-YouTube-Client-Name": String(c.id),
            "X-YouTube-Client-Version": c.versao,
            ...(vd0 ? { "X-Goog-Visitor-Id": vd0 } : {}),
          },
          body: JSON.stringify({
            context: { client: { clientName: c.nome, clientVersion: c.versao, hl: "pt", gl: "BR", ...c.extra, ...(vd0 ? { visitorData: vd0 } : {}) } },
            videoId: id, contentCheckOk: true, racyCheckOk: true,
          }),
        });
        if (!r.ok) throw new Error(`HTTP ${r.status}`);
        const j = await r.json();
        const status = j.playabilityStatus?.status;
        if (status !== "OK") {
          const motivo = j.playabilityStatus?.reason || status || "vídeo indisponível";
          if (ehIdade(motivo)) precisaLogin = true;
          if (!ehIdade(ultimoErro)) ultimoErro = motivo;
          log(`cliente ${c.nome}: ${ultimoErro}`);
          if (/idade|age|sign in|login|faça login/i.test(ultimoErro) || status === "LOGIN_REQUIRED") continue;
          if (status === "ERROR" || status === "UNPLAYABLE") continue;
          continue;
        }
        const sd = j.streamingData || {};
        const todos = [...(sd.formats || []), ...(sd.adaptiveFormats || [])].filter(f => f.url); // só links diretos
        if (!todos.length) { ultimoErro = "sem links diretos"; log(`cliente ${c.nome}: sem links diretos`); continue; }
        const vd = j.videoDetails || {};
        const info = resumirYoutube(todos, vd);
        info.cliente = c;
        log(`YouTube via ${c.nome}: ${info.videos.length} qualidades de vídeo, áudio ${info.audio ? "ok" : "não"}`);
        return info;
      } catch (e) {
        if (!ehIdade(ultimoErro)) ultimoErro = e.message;
        log(`cliente ${c.nome} falhou:`, e.message);
      }
    }
    // cliente de TV, com o login (se houver): resolve restrição de idade e serve de reserva para os outros casos
    // login só pelo cookies.txt carregado pelo usuário
    const c = await ctx.cookies().catch(() => ({}));
    const fontes = [["cookies.txt", c.arquivo || []]].filter(([, l]) => l.length);
    if (precisaLogin && !fontes.length) {
      throw new Error("Vídeo com restrição de idade. Carregue o cookies.txt de uma conta secundária 18+ em ⚙ Login do YouTube e tente de novo.");
    }
    if (!fontes.length) fontes.push(["sem login", []]);
    let erroTv = null;
    for (const [nome, lista] of fontes) {
      try {
        log(`tentando com: ${nome}`);
        return await youtubeTv(id, lista, ctx);
      } catch (e) {
        log(`cliente TV (${nome}) falhou:`, e.message);
        erroTv = e;
      }
    }
    if (precisaLogin && erroTv) throw new Error(erroTv.message.startsWith("TV:") ? traduzirErroYt(erroTv.message.slice(3)) : erroTv.message);
    throw new Error(traduzirErroYt(ultimoErro));
  }

  // ---- login (cookies) -------------------------------------------------------
  async function sha1(texto) {
    const h = await crypto.subtle.digest("SHA-1", new TextEncoder().encode(texto));
    return [...new Uint8Array(h)].map(b => b.toString(16).padStart(2, "0")).join("");
  }

  /** Cabeçalho Authorization que o YouTube exige junto com os cookies (mesmo formato do yt-dlp). */
  async function autorizacao(cookies, sessaoUsuario) {
    const valor = n => cookies.find(c => c.name === n && /youtube\.com$/.test(c.domain.replace(/^\./, "")))?.value;
    const ts = Math.floor(Date.now() / 1000);
    const partes = [];
    for (const [nome, esquema, reserva] of [["SAPISID", "SAPISIDHASH", "__Secure-3PAPISID"], ["__Secure-1PAPISID", "SAPISID1PHASH"], ["__Secure-3PAPISID", "SAPISID3PHASH"]]) {
      const v = valor(nome) || (reserva && valor(reserva));
      if (!v) continue;
      const base = [ts, v, ORIGEM].join(" ");
      const hash = await sha1(sessaoUsuario ? `${sessaoUsuario} ${base}` : base);
      partes.push(`${esquema} ${ts}_${hash}${sessaoUsuario ? "_u" : ""}`);
    }
    return partes.join(" ") || null;
  }

  /** Abre a página do vídeo com o login para pegar visitorData, ID da sessão e a versão do player (ytcfg). */
  function lerYtcfg(html) {
    const cfg = {};
    for (const m of html.matchAll(/ytcfg\.set\s*\(\s*({.+?})\s*\)\s*;/g)) {
      try { Object.assign(cfg, JSON.parse(m[1])); } catch (_) {}
    }
    return cfg;
  }

  /** Configuração da página de TV (youtube.com/tv), como o yt-dlp: versão atual e contexto que o YouTube espera. */
  async function configTv(cookieStr, ctx) {
    await ctx.rede({ ua: TVS[0].ua, cookie: cookieStr || null, origin: null });
    const cfg = lerYtcfg(await (await fetch("https://www.youtube.com/tv")).text());
    const contexto = cfg.INNERTUBE_CONTEXT || null;
    log(`config da TV: versão ${contexto?.client?.clientVersion || cfg.INNERTUBE_CLIENT_VERSION || "?"}, logado=${cfg.LOGGED_IN === true}`);
    return { cfg, contexto };
  }

  async function sessaoYoutube(id, cookieStr, ctx) {
    await ctx.rede({ ua: navigator.userAgent, cookie: cookieStr || null, origin: null });
    const html = await (await fetch(`https://www.youtube.com/watch?v=${id}&bpctr=9999999999&has_verified=1`)).text();
    const cfg = lerYtcfg(html);
    const [a, b] = String(cfg.DATASYNC_ID || "").split("||");
    const meta = n => (html.match(new RegExp(`<meta (?:name|property)="${n}" content="([^"]*)"`)) || [])[1];
    const desescapar = t => t && new DOMParser().parseFromString(t, "text/html").documentElement.textContent;
    const sessao = {
      titulo: desescapar(meta("title") || meta("og:title")) || null,
      autor: desescapar((html.match(/<link itemprop="name" content="([^"]*)"/) || [])[1]) || null,
      visitorData: cfg.VISITOR_DATA || cfg.INNERTUBE_CONTEXT?.client?.visitorData || null,
      // DATASYNC_ID: "delegado||usuario" (canal secundário) ou "usuario||" (canal principal)
      usuario: b ? b : (a || null),
      delegado: b ? a : null,
      indice: cfg.SESSION_INDEX != null ? String(cfg.SESSION_INDEX) : null,
      logado: cfg.LOGGED_IN === true,
      playerId: (String(cfg.PLAYER_JS_URL || cfg.WEB_PLAYER_CONTEXT_CONFIGS?.WEB_PLAYER_CONTEXT_CONFIG_ID_KEVLAR_WATCH?.jsUrl || "")
        .match(/\/s\/player\/([0-9a-zA-Z_-]{8,})\//) || [])[1] || null,
    };
    log(`sessão: logado=${sessao.logado}, visitorData=${sessao.visitorData ? "ok" : "não"}, usuário=${sessao.usuario ? "ok" : "não"}, player=${sessao.playerId}`);
    return sessao;
  }

  // ---- player do YouTube (para desembaralhar) ---------------------------------
  let cachePlayer = null;
  async function obterPlayer(pidDaPagina) {
    let pid = pidDaPagina;
    if (!pid) {
      const api = await (await fetch("https://www.youtube.com/iframe_api")).text();
      // no iframe_api as barras vêm escapadas: https:\/\/www.youtube.com\/s\/player\/XXXXXXXX\/...
      pid = (api.replace(/\\\//g, "/").match(/\/s\/player\/([0-9a-zA-Z_-]{8,})\//) || [])[1];
    }
    if (!pid) throw new Error("não achei a versão do player do YouTube");
    if (cachePlayer?.pid === pid) return cachePlayer;
    const codigo = await (await fetch(`https://www.youtube.com/s/player/${pid}/${PLAYER_TV}`, { limite: 60_000 })).text();
    const sts = Number((codigo.match(/(?:signatureTimestamp|sts)\s*:\s*(\d{5,8})/) || [])[1]) || undefined;
    log(`player ${pid} (sts ${sts}, ${Math.round(codigo.length / 1024)} KB)`);
    return (cachePlayer = { pid, codigo, sts, preprocessado: null });
  }

  async function desembaralhar(jogador, ns, sigs, ctx) {
    const requests = [];
    if (ns.length) requests.push({ type: "n", challenges: ns });
    if (sigs.length) requests.push({ type: "sig", challenges: sigs });
    if (!requests.length) return { n: {}, sig: {} };
    // sempre o player completo: o modo "pré-processado" travava o desembaralhador na 2ª leitura
    const entrada = { type: "player", player: jogador.codigo, requests };
    const t0 = Date.now();
    const r = await ctx.desafios(entrada);
    const out = { n: {}, sig: {} };
    r.responses.forEach((resp, i) => {
      const tipo = requests[i].type;
      if (resp.type === "result") out[tipo] = resp.data;
      else log(`não consegui resolver "${tipo}":`, resp.error);
    });
    log(`desafios resolvidos em ${Date.now() - t0} ms (n: ${Object.keys(out.n).length}/${ns.length}, sig: ${Object.keys(out.sig).length}/${sigs.length})`);
    return out;
  }

  async function youtubeTv(id, cookies, ctx) {
    // um valor por nome (cookies repetidos fazem o Google responder "CookieMismatch")
    const porNome = new Map();
    for (const c of cookies.filter(c => /(^|\.)youtube\.com$/.test(c.domain.replace(/^\./, "")))) {
      const atual = porNome.get(c.name);
      if (!atual || c.domain.replace(/^\./, "") === "youtube.com") porNome.set(c.name, c);
    }
    const deYoutube = [...porNome.values()];
    const cookieStr = deYoutube.map(c => `${c.name}=${c.value}`).join("; ");
    etapa("Entrando com a sua conta…");
    const sessao = await sessaoYoutube(id, cookieStr, ctx).catch(e => { log("não consegui abrir a página do vídeo:", e.message); return {}; });
    const tv = await configTv(cookieStr, ctx).catch(e => { log("não consegui abrir a página de TV:", e.message); return {}; });
    etapa("Baixando o player do YouTube…");
    const jogador = await obterPlayer(sessao.playerId);
    // 1º: contexto completo da página de TV (o que o yt-dlp usa); depois as versões fixas
    const tentativas = [...TVS];
    if (tv.contexto?.client?.clientVersion) {
      tentativas.push({ ...TVS[2], versao: tv.contexto.client.clientVersion, contexto: tv.contexto,
        visitor: tv.cfg.VISITOR_DATA || tv.contexto.client.visitorData });
    }
    etapa("Pedindo o vídeo ao YouTube…");
    let j = null, TV = null, jTV = null, ultimo = "indisponível", auth = null;
    for (const cliente of tentativas) {
      TV = cliente;
      const visitor = cliente.visitor || sessao.visitorData;
      auth = deYoutube.length ? await autorizacao(deYoutube, sessao.usuario) : null;
      await ctx.rede({ ua: TV.ua, cookie: cookieStr || null, origin: ORIGEM });
      const r = await fetch("https://www.youtube.com/youtubei/v1/player?prettyPrint=false", {
        method: "POST",
        headers: {
          "Content-Type": "application/json", "X-YouTube-Client-Name": String(TV.id), "X-YouTube-Client-Version": TV.versao,
          ...(visitor ? { "X-Goog-Visitor-Id": visitor } : {}),
          ...(auth ? { Authorization: auth, "X-Origin": ORIGEM } : {}),
          ...(sessao.delegado ? { "X-Goog-PageId": sessao.delegado } : {}),
          ...(auth && (sessao.delegado || sessao.indice != null) ? { "X-Goog-AuthUser": sessao.indice ?? "0" } : {}),
          ...(sessao.logado ? { "X-Youtube-Bootstrap-Logged-In": "true" } : {}),
        },
        body: JSON.stringify({
          context: TV.contexto
            ? { ...TV.contexto, client: { ...TV.contexto.client, hl: "pt", gl: "BR", ...(visitor ? { visitorData: visitor } : {}) } }
            : { client: { clientName: TV.nome, clientVersion: TV.versao, hl: "pt", gl: "BR", ...TV.extra, ...(visitor ? { visitorData: visitor } : {}) } },
          videoId: id, contentCheckOk: true, racyCheckOk: true,
          playbackContext: { contentPlaybackContext: { signatureTimestamp: jogador.sts, html5Preference: "HTML5_PREF_WANTS" } },
        }),
      });
      if (!r.ok) { ultimo = `HTTP ${r.status}`; log(`TV ${TV.versao}: ${ultimo}`); continue; }
      const resp = await r.json();
      if (resp.playabilityStatus?.status === "OK") {
        // conta só formatos com link (ou link embaralhado); no modo SABR as qualidades altas vêm sem nenhum
        const sdr = resp.streamingData || {};
        const uteis = [...(sdr.formats || []), ...(sdr.adaptiveFormats || [])].filter(f => f.url || f.signatureCipher).length;
        log(`TV ${TV.versao}${TV.extra ? " (Samsung)" : ""}: ${uteis} formatos com link`);
        if (!j || uteis > j._uteis) { j = resp; j._uteis = uteis; jTV = TV; }
        if (uteis > 2) break;
        continue;
      }
      ultimo = resp.playabilityStatus?.reason || resp.playabilityStatus?.status || "indisponível";
      log(`TV ${TV.versao}: ${ultimo}`);
    }
    if (j) TV = jTV;
    if (!j) {
      if (auth && ehIdade(ultimo)) throw new Error("O YouTube recusou o login. Exporte um cookies.txt novo (de uma conta 18+) e carregue de novo.");
      throw new Error("TV:" + ultimo);
    }
    const sd = j.streamingData || {};
    const sigs = new Set(), ns = new Set();
    const prep = [...(sd.formats || []), ...(sd.adaptiveFormats || [])].map(f => {
      let url = f.url, s = null, sp = "signature";
      if (!url && f.signatureCipher) { const q = new URLSearchParams(f.signatureCipher); url = q.get("url"); s = q.get("s"); sp = q.get("sp") || "signature"; }
      if (!url) return null;
      const n = new URL(url).searchParams.get("n");
      if (s) sigs.add(s);
      if (n) ns.add(n);
      return { f, url, s, sp, n };
    }).filter(Boolean);
    log(`TV ${TV.versao}: ${prep.length} formatos (${prep.filter(p => p.s).length} com assinatura, ${ns.size} códigos n)`);
    etapa("Desembaralhando os links…");
    const sol = await desembaralhar(jogador, [...ns], [...sigs], ctx);
    const finais = prep.map(p => {
      const u = new URL(p.url);
      if (p.s) { const d = sol.sig[p.s]; if (!d) return null; u.searchParams.set(p.sp, d); }
      if (p.n && sol.n[p.n]) u.searchParams.set("n", sol.n[p.n]);
      return { ...p.f, url: u.toString() };
    }).filter(Boolean);
    if (finais.length < prep.length) log(`${prep.length - finais.length} formatos descartados (assinatura não resolvida)`);
    if (!finais.length) throw new Error("Não consegui desembaralhar os links desse vídeo (o YouTube pode ter mudado o player).");
    // o app de TV às vezes não manda título/autor: completa com os da página do vídeo
    const vd = { ...(j.videoDetails || {}) };
    if (!vd.title && sessao.titulo) vd.title = sessao.titulo;
    if (!vd.author && sessao.autor) vd.author = sessao.autor;
    if (!vd.videoId) vd.videoId = id;
    const info = resumirYoutube(finais, vd);
    info.cliente = TV;
    info.login = !!auth;
    log(`YouTube via TV${auth ? " com login" : ""}: ${info.videos.length} qualidades`);
    return info;
  }

  function traduzirErroYt(m) {
    // o YouTube responde no idioma pedido (hl=pt), então reconhece português e inglês
    if (/confirm your age|age-restricted|inappropriate|impr[óo]pri|confirme (sua|a sua) idade|restri[çc][ãa]o de idade/i.test(m))
      return "Vídeo com restrição de idade. O YouTube só entrega esses vídeos para contas logadas, e a extensão não consegue baixá-los. Use o app do celular ou o Baixador do PC com o cookies.txt.";
    if (/members|membros|assinantes/i.test(m)) return "Vídeo exclusivo para membros do canal.";
    if (/not a bot|rob[ôo]/i.test(m)) return "O YouTube pediu verificação de robô. Tente de novo mais tarde.";
    if (/private|privado/i.test(m)) return "Esse vídeo é privado.";
    if (/live|ao vivo|premiere|estreia/i.test(m)) return "Transmissões ao vivo e estreias só podem ser baixadas depois que terminam.";
    if (/unavailable|indispon[íi]vel|removido|removed/i.test(m)) return "Vídeo indisponível ou removido.";
    return "Não consegui ler esse vídeo do YouTube (" + m + ").";
  }

  const tam = f => Number(f.contentLength) || (f.bitrate && f.approxDurationMs ? Math.round(f.bitrate / 8 * f.approxDurationMs / 1000) : 0);
  const ext = f => (f.mimeType || "").includes("webm") ? "webm" : "mp4";

  function resumirYoutube(formatos, vd) {
    const audios = formatos.filter(f => f.mimeType?.startsWith("audio/"));
    // áudio m4a (AAC) primeiro: entra em MP4 e toca em qualquer lugar
    const audio = audios.filter(f => f.mimeType.includes("mp4")).sort((a, b) => b.bitrate - a.bitrate)[0]
      || audios.sort((a, b) => b.bitrate - a.bitrate)[0] || null;
    const soVideo = formatos.filter(f => f.mimeType?.startsWith("video/") && !f.audioQuality && f.height);
    const muxados = formatos.filter(f => f.mimeType?.startsWith("video/") && f.audioQuality && f.height);

    const porAltura = new Map();
    for (const f of soVideo) {
      const atual = porAltura.get(f.height);
      // prefere MP4 (H.264) e, entre iguais, maior taxa
      const melhor = !atual || (ext(f) === "mp4" && ext(atual) !== "mp4") ||
        (ext(f) === ext(atual) && f.bitrate > atual.bitrate);
      if (melhor) porAltura.set(f.height, f);
    }
    const videos = [...porAltura.values()].sort((a, b) => b.height - a.height).map(f => ({
      altura: f.height, fps: f.fps || 30, video: f, audio,
      bytes: tam(f) + (audio ? tam(audio) : 0),
      juntar: true,
    }));
    // formatos que já vêm com som (geralmente 360p): baixam sem precisar juntar
    for (const m of muxados) {
      if (!videos.some(v => v.altura === m.height)) videos.push({ altura: m.height, fps: m.fps || 30, video: m, audio: null, bytes: tam(m), juntar: false });
    }
    videos.sort((a, b) => b.altura - a.altura);
    const thumb = (vd.thumbnail?.thumbnails || []).slice(-1)[0]?.url || `https://i.ytimg.com/vi/${vd.videoId}/hqdefault.jpg`;
    return {
      site: "YouTube", tipo: "video", titulo: vd.title || "Vídeo do YouTube", autor: vd.author || "",
      duracao: Number(vd.lengthSeconds) || 0, thumb, videos, audio,
      audioBytes: audio ? tam(audio) : 0,
    };
  }

  // --------------------------------------------------------------------- X --
  /** Mesmo token que o site do X usa: ((id / 1e15) * π).toString(36) sem zeros e ponto. */
  const tokenX = id => ((Number(id) / 1e15) * Math.PI).toString(36).replace(/(0+|\.)/g, "");

  const fotoOriginal = u => {
    const mm = (u || "").match(/^(https:\/\/pbs\.twimg\.com\/media\/[^.?]+)\.(\w+)/);
    return mm ? { url: `${mm[1]}?format=${mm[2]}&name=orig`, thumb: `${mm[1]}?format=${mm[2]}&name=small`, ext: mm[2] }
              : { url: u, thumb: u, ext: "jpg" };
  };
  const melhorMp4 = vs => (vs || []).filter(v => /mp4/.test(v.content_type || v.container || v.type || ""))
    .sort((a, b) => (b.bitrate || 0) - (a.bitrate || 0))[0];

  /** X: API pública do fxtwitter (o endpoint "syndication" do próprio X passou a responder 403). */
  async function xFx(id) {
    const r = await fetch(`https://api.fxtwitter.com/status/${id}`);
    const j = await r.json().catch(() => null);
    if (!r.ok || !j?.tweet) {
      if (r.status === 404 || j?.code === 404) throw new Error("Post não encontrado (apagado, privado ou de conta protegida).");
      throw new Error(`fxtwitter respondeu HTTP ${r.status}`);
    }
    const t = j.tweet;
    const autor = t.author?.screen_name ? "@" + t.author.screen_name : "";
    const titulo = [autor, (t.text || "").replace(/\s*https:\/\/t\.co\/\S+/g, "").trim().slice(0, 80)].filter(Boolean).join(" - ") || `post ${id}`;
    const midias = [];
    for (const m of t.media?.all || []) {
      if (m.type === "photo") midias.push({ tipo: "imagem", ...fotoOriginal(m.url) });
      else if (m.type === "video" || m.type === "gif") {
        const v = melhorMp4(m.variants || m.formats);
        const url = v?.url || m.url;
        if (url) midias.push({ tipo: m.type === "gif" ? "gif" : "video", url, thumb: m.thumbnail_url, ext: "mp4",
                               qualidade: m.width && m.height ? `${m.width}x${m.height}` : ((url.match(/\/(\d+x\d+)\//) || [])[1] || "") });
      }
    }
    return { titulo, autor, midias };
  }

  /** X: API pública do vxtwitter (funciona também em posts marcados como sensíveis, que o fxtwitter recusa). */
  async function xVx(id) {
    const r = await fetch(`https://api.vxtwitter.com/i/status/${id}`);
    const j = await r.json().catch(() => null);
    if (!r.ok || !j?.tweetID) throw new Error(`vxtwitter respondeu HTTP ${r.status}`);
    const autor = j.user_screen_name ? "@" + j.user_screen_name : "";
    const titulo = [autor, (j.text || "").replace(/\s*https:\/\/t\.co\/\S+/g, "").trim().slice(0, 80)].filter(Boolean).join(" - ") || `post ${id}`;
    const midias = [];
    for (const m of j.media_extended || []) {
      if (m.type === "image") midias.push({ tipo: "imagem", ...fotoOriginal(m.url) });
      else if ((m.type === "video" || m.type === "gif") && m.url) {
        midias.push({ tipo: m.type === "gif" ? "gif" : "video", url: m.url, thumb: m.thumbnail_url, ext: "mp4",
                      qualidade: m.size?.width && m.size?.height ? `${m.size.width}x${m.size.height}` : "" });
      }
    }
    return { titulo, autor, midias };
  }

  /** Reserva: endpoint do próprio X (às vezes volta a funcionar). */
  async function xSyndication(id) {
    const r = await fetch(`https://cdn.syndication.twimg.com/tweet-result?id=${id}&lang=pt&token=${tokenX(id)}`);
    if (!r.ok) throw new Error(`X respondeu HTTP ${r.status}`);
    const j = await r.json();
    if (j.__typename === "TweetTombstone") throw new Error("Esse post não está disponível sem login.");
    const autor = j.user?.screen_name ? "@" + j.user.screen_name : "";
    const titulo = [autor, (j.text || "").replace(/\s*https:\/\/t\.co\/\S+/g, "").trim().slice(0, 80)].filter(Boolean).join(" - ") || `post ${id}`;
    const midias = [];
    for (const md of j.mediaDetails || []) {
      if (md.type === "photo") midias.push({ tipo: "imagem", ...fotoOriginal(md.media_url_https) });
      else if (md.type === "video" || md.type === "animated_gif") {
        const v = melhorMp4(md.video_info?.variants);
        if (v) midias.push({ tipo: md.type === "animated_gif" ? "gif" : "video", url: v.url, thumb: md.media_url_https, ext: "mp4",
                             qualidade: (v.url.match(/\/(\d+x\d+)\//) || [])[1] || "" });
      }
    }
    return { titulo, autor, midias };
  }

  async function x(url) {
    const id = url.match(RE_TWEET)[2];
    let res = null, erro = null;
    for (const [nome, fn] of [["fxtwitter", xFx], ["vxtwitter", xVx], ["syndication", xSyndication]]) {
      try { res = await fn(id); if (res.midias.length) break; }
      catch (e) { erro = e; log(`X via ${nome} falhou:`, e.message); }
    }
    if (!res) throw erro || new Error("Não consegui ler esse post do X.");
    if (!res.midias.length) throw new Error("Esse post não tem vídeo nem imagem.");
    log(`X: ${res.midias.length} mídia(s)`);
    return { site: "X", tipo: "midias", titulo: res.titulo, autor: res.autor, thumb: res.midias[0].thumb, midias: res.midias };
  }

  // ------------------------------------------------------------- Pinterest --
  async function resolverCurto(url) {
    if (!/\/\/pin\.it\//i.test(url)) return url;
    const r = await fetch(url, { redirect: "follow" });
    return r.url || url;
  }

  // ------------------------------------------------------------------ HLS --
  /** Arquivos de uma playlist HLS, na ordem (sem repetir: no formato CMAF todos os pedaços são um arquivo só). */
  async function arquivosDaPlaylist(url) {
    const txt = await (await fetch(url)).text();
    const urls = [];
    for (const l of txt.split("\n")) {
      const mapa = l.match(/^#EXT-X-MAP:.*URI="([^"]+)"/);
      const u = mapa ? mapa[1] : (l.trim() && !l.startsWith("#") ? l.trim() : null);
      if (!u) continue;
      const abs = new URL(u, url).href;
      if (!urls.includes(abs)) urls.push(abs);
    }
    if (/#EXT-X-KEY:METHOD=(?!NONE)/.test(txt)) throw new Error("esse vídeo é protegido (HLS criptografado)");
    return urls;
  }

  /** Escolhe a maior qualidade de uma playlist HLS e lista os arquivos de vídeo e de áudio. */
  async function resolverHls(master) {
    const txt = await (await fetch(master)).text();
    if (!/#EXT-X-STREAM-INF/.test(txt)) return { video: await arquivosDaPlaylist(master), audio: null, altura: 0 };
    const linhas = txt.split("\n");
    const variantes = [];
    linhas.forEach((l, i) => {
      if (!l.startsWith("#EXT-X-STREAM-INF")) return;
      const uri = linhas.slice(i + 1).find(x => x.trim() && !x.startsWith("#"));
      const res = l.match(/RESOLUTION=(\d+)x(\d+)/);
      variantes.push({ uri: new URL(uri.trim(), master).href, bw: Number((l.match(/BANDWIDTH=(\d+)/) || [])[1]) || 0,
                       altura: res ? Math.max(+res[1], +res[2]) : 0, largura: res ? Math.min(+res[1], +res[2]) : 0,
                       grupo: (l.match(/AUDIO="([^"]+)"/) || [])[1] });
    });
    const v = variantes.sort((a, b) => b.bw - a.bw)[0];
    const audioLinha = v.grupo && linhas.find(l => l.startsWith("#EXT-X-MEDIA:") && /TYPE=AUDIO/.test(l) && l.includes(`GROUP-ID="${v.grupo}"`) && /URI="/.test(l));
    const audioUri = audioLinha && new URL(audioLinha.match(/URI="([^"]+)"/)[1], master).href;
    return { video: await arquivosDaPlaylist(v.uri), audio: audioUri ? await arquivosDaPlaylist(audioUri) : null, altura: v.largura || v.altura };
  }

  /** Pinterest: mesma API que o site e o yt-dlp usam (PinResource). */
  async function pinterestApi(id) {
    const data = encodeURIComponent(JSON.stringify({ options: { field_set_key: "unauth_react_main_pin", id } }));
    const r = await fetch(`https://www.pinterest.com/resource/PinResource/get/?data=${data}`,
      { headers: { "X-Pinterest-PWS-Handler": "www/[username].js", Accept: "application/json" } });
    if (!r.ok) throw new Error(`Pinterest respondeu HTTP ${r.status}`);
    const d = (await r.json())?.resource_response?.data;
    if (!d) throw new Error("Pinterest não mandou os dados do pin");
    const titulo = (d.title || d.grid_title || d.seo_title || d.closeup_unified_title || "").trim() || `pin ${id}`;
    const autor = d.closeup_attribution?.full_name || d.pinner?.full_name || d.pinner?.username || "";
    const midias = [];
    const thumbDe = imgs => imgs?.["236x"]?.url || imgs?.["474x"]?.url || imgs?.["736x"]?.url;
    const addVideo = (lista, thumb) => {
      const todos = Object.entries(lista || {}).map(([k, v]) => ({ k, ...v })).filter(v => v.url);
      const v = todos.filter(v => /\.mp4(\?|$)/.test(v.url)).sort((a, b) => (b.height || 0) - (a.height || 0))[0];
      if (v) { midias.push({ tipo: "video", url: v.url, thumb, ext: "mp4", qualidade: v.height ? `${v.height}p` : "" }); return true; }
      // só HLS (playlist .m3u8): a extensão baixa os pedaços e junta num MP4
      const h = todos.filter(v => /\.m3u8(\?|$)/.test(v.url)).sort((a, b) => (b.height || 0) - (a.height || 0))[0];
      if (h) { midias.push({ tipo: "video", hls: h.url, url: h.url, thumb, ext: "mp4", qualidade: "" }); return true; }
      return false;
    };
    const addImagem = imgs => {
      const orig = imgs?.orig?.url || imgs?.originals?.url;
      const reserva = imgs?.["736x"]?.url || imgs?.["750x"]?.url;
      const u = orig || reserva;
      if (u) midias.push({ tipo: "imagem", url: u, reserva: orig ? reserva : undefined, thumb: thumbDe(imgs) || u, ext: (u.match(/\.(\w+)(\?|$)/) || [0, "jpg"])[1] });
    };
    const capa = thumbDe(d.images);
    if (d.videos?.video_list) addVideo(d.videos.video_list, capa);
    // pins "story" (várias páginas): vídeo ou imagem em cada bloco
    for (const p of d.story_pin_data?.pages || []) {
      for (const b of p.blocks || []) {
        if (b.video?.video_list) addVideo(b.video.video_list, b.video?.cover_image_url || capa);
        else if (b.image?.images && !d.images?.orig) addImagem(b.image.images);
      }
    }
    // carrossel
    for (const sl of d.carousel_data?.carousel_slots || []) addImagem(sl.images);
    // a capa de um vídeo só entra se não houver vídeo nenhum
    if (!midias.length) addImagem(d.images);
    for (const m of midias.filter(m => m.hls)) {
      try { m.qualidade = `${(await resolverHls(m.hls)).altura || ""}p`.replace(/^p$/, ""); } catch (_) {}
    }
    return { titulo, autor, midias };
  }

  async function pinterest(url) {
    url = await resolverCurto(url);
    const m = url.match(RE_PIN);
    if (!m) throw new Error("Link do Pinterest não reconhecido.");
    try {
      const res = await pinterestApi(m[1]);
      if (res.midias.length) {
        log(`Pinterest: ${res.midias.map(x => x.tipo).join(", ")}`);
        return { site: "Pinterest", tipo: "midias", titulo: res.titulo, autor: res.autor, thumb: res.midias[0].thumb, midias: res.midias };
      }
    } catch (e) { log("Pinterest (API) falhou, tentando pela página:", e.message); }
    const pagina = await (await fetch(`https://www.pinterest.com/pin/${m[1]}/`)).text();
    const meta = p => (pagina.match(new RegExp(`<meta[^>]+property="${p}"[^>]*content="([^"]*)"`)) ||
                       pagina.match(new RegExp(`<meta[^>]+content="([^"]*)"[^>]+property="${p}"`)) || [])[1];
    const dec = s => { const t = document.createElement("textarea"); t.innerHTML = s || ""; return t.value; };
    const titulo = dec(meta("og:title")) || "pin";
    const midias = [];
    // vídeo: o JSON da página traz versões MP4 (V_720P etc.); fica com a maior
    const mp4s = [...pagina.matchAll(/https:\\?\/\\?\/v1\.pinimg\.com\\?\/videos\\?\/[^"]+?\.mp4/g)].map(x => x[0].replace(/\\\//g, "/"));
    if (mp4s.length) {
      const nota = u => Number((u.match(/\/(\d+)p\//) || [0, 0])[1]);
      const melhor = mp4s.sort((a, b) => nota(b) - nota(a))[0];
      midias.push({ tipo: "video", url: melhor, thumb: meta("og:image"), ext: "mp4", qualidade: nota(melhor) ? nota(melhor) + "p" : "" });
    }
    const og = meta("og:image");
    if (og && !mp4s.length) {
      const orig = og.replace(/\/\d+x(\d+)?\//, "/originals/");
      midias.push({ tipo: "imagem", url: orig, reserva: og, thumb: og.replace(/\/originals\//, "/236x/"), ext: (orig.match(/\.(\w+)(\?|$)/) || [0, "jpg"])[1] });
    }
    if (!midias.length) throw new Error("Não encontrei vídeo nem imagem nesse pin.");
    log(`Pinterest: ${midias.map(x => x.tipo).join(", ")}`);
    return { site: "Pinterest", tipo: "midias", titulo, autor: "", thumb: midias[0].thumb, midias };
  }

  async function analisar(url, ctx) {
    etapa = ctx?.etapa || (() => {});
    const s = site(url);
    if (s === "YouTube") return youtube(url, ctx);
    if (s === "X") return x(url);
    if (s === "Pinterest") return pinterest(url);
    throw new Error("Site não suportado. Funciona com YouTube, X e Pinterest.");
  }

  return { site, analisar, nomeArquivo, tokenX, resumirYoutube, autorizacao, resolverHls };
})();
