package com.baixador.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.mapper.VideoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/**
 * Menu que aparece por cima do YouTube ao tocar em "Compartilhar → Baixar vídeo":
 * escolhe vídeo ou áudio e a qualidade (com o tamanho de cada uma) e baixa em segundo plano.
 */
class ShareActivity : ComponentActivity() {
    private val pedirNotificacao = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
    ) { ok -> Registro.i("permissão de notificação: ${if (ok) "concedida" else "negada"}") }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val texto = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val urls = REGEX_LINK.findAll(texto).map { it.value }.distinct().toList()
        if (urls.isEmpty()) {
            Registro.w("compartilhamento sem link: $texto")
            Toast.makeText(this, "Nenhum link de vídeo encontrado", Toast.LENGTH_SHORT).show()
            finish(); return
        }
        Registro.i("menu de compartilhar aberto: ${urls.joinToString(" ")}")
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) pedirNotificacao.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            TemaBaixador {
                MenuCompartilhar(
                    urls = urls,
                    aoBaixar = { opcoes ->
                        Fila.adicionar(applicationContext, urls, opcoes)
                        Toast.makeText(
                            this,
                            if (Notificacoes.ativadas(this)) "Baixando… acompanhe pela notificação"
                            else "Baixando… (ative as notificações do app para ver o progresso)",
                            Toast.LENGTH_LONG
                        ).show()
                        finish()
                    },
                    aoAbrirApp = {
                        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        Fila.compartilhados.value = urls.joinToString("\n")
                        finish()
                    },
                    aoFechar = { finish() },
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------

internal data class Qualidade(val altura: Int, val bytes: Long?, val fps: Int)

internal data class Resumo(
    val titulo: String?,
    val canal: String?,
    val duracao: Int,
    val thumb: String?,
    val qualidades: List<Qualidade>,
    val audioBytes: Long?,
)

internal sealed interface Analise {
    data object Carregando : Analise
    data class Imagens(val post: Midia.Post) : Analise
    data class Pronta(val r: Resumo) : Analise
    data class Falhou(val msg: String) : Analise
}

private data class OpcaoAudio(val formato: String, val kbps: Int, val nome: String, val detalhe: String)

private val AUDIOS = listOf(
    OpcaoAudio("mp3", 320, "MP3", "320 kbps · melhor"),
    OpcaoAudio("mp3", 192, "MP3", "192 kbps · recomendado"),
    OpcaoAudio("mp3", 128, "MP3", "128 kbps · menor"),
    OpcaoAudio("m4a", 0, "M4A", "original, sem reconverter"),
)

private val GENERICAS = listOf(2160, 1440, 1080, 720, 480, 360).map { Qualidade(it, null, 0) }

private fun tamanho(b: Long?): String? {
    if (b == null || b <= 0) return null
    val mb = b / 1_048_576.0
    return if (mb >= 1024) String.format(Locale("pt", "BR"), "%.2f GB", mb / 1024)
    else String.format(Locale("pt", "BR"), if (mb < 10) "%.1f MB" else "%.0f MB", mb)
}

private fun rotulo(h: Int) = when {
    h >= 2160 -> "4K"; h >= 1440 -> "2K"; h >= 1080 -> "Full HD"; h >= 720 -> "HD"; else -> null
}

private fun duracao(s: Int): String =
    if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)

private fun resumir(info: VideoInfo): Resumo {
    val fmts = info.formats.orEmpty()
    fun tam(f: com.yausername.youtubedl_android.mapper.VideoFormat) =
        f.fileSize.takeIf { it > 0 } ?: f.fileSizeApproximate.takeIf { it > 0 }

    // melhor áudio (o mesmo que o download vai escolher: m4a primeiro)
    val audios = fmts.filter { it.acodec != null && it.acodec != "none" && (it.vcodec == null || it.vcodec == "none") }
    val melhorAudio = audios.filter { it.ext == "m4a" }.maxByOrNull { it.abr }
        ?: audios.maxByOrNull { it.abr }
    val audioBytes = melhorAudio?.let(::tam)

    val videos = fmts.filter { it.vcodec != null && it.vcodec != "none" && it.height >= 144 }
    val qualidades = videos.groupBy { it.height }.map { (h, lista) ->
        val escolhido = lista.filter { it.ext == "mp4" }.maxByOrNull { it.tbr } ?: lista.maxByOrNull { it.tbr }!!
        val vb = tam(escolhido)
        val soVideo = escolhido.acodec == null || escolhido.acodec == "none"
        Qualidade(h, vb?.let { if (soVideo) it + (audioBytes ?: 0) else it }, lista.maxOf { it.fps })
    }.sortedByDescending { it.altura }

    return Resumo(info.title, info.uploader, info.duration, info.thumbnail, qualidades, audioBytes)
}

private suspend fun analisar(ctx: android.content.Context, url: String): Analise = withContext(Dispatchers.IO) {
    try {
        val pronto = withTimeoutOrNull(90_000) { Motor.estado.first { it is Motor.Estado.Pronto || it is Motor.Estado.Falhou } }
        if (pronto !is Motor.Estado.Pronto) return@withContext Analise.Falhou("o yt-dlp ainda não está pronto")
        val urlReal = Midia.normalizar(url)
        val pedido = YoutubeDLRequest(urlReal).apply {
            addOption("--no-playlist")
            addOption("--remote-components", "ejs:github")
            val c = Cookies.arquivo(ctx)
            if (Config.usarCookies && c.isFile) addOption("--cookies", c.absolutePath)
        }
        val t0 = System.currentTimeMillis()
        val info = try {
            YoutubeDL.getInstance().getInfo(pedido)
        } catch (e: Exception) {
            // X / Pinterest só com imagem
            if (Midia.site(urlReal) != null && Midia.semVideo(e.message)) {
                val post = runCatching { Midia.imagens(urlReal) }.getOrNull()
                if (post != null && post.imagens.isNotEmpty()) return@withContext Analise.Imagens(post)
            }
            throw e
        }
        val r = resumir(info)
        Registro.i("qualidades de \"${r.titulo}\": ${r.qualidades.joinToString { "${it.altura}p" }} (${System.currentTimeMillis() - t0} ms)")
        Analise.Pronta(r)
    } catch (t: Throwable) {
        val linhas = (t.message ?: t.toString()).lines().map { it.trim() }.filter { it.isNotEmpty() }
        val msg = (linhas.lastOrNull { it.startsWith("ERROR:") } ?: linhas.lastOrNull() ?: "erro").removePrefix("ERROR:").trim()
        Registro.w("não consegui ler as qualidades: $msg")
        Analise.Falhou(msg.take(250))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MenuCompartilhar(
    urls: List<String>,
    aoBaixar: (Opcoes) -> Unit,
    aoAbrirApp: () -> Unit,
    aoFechar: () -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val unico = urls.size == 1
    var analise by remember { mutableStateOf<Analise>(if (unico) Analise.Carregando else Analise.Falhou("")) }
    LaunchedEffect(Unit) { if (unico) analise = analisar(ctx, urls.first()) }
    ModalBottomSheet(
        onDismissRequest = aoFechar,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Cor.painel,
        scrimColor = Color(0x99000000),
    ) {
        CorpoMenu(urls, analise, aoBaixar, aoAbrirApp)
    }
}

@Composable
internal fun CorpoMenu(
    urls: List<String>,
    analise: Analise,
    aoBaixar: (Opcoes) -> Unit,
    aoAbrirApp: () -> Unit,
    audioInicial: Boolean = Config.audio,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val unico = urls.size == 1

    var audio by remember { mutableStateOf(audioInicial) }
    var altura by remember { mutableIntStateOf(Config.qualidade.toIntOrNull() ?: 1080) }
    var opAudio by remember {
        mutableStateOf(AUDIOS.firstOrNull { it.formato == Config.audioFormato && (it.formato == "m4a" || it.kbps == Config.audioKbps) } ?: AUDIOS[1])
    }

    var zip by remember { mutableStateOf(Config.zipImagens) }
    val resumo = (analise as? Analise.Pronta)?.r
    val soImagem = (analise as? Analise.Imagens)?.post
    val site = if (unico) Midia.site(urls.first()) else null
    val qualidades = resumo?.qualidades?.takeIf { it.isNotEmpty() } ?: GENERICAS
    // se a qualidade lembrada não existe neste vídeo, pega a mais próxima abaixo
    LaunchedEffect(qualidades) {
        if (qualidades.none { it.altura == altura })
            altura = qualidades.firstOrNull { it.altura <= altura }?.altura ?: qualidades.last().altura
    }

    val tamanhoEscolhido: String? = if (audio) {
        val d = resumo?.duracao ?: 0
        if (opAudio.formato == "m4a") tamanho(resumo?.audioBytes)
        else if (d > 0) tamanho(d.toLong() * opAudio.kbps * 1000 / 8) else null
    } else tamanho(qualidades.firstOrNull { it.altura == altura }?.bytes)

    CompositionLocalProvider(LocalContentColor provides Cor.texto) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(bottom = 18.dp).navigationBarsPadding()
        ) {
            // cabeçalho: miniatura + título
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.width(128.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).background(Cor.campo)) {
                    val thumb = soImagem?.imagens?.firstOrNull()?.let { it.substringBefore("&name=orig") + if ("pbs.twimg.com" in it) "&name=small" else "" }
                        ?: soImagem?.let { it.alternativas.values.firstOrNull() }
                        ?: resumo?.thumb ?: if (unico) miniaturaYt(urls.first()) else null
                    if (thumb != null) AsyncImage(thumb, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    resumo?.duracao?.takeIf { it > 0 }?.let {
                        Text(
                            duracao(it), fontSize = 10.sp, color = Color.White,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                                .background(Color(0xCC000000), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 1.dp)
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when {
                            !unico -> "${urls.size} vídeos"
                            soImagem != null -> soImagem.titulo ?: "Imagem"
                            resumo?.titulo != null -> resumo.titulo
                            analise is Analise.Carregando -> "Carregando informações…"
                            else -> "Vídeo"
                        },
                        fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 3, overflow = TextOverflow.Ellipsis
                    )
                    (resumo?.canal ?: site?.nome)?.let { Text(it, color = Cor.apagado, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
            }

            if (soImagem != null) {
                Spacer(Modifier.height(16.dp))
                Text(
                    "📷 Este post tem ${if (soImagem.imagens.size == 1) "1 imagem" else "${soImagem.imagens.size} imagens"}. " +
                        "Ela${if (soImagem.imagens.size > 1) "s" else ""} vai${if (soImagem.imagens.size > 1) "o" else ""} em tamanho original.",
                    color = Cor.texto, fontSize = 14.sp
                )
                if (soImagem.imagens.size > 1) {
                    Spacer(Modifier.height(8.dp))
                    LinhaSwitch("Juntar num arquivo .zip", zip) { zip = it; Config.zipImagens = it }
                }
            } else {
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Aba("Vídeo", Icons.Default.Movie, !audio, Modifier.weight(1f)) { audio = false }
                Aba("Áudio", Icons.Default.MusicNote, audio, Modifier.weight(1f)) { audio = true }
            }

            Spacer(Modifier.height(12.dp))
            when (val a = analise) {
                Analise.Carregando -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = Cor.laranja)
                    Spacer(Modifier.width(8.dp))
                    Text("Buscando as qualidades disponíveis…", color = Cor.apagado, fontSize = 12.sp)
                }
                is Analise.Falhou -> if (a.msg.isNotBlank()) Text(
                    "Não consegui ler as qualidades deste vídeo (${a.msg}). Você ainda pode baixar.",
                    color = Cor.laranja2, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp)
                )
                else -> {}
            }

            if (!audio) {
                qualidades.forEach { q ->
                    Opcao(
                        titulo = "${q.altura}p" + if (q.fps > 30) q.fps.toString() else "",
                        selo = rotulo(q.altura),
                        detalhe = tamanho(q.bytes),
                        selecionada = altura == q.altura,
                    ) { altura = q.altura }
                }
            } else {
                AUDIOS.forEach { o ->
                    val d = resumo?.duracao ?: 0
                    val est = if (o.formato == "m4a") tamanho(resumo?.audioBytes)
                              else if (d > 0) tamanho(d.toLong() * o.kbps * 1000 / 8) else null
                    Opcao(titulo = o.nome, selo = null, detalhe = listOfNotNull(o.detalhe, est?.let { "~$it" }).joinToString(" · "),
                          selecionada = opAudio == o) { opAudio = o }
                }
            }

            }  // fim das opções de vídeo/áudio

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    Config.audio = audio
                    if (!audio) Config.qualidade = altura.toString()
                    else { Config.audioFormato = opAudio.formato; if (opAudio.kbps > 0) Config.audioKbps = opAudio.kbps }
                    val cookiesOk = Cookies.info(ctx)?.isSuccess == true
                    aoBaixar(
                        Opcoes(
                            audio = audio,
                            qualidade = altura.toString(),
                            legendas = Config.legendas,
                            playlist = false,
                            cookies = Config.usarCookies && cookiesOk,
                            audioFormato = opAudio.formato,
                            audioKbps = opAudio.kbps.takeIf { it > 0 } ?: 192,
                            soImagem = soImagem != null,
                            zip = zip && (soImagem?.imagens?.size ?: 0) > 1,
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
            ) {
                Icon(Icons.Default.Download, null); Spacer(Modifier.width(8.dp))
                Text(
                    if (soImagem != null) (if (soImagem.imagens.size > 1) "Baixar ${soImagem.imagens.size} imagens" + (if (zip) " (.zip)" else "") else "Baixar imagem")
                    else "Baixar" + (tamanhoEscolhido?.let { " · $it" } ?: ""),
                    fontWeight = FontWeight.SemiBold, fontSize = 16.sp
                )
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Salva em Download/Baixador", color = Cor.fraco, fontSize = 12.sp, modifier = Modifier.weight(1f))
                TextButton(onClick = aoAbrirApp) { Text("Abrir o app") }
            }
        }
    }
}

private fun miniaturaYt(url: String): String? =
    Regex("""(?:v=|youtu\.be/|shorts/|embed/|live/)([\w-]{11})""").find(url)?.groupValues?.get(1)
        ?.let { "https://i.ytimg.com/vi/$it/mqdefault.jpg" }

@Composable
private fun Aba(texto: String, icone: ImageVector, ativa: Boolean, modifier: Modifier, aoClicar: () -> Unit) {
    val forma = RoundedCornerShape(12.dp)
    Row(
        modifier.height(46.dp).clip(forma)
            .background(if (ativa) Cor.laranja.copy(alpha = .16f) else Cor.campo)
            .border(1.5.dp, if (ativa) Cor.laranja else Cor.linha, forma)
            .clickable(onClick = aoClicar),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icone, null, tint = if (ativa) Cor.laranja else Cor.apagado, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(texto, color = if (ativa) Cor.texto else Cor.apagado, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun Opcao(titulo: String, selo: String?, detalhe: String?, selecionada: Boolean, aoClicar: () -> Unit) {
    val forma = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(forma)
            .background(if (selecionada) Cor.laranja.copy(alpha = .10f) else Cor.campo)
            .border(1.dp, if (selecionada) Cor.laranja else Cor.linha, forma)
            .clickable(onClick = aoClicar).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(titulo, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        selo?.let {
            Spacer(Modifier.width(8.dp))
            Text(
                it, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Cor.laranja2,
                modifier = Modifier.background(Color(0xFF2A1A10), RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        Spacer(Modifier.weight(1f))
        detalhe?.let { Text(it, color = Cor.apagado, fontSize = 13.sp) }
        Spacer(Modifier.width(10.dp))
        RadioButton(selected = selecionada, onClick = aoClicar, modifier = Modifier.size(20.dp))
    }
}
