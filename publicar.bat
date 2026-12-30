@echo off
chcp 65001 >nul
setlocal
cd /d "%~dp0"
echo === Baixador: publicar no GitHub ===

for /f "delims=" %%V in ('powershell -NoProfile -Command "(Get-Content atualizacao.json -Raw | ConvertFrom-Json).apk.versao"') do set "APK=%%V"
for /f "delims=" %%V in ('powershell -NoProfile -Command "(Get-Content atualizacao.json -Raw | ConvertFrom-Json).extensao.versao"') do set "EXT=%%V"
echo App %APK%  /  extensao %EXT%
echo.

gh auth setup-git
git config user.email >nul 2>nul || (
  for /f "delims=" %%L in ('gh api user --jq .login') do (
    git config user.name "%%L"
    git config user.email "%%L@users.noreply.github.com"
  )
)

git add -A
rem trava de seguranca: nunca enviar chave de assinatura nem cookies
git diff --cached --name-only | findstr /i /r "\.jks$ keystore\.properties cookies\.txt local\.properties" && (
  echo.
  echo PAREI: algum arquivo secreto ia para o GitHub. Nada foi enviado.
  git reset -q
  pause & exit /b 1
)
git status --short
git commit -q -m "App %APK% e extensao %EXT%: atualizacao automatica pelo GitHub, aviso quando o YouTube muda, video HLS do Pinterest" || echo (nada novo para commitar)
git push -u origin main || (echo Falha no push. & pause & exit /b 1)

echo.
echo Deixando o repositorio publico (necessario para o app e a extensao se atualizarem)...
gh repo edit --visibility public --accept-visibility-change-consequences

echo.
echo Criando a versao v%APK% na pagina de Releases...
set "ARQS="
for %%F in (release\*.apk release\*.zip) do call set ARQS=%%ARQS%% "%%F"
echo Arquivos: %ARQS%
gh release view v%APK% >nul 2>nul && (
  gh release upload v%APK% %ARQS% --clobber
) || (
  gh release create v%APK% %ARQS% --title "Baixar Videos %APK% e extensao %EXT%" --notes-file release\NOTAS.md
)
echo.
gh release view v%APK% --json url,assets --jq ".url, (.assets[] | .name)"
git log --oneline -3
pause
