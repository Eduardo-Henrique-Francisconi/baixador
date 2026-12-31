package com.baixador.app

import android.content.Context
import android.content.SharedPreferences

/** Preferências salvas entre aberturas do app (com valores padrão se ainda não carregadas). */
object Config {
    private var p: SharedPreferences? = null

    fun carregar(ctx: Context) {
        p = ctx.getSharedPreferences("config", Context.MODE_PRIVATE)
        Fila.paralelos = paralelos
    }

    private fun b(k: String, d: Boolean) = p?.getBoolean(k, d) ?: d
    private fun i(k: String, d: Int) = p?.getInt(k, d) ?: d
    private fun s(k: String, d: String) = p?.getString(k, d) ?: d
    private fun salvar(f: SharedPreferences.Editor.() -> Unit) { p?.edit()?.apply(f)?.apply() }

    var audio: Boolean
        get() = b("audio", false)
        set(v) = salvar { putBoolean("audio", v) }
    var qualidade: String
        get() = s("qualidade", "max")
        set(v) = salvar { putString("qualidade", v) }
    var paralelos: Int
        get() = i("paralelos", 2)
        set(v) { salvar { putInt("paralelos", v) }; Fila.paralelos = v }
    var legendas: Boolean
        get() = b("legendas", false)
        set(v) = salvar { putBoolean("legendas", v) }
    var playlist: Boolean
        get() = b("playlist", false)
        set(v) = salvar { putBoolean("playlist", v) }
    var audioFormato: String
        get() = s("audioFormato", "mp3")
        set(v) = salvar { putString("audioFormato", v) }
    var audioKbps: Int
        get() = i("audioKbps", 192)
        set(v) = salvar { putInt("audioKbps", v) }
    var zipImagens: Boolean
        get() = b("zipImagens", false)
        set(v) = salvar { putBoolean("zipImagens", v) }
    var usarCookies: Boolean
        get() = b("usarCookies", true)
        set(v) = salvar { putBoolean("usarCookies", v) }
}
