package com.baixador.app

import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * X (Twitter) e Pinterest.
 * Vídeos e GIFs vão pelo yt-dlp; quando o post só tem imagem (o yt-dlp responde "no video"),
 * as imagens são baixadas por aqui, em resolução original.
 */
object Midia {
    private const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36"

    private val RE_TWEET = Regex("""(?:twitter|x|fxtwitter|vxtwitter|fixupx)\.com/[^/?#]+/status(?:es)?/(\d+)""", RegexOption.IGNORE_CASE)
    private val RE_PIN = Regex("""pinterest\.[a-z.]+/pin/(?:[^/?#]*--)?(\d+)""", RegexOption.IGNORE_CASE)

    enum class Site(val nome: String) { X("X"), PINTEREST("Pinterest") }

    fun site(url: String): Site? = when {
        RE_TWEET.containsMatchIn(url) -> Site.X
        Regex("""(pinterest\.[a-z.]+/pin/|pin\.it/)""", RegexOption.IGNORE_CASE).containsMatchIn(url) -> Site.PINTEREST
        else -> null
    }

    /** Arruma o link antes de mandar para o yt-dlp (links curtos pin.it, domínios espelho do X). */
    fun normalizar(url: String): String {
        var u = url.trim()
        if (Regex("""//pin\.it/""", RegexOption.IGNORE_CASE).containsMatchIn(u)) {
            u = runCatching { seguirRedirecionamentos(u) }.onFailure {
                Registro.w("não consegui abrir o link curto do Pinterest: ${it.message}")
            }.getOrDefault(u)
        }
        RE_PIN.find(u)?.let { return "https://www.pinterest.com/pin/${it.groupValues[1]}/" }
        RE_TWEET.find(u)?.let { m ->
            val usuario = Regex("""\.com/([^/?#]+)/status""").find(u)?.groupValues?.get(1) ?: "i"
            return "https://x.com/$usuario/status/${m.groupValues[1]}"
        }
        return u
    }

    /** O erro do yt-dlp indica que o post não tem vídeo (só imagem)? */
    fun semVideo(msg: String?): Boolean {
        val m = (msg ?: "").lowercase()
        return listOf("no video", "no media found", "no formats", "unsupported url", "there's no video",
            "requested format is not available", "unable to extract", "no video formats").any { it in m }
    }

    /** [alternativas]: link reserva para cada imagem, caso a versão original não exista. */
    data class Post(val titulo: String?, val imagens: List<String>, val alternativas: Map<String, String> = emptyMap())

    fun imagens(url: String): Post = when (site(url)) {
        Site.X -> imagensX(url)
        Site.PINTEREST -> imagensPinterest(url)
        null -> Post(null, emptyList())
    }

    // --- X -------------------------------------------------------------------------------------

    /** Mesmo token que o site usa: ((id / 1e15) * π).toString(36) sem zeros nem ponto (algoritmo do V8). */
    internal fun tokenX(id: String): String = jsBase36(id.toDouble() / 1e15 * Math.PI).replace(Regex("""(0+|\.)"""), "")

    /** Number.prototype.toString(36) do JavaScript (V8 DoubleToRadixCString) para números positivos. */
    private fun jsBase36(valor: Double): String {
        val dig = "0123456789abcdefghijklmnopqrstuvwxyz"
        var inteiro = Math.floor(valor)
        var frac = valor - inteiro
        var delta = maxOf(0.5 * Math.ulp(valor), java.lang.Double.MIN_VALUE)
        val fracDig = StringBuilder()
        if (frac >= delta) {
            do {
                frac *= 36; delta *= 36
                val d = frac.toInt()
                fracDig.append(dig[d]); frac -= d
                if (frac > 0.5 || (frac == 0.5 && (d and 1) == 1)) {
                    if (frac + delta > 1) {
                        // arredonda para cima, propagando o "vai um"
                        var pos = fracDig.length
                        while (true) {
                            pos--
                            if (pos < 0) { inteiro += 1; fracDig.setLength(0); break }
                            val v = dig.indexOf(fracDig[pos])
                            if (v + 1 < 36) { fracDig.setCharAt(pos, dig[v + 1]); fracDig.setLength(pos + 1); break }
                        }
                        break
                    }
                }
            } while (frac >= delta)
        }
        val intDig = StringBuilder()
        var i = inteiro
        if (i < 1) intDig.append('0')
        while (i >= 1) { intDig.append(dig[(i % 36).toInt()]); i = Math.floor(i / 36) }
        return intDig.reverse().toString() + if (fracDig.isNotEmpty()) ".$fracDig" else ""
    }

    /** X: todas as imagens do post (até 4, ou mais em posts longos) pela API pública do fxtwitter. */
    private fun imagensX(url: String): Post {
        val id = RE_TWEET.find(url)?.groupValues?.get(1) ?: return Post(null, emptyList())
        // fxtwitter -> vxtwitter (aceita posts sensíveis) -> endpoint do próprio X
        for ((nome, fonte) in listOf<Pair<String, (String) -> Post>>("fxtwitter" to ::imagensXFx, "vxtwitter" to ::imagensXVx)) {
            runCatching { fonte(id) }
                .onFailure { Registro.w("X via $nome falhou: ${it.message}") }
                .getOrNull()?.takeIf { it.imagens.isNotEmpty() }?.let { return it }
        }
        return imagensXSyndication(id)
    }

    private fun imagensXFx(id: String): Post = lerFxtwitter(baixarTexto("https://api.fxtwitter.com/status/$id"), id)
        .also { Registro.i("X (fxtwitter): ${it.imagens.size} imagem(ns) no post $id") }

    /** Lê a resposta do fxtwitter (separado para os testes). */
    internal fun lerFxtwitter(json: String, id: String): Post {
        val t = JSONObject(json).optJSONObject("tweet") ?: error("post não encontrado")
        val lista = mutableListOf<String>()
        t.optJSONObject("media")?.optJSONArray("all")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                if (m.optString("type") == "photo") m.optString("url").takeIf { it.isNotBlank() }?.let { lista += original(it) }
            }
        }
        val autor = t.optJSONObject("author")?.optString("screen_name")?.ifBlank { null }
        val texto = t.optString("text").replace(Regex("""\s*https://t\.co/\S+"""), "").trim()
        val titulo = listOfNotNull(autor?.let { "@$it" }, texto.take(80).ifBlank { null }).joinToString(" - ").ifBlank { "post $id" }
        return Post(titulo, lista.distinct())
    }

    private fun imagensXVx(id: String): Post = lerVxtwitter(baixarTexto("https://api.vxtwitter.com/i/status/$id"), id)
        .also { Registro.i("X (vxtwitter): ${it.imagens.size} imagem(ns) no post $id") }

    /** Lê a resposta do vxtwitter (separado para os testes). */
    internal fun lerVxtwitter(json: String, id: String): Post {
        val j = JSONObject(json)
        if (!j.has("tweetID")) error("post não encontrado")
        val lista = mutableListOf<String>()
        j.optJSONArray("media_extended")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                if (m.optString("type") == "image") m.optString("url").takeIf { it.isNotBlank() }?.let { lista += original(it) }
            }
        }
        val autor = j.optString("user_screen_name").ifBlank { null }
        val texto = j.optString("text").replace(Regex("""\s*https://t\.co/\S+"""), "").trim()
        val titulo = listOfNotNull(autor?.let { "@$it" }, texto.take(80).ifBlank { null }).joinToString(" - ").ifBlank { "post $id" }
        return Post(titulo, lista.distinct())
    }

    private fun imagensXSyndication(id: String): Post {
        val api = "https://cdn.syndication.twimg.com/tweet-result?id=$id&lang=pt&token=${tokenX(id)}"
        val json = JSONObject(baixarTexto(api))
        val lista = mutableListOf<String>()
        json.optJSONArray("mediaDetails")?.let { arr ->
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                if (m.optString("type") == "photo") m.optString("media_url_https").takeIf { it.isNotBlank() }?.let { lista += original(it) }
            }
        }
        if (lista.isEmpty()) json.optJSONArray("photos")?.let { arr ->
            for (i in 0 until arr.length()) arr.getJSONObject(i).optString("url").takeIf { it.isNotBlank() }?.let { lista += original(it) }
        }
        val autor = json.optJSONObject("user")?.optString("screen_name")
        val texto = json.optString("text").replace(Regex("""\s*https://t\.co/\S+"""), "").trim()
        val titulo = listOfNotNull(autor?.let { "@$it" }, texto.take(80).ifBlank { null }).joinToString(" - ").ifBlank { "post $id" }
        Registro.i("X: ${lista.size} imagem(ns) no post $id")
        return Post(titulo, lista.distinct())
    }

    private fun original(u: String): String {
        // https://pbs.twimg.com/media/ABC.jpg  ->  ...?format=jpg&name=orig
        val m = Regex("""^(https://pbs\.twimg\.com/media/[^.?]+)\.(\w+)""").find(u) ?: return u
        return "${m.groupValues[1]}?format=${m.groupValues[2]}&name=orig"
    }

    // --- Pinterest -----------------------------------------------------------------------------

    /** Pinterest: API interna do site (PinResource); a página só é lida se a API falhar. */
    private fun imagensPinterest(url: String): Post {
        val id = RE_PIN.find(url)?.groupValues?.get(1)
        if (id != null) runCatching { imagensPinterestApi(id) }
            .onFailure { Registro.w("Pinterest (API) falhou: ${it.message}; tentando pela página") }
            .getOrNull()?.takeIf { it.imagens.isNotEmpty() }?.let { return it }
        return imagensPinterestPagina(url)
    }

    private fun imagensPinterestApi(id: String): Post {
        val dados = java.net.URLEncoder.encode("""{"options":{"field_set_key":"unauth_react_main_pin","id":"$id"}}""", "UTF-8")
        val c = abrir("https://www.pinterest.com/resource/PinResource/get/?data=$dados").apply {
            setRequestProperty("X-Pinterest-PWS-Handler", "www/[username].js")
            setRequestProperty("Accept", "application/json")
        }
        val txt = try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
        return lerPinResource(txt, id).also { Registro.i("Pinterest (API): ${it.imagens.size} imagem(ns)") }
    }

    /** Lê a resposta do PinResource do Pinterest (separado para os testes). */
    internal fun lerPinResource(txt: String, id: String): Post {
        val d = JSONObject(txt).optJSONObject("resource_response")?.optJSONObject("data") ?: error("sem dados do pin")
        val lista = mutableListOf<String>()
        val alternativas = mutableMapOf<String, String>()
        fun addImagem(imgs: JSONObject?) {
            imgs ?: return
            val orig = imgs.optJSONObject("orig")?.optString("url")?.ifBlank { null } ?: imgs.optJSONObject("originals")?.optString("url")?.ifBlank { null }
            val reserva = imgs.optJSONObject("736x")?.optString("url")?.ifBlank { null } ?: imgs.optJSONObject("750x")?.optString("url")?.ifBlank { null }
            val u = orig ?: reserva ?: return
            lista += u
            if (orig != null && reserva != null) alternativas[orig] = reserva
        }
        // carrossel (várias imagens no mesmo pin)
        d.optJSONObject("carousel_data")?.optJSONArray("carousel_slots")?.let { arr ->
            for (i in 0 until arr.length()) addImagem(arr.getJSONObject(i).optJSONObject("images"))
        }
        if (lista.isEmpty()) addImagem(d.optJSONObject("images"))
        val titulo = listOf("title", "grid_title", "seo_title").map { d.optString(it).trim() }.firstOrNull { it.isNotBlank() && it != "null" } ?: "pin $id"
        return Post(titulo, lista.distinct(), alternativas)
    }

    private fun imagensPinterestPagina(url: String): Post {
        val html = baixarTexto(url)
        // a imagem principal do pin é a do og:image (o JSON da página também traz pins sugeridos)
        val og = Regex("""<meta[^>]+property="og:image"[^>]+content="([^"]+)"""").find(html)?.groupValues?.get(1)
            ?: Regex("""<meta[^>]+content="([^"]+)"[^>]+property="og:image"""").find(html)?.groupValues?.get(1)
        val alternativas = mutableMapOf<String, String>()
        val lista = mutableListOf<String>()
        if (og != null) {
            val orig = og.replace(Regex("""/\d+x(\d+)?/"""), "/originals/")
            lista += orig
            if (orig != og) alternativas[orig] = og
        } else {
            Regex(""""orig":\{[^}]*?"url":"(https:[^"]+)"""").find(html)?.let { lista += it.groupValues[1].replace("\\/", "/") }
        }
        val titulo = Regex("""<meta[^>]+property="og:title"[^>]+content="([^"]*)"""").find(html)?.groupValues?.get(1)
            ?.let { android.text.Html.fromHtml(it, 0).toString() }?.ifBlank { null } ?: "pin"
        Registro.i("Pinterest: ${lista.size} imagem(ns) ${lista.firstOrNull() ?: ""}")
        return Post(titulo, lista, alternativas)
    }

    // --- rede ----------------------------------------------------------------------------------

    private fun abrir(url: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
        }

    private fun seguirRedirecionamentos(url: String): String {
        var atual = url
        repeat(6) {
            val c = abrir(atual).apply { instanceFollowRedirects = false; requestMethod = "GET" }
            val codigo = c.responseCode
            val destino = c.getHeaderField("Location")
            c.disconnect()
            if (codigo !in 300..399 || destino == null) return atual
            atual = URL(URL(atual), destino).toString()
        }
        Registro.d("link curto resolvido: $atual")
        return atual
    }

    private fun baixarTexto(url: String): String {
        val c = abrir(url)
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} em ${URL(url).host}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    fun nomeBase(post: Post) = (post.titulo ?: "imagem").replace(Regex("""[\\/:*?"<>|\n\r\t]"""), " ").trim().take(80).ifBlank { "imagem" }

    /** Junta [arquivos] em [destino] (.zip) e apaga os originais, para só o .zip ser salvo. */
    fun zipar(arquivos: List<File>, destino: File): File {
        java.util.zip.ZipOutputStream(destino.outputStream().buffered()).use { zip ->
            // imagens já são comprimidas: guardar sem recomprimir é mais rápido e quase do mesmo tamanho
            zip.setLevel(java.util.zip.Deflater.NO_COMPRESSION)
            for (f in arquivos) {
                zip.putNextEntry(java.util.zip.ZipEntry(f.name).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        arquivos.forEach { it.delete() }
        return destino
    }

    /** Baixa as imagens para [pasta]; devolve os arquivos salvos. */
    fun baixar(post: Post, pasta: File, progresso: (Int, Int) -> Unit): List<File> {
        val base = nomeBase(post)
        return post.imagens.mapIndexed { i, u ->
            progresso(i, post.imagens.size)
            var c = abrir(u)
            if (c.responseCode !in 200..299 && post.alternativas[u] != null) {
                Registro.d("versão original indisponível (HTTP ${c.responseCode}), usando ${post.alternativas[u]}")
                c.disconnect(); c = abrir(post.alternativas.getValue(u))
            }
            try {
                if (c.responseCode !in 200..299) error("HTTP ${c.responseCode} ao baixar a imagem")
                val ext = when {
                    c.contentType?.contains("png") == true -> "png"
                    c.contentType?.contains("webp") == true -> "webp"
                    c.contentType?.contains("gif") == true -> "gif"
                    else -> "jpg"
                }
                val nome = if (post.imagens.size > 1) "$base (${i + 1}).$ext" else "$base.$ext"
                File(pasta, nome).also { f -> c.inputStream.use { inp -> f.outputStream().use { inp.copyTo(it) } } }
            } finally { c.disconnect() }
        }.also { progresso(post.imagens.size, post.imagens.size) }
    }
}
