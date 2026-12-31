package com.baixador.app

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class Status(val rotulo: String) {
    FILA("Na fila"), INICIANDO("Iniciando"), BAIXANDO("Baixando"), PROCESSANDO("Processando"),
    CONCLUIDO("Concluído"), ERRO("Erro"), CANCELADO("Cancelado");

    val ativo get() = this == INICIANDO || this == BAIXANDO || this == PROCESSANDO
    val finalizado get() = this == CONCLUIDO || this == ERRO || this == CANCELADO
}

data class Opcoes(
    val audio: Boolean = false,
    val qualidade: String = "max",     // "max" ou altura máxima, ex. "1080"
    val legendas: Boolean = false,
    val playlist: Boolean = false,
    val cookies: Boolean = false,
    val audioFormato: String = "mp3",  // "mp3" ou "m4a" (original, sem reconverter)
    val audioKbps: Int = 192,
    val soImagem: Boolean = false,     // post do X/Pinterest só com imagem: pula o yt-dlp
    val zip: Boolean = false,          // várias imagens: juntar num arquivo .zip
)

data class Job(
    val id: String,
    val url: String,
    val opcoes: Opcoes,
    val status: Status = Status.FILA,
    val titulo: String? = null,
    val pct: Float? = null,
    val eta: Long? = null,
    val vel: String? = null,
    val item: String? = null,
    val erro: String? = null,
    val dica: String? = null,
    val arquivos: List<String> = emptyList(),
    val imagem: Boolean = false,
    val inicio: Long = System.currentTimeMillis(),
    val fim: Long? = null,
)

/** Fila de downloads: roda até N ao mesmo tempo, com yt-dlp dentro do app. */
object Fila {
    private val _jobs = MutableStateFlow<List<Job>>(emptyList())
    val jobs: StateFlow<List<Job>> = _jobs

    /** Links que chegaram pelo "Compartilhar" de outro app, para preencher a caixa de texto. */
    val compartilhados = MutableStateFlow<String?>(null)

    @Volatile var paralelos = 2
        set(v) { field = v.coerceIn(1, 4); appCtx?.let(::despachar) }

    private val cancelados = mutableSetOf<String>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var appCtx: Context? = null

    private val REGEX_VEL = Regex("""at\s+([\d.]+\s*[KMG]?i?B/s)""")
    private val REGEX_DEST = Regex("""Destination:\s+(.+)$""")
    private val REGEX_ITEM = Regex("""Downloading item (\d+) of (\d+)""")

    fun adicionar(ctx: Context, urls: List<String>, opcoes: Opcoes): Int {
        appCtx = ctx.applicationContext
        val novos = urls.map { Job(id = UUID.randomUUID().toString().take(8), url = it, opcoes = opcoes) }
        _jobs.update { it + novos }
        Registro.i("+ ${novos.size} link(s) na fila (${if (opcoes.audio) "áudio ${opcoes.audioFormato} ${opcoes.audioKbps}k" else "vídeo ${opcoes.qualidade}"}, " +
            "legendas=${opcoes.legendas}, playlist=${opcoes.playlist}, cookies=${opcoes.cookies})")
        novos.forEach { Registro.i("    ${it.url}") }
        despachar(ctx.applicationContext)
        return novos.size
    }

    fun cancelar(id: String) {
        val job = _jobs.value.find { it.id == id } ?: return
        Registro.i("[$id] cancelar")
        when {
            job.status == Status.FILA -> mudar(id) { it.copy(status = Status.CANCELADO, fim = agora()) }
            job.status.ativo -> {
                synchronized(cancelados) { cancelados += id }
                runCatching { YoutubeDL.getInstance().destroyProcessById(id) }
            }
        }
    }

    fun cancelarTodos() = _jobs.value.forEach { cancelar(it.id) }

    fun repetir(ctx: Context, id: String, cookies: Boolean) {
        Registro.i("[$id] tentando de novo")
        mudar(id) {
            if (!it.status.finalizado || it.status == Status.CONCLUIDO) it
            else it.copy(status = Status.FILA, erro = null, dica = null, pct = null, fim = null,
                         opcoes = it.opcoes.copy(cookies = cookies))
        }
        // move para o fim da fila
        _jobs.update { l -> l.filter { it.id != id } + l.filter { it.id == id } }
        despachar(ctx.applicationContext)
    }

    fun limparFinalizados() {
        Registro.i("limpando finalizados")
        _jobs.update { l -> l.filterNot { it.status.finalizado } }
    }

    // ----------------------------------------------------------------------------------------

    private fun agora() = System.currentTimeMillis()
    private fun mudar(id: String, f: (Job) -> Job) = _jobs.update { l -> l.map { if (it.id == id) f(it) else it } }
    private fun foiCancelado(id: String) = synchronized(cancelados) { id in cancelados }

    @Synchronized
    private fun despachar(ctx: Context) {
        appCtx = ctx
        if (_jobs.value.any { it.status.ativo || it.status == Status.FILA }) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, DownloadService::class.java)) }
                .onFailure { Registro.w("não consegui iniciar o serviço em segundo plano: ${it.message}") }
        }
        if (!Motor.pronto) return  // o App chama de novo quando o motor fica pronto
        var ativos = _jobs.value.count { it.status.ativo }
        for (j in _jobs.value) {
            if (ativos >= paralelos) break
            if (j.status != Status.FILA) continue
            mudar(j.id) { it.copy(status = Status.INICIANDO) }
            ativos++
            scope.launch { executar(ctx, j.id) }
        }
    }

    fun motorPronto(ctx: Context) = despachar(ctx.applicationContext)

    private fun montarPedido(ctx: Context, job: Job, pasta: File): YoutubeDLRequest {
        val o = job.opcoes
        return YoutubeDLRequest(job.url).apply {
            addOption("-o", File(pasta, "%(title).150B [%(id)s].%(ext)s").absolutePath)
            addOption("--no-mtime")
            addOption("--newline")
            // se os scripts de desafio do YouTube (EJS) não vierem junto, o yt-dlp pode buscá-los no GitHub
            addOption("--remote-components", "ejs:github")
            if (!o.playlist) addOption("--no-playlist")
            if (o.audio && o.audioFormato == "m4a") {
                addOption("-f", "ba[ext=m4a]/ba/b")
                addOption("-x")
                addOption("--audio-format", "m4a")
            } else if (o.audio) {
                addOption("-f", "ba/b")
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", "${o.audioKbps}K")
            } else {
                val lim = o.qualidade.toIntOrNull()?.let { "[height<=$it]" } ?: ""
                addOption("-f", "bv*$lim[ext=mp4]+ba[ext=m4a]/bv*$lim+ba/b$lim/bv*+ba/b")
                addOption("--merge-output-format", "mp4")
            }
            if (o.legendas) {
                addOption("--write-subs")
                addOption("--write-auto-subs")
                addOption("--sub-langs", "pt.*,en.*")
                addOption("--convert-subs", "srt")
            }
            if (o.cookies) {
                val c = Cookies.arquivo(ctx)
                if (c.isFile) addOption("--cookies", c.absolutePath)
                else Registro.w("[${job.id}] cookies marcado, mas nenhum cookies.txt carregado")
            }
        }
    }

    private fun executar(ctx: Context, id: String) {
        val job = _jobs.value.find { it.id == id } ?: return
        val pasta = File(ctx.cacheDir, "dl/$id").apply { deleteRecursively(); mkdirs() }
        Registro.i("[$id] ▶ iniciando ${job.url}")
        var ultimoLog = -100f
        try {
            val urlReal = Midia.normalizar(job.url).also { if (it != job.url) Registro.i("[$id] link ajustado: $it") }
            val pedido = montarPedido(ctx, job.copy(url = urlReal), pasta)
            fun baixarImagens(erroOriginal: Exception?) {
                val post = runCatching { Midia.imagens(urlReal) }.getOrElse {
                    Registro.w("[$id] não deu para ler as imagens: ${it.message}"); throw erroOriginal ?: it
                }
                if (post.imagens.isEmpty()) throw erroOriginal ?: IllegalStateException("Nenhuma imagem ou vídeo encontrado nesse post.")
                mudar(id) { it.copy(titulo = it.titulo ?: post.titulo, imagem = true, status = Status.BAIXANDO) }
                val arquivos = Midia.baixar(post, pasta) { i, n ->
                    mudar(id) { it.copy(pct = if (n > 0) i * 100f / n else null, item = if (n > 1) "${minOf(i + 1, n)}/$n" else null) }
                }
                if (job.opcoes.zip && arquivos.size > 1) {
                    mudar(id) { it.copy(status = Status.PROCESSANDO, item = "juntando no .zip") }
                    val zip = Midia.zipar(arquivos, File(pasta, "${Midia.nomeBase(post)}.zip"))
                    Registro.i("[$id] ${arquivos.size} imagens juntadas em ${zip.name} (${zip.length() / 1024} KB)")
                }
            }
            if (job.opcoes.soImagem) baixarImagens(null) else
            try {
            YoutubeDL.getInstance().execute(pedido, id) { progresso, eta, linha ->
                if (foiCancelado(id)) return@execute
                when {
                    linha.startsWith("[download] Destination:") -> {
                        val nome = REGEX_DEST.find(linha)?.groupValues?.get(1)?.let { File(it).name } ?: ""
                        // "Título [id].f137.mp4" -> "Título"
                        val t = nome.replace(Regex("""\s*\[[\w-]{6,}]\..*$"""), "").ifBlank { null }
                        if (t != null && _jobs.value.find { it.id == id }?.titulo == null) {
                            Registro.i("[$id] título: $t")
                            mudar(id) { it.copy(titulo = t) }
                        }
                    }
                    linha.startsWith("[Merger]") || linha.startsWith("[ExtractAudio]") ||
                        linha.startsWith("[VideoConvertor]") || linha.startsWith("[FixupM3u8]") ||
                        linha.startsWith("[SubtitlesConvertor]") -> {
                        Registro.i("[$id] $linha")
                        mudar(id) { it.copy(status = Status.PROCESSANDO, vel = null, eta = null) }
                    }
                    else -> {
                        REGEX_ITEM.find(linha)?.let { m ->
                            mudar(id) { it.copy(item = "${m.groupValues[1]}/${m.groupValues[2]}") }
                        }
                        if (progresso >= 0f && linha.startsWith("[download]") && "%" in linha) {
                            val vel = REGEX_VEL.find(linha)?.groupValues?.get(1)
                            if (progresso - ultimoLog >= 10f || progresso >= 100f) {
                                ultimoLog = progresso
                                Registro.i("[$id]   ${"%5.1f".format(progresso)}%  ${vel ?: ""}  faltam ${eta}s")
                            }
                            mudar(id) { it.copy(status = Status.BAIXANDO, pct = progresso, eta = eta.takeIf { e -> e > 0 }, vel = vel) }
                        } else if (linha.startsWith("[")) {
                            Registro.d("[$id] $linha")
                        }
                    }
                }
            }
            } catch (e: Exception) {
                // X / Pinterest com post só de imagem: o yt-dlp não acha vídeo, então baixa as imagens
                if (foiCancelado(id) || Midia.site(urlReal) == null || !Midia.semVideo(e.message)) throw e
                Registro.i("[$id] o yt-dlp não achou vídeo; procurando imagens do post…")
                baixarImagens(e)
            }
            if (foiCancelado(id)) throw InterruptedException("Cancelado")

            // copia tudo que ficou na pasta temporária para Download/Baixador
            mudar(id) { it.copy(status = Status.PROCESSANDO, vel = null, eta = null) }
            val prontos = pasta.walkTopDown().filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                .sortedBy { it.extension.lowercase() in setOf("srt", "vtt") }.toList()  // vídeo/música primeiro
            if (prontos.isEmpty()) error("O yt-dlp terminou, mas nenhum arquivo foi gerado.")
            val salvos = prontos.map { Salvar.publicar(ctx, it) }
            mudar(id) { it.copy(status = Status.CONCLUIDO, pct = 100f, arquivos = salvos, fim = agora()) }
            if (Quebra.ehYoutube(job.url)) Quebra.anotar(ctx, ok = true)
            _jobs.value.find { it.id == id }?.let { j ->
                Notificacoes.concluido(ctx, j, salvos.firstOrNull())  // o 1º é o vídeo/música
            }
            Registro.i("[$id] ✔ concluído em ${(agora() - job.inicio) / 1000}s (${salvos.size} arquivo(s))")
        } catch (t: Throwable) {
            if (foiCancelado(id)) {
                Registro.i("[$id] ✖ cancelado")
                mudar(id) { it.copy(status = Status.CANCELADO, vel = null, eta = null, fim = agora()) }
            } else {
                val msg = limparErro(t.message ?: t.toString())
                val dica = diagnostico(msg, ctx)
                if (Quebra.ehYoutube(job.url)) Quebra.anotar(ctx, ok = false, msg = msg)
                Registro.e("[$id] ✖ erro: $msg")
                dica?.let { Registro.e("[$id]   dica: $it") }
                Registro.d("[$id] detalhes: ${t.stackTraceToString().take(2000)}")
                mudar(id) { it.copy(status = Status.ERRO, erro = msg, dica = dica, vel = null, eta = null, fim = agora()) }
                _jobs.value.find { it.id == id }?.let { Notificacoes.erro(ctx, it) }
            }
        } finally {
            synchronized(cancelados) { cancelados -= id }
            pasta.deleteRecursively()
            despachar(ctx)
        }
    }

    private fun limparErro(bruto: String): String {
        val linhas = bruto.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val erro = linhas.lastOrNull { it.startsWith("ERROR:") } ?: linhas.lastOrNull() ?: "Erro desconhecido"
        return erro.removePrefix("ERROR:").trim().take(400)
    }

    private fun diagnostico(msg: String, ctx: Context): String? {
        val dicas = mutableListOf<String>()
        val temCookies = Cookies.arquivo(ctx).isFile
        when {
            "confirm your age" in msg || "inappropriate for some users" in msg || "age-restricted" in msg ->
                dicas += if (temCookies) "vídeo com restrição de idade: ative \"Usar cookies.txt\" e tente de novo"
                         else "vídeo com restrição de idade: carregue um cookies.txt de uma conta 18+ e tente de novo"
            "not a bot" in msg ->
                dicas += "o YouTube desconfiou de robô: use o cookies.txt, espere um pouco ou baixe menos vídeos ao mesmo tempo"
            "Sign in" in msg || "--cookies" in msg ->
                dicas += "o YouTube pediu login: carregue um cookies.txt e tente de novo"
        }
        if ("cookies" in msg.lowercase() && ("expired" in msg || "no longer valid" in msg))
            dicas += "os cookies expiraram: exporte um cookies.txt novo e carregue de novo"
        if (Quebra.ehQuebra(msg))
            dicas += "o YouTube parece ter mudado algo: o app já está atualizando o yt-dlp sozinho; tente de novo em alguns minutos"
        if (("twitter" in msg.lowercase() || "x.com" in msg) && ("login" in msg.lowercase() || "NSFW" in msg || "age" in msg))
            dicas += "esse post do X exige login: abra no navegador logado; posts sensíveis não baixam sem conta"
        if ("Unable to resolve host" in msg || "Failed to resolve" in msg || "Network is unreachable" in msg)
            dicas += "sem internet: confira a conexão"
        return dicas.distinct().joinToString("; ").ifEmpty { null }
    }
}
