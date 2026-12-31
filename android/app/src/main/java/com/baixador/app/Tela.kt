package com.baixador.app

import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import kotlinx.coroutines.launch

private val QUALIDADES = listOf(
    "max" to "Melhor disponível", "2160" to "Até 4K", "1440" to "Até 1440p", "1080" to "Até 1080p",
    "720" to "Até 720p", "480" to "Até 480p", "360" to "Até 360p",
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TelaPrincipal() {
    val ctx = LocalContext.current
    val jobs by Fila.jobs.collectAsStateWithLifecycle()
    val motor by Motor.estado.collectAsStateWithLifecycle()
    val compartilhado by Fila.compartilhados.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val escopo = rememberCoroutineScope()

    var links by rememberSaveable { mutableStateOf("") }
    var audio by remember { mutableStateOf(Config.audio) }
    var qualidade by remember { mutableStateOf(Config.qualidade) }
    var paralelos by remember { mutableIntStateOf(Config.paralelos) }
    var legendas by remember { mutableStateOf(Config.legendas) }
    var playlist by remember { mutableStateOf(Config.playlist) }
    var usarCookies by remember { mutableStateOf(Config.usarCookies) }
    var cookiesInfo by remember { mutableStateOf(Cookies.info(ctx)) }
    var mostrarLogs by remember { mutableStateOf(false) }
    var mostrarAjuda by remember { mutableStateOf(false) }
    var notifAtivas by remember { mutableStateOf(Notificacoes.ativadas(ctx)) }
    val quebradoDesde by Quebra.desde.collectAsStateWithLifecycle()
    val atualizacao by Atualizacao.estado.collectAsStateWithLifecycle()
    val avisoRemoto by Atualizacao.avisoRemoto.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { notifAtivas = Notificacoes.ativadas(ctx) }

    LaunchedEffect(compartilhado) {
        compartilhado?.let {
            links = (if (links.isBlank()) "" else links.trim() + "\n") + it
            Fila.compartilhados.value = null
            snackbar.showSnackbar("Link recebido. Confira as opções e toque em Baixar.")
        }
    }

    val urls = remember(links) { REGEX_LINK.findAll(links).map { it.value }.distinct().toList() }
    val cookiesOk = cookiesInfo?.isSuccess == true

    val escolherCookies = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val msg = try {
            val texto = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            val info = Cookies.salvar(ctx, texto)
            usarCookies = true; Config.usarCookies = true
            "cookies.txt carregado: ${info.youtube} cookies do YouTube"
        } catch (e: Cookies.Invalido) {
            Registro.w("cookies.txt recusado: ${e.message}"); e.message ?: "Arquivo inválido"
        } catch (e: Exception) {
            Registro.e("erro ao ler cookies.txt: ${e.message}", e); "Não consegui ler o arquivo: ${e.message}"
        }
        cookiesInfo = Cookies.info(ctx)
        escopo.launch { snackbar.showSnackbar(msg) }
    }

    Scaffold(
        containerColor = Cor.fundo,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Cor.fundo),
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(38.dp).clip(RoundedCornerShape(11.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFFEC5C1E), Color(0xFFC83E0E)))),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                painterResource(R.drawable.personagem), null,
                                modifier = Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("Baixar Vídeos", fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            EstadoMotor(motor)
                        }
                    }
                },
                actions = {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { Pastas.abrir(ctx) }) { Icon(Icons.Default.Folder, "Abrir pasta dos downloads") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Mais opções") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text("Atualizar yt-dlp") }, onClick = {
                            menu = false; Motor.atualizar(ctx)
                            escopo.launch { snackbar.showSnackbar("Procurando atualização do yt-dlp…") }
                        })
                        DropdownMenuItem(text = { Text("Procurar versão nova do app") }, onClick = {
                            menu = false; Atualizacao.verificar(ctx, forcar = true)
                            escopo.launch { snackbar.showSnackbar("Procurando versão nova no GitHub…") }
                        })
                        DropdownMenuItem(text = { Text("Abrir pasta Download/Baixador") }, onClick = { menu = false; Pastas.abrir(ctx) })
                        DropdownMenuItem(text = { Text("Configurar notificações") }, onClick = { menu = false; Notificacoes.abrirConfiguracoes(ctx) })
                        DropdownMenuItem(text = { Text("Ver logs") }, onClick = { menu = false; mostrarLogs = true })
                    }
                }
            )
        }
    ) { pad ->
        LazyColumn(
            Modifier.fillMaxSize().padding(pad),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            atualizacao.let { a ->
                if (a !is Atualizacao.Estado.Nada) item { FaixaAtualizacao(a) { Atualizacao.baixarEInstalar(ctx) } }
            }
            quebradoDesde?.let { desde ->
                item {
                    Faixa(
                        "⚠ O download do YouTube parou de funcionar",
                        "O YouTube mudou algo do lado dele (não é problema no seu celular nem no vídeo). O app já está atualizando o yt-dlp e procurando versão nova no GitHub; tente de novo daqui a pouco. Desde " +
                            java.text.SimpleDateFormat("dd/MM HH:mm", java.util.Locale("pt", "BR")).format(java.util.Date(desde)) + ".",
                        Color(0xFFFFD24D), Color(0x1AFFC400), Color(0x73FFC400)
                    )
                }
            }
            avisoRemoto?.let { item { Faixa("Aviso", it, Color(0xFFFFD24D), Color(0x1AFFC400), Color(0x73FFC400)) } }
            if (!notifAtivas) item {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Color(0xFF2A1A10))
                        .border(1.dp, Color(0xFF5A3A22), RoundedCornerShape(14.dp)).padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.NotificationsOff, null, tint = Cor.laranja2)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "As notificações do app estão desligadas, por isso o progresso não aparece fora do app.",
                        fontSize = 13.sp, color = Cor.texto, modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = { Notificacoes.abrirConfiguracoes(ctx) }) { Text("Ativar") }
                }
            }

            item {
                Painel {
                    val clip = LocalClipboardManager.current
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Links (um por linha)", color = Cor.apagado, fontSize = 13.sp, modifier = Modifier.weight(1f))
                        Text(if (urls.size == 1) "1 link" else "${urls.size} links", color = Cor.apagado, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = links, onValueChange = { links = it },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                        placeholder = { Text("https://youtu.be/…\nhttps://x.com/…/status/…\nhttps://pin.it/…", color = Cor.fraco) },
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace, fontSize = 13.sp),
                        shape = RoundedCornerShape(10.dp),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = {
                            clip.getText()?.text?.takeIf { it.isNotBlank() }?.let {
                                links = (if (links.isBlank()) "" else links.trim() + "\n") + it.trim()
                            }
                        }) {
                            Icon(Icons.Default.ContentPaste, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Colar")
                        }
                        if (links.isNotEmpty()) TextButton(onClick = { links = "" }) { Text("Limpar") }
                    }

                    Rotulo("Formato")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(!audio, { audio = false; Config.audio = false }, { Text("Vídeo (mp4)") })
                        FilterChip(audio, { audio = true; Config.audio = true }, { Text("Só áudio (mp3)") })
                    }

                    if (!audio) {
                        Rotulo("Qualidade")
                        var aberto by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { aberto = true }, shape = RoundedCornerShape(10.dp)) {
                                Text(QUALIDADES.first { it.first == qualidade }.second + "  ▾")
                            }
                            DropdownMenu(aberto, { aberto = false }) {
                                QUALIDADES.forEach { (v, nome) ->
                                    DropdownMenuItem(text = { Text(nome) }, onClick = {
                                        qualidade = v; Config.qualidade = v; aberto = false
                                    })
                                }
                            }
                        }
                    }

                    Rotulo("Downloads ao mesmo tempo")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        (1..4).forEach { n ->
                            FilterChip(paralelos == n, { paralelos = n; Config.paralelos = n }, { Text("$n") })
                        }
                    }

                    Spacer(Modifier.height(6.dp))
                    LinhaSwitch("Baixar a playlist inteira quando o link tiver uma", playlist) { playlist = it; Config.playlist = it }
                    LinhaSwitch("Baixar legendas (pt / en)", legendas) { legendas = it; Config.legendas = it }

                    Spacer(Modifier.height(8.dp))
                    CaixaCookies(
                        info = cookiesInfo, usar = usarCookies,
                        aoUsar = { usarCookies = it; Config.usarCookies = it },
                        aoCarregar = { escolherCookies.launch(arrayOf("text/plain", "application/json", "*/*")) },
                        aoRemover = { Cookies.remover(ctx); cookiesInfo = Cookies.info(ctx) },
                        aoAjuda = { mostrarAjuda = true },
                    )

                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            val n = Fila.adicionar(
                                ctx, urls,
                                Opcoes(audio, qualidade, legendas, playlist, cookies = usarCookies && cookiesOk)
                            )
                            links = ""
                            escopo.launch {
                                snackbar.showSnackbar(
                                    if (Motor.pronto) "$n link(s) na fila"
                                    else "$n link(s) na fila. Eles começam assim que o yt-dlp terminar de iniciar."
                                )
                            }
                        },
                        enabled = urls.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Default.Download, null); Spacer(Modifier.width(8.dp))
                        Text(if (urls.size > 1) "Baixar ${urls.size} links" else "Baixar", fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            item {
                val ativos = jobs.count { it.status.ativo }
                val naFila = jobs.count { it.status == Status.FILA }
                val ok = jobs.count { it.status == Status.CONCLUIDO }
                val erros = jobs.count { it.status == Status.ERRO }
                Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Fila", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                    Spacer(Modifier.width(10.dp))
                    if (jobs.isNotEmpty()) Text(
                        "$ativos baixando · $naFila na fila · $ok ok" + if (erros > 0) " · $erros erro" else "",
                        color = Cor.apagado, fontSize = 12.sp, modifier = Modifier.weight(1f)
                    ) else Spacer(Modifier.weight(1f))
                }
                if (jobs.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (ativos + naFila > 0) OutlinedButton(onClick = { Fila.cancelarTodos() }) { Text("Cancelar todos", fontSize = 13.sp) }
                    if (jobs.any { it.status.finalizado }) OutlinedButton(onClick = { Fila.limparFinalizados() }) { Text("Limpar finalizados", fontSize = 13.sp) }
                    if (jobs.any { it.status == Status.CONCLUIDO }) OutlinedButton(onClick = { Pastas.abrir(ctx) }) {
                        Icon(Icons.Default.Folder, null, Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Pasta", fontSize = 13.sp)
                    }
                }
            }

            if (jobs.isEmpty()) item {
                Box(
                    Modifier.fillMaxWidth().border(1.dp, Cor.linha, RoundedCornerShape(14.dp)).padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "Nenhum download ainda.\nCole links do YouTube, X ou Pinterest acima, ou use Compartilhar → \"Baixar vídeo\" nesses apps.",
                        color = Cor.fraco, fontSize = 13.sp
                    )
                }
            }

            items(jobs.asReversed(), key = { it.id }) { job ->
                ItemJob(job, aoRepetir = { Fila.repetir(ctx, job.id, usarCookies && cookiesOk) })
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (mostrarLogs) TelaLogs { mostrarLogs = false }
    if (mostrarAjuda) AjudaCookies { mostrarAjuda = false }
}

@Composable
private fun EstadoMotor(e: Motor.Estado) {
    val (cor, texto) = when (e) {
        Motor.Estado.Iniciando -> Cor.laranja2 to "iniciando yt-dlp…"
        is Motor.Estado.Atualizando -> Cor.info to "atualizando yt-dlp…"
        is Motor.Estado.Pronto -> Cor.ok to "yt-dlp ${e.versao ?: ""}"
        is Motor.Estado.Falhou -> Cor.erro to "yt-dlp com erro (veja os logs)"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(50)).background(cor))
        Spacer(Modifier.width(5.dp))
        Text(texto, fontSize = 11.sp, color = Cor.apagado)
    }
}

@Composable
private fun Painel(conteudo: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Cor.painel)
            .border(1.dp, Cor.linha, RoundedCornerShape(16.dp)).padding(14.dp),
        content = conteudo
    )
}

@Composable
private fun Rotulo(t: String) {
    Text(t, color = Cor.apagado, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
}

@Composable
internal fun LinhaSwitch(texto: String, valor: Boolean, enabled: Boolean = true, aoMudar: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(texto, fontSize = 14.sp, color = if (enabled) Cor.texto else Cor.fraco, modifier = Modifier.weight(1f))
        Switch(valor, aoMudar, enabled = enabled)
    }
}

@Composable
internal fun CaixaCookies(
    info: Result<Cookies.Info>?, usar: Boolean, aoUsar: (Boolean) -> Unit,
    aoCarregar: () -> Unit, aoRemover: () -> Unit, aoAjuda: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Cor.campo)
            .border(1.dp, Cor.linha, RoundedCornerShape(12.dp)).padding(12.dp)
    ) {
        Text("Cookies (vídeos com idade / login)", color = Cor.apagado, fontSize = 12.sp)
        Spacer(Modifier.height(6.dp))
        AvisoContaSecundaria()
        Spacer(Modifier.height(8.dp))
        val (cor, status) = when {
            info == null -> Cor.apagado to "Nenhum cookies.txt carregado"
            info.isFailure -> Cor.erro to (info.exceptionOrNull()?.message ?: "Arquivo inválido")
            else -> {
                val i = info.getOrThrow()
                val dias = i.expira?.let { ((it * 1000 - System.currentTimeMillis()) / 86_400_000).toInt() }
                Cor.ok to ("✓ ${i.youtube} cookies do YouTube" + (dias?.let { " · expira em $it dia${if (it == 1) "" else "s"}" } ?: ""))
            }
        }
        Text(status, color = cor, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton(onClick = aoCarregar, contentPadding = PaddingValues(horizontal = 12.dp)) {
                Text(if (info == null) "Carregar cookies.txt" else "Trocar", fontSize = 13.sp)
            }
            if (info != null) OutlinedButton(onClick = aoRemover, contentPadding = PaddingValues(horizontal = 12.dp)) { Text("Remover", fontSize = 13.sp) }
            TextButton(onClick = aoAjuda) { Text("Como exportar?", fontSize = 13.sp) }
        }
        if (info?.isSuccess == true) LinhaSwitch("Usar cookies.txt nos downloads", usar, aoMudar = aoUsar)
    }
}

@Composable
internal fun Faixa(titulo: String, texto: String, corTitulo: Color, fundo: Color, borda: Color, acao: (@Composable () -> Unit)? = null) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(fundo)
            .border(1.dp, borda, RoundedCornerShape(14.dp)).padding(12.dp)
    ) {
        Text(titulo, color = corTitulo, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Spacer(Modifier.height(3.dp))
        Text(texto, color = Cor.texto, fontSize = 13.sp, lineHeight = 18.sp)
        acao?.let { Spacer(Modifier.height(6.dp)); it() }
    }
}

@Composable
internal fun FaixaAtualizacao(a: Atualizacao.Estado, aoAtualizar: () -> Unit) {
    val azul = Color(0xFF7CC4FF)
    val (titulo, texto, botao) = when (a) {
        is Atualizacao.Estado.Disponivel -> Triple("Nova versão ${a.nova.versao} disponível", a.nova.novidades, "Baixar e instalar")
        is Atualizacao.Estado.Baixando -> Triple("Baixando a versão ${a.nova.versao}… ${a.pct?.let { "$it%" } ?: ""}", a.nova.novidades, null)
        is Atualizacao.Estado.Pronta -> Triple("Versão ${a.nova.versao} pronta para instalar", "Toque em Instalar e confirme na tela do Android. Na 1ª vez, o Android pede para permitir instalar apps do Baixar Vídeos.", "Instalar")
        is Atualizacao.Estado.Falhou -> Triple("Não consegui baixar a atualização", a.erro, if (a.nova != null) "Tentar de novo" else null)
        Atualizacao.Estado.Nada -> return
    }
    Faixa(titulo, texto.ifBlank { "Correções e melhorias." }, azul, Color(0x1A50B4FF), Color(0x7350B4FF)) {
        if (a is Atualizacao.Estado.Baixando) {
            LinearProgressIndicator(
                progress = { (a.pct ?: 0) / 100f }, modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = azul, trackColor = Color(0x3350B4FF)
            )
        } else if (botao != null) {
            Button(onClick = aoAtualizar, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2B6CB0), contentColor = Color.White)) { Text(botao) }
        }
    }
}

/** Aviso: o YouTube não permite baixar vídeos e pode (raramente) bloquear a conta do cookies.txt. */
@Composable
private fun AvisoContaSecundaria() {
    Text(
        buildAnnotatedString {
            withStyle(SpanStyle(color = Cor.laranja2, fontWeight = FontWeight.SemiBold)) { append("⚠ Use uma conta secundária. ") }
            append("O YouTube não permite baixar vídeos e, mesmo sendo raro, pode bloquear a conta usada. Crie uma conta só para isso (maior de 18 anos) e exporte o cookies.txt dela.")
        },
        color = Color(0xFFFFD7A8), fontSize = 12.sp, lineHeight = 17.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
            .background(Cor.laranja.copy(alpha = 0.10f))
            .border(1.dp, Cor.laranja.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    )
}

private fun miniatura(url: String): String? =
    Regex("""(?:v=|youtu\.be/|shorts/|embed/|live/)([\w-]{11})""").find(url)?.groupValues?.get(1)
        ?.let { "https://i.ytimg.com/vi/$it/mqdefault.jpg" }

private fun fmtTempo(s: Long?): String? {
    if (s == null || s < 0) return null
    val h = s / 3600; val m = s % 3600 / 60; val x = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, x) else "%d:%02d".format(m, x)
}

@Composable
private fun ItemJob(job: Job, aoRepetir: () -> Unit) {
    val ctx = LocalContext.current
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Cor.painel)
            .border(1.dp, Cor.linha, RoundedCornerShape(14.dp)).padding(12.dp)
    ) {
        Row {
            Box(Modifier.width(112.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Cor.campo)) {
                miniatura(job.url)?.let {
                    AsyncImage(it, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Text(
                    if (job.imagem) "IMG" else if (job.opcoes.audio) "MP3" else "MP4", fontSize = 10.sp, color = Color(0xFFDDDDDD),
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp)
                        .background(Color(0xBB000000), RoundedCornerShape(4.dp)).padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val semTitulo = when (job.status) {
                    Status.FILA -> "Aguardando na fila"
                    Status.ERRO -> "Não foi possível obter o vídeo"
                    Status.CANCELADO -> "Cancelado"
                    else -> "Obtendo informações…"
                }
                Text(
                    job.titulo ?: semTitulo, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = if (job.titulo != null) Cor.texto else Cor.apagado
                )
                Text(job.url, color = Cor.fraco, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(4.dp))
                Selo(job.status)
            }
        }

        Spacer(Modifier.height(10.dp))
        val corBarra = when (job.status) {
            Status.CONCLUIDO -> Cor.ok
            Status.ERRO -> Cor.erro
            Status.CANCELADO -> Cor.fraco
            else -> Cor.laranja
        }
        val indeterminada = job.status == Status.INICIANDO || job.status == Status.PROCESSANDO ||
            (job.status == Status.BAIXANDO && job.pct == null)
        if (indeterminada) LinearProgressIndicator(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)), color = corBarra, trackColor = Cor.campo)
        else LinearProgressIndicator(
            progress = { (if (job.status == Status.CONCLUIDO) 100f else job.pct ?: 0f) / 100f },
            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50)),
            color = corBarra, trackColor = Cor.campo, drawStopIndicator = {}
        )

        val stats = buildList {
            when (job.status) {
                Status.BAIXANDO -> {
                    job.pct?.let { add("%.1f%%".format(it)) }
                    job.vel?.let { add(it) }
                    fmtTempo(job.eta)?.let { add("faltam $it") }
                }
                Status.PROCESSANDO -> add("Juntando / convertendo / salvando…")
                Status.CONCLUIDO -> { job.fim?.let { add("em " + fmtTempo((it - job.inicio) / 1000)) }; add("Download/Baixador") }
                Status.FILA -> add("Aguardando vaga")
                else -> {}
            }
            job.item?.let { add("item $it") }
        }
        if (stats.isNotEmpty()) Text(stats.joinToString("  ·  "), color = Cor.apagado, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
        if (job.status == Status.ERRO) {
            job.erro?.let { Text(it, color = Cor.erro, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            job.dica?.let { Text("💡 $it", color = Cor.erro, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp)) }
        }

        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.End) {
            if (job.status.ativo || job.status == Status.FILA) TextButton(onClick = { Fila.cancelar(job.id) }) { Text("Cancelar") }
            if (job.status == Status.ERRO || job.status == Status.CANCELADO) TextButton(onClick = aoRepetir) { Text("Tentar de novo") }
            if (job.status == Status.CONCLUIDO) TextButton(onClick = { Pastas.abrir(ctx) }) { Text("Abrir pasta") }
            if (job.status == Status.CONCLUIDO && job.arquivos.isNotEmpty())
                TextButton(onClick = { abrir(ctx, job.arquivos.first()) }) { Text(if (job.imagem) "Ver" else if (job.opcoes.audio) "Tocar" else "Assistir") }
        }
    }
}

@Composable
private fun Selo(s: Status) {
    val (cor, fundo) = when (s) {
        Status.BAIXANDO, Status.INICIANDO -> Cor.laranja2 to Color(0xFF2A1A10)
        Status.PROCESSANDO -> Cor.info to Color(0xFF121B2B)
        Status.CONCLUIDO -> Cor.ok to Color(0xFF0F2219)
        Status.ERRO -> Cor.erro to Color(0xFF2A1014)
        else -> Cor.apagado to Cor.campo
    }
    Text(
        s.rotulo, color = cor, fontSize = 11.sp,
        modifier = Modifier.background(fundo, RoundedCornerShape(50)).border(1.dp, cor.copy(alpha = .35f), RoundedCornerShape(50))
            .padding(horizontal = 9.dp, vertical = 2.dp)
    )
}

private fun abrir(ctx: Context, alvo: String) {
    try {
        val uri = Uri.parse(alvo)
        if (uri.scheme != "content") {
            Registro.i("arquivo salvo em $alvo"); return
        }
        val tipo = ctx.contentResolver.getType(uri) ?: "*/*"
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, tipo)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(Intent.createChooser(i, "Abrir com").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    } catch (e: ActivityNotFoundException) {
        Registro.w("nenhum app para abrir $alvo")
    } catch (e: Exception) {
        Registro.e("não consegui abrir $alvo: ${e.message}", e)
    }
}

@Composable
private fun TelaLogs(fechar: () -> Unit) {
    val linhas by Registro.fluxo.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val estado = rememberLazyListState()
    LaunchedEffect(linhas.size) { if (linhas.isNotEmpty()) estado.scrollToItem(linhas.lastIndex) }
    Dialog(fechar, DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Cor.fundo) {
            Column(Modifier.fillMaxSize().systemBarsPadding().padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Logs", fontWeight = FontWeight.Bold, fontSize = 18.sp, modifier = Modifier.weight(1f))
                    TextButton(onClick = {
                        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                        cm.setPrimaryClip(ClipData.newPlainText("Baixador logs", Registro.texto()))
                    }) { Text("Copiar") }
                    TextButton(onClick = fechar) { Text("Fechar") }
                }
                SelectionContainer {
                    LazyColumn(state = estado, modifier = Modifier.fillMaxSize()) {
                        items(linhas) { l ->
                            Text(
                                l, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp,
                                color = when {
                                    " ERRO " in l -> Cor.erro
                                    " AVISO " in l -> Cor.laranja2
                                    " debug " in l -> Cor.fraco
                                    else -> Cor.texto
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AjudaCookies(fechar: () -> Unit) {
    AlertDialog(
        onDismissRequest = fechar,
        confirmButton = { TextButton(onClick = fechar) { Text("Entendi") } },
        title = { Text("Como conseguir o cookies.txt") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Vídeos com restrição de idade só abrem com uma conta logada maior de 18 anos.")
                Text("Use uma conta secundária, criada só para isso: o YouTube não permite baixar vídeos e, mesmo sendo raro, pode bloquear a conta usada.", color = Cor.laranja2, fontWeight = FontWeight.SemiBold)
                Text("1. No PC, instale a extensão \"Get cookies.txt LOCALLY\" no navegador (Brave, Chrome, Edge).")
                Text("2. Abra o youtube.com logado na sua conta secundária 18+ (de preferência numa janela anônima) e clique em Export na extensão.")
                Text("3. Mande o cookies.txt para o celular (Drive, e-mail, WhatsApp para você mesmo ou cabo USB).")
                Text("4. Aqui, toque em \"Carregar cookies.txt\" e escolha o arquivo.")
                Text("O mesmo arquivo usado no Baixador do PC funciona aqui. Quando expirar, exporte de novo.")
                Text("Não compartilhe esse arquivo: ele dá acesso à sua conta.", fontWeight = FontWeight.SemiBold)
            }
        }
    )
}
