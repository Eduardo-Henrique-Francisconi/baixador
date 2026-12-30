' Roda o "git pull" do Baixador sem abrir janela (chamado pela tarefa agendada do Windows).
Set fso = CreateObject("Scripting.FileSystemObject")
pasta = fso.GetParentFolderName(fso.GetParentFolderName(WScript.ScriptFullName))
cmd = "cmd /c cd /d """ & pasta & """ && echo [%date% %time%] >> atualizador.log && " & _
      "git fetch -q origin >> atualizador.log 2>&1 && git merge --ff-only -q origin/main >> atualizador.log 2>&1"
CreateObject("WScript.Shell").Run cmd, 0, True
