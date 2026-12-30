package com.baixador.app

import android.app.Application
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Registro.i("Baixador ${BuildConfigInfo.versao(this)} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ${Build.SUPPORTED_ABIS.firstOrNull()}")

        Notificacoes.criarCanais(this)
        Registro.i("notificações ${if (Notificacoes.ativadas(this)) "ativadas" else "DESATIVADAS (o progresso não aparece fora do app)"}")

        Config.carregar(this)
        Quebra.carregar(this)
        Motor.iniciar(this)
        // procura versão nova do app no GitHub (no máximo a cada 6 h)
        Atualizacao.verificar(this)
        // sempre que o yt-dlp ficar pronto (ao iniciar ou depois de atualizar), começa o que estiver na fila
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            Motor.estado.collect { if (it is Motor.Estado.Pronto) Fila.motorPronto(this@App) }
        }
    }
}

object BuildConfigInfo {
    fun versao(app: Application): String = runCatching {
        app.packageManager.getPackageInfo(app.packageName, 0).versionName
    }.getOrNull() ?: "?"
}
