// Validação de cookies.txt (mesma lógica do app e do Baixador do PC).
const Cookies = (() => {
  const LOGIN = new Set(["SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO", "SAPISID", "SSID", "HSID", "__Secure-1PAPISID", "__Secure-3PAPISID"]);

  function jsonParaLista(texto) {
    let arr;
    try { arr = JSON.parse(texto); } catch (e) { throw new Error("JSON inválido: " + e.message); }
    return (Array.isArray(arr) ? arr : []).filter(c => c && c.name && c.domain).map(c => ({
      domain: c.domain, name: String(c.name), value: String(c.value ?? ""),
      expira: Math.max(0, Math.floor(c.expirationDate || c.expires || 0)),
    }));
  }

  function analisar(bruto) {
    const texto = (bruto || "").replace(/^\uFEFF/, "").trim();
    if (!texto) throw new Error("O arquivo está vazio.");
    let lista;
    if (texto.startsWith("[")) lista = jsonParaLista(texto);
    else {
      lista = [];
      for (let ln of texto.split(/\r?\n/)) {
        if (!ln.trim() || (ln.startsWith("#") && !ln.startsWith("#HttpOnly_"))) continue;
        const c = ln.split("\t");
        if (c.length !== 7) throw new Error("Formato não reconhecido. Exporte no formato Netscape (cookies.txt).");
        lista.push({ domain: c[0].replace(/^#HttpOnly_/, ""), name: c[5], value: c[6], expira: Number(c[4]) || 0 });
      }
    }
    if (!lista.length) throw new Error("Nenhum cookie encontrado no arquivo.");
    const yt = lista.filter(c => /youtube\.com$/.test(c.domain.replace(/^\./, "")));
    if (!yt.length) throw new Error("Não há cookies do youtube.com. Exporte estando na página do YouTube.");
    const login = yt.filter(c => LOGIN.has(c.name));
    if (!login.length) throw new Error("Os cookies não têm login. Entre na sua conta no YouTube e exporte de novo.");
    const exps = login.map(c => c.expira).filter(x => x > 0);
    const expira = exps.length ? Math.min(...exps) : null;
    if (expira && expira * 1000 < Date.now()) throw new Error("Esses cookies já expiraram. Exporte de novo.");
    return { lista: yt.map(({ domain, name, value }) => ({ domain, name, value })), youtube: yt.length, expira };
  }

  return { analisar };
})();
