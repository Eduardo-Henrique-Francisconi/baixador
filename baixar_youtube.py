"""
Baixa vídeos (ou só o áudio) do YouTube usando o yt-dlp.

Instalação (uma vez):
    pip install -U yt-dlp
    # Opcional, mas recomendado: instale o ffmpeg para juntar vídeo+áudio
    # em alta qualidade e para converter áudio em mp3.
    #   Windows: winget install ffmpeg
    #   macOS:   brew install ffmpeg
    #   Linux:   sudo apt install ffmpeg

Uso:
    python baixar_youtube.py URL [URL ...]
    python baixar_youtube.py URL --audio              # só o áudio em mp3
    python baixar_youtube.py URL --qualidade 720      # limita a 720p
    python baixar_youtube.py URL --pasta "C:/Videos"  # escolhe a pasta
    python baixar_youtube.py URL --legendas           # baixa legendas (pt/en)

Funciona também com links de playlist.
Use apenas para vídeos que você tem direito de baixar.
"""

import argparse
import shutil
import sys
from pathlib import Path

try:
    import yt_dlp
except ImportError:
    sys.exit("O yt-dlp não está instalado. Rode:  pip install -U yt-dlp")


def progresso(d):
    if d["status"] == "downloading":
        pct = d.get("_percent_str", "").strip()
        vel = d.get("_speed_str", "").strip()
        eta = d.get("_eta_str", "").strip()
        print(f"\r  {pct}  {vel}  faltam {eta}   ", end="", flush=True)
    elif d["status"] == "finished":
        print("\r  Download concluído, processando...          ")


def montar_opcoes(args):
    tem_ffmpeg = shutil.which("ffmpeg") is not None
    pasta = Path(args.pasta).expanduser()
    pasta.mkdir(parents=True, exist_ok=True)

    opcoes = {
        "outtmpl": str(pasta / "%(title)s [%(id)s].%(ext)s"),
        "progress_hooks": [progresso],
        "noprogress": True,
        "quiet": True,
        "no_warnings": True,
        "ignoreerrors": True,  # numa playlist, pula vídeos com erro
    }

    if args.audio:
        opcoes["format"] = "bestaudio/best"
        if tem_ffmpeg:
            opcoes["postprocessors"] = [{
                "key": "FFmpegExtractAudio",
                "preferredcodec": "mp3",
                "preferredquality": "192",
            }]
        else:
            print("Aviso: ffmpeg não encontrado; o áudio fica no formato original (m4a/webm).")
    else:
        limite = f"[height<={args.qualidade}]" if args.qualidade else ""
        if tem_ffmpeg:
            # melhor vídeo + melhor áudio, juntados em mp4
            opcoes["format"] = (
                f"bestvideo{limite}[ext=mp4]+bestaudio[ext=m4a]/"
                f"bestvideo{limite}+bestaudio/best{limite}"
            )
            opcoes["merge_output_format"] = "mp4"
        else:
            # sem ffmpeg só dá para baixar arquivos que já vêm com vídeo+áudio
            print("Aviso: ffmpeg não encontrado; baixando em qualidade limitada (geralmente até 720p/360p).")
            opcoes["format"] = f"best{limite}[acodec!=none][vcodec!=none]/best"

    if args.legendas:
        opcoes.update({
            "writesubtitles": True,
            "writeautomaticsub": True,
            "subtitleslangs": ["pt", "pt-BR", "en"],
            "subtitlesformat": "srt/best",
        })
        if tem_ffmpeg:
            opcoes.setdefault("postprocessors", []).append(
                {"key": "FFmpegSubtitlesConvertor", "format": "srt"}
            )

    return opcoes


def main():
    parser = argparse.ArgumentParser(description="Baixa vídeos do YouTube com yt-dlp.")
    parser.add_argument("urls", nargs="+", help="Um ou mais links (vídeo ou playlist)")
    parser.add_argument("--audio", action="store_true", help="Baixar só o áudio (mp3)")
    parser.add_argument("--qualidade", type=int, help="Altura máxima, ex.: 1080, 720, 480")
    parser.add_argument("--pasta", default="downloads", help="Pasta de destino (padrão: ./downloads)")
    parser.add_argument("--legendas", action="store_true", help="Baixar legendas pt/en, se houver")
    args = parser.parse_args()

    opcoes = montar_opcoes(args)
    print(f"Salvando em: {Path(args.pasta).expanduser().resolve()}")

    with yt_dlp.YoutubeDL(opcoes) as ydl:
        for url in args.urls:
            print(f"\n> {url}")
            try:
                erro = ydl.download([url])
                if erro:
                    print("  Alguns itens falharam (veja acima).")
            except Exception as e:
                print(f"  Erro: {e}")

    print("\nPronto.")


if __name__ == "__main__":
    main()
