"""
Baixador — interface web local para baixar vídeos com yt-dlp.

Instalação (uma vez):
    pip install -U "yt-dlp[default]"
    # Necessário para o YouTube: um runtime de JavaScript (Deno é o padrão)
    #   Windows: winget install DenoLand.Deno
    #   macOS:   brew install deno
    #   Linux:   curl -fsSL https://deno.land/install.sh | sh
    #   (Node.js também serve, se já estiver instalado)
    # Recomendado (alta qualidade e mp3):
    #   Windows: winget install ffmpeg
    #   macOS:   brew install ffmpeg
    #   Linux:   sudo apt install ffmpeg

Uso:
    python baixador_web.py            -> logs normais no console
    python baixador_web.py --verbose  -> inclui o debug completo do yt-dlp
    -> o navegador abre em http://127.0.0.1:8765
    -> os logs também ficam salvos em baixador.log (ao lado do script)

Cole vários links (um por linha), escolha as opções e clique em Baixar.
O servidor só aceita conexões do seu próprio computador.
Use apenas para vídeos que você tem direito de baixar.
"""

import json
import logging
import os
import platform
import re
import shutil
import subprocess
import sys
import threading
import time
import uuid
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

try:
    import yt_dlp
except ImportError:
    sys.exit("O yt-dlp não está instalado. Rode:  pip install -U yt-dlp")

HOST = "127.0.0.1"
PORTA_INICIAL = 8765
VERBOSE = "--verbose" in sys.argv or "-v" in sys.argv
TEM_FFMPEG = shutil.which("ffmpeg") is not None
PASTA_PADRAO = str(Path.home() / "Downloads" / "Baixador")

# runtimes de JavaScript que o yt-dlp usa para resolver os desafios do YouTube
JS_RUNTIMES = {nome: {"path": caminho} for nome in ("deno", "node", "bun")
               if (caminho := shutil.which(nome))}
try:
    import yt_dlp_ejs  # noqa: F401
    TEM_EJS = True
except ImportError:
    TEM_EJS = False

# ---------------------------------------------------------------- logs ------
ARQ_LOG = Path(__file__).with_name("baixador.log")
_fmt = logging.Formatter("%(asctime)s  %(levelname)-7s %(message)s", "%H:%M:%S")
log = logging.getLogger("baixador")
log.setLevel(logging.DEBUG)
_console = logging.StreamHandler(sys.stdout)
_console.setFormatter(_fmt)
_console.setLevel(logging.DEBUG if VERBOSE else logging.INFO)
log.addHandler(_console)
try:
    _arquivo = logging.FileHandler(ARQ_LOG, encoding="utf-8")
    _arquivo.setFormatter(logging.Formatter("%(asctime)s  %(levelname)-7s %(message)s"))
    _arquivo.setLevel(logging.DEBUG)
    log.addHandler(_arquivo)
except OSError:
    ARQ_LOG = None

COOKIES_SALVO = Path(__file__).with_name("cookies.txt")
COOKIES_LOGIN = {"SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO", "SAPISID", "SSID", "HSID"}
NAVEGADORES = ("firefox", "chrome", "brave", "edge", "opera", "vivaldi", "chromium")
DownloadCancelled = getattr(yt_dlp.utils, "DownloadCancelled", Exception)

# ---------------------------------------------------------------- estado ----
jobs = {}          # id -> dict
ordem = []         # ids na ordem em que foram adicionados
cond = threading.Condition()
config = {"paralelos": 2}
ATIVOS = ("iniciando", "baixando", "processando")


def atualizar(jid, **campos):
    with cond:
        if jid in jobs:
            jobs[jid].update(campos)


def publico(job):
    return {k: v for k, v in job.items() if k not in ("cancelar", "opcoes")} | {
        "modo": job["opcoes"]["modo"]
    }


# ------------------------------------------------------------- yt-dlp -------
class LoggerYtdlp:
    """Repassa tudo que o yt-dlp diz para o console/arquivo, com o id do job."""

    def __init__(self, jid):
        self.p = f"[{jid}]"
        self.ultimo_erro = None
        self.avisos = []

    def debug(self, msg):
        # o yt-dlp manda mensagens de "info" por aqui também, sem o prefixo [debug]
        if msg.startswith("[debug] "):
            log.debug("%s %s", self.p, msg)
        else:
            log.info("%s %s", self.p, msg)

    def info(self, msg):
        log.info("%s %s", self.p, msg)

    def warning(self, msg):
        self.avisos.append(msg)
        log.warning("%s %s", self.p, msg)

    def error(self, msg):
        self.ultimo_erro = msg
        log.error("%s %s", self.p, msg)


# ------------------------------------------------------ X e Pinterest ------
import math
import urllib.request
import html as _html

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/131.0 Safari/537.36")
RE_TWEET = re.compile(r"(?:twitter|x|fxtwitter|vxtwitter|fixupx)\.com/([^/?#]+)/status(?:es)?/(\d+)", re.I)
RE_PIN = re.compile(r"pinterest\.[a-z.]+/pin/(?:[^/?#]*--)?(\d+)", re.I)


def site_de(url):
    if RE_TWEET.search(url):
        return "X"
    if re.search(r"(pinterest\.[a-z.]+/pin/|pin\.it/)", url, re.I):
        return "Pinterest"
    return None


def _abrir(url, timeout=20):
    req = urllib.request.Request(url, headers={"User-Agent": UA, "Accept-Language": "pt-BR,pt;q=0.9,en;q=0.8"})
    return urllib.request.urlopen(req, timeout=timeout)


def normalizar(url):
    """Resolve links curtos pin.it e padroniza links do X/Pinterest antes do yt-dlp."""
    u = url.strip()
    if re.search(r"//pin\.it/", u, re.I):
        try:
            with _abrir(u) as r:
                u = r.geturl()
            log.debug("link curto do Pinterest resolvido: %s", u)
        except Exception as e:  # noqa: BLE001
            log.warning("não consegui abrir o link curto do Pinterest: %s", e)
    m = RE_PIN.search(u)
    if m:
        return f"https://www.pinterest.com/pin/{m.group(1)}/"
    m = RE_TWEET.search(u)
    if m:
        return f"https://x.com/{m.group(1)}/status/{m.group(2)}"
    return u


def sem_video(msg):
    m = (msg or "").lower()
    return any(t in m for t in ("no video", "no media found", "no formats", "unsupported url", "there's no video",
                                "requested format is not available", "unable to extract", "no video formats"))


def _js_base36(v):
    """Number.prototype.toString(36) do JavaScript (algoritmo do V8), para positivos."""
    dig = "0123456789abcdefghijklmnopqrstuvwxyz"
    inteiro = math.floor(v)
    frac = v - inteiro
    delta = max(0.5 * math.ulp(v), 5e-324)
    fd = []
    if frac >= delta:
        while True:
            frac *= 36
            delta *= 36
            d = int(frac)
            fd.append(dig[d])
            frac -= d
            if (frac > 0.5 or (frac == 0.5 and d & 1)) and frac + delta > 1:
                while True:
                    if not fd:
                        inteiro += 1
                        break
                    x = dig.index(fd.pop())
                    if x + 1 < 36:
                        fd.append(dig[x + 1])
                        break
                break
            if frac < delta:
                break
    ip = ""
    i = inteiro
    while i >= 1:
        ip = dig[int(i % 36)] + ip
        i = math.floor(i / 36)
    return (ip or "0") + ("." + "".join(fd) if fd else "")


def token_x(tweet_id):
    return re.sub(r"(0+|\.)", "", _js_base36(int(tweet_id) / 1e15 * math.pi))


def imagens_do_post(url):
    """Devolve (titulo, [urls], {url: reserva}) das imagens de um post do X ou pin do Pinterest."""
    if site_de(url) == "X":
        m = RE_TWEET.search(url)
        tid = m.group(2)
        api = f"https://cdn.syndication.twimg.com/tweet-result?id={tid}&lang=pt&token={token_x(tid)}"
        with _abrir(api) as r:
            dados = json.loads(r.read().decode("utf-8", "replace"))
        lista = []
        for md in dados.get("mediaDetails") or []:
            if md.get("type") == "photo" and md.get("media_url_https"):
                lista.append(md["media_url_https"])
        if not lista:
            lista = [p["url"] for p in dados.get("photos") or [] if p.get("url")]
        orig = []
        for u in lista:
            mm = re.match(r"^(https://pbs\.twimg\.com/media/[^.?]+)\.(\w+)", u)
            orig.append(f"{mm.group(1)}?format={mm.group(2)}&name=orig" if mm else u)
        autor = (dados.get("user") or {}).get("screen_name")
        texto = re.sub(r"\s*https://t\.co/\S+", "", dados.get("text") or "").strip()[:80]
        titulo = " - ".join(x for x in (f"@{autor}" if autor else None, texto) if x) or f"post {tid}"
        log.info("X: %d imagem(ns) no post %s", len(orig), tid)
        return titulo, list(dict.fromkeys(orig)), {}
    if site_de(url) == "Pinterest":
        with _abrir(url) as r:
            pagina = r.read().decode("utf-8", "replace")
        og = (re.search(r'<meta[^>]+property="og:image"[^>]+content="([^"]+)"', pagina)
              or re.search(r'<meta[^>]+content="([^"]+)"[^>]+property="og:image"', pagina))
        lista, reserva = [], {}
        if og:
            o = og.group(1)
            orig = re.sub(r"/\d+x(\d+)?/", "/originals/", o)
            lista.append(orig)
            if orig != o:
                reserva[orig] = o
        else:
            mm = re.search(r'"orig":\{[^}]*?"url":"(https:[^"]+)"', pagina)
            if mm:
                lista.append(mm.group(1).replace("\\/", "/"))
        t = re.search(r'<meta[^>]+property="og:title"[^>]+content="([^"]*)"', pagina)
        titulo = _html.unescape(t.group(1)) if t and t.group(1).strip() else "pin"
        log.info("Pinterest: %d imagem(ns) %s", len(lista), lista[0] if lista else "")
        return titulo, lista, reserva
    return None, [], {}


def baixar_imagens(titulo, urls, reserva, pasta, aviso=None):
    base = re.sub(r'[\\/:*?"<>|\n\r\t]', " ", titulo or "imagem").strip()[:80] or "imagem"
    pasta = Path(pasta).expanduser()
    pasta.mkdir(parents=True, exist_ok=True)
    salvos = []
    for i, u in enumerate(urls):
        if aviso:
            aviso(i, len(urls))
        try:
            r = _abrir(u, 60)
        except Exception:  # noqa: BLE001
            if u not in reserva:
                raise
            log.debug("versão original indisponível, usando %s", reserva[u])
            r = _abrir(reserva[u], 60)
        with r:
            tipo = r.headers.get("Content-Type", "")
            ext = "png" if "png" in tipo else "webp" if "webp" in tipo else "gif" if "gif" in tipo else "jpg"
            nome = f"{base} ({i + 1}).{ext}" if len(urls) > 1 else f"{base}.{ext}"
            destino = pasta / nome
            n = 1
            while destino.exists():
                destino = pasta / f"{Path(nome).stem} [{n}].{ext}"
                n += 1
            destino.write_bytes(r.read())
            salvos.append(str(destino))
            log.info("imagem salva: %s", destino)
    if aviso:
        aviso(len(urls), len(urls))
    return salvos


def _json_para_netscape(dados):
    """Converte cookies exportados em JSON (formato de extensões) para Netscape."""
    linhas = []
    for c in dados:
        if not isinstance(c, dict) or "name" not in c or "domain" not in c:
            continue
        dominio = c["domain"]
        sub = "FALSE" if c.get("hostOnly") else "TRUE"
        if sub == "TRUE" and not dominio.startswith("."):
            dominio = "." + dominio
        expira = int(c.get("expirationDate") or c.get("expires") or 0)
        linhas.append("\t".join([dominio, sub, c.get("path", "/"),
                                 "TRUE" if c.get("secure") else "FALSE",
                                 str(max(expira, 0)), c["name"], str(c.get("value", ""))]))
    return linhas


def analisar_cookies(texto):
    """Valida e normaliza um cookies.txt. Retorna (conteudo_netscape, info) ou lança ValueError."""
    texto = (texto or "").lstrip("\ufeff").strip()
    if not texto:
        raise ValueError("O arquivo está vazio.")
    if texto.startswith("["):
        try:
            linhas = _json_para_netscape(json.loads(texto))
        except json.JSONDecodeError as e:
            raise ValueError(f"JSON inválido: {e}") from None
    else:
        linhas = []
        for ln in texto.splitlines():
            ln = ln.rstrip("\r")
            if not ln.strip() or (ln.startswith("#") and not ln.startswith("#HttpOnly_")):
                continue
            if len(ln.split("\t")) != 7:
                raise ValueError("Formato não reconhecido. Exporte no formato Netscape (cookies.txt).")
            linhas.append(ln)
    if not linhas:
        raise ValueError("Nenhum cookie encontrado no arquivo.")

    yt, login, expiracoes = 0, set(), []
    for ln in linhas:
        dominio, _, _, _, expira, nome, _ = ln.split("\t")
        if "youtube.com" in dominio:
            yt += 1
            if nome in COOKIES_LOGIN:
                login.add(nome)
                if expira.isdigit() and int(expira) > 0:
                    expiracoes.append(int(expira))
    if yt == 0:
        raise ValueError("Não há cookies do youtube.com. Exporte estando na página do YouTube.")
    if not login:
        raise ValueError("Os cookies não têm login. Entre na sua conta no YouTube e exporte de novo.")
    expira = min(expiracoes) if expiracoes else None
    if expira and expira < time.time():
        raise ValueError("Esses cookies já expiraram. Exporte de novo.")
    conteudo = "# Netscape HTTP Cookie File\n" + "\n".join(linhas) + "\n"
    return conteudo, {"youtube": yt, "expira": expira}


def info_cookies_salvo():
    if not COOKIES_SALVO.is_file():
        return {"existe": False}
    try:
        _, info = analisar_cookies(COOKIES_SALVO.read_text(encoding="utf-8", errors="replace"))
        return {"existe": True, "ok": True, **info}
    except ValueError as e:
        return {"existe": True, "ok": False, "erro": str(e)}


def _fmt_bytes(b):
    if not b:
        return "?"
    for u in ("B", "KB", "MB", "GB"):
        if b < 1024:
            return f"{b:.1f} {u}"
        b /= 1024
    return f"{b:.1f} TB"


def diagnostico(msg, avisos):
    texto = " ".join([msg, *avisos])
    dicas = []
    if "JavaScript runtime" in texto or (not JS_RUNTIMES and "youtube" in texto.lower()):
        dicas.append("instale o Deno (winget install DenoLand.Deno) e reinicie o Baixador")
    if "Requested format is not available" in texto and not TEM_FFMPEG:
        dicas.append("instale o ffmpeg (winget install ffmpeg)")
    if "confirm your age" in texto or "age-restricted" in texto or "inappropriate for some users" in texto:
        dicas.append("vídeo com restrição de idade: carregue um cookies.txt de uma conta 18+ "
                     "(botão \"Carregar cookies.txt\") e clique em Tentar de novo")
    elif "not a bot" in texto:
        dicas.append("o YouTube desconfiou de robô: use \"Cookies\" do navegador logado, "
                     "espere um pouco ou baixe menos vídeos ao mesmo tempo")
    elif "Sign in" in texto or "--cookies" in texto:
        dicas.append("o YouTube pediu login: escolha seu navegador em \"Cookies\" e tente de novo")
    if "cookies" in texto.lower() and ("expired" in texto.lower() or "no longer valid" in texto.lower()):
        dicas.append("os cookies expiraram: exporte um cookies.txt novo e carregue de novo")
    if ("cookie" in texto.lower() and ("DPAPI" in texto or "Could not copy" in texto
                                       or "decrypt" in texto.lower() or "locked" in texto.lower())):
        dicas.append("não deu para ler os cookies: feche o navegador totalmente e tente de novo, "
                     "ou use \"Carregar cookies.txt\" (mais confiável)")
    if "Requested format is not available" in texto or "HTTP Error 403" in texto:
        dicas.append('atualize o yt-dlp: pip install -U "yt-dlp[default]"')
    return "; ".join(dict.fromkeys(dicas))


def limpar_erro(msg):
    msg = re.sub(r"\x1b\[[0-9;]*m", "", str(msg or ""))
    msg = msg.replace("ERROR: ", "").strip()
    return msg[:400] or "Erro desconhecido"


def montar_opcoes(o, hook, pp_hook, logger, tentativa=0):
    pasta = Path(o["pasta"]).expanduser()
    pasta.mkdir(parents=True, exist_ok=True)

    opcoes = {
        "outtmpl": str(pasta / "%(title)s [%(id)s].%(ext)s"),
        "progress_hooks": [hook],
        "postprocessor_hooks": [pp_hook],
        "logger": logger,
        "verbose": VERBOSE,
        "noprogress": True,
        "no_color": True,
        "windowsfilenames": True,
        "noplaylist": not o["playlist"],
        "ignoreerrors": False,
    }
    cookies = o.get("cookies") or ""
    if cookies == "salvo":
        if not COOKIES_SALVO.is_file():
            raise ValueError("Nenhum cookies.txt carregado. Use o botão \"Carregar cookies.txt\".")
        opcoes["cookiefile"] = str(COOKIES_SALVO)
        log.info("usando cookies.txt salvo (%s)", COOKIES_SALVO)
    elif cookies == "arquivo":
        arq = Path(o.get("cookiesArquivo") or "").expanduser()
        if not arq.is_file():
            raise ValueError(f"Arquivo de cookies não encontrado: {arq}")
        opcoes["cookiefile"] = str(arq)
        log.info("usando cookies do arquivo %s", arq)
    elif cookies in NAVEGADORES:
        opcoes["cookiesfrombrowser"] = (cookies,)
        log.info("usando cookies do navegador %s", cookies)
    if JS_RUNTIMES:
        opcoes["js_runtimes"] = JS_RUNTIMES
        if not TEM_EJS:
            # permite baixar os scripts de desafio do GitHub do yt-dlp quando faltam
            opcoes["remote_components"] = ["ejs:github"]

    if o["modo"] == "audio":
        opcoes["format"] = "bestaudio/best"
        if TEM_FFMPEG:
            opcoes["postprocessors"] = [{
                "key": "FFmpegExtractAudio",
                "preferredcodec": "mp3",
                "preferredquality": "192",
            }]
    else:
        q = o.get("qualidade")
        limite = f"[height<={int(q)}]" if q and str(q).isdigit() else ""
        if tentativa > 0:
            # 2ª tentativa: aceita qualquer formato que exista
            opcoes["format"] = "bv*+ba/b" if TEM_FFMPEG else "b/bv*+ba/bv*/ba"
            if TEM_FFMPEG:
                opcoes["merge_output_format"] = "mp4"
        elif TEM_FFMPEG:
            opcoes["format"] = (
                f"bestvideo{limite}[ext=mp4]+bestaudio[ext=m4a]/"
                f"bestvideo{limite}+bestaudio/best{limite}/bv*+ba/b"
            )
            opcoes["merge_output_format"] = "mp4"
        else:
            opcoes["format"] = f"best{limite}[acodec!=none][vcodec!=none]/b/bv*+ba"
    log.debug("opções do yt-dlp: format=%r js_runtimes=%s", opcoes.get("format"),
              list(JS_RUNTIMES) or "nenhum")

    if o["legendas"]:
        opcoes.update({
            "writesubtitles": True,
            "writeautomaticsub": True,
            "subtitleslangs": ["pt", "pt-BR", "en"],
        })
        if TEM_FFMPEG:
            opcoes.setdefault("postprocessors", []).append(
                {"key": "FFmpegSubtitlesConvertor", "format": "srt"}
            )
    return opcoes


def executar(jid):
    job = jobs[jid]
    logger = LoggerYtdlp(jid)
    ultimo_log = {"pct": -100.0, "t": 0.0}
    log.info("[%s] ▶ iniciando: %s  (modo=%s, qualidade=%s, pasta=%s)", jid, job["url"],
             job["opcoes"]["modo"], job["opcoes"]["qualidade"], job["opcoes"]["pasta"])

    def info_basica(info):
        upd = {}
        if info.get("title"):
            upd["titulo"] = info["title"]
        if info.get("thumbnail"):
            upd["thumb"] = info["thumbnail"]
        n = info.get("playlist_index")
        tot = info.get("n_entries") or info.get("playlist_count")
        if n and tot:
            upd["item"] = f"{n}/{tot}"
        return upd

    def hook(d):
        if job["cancelar"]:
            raise DownloadCancelled("Cancelado")
        upd = info_basica(d.get("info_dict") or {})
        if d["status"] == "downloading":
            total = d.get("total_bytes") or d.get("total_bytes_estimate")
            baixado = d.get("downloaded_bytes") or 0
            pct = (baixado / total * 100) if total else None
            agora = time.time()
            if (pct is not None and pct - ultimo_log["pct"] >= 10) or agora - ultimo_log["t"] >= 5:
                ultimo_log.update(pct=pct if pct is not None else ultimo_log["pct"], t=agora)
                log.info("[%s]   %s  %s/s  faltam %ss  (%s)", jid,
                         f"{pct:5.1f}%" if pct is not None else "  ?  ",
                         _fmt_bytes(d.get("speed")), d.get("eta") or "?",
                         os.path.basename(d.get("filename") or ""))
            upd.update(
                status="baixando",
                pct=pct,
                vel=d.get("speed"),
                eta=d.get("eta"),
                baixado=baixado,
                total=total,
            )
        elif d["status"] == "finished":
            ultimo_log["pct"] = -100.0
            log.info("[%s]   parte baixada: %s", jid, d.get("filename"))
            upd.update(pct=100, vel=None, eta=None)
        atualizar(jid, **upd)

    def pp_hook(d):
        if job["cancelar"]:
            raise DownloadCancelled("Cancelado")
        if d["status"] == "started":
            log.info("[%s]   pós-processamento: %s", jid, d.get("postprocessor"))
            atualizar(jid, status="processando")
        elif d["status"] == "finished":
            fp = (d.get("info_dict") or {}).get("filepath")
            if fp:
                atualizar(jid, arquivo=fp)

    try:
        url = normalizar(job["url"])
        if url != job["url"]:
            log.info("[%s] link ajustado: %s", jid, url)
        for tentativa in (0, 1):
            try:
                opcoes = montar_opcoes(job["opcoes"], hook, pp_hook, logger, tentativa)
                with yt_dlp.YoutubeDL(opcoes) as ydl:
                    ydl.download([url])
                break
            except yt_dlp.utils.DownloadError as e:
                msg = str(logger.ultimo_erro or e)
                if job["cancelar"]:
                    raise
                if site_de(url) and sem_video(msg):
                    # post do X / Pinterest só com imagem
                    log.info("[%s] o yt-dlp não achou vídeo; procurando imagens do post…", jid)
                    try:
                        titulo, imgs, reserva = imagens_do_post(url)
                    except Exception as e2:  # noqa: BLE001
                        log.warning("[%s] não deu para ler as imagens: %s", jid, e2)
                        raise e
                    if not imgs:
                        raise
                    logger.ultimo_erro = None
                    atualizar(jid, titulo=titulo, status="baixando", imagem=True)
                    salvos = baixar_imagens(titulo, imgs, reserva, job["opcoes"]["pasta"],
                                            lambda i, n: atualizar(jid, pct=i * 100 / max(n, 1),
                                                                   item=f"{min(i + 1, n)}/{n}" if n > 1 else None))
                    atualizar(jid, arquivo=salvos[0] if salvos else None)
                    break
                if tentativa == 0 and "Requested format is not available" in msg:
                    log.warning("[%s] formato pedido indisponível; tentando de novo com qualquer formato", jid)
                    logger.ultimo_erro = None
                    continue
                raise
        if job["cancelar"]:
            raise DownloadCancelled("Cancelado")
        atualizar(jid, status="concluido", pct=100, vel=None, eta=None, fim=time.time())
        log.info("[%s] ✔ concluído em %.0fs: %s", jid, time.time() - job["inicio"],
                 job.get("arquivo") or job["opcoes"]["pasta"])
    except BaseException as e:  # noqa: BLE001
        if job["cancelar"]:
            log.info("[%s] ✖ cancelado", jid)
            atualizar(jid, status="cancelado", vel=None, eta=None, fim=time.time())
        else:
            msg = limpar_erro(logger.ultimo_erro or e)
            dica = diagnostico(msg, logger.avisos)
            log.error("[%s] ✖ erro: %s", jid, msg)
            if dica:
                log.error("[%s]   dica: %s", jid, dica)
            log.debug("[%s] exceção completa:", jid, exc_info=True)
            atualizar(jid, status="erro", erro=msg + (f"\n💡 {dica}" if dica else ""),
                      vel=None, eta=None, fim=time.time())
    finally:
        with cond:
            cond.notify_all()


def despachante():
    while True:
        with cond:
            while True:
                rodando = sum(1 for j in jobs.values() if j["status"] in ATIVOS)
                prox = next((jobs[i] for i in ordem if jobs[i]["status"] == "fila"), None)
                if prox and rodando < config["paralelos"]:
                    prox["status"] = "iniciando"
                    break
                cond.wait()
        log.debug("despachante: liberando %s (%d/%d ativos)", prox["id"], rodando + 1, config["paralelos"])
        threading.Thread(target=executar, args=(prox["id"],), daemon=True).start()


def abrir_pasta(caminho):
    p = Path(caminho).expanduser()
    if p.is_file():
        p = p.parent
    if not p.is_dir():
        log.warning("abrir pasta: não existe: %s", p)
        return False
    log.info("abrindo pasta: %s", p)
    sistema = platform.system()
    if sistema == "Windows":
        os.startfile(str(p))  # type: ignore[attr-defined]
    elif sistema == "Darwin":
        subprocess.Popen(["open", str(p)])
    else:
        subprocess.Popen(["xdg-open", str(p)])
    return True


# --------------------------------------------------------------- HTTP -------
class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *a):
        # /api/estado é consultado a cada 0,7 s; só aparece no modo --verbose
        if "/api/estado" in (self.path or ""):
            return
        log.debug("http %s - %s", self.address_string(), fmt % a)

    def _json(self, dados, codigo=200):
        corpo = json.dumps(dados).encode()
        self.send_response(codigo)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(corpo)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(corpo)

    def _origem_extensao(self):
        o = self.headers.get("Origin") or ""
        return o if o.startswith(("chrome-extension://", "moz-extension://", "extension://")) else None

    def _origem_ok(self):
        # bloqueia pedidos vindos de outros sites abertos no navegador;
        # aceita a própria página e extensões instaladas no navegador (a do Baixador)
        origem = self.headers.get("Origin")
        host = self.headers.get("Host", "")
        if not host.startswith(("127.0.0.1:", "localhost:")):
            return False
        return origem is None or origem == f"http://{host}" or self._origem_extensao() is not None

    def end_headers(self):
        ext = self._origem_extensao()
        if ext:
            self.send_header("Access-Control-Allow-Origin", ext)
            self.send_header("Access-Control-Allow-Headers", "Content-Type")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
            self.send_header("Vary", "Origin")
        super().end_headers()

    def do_OPTIONS(self):
        if not self._origem_ok():
            self.send_response(403)
            self.end_headers()
            return
        self.send_response(204)
        self.end_headers()

    def _corpo(self):
        n = int(self.headers.get("Content-Length") or 0)
        if n > 1_000_000:
            return {}
        try:
            return json.loads(self.rfile.read(n) or b"{}")
        except json.JSONDecodeError:
            return {}

    def do_GET(self):
        if not self._origem_ok():
            return self._json({"erro": "proibido"}, 403)
        if self.path in ("/", "/index.html"):
            corpo = PAGINA.encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(corpo)))
            self.end_headers()
            self.wfile.write(corpo)
        elif self.path == "/api/estado":
            with cond:
                lista = [publico(jobs[i]) for i in ordem]
            self._json({"jobs": lista, "ffmpeg": TEM_FFMPEG, "js": list(JS_RUNTIMES),
                        "pastaPadrao": PASTA_PADRAO, "paralelos": config["paralelos"],
                        "cookiesSalvo": info_cookies_salvo()})
        else:
            self._json({"erro": "não encontrado"}, 404)

    def do_POST(self):
        if not self._origem_ok():
            log.warning("pedido recusado de origem estranha: %s %s (Origin=%s)",
                        self.command, self.path, self.headers.get("Origin"))
            return self._json({"erro": "proibido"}, 403)
        dados = self._corpo()
        log.debug("POST %s %s", self.path, json.dumps(dados, ensure_ascii=False)[:300])

        if self.path == "/api/adicionar":
            urls = [u.strip() for u in dados.get("urls", []) if isinstance(u, str)]
            urls = [u for u in urls if re.match(r"^https?://", u)][:200]
            if not urls:
                return self._json({"erro": "Nenhum link válido"}, 400)
            opcoes = {
                "modo": "audio" if dados.get("modo") == "audio" else "video",
                "qualidade": str(dados.get("qualidade") or "max"),
                "legendas": bool(dados.get("legendas")),
                "playlist": bool(dados.get("playlist")),
                "pasta": str(dados.get("pasta") or PASTA_PADRAO),
                "cookies": dados.get("cookies") if dados.get("cookies") in (*NAVEGADORES, "arquivo", "salvo") else "",
                "cookiesArquivo": str(dados.get("cookiesArquivo") or ""),
            }
            try:
                Path(opcoes["pasta"]).expanduser().mkdir(parents=True, exist_ok=True)
            except OSError as e:
                return self._json({"erro": f"Não consegui criar a pasta: {e}"}, 400)
            with cond:
                for u in urls:
                    jid = uuid.uuid4().hex[:10]
                    jobs[jid] = {
                        "id": jid, "url": u, "titulo": None, "thumb": None,
                        "status": "fila", "pct": None, "vel": None, "eta": None,
                        "baixado": None, "total": None, "item": None,
                        "erro": None, "arquivo": None, "pasta": opcoes["pasta"],
                        "inicio": time.time(), "fim": None,
                        "cancelar": False, "opcoes": opcoes,
                    }
                    ordem.append(jid)
                cond.notify_all()
            log.info("+ %d link(s) adicionados à fila (modo=%s, qualidade=%s, legendas=%s, playlist=%s, cookies=%s)",
                     len(urls), opcoes["modo"], opcoes["qualidade"], opcoes["legendas"], opcoes["playlist"],
                     opcoes["cookies"] or "nenhum")
            for u in urls:
                log.info("    %s", u)
            return self._json({"ok": True, "adicionados": len(urls)})

        if self.path == "/api/cancelar":
            log.info("cancelar: %s", "todos" if dados.get("todos") else dados.get("id"))
            with cond:
                alvos = list(jobs) if dados.get("todos") else [dados.get("id")]
                for jid in alvos:
                    j = jobs.get(jid)
                    if not j:
                        continue
                    if j["status"] == "fila":
                        j["status"] = "cancelado"
                    elif j["status"] in ATIVOS:
                        j["cancelar"] = True
                cond.notify_all()
            return self._json({"ok": True})

        if self.path == "/api/repetir":
            with cond:
                j = jobs.get(dados.get("id"))
                if j and j["status"] in ("erro", "cancelado"):
                    log.info("[%s] repetindo: %s", j["id"], j["url"])
                    if "cookies" in dados:
                        j["opcoes"] = dict(j["opcoes"], cookies=dados.get("cookies") or "",
                                           cookiesArquivo=str(dados.get("cookiesArquivo") or ""))
                    j.update(status="fila", erro=None, pct=None, cancelar=False, fim=None)
                    ordem.remove(j["id"])
                    ordem.append(j["id"])
                    cond.notify_all()
            return self._json({"ok": True})

        if self.path == "/api/limpar":
            log.info("limpando finalizados da lista")
            with cond:
                for jid in list(ordem):
                    if jobs[jid]["status"] in ("concluido", "erro", "cancelado"):
                        ordem.remove(jid)
                        del jobs[jid]
            return self._json({"ok": True})

        if self.path == "/api/paralelos":
            with cond:
                config["paralelos"] = max(1, min(6, int(dados.get("n") or 2)))
                log.info("downloads simultâneos: %d", config["paralelos"])
                cond.notify_all()
            return self._json({"ok": True})

        if self.path == "/api/cookies":
            try:
                conteudo, info = analisar_cookies(dados.get("conteudo"))
            except ValueError as e:
                log.warning("cookies.txt recusado: %s", e)
                return self._json({"erro": str(e)}, 400)
            COOKIES_SALVO.write_text(conteudo, encoding="utf-8")
            try:
                os.chmod(COOKIES_SALVO, 0o600)
            except OSError:
                pass
            log.info("cookies.txt salvo em %s (%d cookies do YouTube)", COOKIES_SALVO, info["youtube"])
            return self._json({"ok": True, **info})

        if self.path == "/api/cookies/remover":
            if COOKIES_SALVO.is_file():
                COOKIES_SALVO.unlink()
                log.info("cookies.txt removido")
            return self._json({"ok": True})

        if self.path == "/api/abrir":
            ok = abrir_pasta(dados.get("caminho") or PASTA_PADRAO)
            return self._json({"ok": ok})

        self._json({"erro": "não encontrado"}, 404)


# ------------------------------------------------------------- página -------
PAGINA = r"""<!DOCTYPE html>
<html lang="pt-BR">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Baixador</title>
<style>
  :root{
    --bg:#0e0f12; --panel:#16181d; --panel2:#1c1f25; --line:#272a32;
    --text:#ecebe7; --muted:#8d909a; --dim:#5c5f68;
    --accent:#ff8a3d; --accent2:#ffb36b; --ok:#4fd18b; --err:#ff5f6d; --info:#6aa7ff;
    --r:14px;
  }
  *{box-sizing:border-box}
  html,body{margin:0;background:var(--bg);color:var(--text);
    font:15px/1.45 ui-sans-serif,system-ui,-apple-system,"Segoe UI",Roboto,"Helvetica Neue",Arial,sans-serif;
    -webkit-font-smoothing:antialiased}
  body{min-height:100vh;
    background:radial-gradient(1200px 500px at 10% -10%,#2a1a10 0,transparent 60%),
               radial-gradient(900px 400px at 110% 0,#141c2c 0,transparent 60%),var(--bg)}
  .wrap{max-width:980px;margin:0 auto;padding:36px 22px 80px}
  header{display:flex;align-items:center;gap:14px;margin-bottom:26px}
  .logo{width:42px;height:42px;border-radius:12px;display:grid;place-items:center;
    background:linear-gradient(140deg,var(--accent),#ff5a5a);box-shadow:0 8px 24px #ff7a3d33}
  .logo svg{width:22px;height:22px}
  h1{font-size:22px;margin:0;letter-spacing:-.02em}
  .sub{color:var(--muted);font-size:13px}
  .pill{margin-left:auto;font-size:12px;padding:6px 10px;border-radius:999px;border:1px solid var(--line);
    color:var(--muted);display:flex;gap:7px;align-items:center;background:var(--panel)}
  .dot{width:7px;height:7px;border-radius:50%}
  .card{background:linear-gradient(180deg,var(--panel),#14161a);border:1px solid var(--line);
    border-radius:var(--r);padding:20px;box-shadow:0 20px 60px #0006}
  label.t{display:flex;justify-content:space-between;font-size:13px;color:var(--muted);margin-bottom:8px}
  textarea{width:100%;min-height:140px;resize:vertical;background:#0f1115;color:var(--text);
    border:1px solid var(--line);border-radius:10px;padding:14px;font:13.5px/1.6 ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;outline:none;transition:border .15s}
  textarea:focus,input[type=text]:focus,select:focus{border-color:var(--accent)}
  .row{display:flex;flex-wrap:wrap;gap:14px;margin-top:16px;align-items:flex-end}
  .field{display:flex;flex-direction:column;gap:6px}
  .field>span{font-size:12px;color:var(--muted)}
  .grow{flex:1;min-width:220px}
  .seg{display:inline-flex;background:#0f1115;border:1px solid var(--line);border-radius:10px;padding:3px;height:40px}
  .seg button{border:0;background:transparent;color:var(--muted);padding:0 14px;border-radius:8px;cursor:pointer;font:inherit;font-size:13.5px}
  .seg button.on{background:var(--panel2);color:var(--text);box-shadow:inset 0 0 0 1px var(--line)}
  select,input[type=text]{background:#0f1115;color:var(--text);border:1px solid var(--line);border-radius:10px;
    padding:9px 12px;font:inherit;font-size:13.5px;outline:none;height:40px}
  select:disabled{opacity:.4}
  .checks{display:flex;gap:16px;flex-wrap:wrap;margin-top:14px}
  .chk{display:flex;gap:8px;align-items:center;font-size:13.5px;color:var(--muted);cursor:pointer;user-select:none}
  .chk input{accent-color:var(--accent);width:16px;height:16px}
  .actions{display:flex;gap:10px;margin-top:18px;align-items:center;flex-wrap:wrap}
  .btn{border:1px solid var(--line);background:var(--panel2);color:var(--text);border-radius:10px;padding:10px 16px;
    font:inherit;font-size:14px;cursor:pointer;display:inline-flex;gap:8px;align-items:center;transition:transform .05s,background .15s,border .15s}
  .btn:hover{border-color:#3a3e48}
  .btn:active{transform:translateY(1px)}
  .btn.pri{background:linear-gradient(140deg,var(--accent),#ff6a3d);border-color:transparent;color:#1a0d05;font-weight:650}
  .btn.pri:disabled{filter:grayscale(1);opacity:.45;cursor:not-allowed}
  .btn.ghost{background:transparent}
  .btn.sm{padding:6px 10px;font-size:12.5px;border-radius:8px}
  .hint{color:var(--dim);font-size:12px;margin-left:auto}
  .msg{margin-top:12px;font-size:13px;color:var(--err);min-height:18px}

  .qhead{display:flex;align-items:center;gap:12px;margin:34px 0 12px}
  .qhead h2{font-size:16px;margin:0}
  .counts{display:flex;gap:8px;font-size:12px;color:var(--muted)}
  .counts b{color:var(--text);font-weight:600}
  .qhead .sp{flex:1}
  .empty{border:1px dashed var(--line);border-radius:var(--r);padding:40px;text-align:center;color:var(--dim)}
  .list{display:flex;flex-direction:column;gap:10px}
  .item{display:grid;grid-template-columns:120px 1fr auto;gap:16px;align-items:center;background:var(--panel);
    border:1px solid var(--line);border-radius:var(--r);padding:12px;animation:in .25s ease}
  @keyframes in{from{opacity:0;transform:translateY(4px)}to{opacity:1}}
  .thumb{width:120px;aspect-ratio:16/9;border-radius:9px;background:#0f1115 center/cover no-repeat;position:relative;overflow:hidden}
  .thumb .mode{position:absolute;right:6px;bottom:6px;font-size:10.5px;padding:2px 6px;border-radius:5px;background:#000b;color:#ddd;letter-spacing:.03em}
  .meta{min-width:0}
  .title{font-weight:600;font-size:14.5px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}
  .url{color:var(--dim);font-size:12px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis;margin-top:2px}
  .bar{height:6px;border-radius:99px;background:#0f1115;margin:10px 0 7px;overflow:hidden;border:1px solid #20232a}
  .bar i{display:block;height:100%;width:0;border-radius:99px;background:linear-gradient(90deg,var(--accent),var(--accent2));transition:width .4s ease}
  .bar.ind i{width:35%;animation:slide 1.1s infinite ease-in-out}
  @keyframes slide{0%{transform:translateX(-100%)}100%{transform:translateX(300%)}}
  .item.concluido .bar i{background:var(--ok)}
  .item.erro .bar i{background:var(--err)}
  .item.cancelado .bar i{background:var(--dim)}
  .stats{display:flex;gap:12px;flex-wrap:wrap;font-size:12px;color:var(--muted);font-variant-numeric:tabular-nums}
  .err{color:var(--err);font-size:12px;margin-top:4px;word-break:break-word;white-space:pre-line}
  .pills{margin-left:auto;display:flex;gap:8px;flex-wrap:wrap;justify-content:flex-end}
  .pills .pill{margin-left:0}
  .side{display:flex;flex-direction:column;align-items:flex-end;gap:8px}
  .badge{font-size:11.5px;padding:4px 9px;border-radius:999px;border:1px solid var(--line);color:var(--muted);white-space:nowrap}
  .badge.baixando,.badge.iniciando{color:var(--accent2);border-color:#5a3a22;background:#2a1a10}
  .badge.processando{color:var(--info);border-color:#25395c;background:#121b2b}
  .badge.concluido{color:var(--ok);border-color:#1f4a33;background:#0f2219}
  .badge.erro{color:var(--err);border-color:#5a2229;background:#2a1014}
  .icon{width:15px;height:15px}
  .cookiebox{margin-top:16px;padding:14px;border:1px solid var(--line);border-radius:12px;background:#12141880}
  .cookieact{display:flex;gap:8px;align-items:center;flex-wrap:wrap;min-height:40px}
  .cstatus{font-size:12.5px;color:var(--muted)}
  .cstatus.ok{color:var(--ok)} .cstatus.bad{color:var(--err)}
  .ajuda{margin:12px 0 0;padding-left:20px;color:var(--muted);font-size:13px;line-height:1.7}
  .ajuda b{color:var(--text)} .ajuda code{background:#0f1115;padding:1px 5px;border-radius:5px;border:1px solid var(--line)}
  @media (max-width:640px){
    .item{grid-template-columns:84px 1fr}
    .thumb{width:84px}
    .side{grid-column:1/-1;flex-direction:row;justify-content:space-between;align-items:center}
  }
</style>
</head>
<body>
<div class="wrap">
  <header>
    <div class="logo"><svg viewBox="0 0 24 24" fill="none" stroke="#1a0d05" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M12 4v12"/><path d="m6 11 6 6 6-6"/><path d="M5 20h14"/></svg></div>
    <div><h1>Baixador</h1><div class="sub">YouTube, X e Pinterest: cole os links e baixe tudo de uma vez.</div></div>
    <div class="pills"><div class="pill" id="jspill"><span class="dot"></span><span>verificando…</span></div><div class="pill" id="ffpill"><span class="dot"></span><span>verificando…</span></div></div>
  </header>

  <section class="card">
    <label class="t" for="links"><span>Links (um por linha)</span><span id="nlinks">0 links</span></label>
    <textarea id="links" spellcheck="false" placeholder="https://www.youtube.com/watch?v=...&#10;https://x.com/usuario/status/...&#10;https://pin.it/..."></textarea>

    <div class="row">
      <div class="field"><span>Formato</span>
        <div class="seg" id="modo">
          <button data-v="video" class="on">Vídeo (mp4)</button>
          <button data-v="audio">Só áudio (mp3)</button>
        </div>
      </div>
      <div class="field"><span>Qualidade</span>
        <select id="qualidade">
          <option value="max">Melhor disponível</option>
          <option value="2160">Até 4K</option>
          <option value="1440">Até 1440p</option>
          <option value="1080">Até 1080p</option>
          <option value="720">Até 720p</option>
          <option value="480">Até 480p</option>
          <option value="360">Até 360p</option>
        </select>
      </div>
      <div class="field"><span>Simultâneos</span>
        <select id="paralelos"><option>1</option><option selected>2</option><option>3</option><option>4</option><option>5</option><option>6</option></select>
      </div>
      <div class="field grow"><span>Salvar em</span>
        <input type="text" id="pasta" spellcheck="false">
      </div>
    </div>

    <div class="cookiebox">
      <div class="row" style="margin-top:0">
        <div class="field"><span>Cookies (vídeos com idade / login)</span>
          <select id="cookies">
            <option value="">Não usar</option>
            <option value="salvo">cookies.txt carregado</option>
            <option value="firefox">Ler do Firefox</option>
            <option value="chrome">Ler do Chrome</option>
            <option value="brave">Ler do Brave</option>
            <option value="edge">Ler do Edge</option>
          </select>
        </div>
        <div class="field grow"><span>&nbsp;</span>
          <div class="cookieact">
            <button class="btn sm" id="carregarCookies" type="button">Carregar cookies.txt</button>
            <input type="file" id="arqCookies" accept=".txt,.json,text/plain,application/json" hidden>
            <button class="btn sm ghost" id="removerCookies" type="button" style="display:none">Remover</button>
            <button class="btn sm ghost" id="ajudaCookies" type="button">Como exportar?</button>
            <span id="statusCookies" class="cstatus"></span>
          </div>
        </div>
      </div>
      <ol class="ajuda" id="passosCookies" hidden>
        <li>No navegador (Brave, Chrome, Edge…), instale a extensão <b>Get cookies.txt LOCALLY</b> na Chrome Web Store.</li>
        <li>Abra o <b>youtube.com</b> logado numa conta <b>maior de 18 anos</b>.</li>
        <li>Clique na extensão e em <b>Export</b> (formato Netscape). Ela salva um <code>cookies.txt</code>.</li>
        <li>Aqui, clique em <b>Carregar cookies.txt</b> e escolha esse arquivo. Pronto: ele fica salvo e é usado nos próximos downloads.</li>
        <li>Quando vídeos com idade voltarem a falhar (os cookies expiram), exporte e carregue de novo.</li>
        <li><b>Não compartilhe</b> esse arquivo: ele dá acesso à sua conta.</li>
      </ol>
    </div>

    <div class="checks">
      <label class="chk"><input type="checkbox" id="playlist"> Baixar a playlist inteira quando o link tiver uma</label>
      <label class="chk"><input type="checkbox" id="legendas"> Baixar legendas (pt / en)</label>
    </div>

    <div class="actions">
      <button class="btn pri" id="baixar" disabled>
        <svg class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"><path d="M12 4v12"/><path d="m6 11 6 6 6-6"/><path d="M5 20h14"/></svg>
        <span id="btxt">Baixar</span>
      </button>
      <button class="btn ghost" id="colar">Colar da área de transferência</button>
      <span class="hint">Ctrl + Enter para baixar</span>
    </div>
    <div class="msg" id="msg"></div>
  </section>

  <div class="qhead">
    <h2>Fila</h2>
    <div class="counts" id="counts"></div>
    <div class="sp"></div>
    <button class="btn sm ghost" id="abrirPasta">Abrir pasta</button>
    <button class="btn sm ghost" id="cancelarTodos">Cancelar todos</button>
    <button class="btn sm ghost" id="limpar">Limpar finalizados</button>
  </div>
  <div id="vazio" class="empty">Nenhum download ainda. Cole alguns links acima.</div>
  <div class="list" id="lista"></div>
</div>

<script>
const $ = s => document.querySelector(s);
const store = {
  get(k, d){ try{ const v = localStorage.getItem("baixador."+k); return v===null?d:JSON.parse(v) }catch{ return d } },
  set(k, v){ try{ localStorage.setItem("baixador."+k, JSON.stringify(v)) }catch{} }
};
let modo = store.get("modo","video");
let pastaPadrao = "";

const api = async (path, body) => {
  const r = await fetch(path, body===undefined ? {} : {method:"POST", headers:{"Content-Type":"application/json"}, body:JSON.stringify(body)});
  const j = await r.json().catch(()=>({}));
  if(!r.ok) throw new Error(j.erro || ("Erro " + r.status));
  return j;
};

function extrairLinks(){
  const vistos = new Set();
  return $("#links").value.split(/\s+/).map(s=>s.trim())
    .filter(s=>/^https?:\/\/\S+$/i.test(s)).filter(s=>!vistos.has(s) && vistos.add(s));
}
function atualizarContagem(){
  const n = extrairLinks().length;
  $("#nlinks").textContent = n===1 ? "1 link" : n + " links";
  $("#btxt").textContent = n>1 ? `Baixar ${n} links` : "Baixar";
  $("#baixar").disabled = n===0;
}
function setModo(v){
  modo = v; store.set("modo", v);
  document.querySelectorAll("#modo button").forEach(b=>b.classList.toggle("on", b.dataset.v===v));
  $("#qualidade").disabled = v==="audio";
}

$("#links").addEventListener("input", atualizarContagem);
$("#links").addEventListener("keydown", e=>{ if((e.ctrlKey||e.metaKey) && e.key==="Enter") baixar(); });
document.querySelectorAll("#modo button").forEach(b=>b.onclick=()=>setModo(b.dataset.v));
["qualidade","playlist","legendas","pasta","cookies"].forEach(id=>{
  const el = $("#"+id);
  const v = store.get(id, null);
  if(v!==null){ if(el.type==="checkbox") el.checked=v; else el.value=v; }
  el.addEventListener("change", ()=>store.set(id, el.type==="checkbox"?el.checked:el.value));
});
const cookiesAtuais = ()=>({cookies: $("#cookies").value});
$("#ajudaCookies").onclick = ()=>{ const o=$("#passosCookies"); o.hidden=!o.hidden; };
$("#carregarCookies").onclick = ()=>$("#arqCookies").click();
$("#arqCookies").onchange = async e=>{
  const f = e.target.files[0]; e.target.value = "";
  if(!f) return;
  const st = $("#statusCookies");
  try{
    const r = await api("/api/cookies", {conteudo: await f.text()});
    LOG("cookies.txt carregado:", r.youtube, "cookies do YouTube");
    $("#cookies").value = "salvo"; store.set("cookies", "salvo");
    st.className = "cstatus ok"; st.textContent = "Carregado ✓";
    atualizar();
  }catch(err){ st.className="cstatus bad"; st.textContent = err.message; console.error("[Baixador] cookies:", err.message); }
};
$("#removerCookies").onclick = async ()=>{
  await api("/api/cookies/remover", {});
  if($("#cookies").value==="salvo"){ $("#cookies").value=""; store.set("cookies",""); }
  atualizar();
};
function mostrarCookies(c){
  const st = $("#statusCookies");
  if(st.dataset.lock) return;
  $("#removerCookies").style.display = c && c.existe ? "" : "none";
  $("#carregarCookies").textContent = c && c.existe ? "Trocar cookies.txt" : "Carregar cookies.txt";
  if(!c || !c.existe){ st.className="cstatus"; st.textContent="Nenhum cookies.txt carregado"; return; }
  if(!c.ok){ st.className="cstatus bad"; st.textContent=c.erro; return; }
  const dias = c.expira ? Math.floor((c.expira*1000 - Date.now())/86400000) : null;
  st.className = "cstatus ok";
  st.textContent = `✓ ${c.youtube} cookies do YouTube` + (dias!=null ? ` · expira em ${dias} dia${dias===1?"":"s"}` : "");
}
$("#paralelos").onchange = e => api("/api/paralelos", {n:+e.target.value}).catch(()=>{});
$("#colar").onclick = async ()=>{
  try{
    const t = await navigator.clipboard.readText();
    const ta = $("#links");
    ta.value = (ta.value.trim() ? ta.value.trim()+"\n" : "") + t.trim();
    atualizarContagem(); ta.focus();
  }catch{ $("#msg").textContent = "O navegador não deixou ler a área de transferência. Use Ctrl+V."; }
};
$("#baixar").onclick = baixar;
$("#limpar").onclick = ()=>api("/api/limpar", {}).then(atualizar);
$("#cancelarTodos").onclick = ()=>api("/api/cancelar", {todos:true}).then(atualizar);
$("#abrirPasta").onclick = ()=>api("/api/abrir", {caminho: $("#pasta").value || pastaPadrao});

async function baixar(){
  const urls = extrairLinks();
  if(!urls.length) return;
  $("#msg").textContent = "";
  $("#baixar").disabled = true;
  try{
    LOG("adicionando", urls.length, "link(s)", urls);
    await api("/api/adicionar", {
      urls, modo, qualidade: $("#qualidade").value,
      legendas: $("#legendas").checked, playlist: $("#playlist").checked,
      pasta: $("#pasta").value.trim() || pastaPadrao,
      ...cookiesAtuais()
    });
    $("#links").value = ""; atualizarContagem(); atualizar();
  }catch(e){ $("#msg").textContent = e.message; $("#baixar").disabled = false; }
}

/* ---------- formatação ---------- */
const fmtBytes = b => {
  if(b==null) return null;
  const u=["B","KB","MB","GB","TB"]; let i=0;
  while(b>=1024 && i<u.length-1){ b/=1024; i++; }
  return b.toFixed(b<10&&i>0?1:0)+" "+u[i];
};
const fmtTempo = s => {
  if(s==null || !isFinite(s)) return null;
  s=Math.round(s); const h=Math.floor(s/3600), m=Math.floor(s%3600/60), x=s%60;
  return h ? `${h}:${String(m).padStart(2,"0")}:${String(x).padStart(2,"0")}` : `${m}:${String(x).padStart(2,"0")}`;
};
const ROTULO = {fila:"Na fila", iniciando:"Iniciando", baixando:"Baixando", processando:"Processando",
                concluido:"Concluído", erro:"Erro", cancelado:"Cancelado"};

function ytThumb(url){
  const m = url.match(/(?:v=|youtu\.be\/|shorts\/|embed\/)([\w-]{11})/);
  return m ? `https://i.ytimg.com/vi/${m[1]}/mqdefault.jpg` : null;
}

/* ---------- lista (atualização sem piscar) ---------- */
const nos = new Map();
const ultimoStatus = new Map();
const LOG = (...a) => console.log("%c[Baixador]", "color:#ff8a3d;font-weight:bold", ...a);
function criarItem(j){
  const el = document.createElement("div");
  el.className = "item";
  el.innerHTML = `
    <div class="thumb"><span class="mode"></span></div>
    <div class="meta">
      <div class="title"></div><div class="url"></div>
      <div class="bar"><i></i></div>
      <div class="stats"></div><div class="err"></div>
    </div>
    <div class="side"><span class="badge"></span><div class="btns"></div></div>`;
  el._ = {
    thumb: el.querySelector(".thumb"), mode: el.querySelector(".mode"), title: el.querySelector(".title"),
    url: el.querySelector(".url"), bar: el.querySelector(".bar"), fill: el.querySelector(".bar i"),
    stats: el.querySelector(".stats"), err: el.querySelector(".err"),
    badge: el.querySelector(".badge"), btns: el.querySelector(".btns"), estado: null, thumbUrl: null
  };
  return el;
}
function botao(txt, fn){ const b=document.createElement("button"); b.className="btn sm"; b.textContent=txt; b.onclick=fn; return b; }

function renderItem(el, j){
  const r = el._;
  el.className = "item " + j.status;
  const t = j.thumb || ytThumb(j.url);
  if(t && t!==r.thumbUrl){ r.thumbUrl=t; r.thumb.style.backgroundImage = `url("${t.replace(/"/g,"%22")}")`; }
  r.mode.textContent = j.imagem ? "IMG" : (j.modo==="audio" ? "MP3" : "MP4");
  const semTitulo = {fila:"Aguardando na fila", erro:"Não foi possível obter o vídeo", cancelado:"Cancelado"}[j.status] || "Obtendo informações…";
  r.title.textContent = j.titulo || semTitulo;
  r.title.style.color = j.titulo ? "" : "var(--muted)";
  r.url.textContent = j.url;
  const ativo = ["iniciando","baixando","processando"].includes(j.status);
  const ind = (j.status==="iniciando" || j.status==="processando" || (j.status==="baixando" && j.pct==null));
  r.bar.classList.toggle("ind", ind);
  r.fill.style.width = ind ? "" : ((j.status==="concluido") ? 100 : (j.pct||0)) + "%";

  const s = [];
  if(j.status==="baixando"){
    if(j.pct!=null) s.push(j.pct.toFixed(1)+"%");
    const tam = fmtBytes(j.total); if(tam) s.push(`${fmtBytes(j.baixado)} de ${tam}`);
    const v = fmtBytes(j.vel); if(v) s.push(v+"/s");
    const e = fmtTempo(j.eta); if(e) s.push("faltam "+e);
  } else if(j.status==="processando") s.push("Juntando / convertendo…");
  else if(j.status==="concluido" && j.fim && j.inicio) s.push("em "+fmtTempo(j.fim-j.inicio));
  else if(j.status==="fila") s.push("Aguardando vaga");
  if(j.item) s.push("item "+j.item);
  r.stats.textContent = s.join("  ·  ");
  r.err.textContent = j.status==="erro" ? (j.erro||"") : "";
  r.badge.className = "badge " + j.status;
  r.badge.textContent = ROTULO[j.status] || j.status;

  const chave = j.status;
  if(r.estado !== chave){
    r.estado = chave; r.btns.replaceChildren();
    if(ativo || j.status==="fila") r.btns.append(botao("Cancelar", ()=>api("/api/cancelar",{id:j.id}).then(atualizar)));
    if(j.status==="erro" || j.status==="cancelado") r.btns.append(botao("Tentar de novo", ()=>api("/api/repetir",{id:j.id, ...cookiesAtuais()}).then(atualizar)));
    if(j.status==="concluido") r.btns.append(botao("Abrir pasta", ()=>api("/api/abrir",{caminho:j.arquivo||j.pasta})));
  }
}

let ffmpegMostrado = false;
let ffCookiesInit = false;
async function atualizar(){
  let d;
  try{ d = await api("/api/estado"); }
  catch(e){ console.warn("[Baixador] servidor não respondeu:", e.message); $("#ffpill").innerHTML = '<span class="dot" style="background:var(--err)"></span><span>servidor desligado</span>'; return; }

  if(!ffmpegMostrado){
    ffmpegMostrado = true;
    pastaPadrao = d.pastaPadrao;
    if(!$("#pasta").value) $("#pasta").value = d.pastaPadrao;
    $("#paralelos").value = d.paralelos;
  }
  $("#ffpill").innerHTML = d.ffmpeg
    ? '<span class="dot" style="background:var(--ok)"></span><span>ffmpeg ok · qualidade máxima</span>'
    : '<span class="dot" style="background:var(--accent)"></span><span>sem ffmpeg · qualidade limitada</span>';
  if(!ffCookiesInit){ ffCookiesInit = true;
    if(d.cookiesSalvo && d.cookiesSalvo.ok && store.get("cookies", null)===null) $("#cookies").value = "salvo"; }
  mostrarCookies(d.cookiesSalvo);
  $("#jspill").innerHTML = d.js && d.js.length
    ? `<span class="dot" style="background:var(--ok)"></span><span>JS: ${d.js.join(", ")}</span>`
    : '<span class="dot" style="background:var(--err)"></span><span>sem Deno/Node · YouTube pode falhar</span>';

  const lista = $("#lista"), ids = new Set();
  const c = {ativos:0, fila:0, ok:0, erro:0};
  d.jobs.slice().reverse().forEach((j, idx)=>{
    ids.add(j.id);
    let el = nos.get(j.id);
    if(!el){ el = criarItem(j); nos.set(j.id, el); }
    if(ultimoStatus.get(j.id) !== j.status){
      const fn = j.status==="erro" ? console.error : LOG;
      fn.call(console, `[${j.id}] ${ultimoStatus.get(j.id)||"novo"} → ${j.status}`, j.titulo||j.url, j.erro||"");
      ultimoStatus.set(j.id, j.status);
    }
    renderItem(el, j);
    if(lista.children[idx] !== el) lista.insertBefore(el, lista.children[idx] || null);
    if(["iniciando","baixando","processando"].includes(j.status)) c.ativos++;
    else if(j.status==="fila") c.fila++;
    else if(j.status==="concluido") c.ok++;
    else if(j.status==="erro") c.erro++;
  });
  for(const [id, el] of nos) if(!ids.has(id)){ el.remove(); nos.delete(id); }
  $("#vazio").style.display = d.jobs.length ? "none" : "";
  $("#counts").innerHTML = d.jobs.length
    ? `<span><b>${c.ativos}</b> baixando</span><span><b>${c.fila}</b> na fila</span><span><b>${c.ok}</b> concluídos</span>${c.erro?`<span style="color:var(--err)"><b>${c.erro}</b> com erro</span>`:""}`
    : "";
}

setModo(modo);
atualizarContagem();
atualizar();
setInterval(atualizar, 700);
</script>
</body>
</html>
"""


# --------------------------------------------------------------- main -------
def main():
    threading.Thread(target=despachante, daemon=True).start()
    servidor = None
    for porta in range(PORTA_INICIAL, PORTA_INICIAL + 20):
        try:
            servidor = ThreadingHTTPServer((HOST, porta), Handler)
            break
        except OSError:
            continue
    if servidor is None:
        sys.exit("Não encontrei uma porta livre.")
    servidor.daemon_threads = True
    url = f"http://{HOST}:{servidor.server_address[1]}"
    log.info("=" * 60)
    log.info("Baixador rodando em %s", url)
    log.info("Python %s | yt-dlp %s", platform.python_version(), yt_dlp.version.__version__)
    log.info("ffmpeg:  %s", shutil.which("ffmpeg") or "NÃO encontrado -> qualidade limitada, sem mp3")
    if JS_RUNTIMES:
        log.info("JS runtime: %s", ", ".join(f"{k} ({v['path']})" for k, v in JS_RUNTIMES.items()))
    else:
        log.warning("JS runtime: NENHUM encontrado -> o YouTube vai falhar em muitos vídeos.")
        log.warning("            Instale o Deno: winget install DenoLand.Deno  (ou brew install deno)")
    log.info("yt-dlp-ejs: %s", "instalado" if TEM_EJS else 'não instalado (pip install -U "yt-dlp[default]")')
    log.info("pasta padrão: %s", PASTA_PADRAO)
    log.info("log em arquivo: %s", ARQ_LOG or "desativado")
    log.info("modo verbose: %s", "ligado" if VERBOSE else "desligado (use --verbose para ver tudo)")
    log.info("Feche esta janela ou aperte Ctrl+C para sair.")
    log.info("=" * 60)
    threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        servidor.serve_forever()
    except KeyboardInterrupt:
        log.info("Encerrando.")


if __name__ == "__main__":
    main()
