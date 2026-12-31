// Gerador de .zip mínimo (sem compressão: imagens e vídeos já são comprimidos).
// Zip.criar([{ nome, dados: Uint8Array, data?: Date }]) -> Uint8Array
const Zip = (() => {
  const TABELA = new Uint32Array(256).map((_, n) => {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xEDB88320 ^ (c >>> 1) : c >>> 1;
    return c >>> 0;
  });
  function crc32(b) {
    let c = 0xFFFFFFFF;
    for (let i = 0; i < b.length; i++) c = TABELA[(c ^ b[i]) & 0xFF] ^ (c >>> 8);
    return (c ^ 0xFFFFFFFF) >>> 0;
  }
  function dataDos(d) {
    const hora = (d.getHours() << 11) | (d.getMinutes() << 5) | (d.getSeconds() >> 1);
    const dia = ((Math.max(d.getFullYear(), 1980) - 1980) << 9) | ((d.getMonth() + 1) << 5) | d.getDate();
    return [hora, dia];
  }
  function criar(arquivos) {
    const enc = new TextEncoder();
    const locais = [], centrais = [];
    let pos = 0;
    const usados = new Set();
    for (const a of arquivos) {
      // nomes repetidos ganham " (2)", " (3)"…
      let nome = a.nome, n = 2;
      while (usados.has(nome)) nome = a.nome.replace(/(\.[^.]*)?$/, m => ` (${n++})${m}`);
      usados.add(nome);
      const nb = enc.encode(nome), dados = a.dados, crc = crc32(dados);
      const [hora, dia] = dataDos(a.data || new Date());
      const loc = new DataView(new ArrayBuffer(30));
      loc.setUint32(0, 0x04034b50, true); loc.setUint16(4, 20, true); loc.setUint16(6, 0x0800, true); // UTF-8
      loc.setUint16(8, 0, true); loc.setUint16(10, hora, true); loc.setUint16(12, dia, true);
      loc.setUint32(14, crc, true); loc.setUint32(18, dados.length, true); loc.setUint32(22, dados.length, true);
      loc.setUint16(26, nb.length, true); loc.setUint16(28, 0, true);
      locais.push(new Uint8Array(loc.buffer), nb, dados);
      const cen = new DataView(new ArrayBuffer(46));
      cen.setUint32(0, 0x02014b50, true); cen.setUint16(4, 20, true); cen.setUint16(6, 20, true); cen.setUint16(8, 0x0800, true);
      cen.setUint16(10, 0, true); cen.setUint16(12, hora, true); cen.setUint16(14, dia, true);
      cen.setUint32(16, crc, true); cen.setUint32(20, dados.length, true); cen.setUint32(24, dados.length, true);
      cen.setUint16(28, nb.length, true); cen.setUint32(42, pos, true);
      centrais.push(new Uint8Array(cen.buffer), nb);
      pos += 30 + nb.length + dados.length;
    }
    const tamCentral = centrais.reduce((s, b) => s + b.length, 0);
    const fim = new DataView(new ArrayBuffer(22));
    fim.setUint32(0, 0x06054b50, true); fim.setUint16(8, arquivos.length, true); fim.setUint16(10, arquivos.length, true);
    fim.setUint32(12, tamCentral, true); fim.setUint32(16, pos, true);
    const partes = [...locais, ...centrais, new Uint8Array(fim.buffer)];
    const tudo = new Uint8Array(partes.reduce((s, b) => s + b.length, 0));
    let p = 0; for (const b of partes) { tudo.set(b, p); p += b.length; }
    return tudo;
  }
  return { criar, crc32 };
})();
if (typeof module !== "undefined") module.exports = Zip;
