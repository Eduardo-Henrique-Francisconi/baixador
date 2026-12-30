package com.baixador.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private val pedirPermissao = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        Registro.d("permissão concedida: $ok")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        receberCompartilhado(intent)

        // Android 13+: notificação de progresso. Android 9-: escrever em Download/
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) pedirPermissao.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if (Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) pedirPermissao.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)

        setContent { TemaBaixador { TelaPrincipal() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        receberCompartilhado(intent)
    }

    /** Links enviados pelo botão "Compartilhar" do YouTube, navegador etc. */
    private fun receberCompartilhado(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val texto = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val links = REGEX_LINK.findAll(texto).map { it.value }.toList()
        if (links.isEmpty()) return
        Registro.i("recebido por compartilhamento: ${links.joinToString(" ")}")
        Fila.compartilhados.value = links.joinToString("\n")
        i.action = null  // não processa de novo ao girar a tela
    }
}

val REGEX_LINK = Regex("""https?://[^\s"'<>]+""")
