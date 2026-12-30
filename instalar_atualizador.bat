@echo off
chcp 65001 >nul
cd /d "%~dp0"
echo === Baixador: instalando a atualizacao automatica ===
echo.
echo Cria uma tarefa no Agendador de Tarefas do Windows que, ao ligar o PC e depois
echo de hora em hora, baixa a versao mais nova do GitHub para esta pasta (sem abrir janela).
echo A extensao percebe os arquivos novos e se recarrega sozinha.
echo.
set "VBS=%~dp0atualizador\atualizar_oculto.vbs"
schtasks /Create /F /SC HOURLY /MO 1 /TN "Baixador - atualizar" /TR "wscript.exe \"%VBS%\"" >nul || (echo Falha ao criar a tarefa. & pause & exit /b 1)
schtasks /Create /F /SC ONLOGON /TN "Baixador - atualizar ao entrar" /TR "wscript.exe \"%VBS%\"" >nul 2>nul || (
  echo Aviso: a tarefa "ao entrar no Windows" precisa de administrador; ficou so a de hora em hora.
)
echo Tarefa criada. Rodando a primeira verificacao agora...
wscript.exe "%VBS%"
type atualizador.log 2>nul
echo.
echo Para desinstalar:  schtasks /Delete /F /TN "Baixador - atualizar"
pause
