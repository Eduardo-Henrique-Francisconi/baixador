// Recebe {id, entrada} do documento offscreen, resolve os desafios "n" e "sig" e devolve o resultado.
window.addEventListener("message", (ev) => {
  const { id, entrada } = ev.data || {};
  if (!id) return;
  let resposta;
  try {
    resposta = { id, ok: true, resultado: jsc.default(entrada) };
  } catch (e) {
    resposta = { id, ok: false, erro: (e && e.message) || String(e) };
  }
  ev.source.postMessage(resposta, "*");
});
parent.postMessage({ pronto: true }, "*");
