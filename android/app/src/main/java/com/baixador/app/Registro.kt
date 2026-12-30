package com.baixador.app

import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Log do app: vai para o Logcat (tag "Baixador") e para a tela de logs dentro do app. */
object Registro {
    private const val TAG = "Baixador"
    private const val MAX = 800
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val linhas = ArrayDeque<String>()
    private val _fluxo = MutableStateFlow<List<String>>(emptyList())
    val fluxo: StateFlow<List<String>> = _fluxo

    fun i(msg: String) = add("INFO ", msg).also { Log.i(TAG, msg) }
    fun w(msg: String) = add("AVISO", msg).also { Log.w(TAG, msg) }
    fun e(msg: String, t: Throwable? = null) = add("ERRO ", msg).also { Log.e(TAG, msg, t) }
    fun d(msg: String) = add("debug", msg).also { Log.d(TAG, msg) }

    @Synchronized
    private fun add(nivel: String, msg: String) {
        msg.lineSequence().filter { it.isNotBlank() }.forEach {
            linhas.addLast("${fmt.format(Date())} $nivel $it")
            while (linhas.size > MAX) linhas.removeFirst()
        }
        _fluxo.value = linhas.toList()
    }

    @Synchronized
    fun texto(): String = linhas.joinToString("\n")
}
