// o core do yt-dlp-ejs pede as bibliotecas com require(); aqui elas vêm do lib.min.js
function require(nome) {
  const r = (lib?.lib ?? lib)[nome];
  if (!r) throw `Biblioteca ausente: ${nome}`;
  return r;
}
if (typeof structuredClone !== "function") { window.structuredClone = x => JSON.parse(JSON.stringify(x)); }
