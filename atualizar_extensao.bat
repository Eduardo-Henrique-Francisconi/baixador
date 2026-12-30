@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo === Baixador: buscando a versao mais nova no GitHub ===
git fetch -q origin || (echo Sem internet ou sem acesso ao GitHub. & pause & exit /b 1)
git merge --ff-only -q origin/main || (
  echo.
  echo Nao deu para atualizar automaticamente porque arquivos da pasta foram mudados aqui.
  echo Veja com "git status". Para descartar as mudancas e ficar igual ao GitHub:
  echo     git reset --hard origin/main
  pause & exit /b 1
)
echo.
git log --oneline -1
echo.
echo Pronto. A extensao se recarrega sozinha em ate 1 hora
echo (ou clique em "recarregar" no card do Baixador em brave://extensions).
pause
