package com.baixador.app

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Inicializa e atualiza o yt-dlp (Python) e o ffmpeg empacotados no app. */
object Motor {
    sealed interface Estado {
        data object Iniciando : Estado
        data class Atualizando(val versao: String?) : Estado
        data class Pronto(val versao: String?) : Estado
        data class Falhou(val erro: String) : Estado
    }

    private val _estado = MutableStateFlow<Estado>(Estado.Iniciando)
    val estado: StateFlow<Estado> = _estado
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val pronto get() = _estado.value is Estado.Pronto

    fun iniciar(ctx: Context) {
        val app = ctx.applicationContext
        scope.launch {
            try {
                Registro.i("iniciando yt-dlp e ffmpeg…")
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                val v = versao(app)
                Registro.i("yt-dlp $v pronto")
                // checagem automática no máximo a cada 12 h (o menu de compartilhar abre o app toda hora)
                val prefs = app.getSharedPreferences("motor", Context.MODE_PRIVATE)
                val ultima = prefs.getLong("ultimaAtualizacao", 0L)
                if (System.currentTimeMillis() - ultima > 12 * 60 * 60 * 1000L) {
                    prefs.edit().putLong("ultimaAtualizacao", System.currentTimeMillis()).apply()
                    atualizar(app, automatico = true)
                } else {
                    Registro.d("checagem de atualização do yt-dlp feita há menos de 12 h")
                    _estado.value = Estado.Pronto(v)
                }
            } catch (t: Throwable) {
                Registro.e("falha ao iniciar o yt-dlp: ${t.message}", t)
                _estado.value = Estado.Falhou(t.message ?: t.toString())
            }
        }
    }

    /** Baixa a versão mais nova do yt-dlp (o YouTube muda com frequência). */
    fun atualizar(ctx: Context, automatico: Boolean = false) {
        val app = ctx.applicationContext
        scope.launch {
            val antes = versao(app)
            _estado.value = Estado.Atualizando(antes)
            try {
                Registro.i("procurando atualização do yt-dlp (atual: $antes)…")
                val r = YoutubeDL.getInstance().updateYoutubeDL(app, YoutubeDL.UpdateChannel.STABLE)
                val depois = versao(app)
                Registro.i("atualização do yt-dlp: $r (versão $depois)")
                _estado.value = Estado.Pronto(depois)
            } catch (t: Throwable) {
                Registro.w("não consegui atualizar o yt-dlp: ${t.message}")
                _estado.value = Estado.Pronto(antes)
                if (!automatico) Registro.w("continuando com a versão $antes")
            }
        }
    }

    private fun versao(app: Context): String? =
        runCatching { YoutubeDL.getInstance().version(app) }.getOrNull()
}
