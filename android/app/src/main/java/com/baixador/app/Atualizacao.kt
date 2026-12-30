package com.baixador.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Atualização do app pelo GitHub: lê o atualizacao.json do repositório, baixa o APK novo da página
 * de versões (Releases) e abre o instalador do Android. O Android sempre pede um toque em "Instalar":
 * nenhum app pode se instalar sem o usuário confirmar.
 */
object Atualizacao {
    const val URL_JSON = "https://raw.githubusercontent.com/Eduardo-Henrique-Francisconi/baixador/main/atualizacao.json"
    private const val CANAL = "atualizacao"
    private const val NOTIF_ID = 9001

    data class Nova(val versionCode: Long, val versao: String, val novidades: String, val url: String)

    sealed interface Estado {
        data object Nada : Estado
        data class Disponivel(val nova: Nova) : Estado
        data class Baixando(val nova: Nova, val pct: Int?) : Estado
        data class Pronta(val nova: Nova, val apk: File) : Estado
        data class Falhou(val nova: Nova?, val erro: String) : Estado
    }

    private val _estado = MutableStateFlow<Estado>(Estado.Nada)
    val estado: StateFlow<Estado> = _estado

    /** Aviso publicado no GitHub (ex.: "o YouTube mudou, correção a caminho"). */
    private val _avisoRemoto = MutableStateFlow<String?>(null)
    val avisoRemoto: StateFlow<String?> = _avisoRemoto

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun versaoAtual(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }

    /** Consulta o GitHub (no máximo a cada 6 h, a não ser que [forcar]). */
    fun verificar(ctx: Context, forcar: Boolean = false) {
        val app = ctx.applicationContext
        val prefs = app.getSharedPreferences("atualizacao", Context.MODE_PRIVATE)
        if (!forcar && System.currentTimeMillis() - prefs.getLong("ultima", 0L) < 6 * 3600_000L) {
            _avisoRemoto.value = prefs.getString("aviso", null)?.ifBlank { null }
            return
        }
        if (_estado.value is Estado.Baixando) return
        scope.launch {
            try {
                val json = JSONObject(baixarTexto("$URL_JSON?t=${System.currentTimeMillis()}"))
                prefs.edit().putLong("ultima", System.currentTimeMillis()).putString("aviso", json.optString("aviso")).apply()
                _avisoRemoto.value = json.optString("aviso").ifBlank { null }
                val apk = json.optJSONObject("apk") ?: return@launch
                val codigo = apk.optLong("versionCode")
                val atual = versaoAtual(app)
                if (codigo <= atual) {
                    Registro.d("app atualizado (versão $atual; GitHub: $codigo)")
                    if (_estado.value !is Estado.Pronta) _estado.value = Estado.Nada
                    return@launch
                }
                val arquivos = apk.optJSONObject("arquivos") ?: return@launch
                val abi = Build.SUPPORTED_ABIS.firstOrNull { arquivos.has(it) } ?: return@launch
                val nova = Nova(codigo, apk.optString("versao"), apk.optString("novidades"), arquivos.getString(abi))
                Registro.i("nova versão do app no GitHub: ${nova.versao} (código $codigo, atual $atual)")
                val jaBaixado = arquivoApk(app)
                if (jaBaixado.isFile && prefs.getLong("baixado", 0L) == codigo) {
                    _estado.value = Estado.Pronta(nova, jaBaixado)
                } else {
                    _estado.value = Estado.Disponivel(nova)
                }
                if (prefs.getLong("notificado", 0L) != codigo) {
                    prefs.edit().putLong("notificado", codigo).apply()
                    notificar(app, nova)
                }
            } catch (t: Throwable) {
                Registro.w("não consegui consultar atualizações no GitHub: ${t.message}")
            }
        }
    }

    /** Baixa o APK novo e, quando terminar, abre o instalador. */
    fun baixarEInstalar(ctx: Context) {
        val app = ctx.applicationContext
        val nova = when (val e = _estado.value) {
            is Estado.Disponivel -> e.nova
            is Estado.Falhou -> e.nova ?: return
            is Estado.Pronta -> { instalar(app, e.apk); return }
            else -> return
        }
        scope.launch {
            val destino = arquivoApk(app)
            val temp = File(destino.parentFile, "baixando.apk")
            try {
                destino.parentFile!!.mkdirs()
                _estado.value = Estado.Baixando(nova, null)
                Registro.i("baixando atualização ${nova.versao}: ${nova.url}")
                val con = abrir(nova.url)
                val total = con.contentLengthLong
                con.inputStream.use { ent ->
                    temp.outputStream().use { sai ->
                        val buf = ByteArray(64 * 1024)
                        var lido = 0L
                        var ultimoPct = -1
                        while (true) {
                            val n = ent.read(buf)
                            if (n < 0) break
                            sai.write(buf, 0, n)
                            lido += n
                            val pct = if (total > 0) (lido * 100 / total).toInt() else null
                            if (pct != ultimoPct) { ultimoPct = pct ?: -1; _estado.value = Estado.Baixando(nova, pct) }
                        }
                    }
                }
                if (!temp.renameTo(destino)) error("não consegui salvar o APK")
                app.getSharedPreferences("atualizacao", Context.MODE_PRIVATE).edit().putLong("baixado", nova.versionCode).apply()
                _estado.value = Estado.Pronta(nova, destino)
                Registro.i("atualização ${nova.versao} baixada (${destino.length() / 1024} KB)")
                instalar(app, destino)
            } catch (t: Throwable) {
                temp.delete()
                Registro.e("falha ao baixar a atualização: ${t.message}", t)
                _estado.value = Estado.Falhou(nova, t.message ?: t.toString())
            }
        }
    }

    /** Abre o instalador do Android (ou, na 1ª vez, a tela para permitir instalar apps deste app). */
    fun instalar(ctx: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            Registro.i("pedindo permissão para instalar a atualização")
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.arquivos", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun arquivoApk(ctx: Context) = File(ctx.cacheDir, "atualizacao/Baixar-Videos.apk")

    private fun abrir(url: String): HttpURLConnection {
        var atual = url
        repeat(6) {
            val con = (URL(atual).openConnection() as HttpURLConnection).apply {
                connectTimeout = 20_000; readTimeout = 60_000; instanceFollowRedirects = false
                setRequestProperty("User-Agent", "BaixarVideos-Android")
            }
            when (con.responseCode) {
                in 200..299 -> return con
                301, 302, 303, 307, 308 -> { atual = URL(URL(atual), con.getHeaderField("Location")).toString(); con.disconnect() }
                else -> error("HTTP ${con.responseCode}")
            }
        }
        error("redirecionamentos demais")
    }

    private fun baixarTexto(url: String) = abrir(url).inputStream.bufferedReader().use { it.readText() }

    private fun notificar(ctx: Context, nova: Nova) {
        Notificacoes.criarCanalAtualizacao(ctx, CANAL)
        val abrir = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CANAL)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(Notificacoes.COR)
            .setContentTitle("Nova versão do Baixar Vídeos: ${nova.versao}")
            .setContentText(nova.novidades.ifBlank { "Toque para atualizar." })
            .setStyle(NotificationCompat.BigTextStyle().bigText(nova.novidades.ifBlank { "Toque para atualizar." }))
            .setContentIntent(abrir)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n) }
    }
}

/** "O YouTube mudou algo": erros que não são culpa do usuário nem do vídeo. */
object Quebra {
    private val _desde = MutableStateFlow<Long?>(null)
    val desde: StateFlow<Long?> = _desde
    private var falhas = 0

    fun carregar(ctx: Context) {
        val p = ctx.getSharedPreferences("quebra", Context.MODE_PRIVATE)
        _desde.value = p.getLong("desde", 0L).takeIf { it > 0 }
        falhas = p.getInt("falhas", 0)
    }

    fun ehYoutube(url: String) = Regex("youtube\\.com|youtu\\.be", RegexOption.IGNORE_CASE).containsMatchIn(url)

    fun ehQuebra(msg: String): Boolean {
        val m = msg.lowercase()
        val doUsuario = listOf("confirm your age", "age-restricted", "inappropriate", "private video", "members-only", "join this channel",
            "not a bot", "sign in", "cookies", "video unavailable", "has been removed", "premieres in", "live event",
            "unable to resolve host", "failed to resolve", "network is unreachable", "cancelado")
        if (doUsuario.any { it in m }) return false
        val doYoutube = listOf("http error 403", "http error 400", "requested format is not available", "nsig extraction failed",
            "signature extraction failed", "unable to extract", "failed to extract any player response", "precondition check failed",
            "challenge", "only images are available", "unable to download video data")
        return doYoutube.any { it in m }
    }

    /** Anota o resultado de um download do YouTube. Na 1ª falha desse tipo já atualiza o yt-dlp. */
    fun anotar(ctx: Context, ok: Boolean, msg: String? = null) {
        val p = ctx.getSharedPreferences("quebra", Context.MODE_PRIVATE)
        if (ok) {
            falhas = 0; _desde.value = null
            p.edit().putInt("falhas", 0).remove("desde").apply()
            return
        }
        if (msg == null || !ehQuebra(msg)) return
        falhas++
        p.edit().putInt("falhas", falhas).apply()
        Registro.w("possível mudança no YouTube ($falhas falha(s) seguidas): $msg")
        // atualiza o yt-dlp e procura versão nova do app (no máximo a cada 30 min)
        if (System.currentTimeMillis() - p.getLong("ultimaCorrecao", 0L) > 30 * 60_000L) {
            p.edit().putLong("ultimaCorrecao", System.currentTimeMillis()).apply()
            Motor.atualizar(ctx, automatico = true)
            Atualizacao.verificar(ctx, forcar = true)
        }
        if (falhas >= 2 && _desde.value == null) {
            val agora = System.currentTimeMillis()
            _desde.value = agora
            p.edit().putLong("desde", agora).apply()
        }
    }
}
