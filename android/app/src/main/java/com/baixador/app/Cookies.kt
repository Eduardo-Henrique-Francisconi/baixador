package com.baixador.app

import android.content.Context
import org.json.JSONArray
import java.io.File

/**
 * Validação de cookies.txt (mesma lógica da versão para PC):
 * aceita formato Netscape ou JSON, exige cookies de login do youtube.com e não expirados.
 */
object Cookies {
    private val LOGIN = setOf("SID", "__Secure-1PSID", "__Secure-3PSID", "LOGIN_INFO", "SAPISID", "SSID", "HSID")

    data class Info(val youtube: Int, val expira: Long?)
    class Invalido(msg: String) : Exception(msg)

    fun arquivo(ctx: Context) = File(ctx.filesDir, "cookies.txt")

    fun info(ctx: Context): Result<Info>? {
        val f = arquivo(ctx)
        if (!f.isFile) return null
        return runCatching { analisar(f.readText()).second }
    }

    fun salvar(ctx: Context, texto: String): Info {
        val (conteudo, info) = analisar(texto)
        arquivo(ctx).writeText(conteudo)
        Registro.i("cookies.txt salvo (${info.youtube} cookies do YouTube)")
        return info
    }

    fun remover(ctx: Context) {
        if (arquivo(ctx).delete()) Registro.i("cookies.txt removido")
    }

    fun analisar(bruto: String): Pair<String, Info> {
        val texto = bruto.trimStart('\uFEFF').trim()
        if (texto.isEmpty()) throw Invalido("O arquivo está vazio.")

        val linhas = if (texto.startsWith("[")) jsonParaNetscape(texto) else {
            texto.lines().map { it.trimEnd('\r') }
                .filter { it.isNotBlank() && (!it.startsWith("#") || it.startsWith("#HttpOnly_")) }
                .onEach {
                    if (it.split('\t').size != 7)
                        throw Invalido("Formato não reconhecido. Exporte no formato Netscape (cookies.txt).")
                }
        }
        if (linhas.isEmpty()) throw Invalido("Nenhum cookie encontrado no arquivo.")

        var yt = 0
        var login = false
        val expiracoes = mutableListOf<Long>()
        for (ln in linhas) {
            val c = ln.split('\t')
            if ("youtube.com" in c[0]) {
                yt++
                if (c[5] in LOGIN) {
                    login = true
                    c[4].toLongOrNull()?.takeIf { it > 0 }?.let(expiracoes::add)
                }
            }
        }
        if (yt == 0) throw Invalido("Não há cookies do youtube.com. Exporte estando na página do YouTube.")
        if (!login) throw Invalido("Os cookies não têm login. Entre na sua conta no YouTube e exporte de novo.")
        val expira = expiracoes.minOrNull()
        if (expira != null && expira * 1000 < System.currentTimeMillis())
            throw Invalido("Esses cookies já expiraram. Exporte de novo.")

        val conteudo = "# Netscape HTTP Cookie File\n" + linhas.joinToString("\n") + "\n"
        return conteudo to Info(yt, expira)
    }

    private fun jsonParaNetscape(texto: String): List<String> {
        val arr = try { JSONArray(texto) } catch (e: Exception) { throw Invalido("JSON inválido: ${e.message}") }
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val c = arr.optJSONObject(i) ?: continue
            if (!c.has("name") || !c.has("domain")) continue
            val hostOnly = c.optBoolean("hostOnly", false)
            var dominio = c.getString("domain")
            if (!hostOnly && !dominio.startsWith(".")) dominio = ".$dominio"
            val expira = c.optDouble("expirationDate", c.optDouble("expires", 0.0)).toLong().coerceAtLeast(0)
            out += listOf(
                dominio, if (hostOnly) "FALSE" else "TRUE", c.optString("path", "/"),
                if (c.optBoolean("secure")) "TRUE" else "FALSE", expira.toString(),
                c.getString("name"), c.optString("value", "")
            ).joinToString("\t")
        }
        return out
    }
}
