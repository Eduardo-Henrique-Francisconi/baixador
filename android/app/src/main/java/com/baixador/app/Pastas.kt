package com.baixador.app

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.widget.Toast

/** Abre a pasta Download/Baixador no gerenciador de arquivos do celular. */
object Pastas {
    const val CAMINHO = "Download/Baixador"

    fun abrir(ctx: Context) {
        val doc = DocumentsContract.buildDocumentUri(
            "com.android.externalstorage.documents", "primary:${CAMINHO}"
        )
        val tentativas = listOf(
            // gerenciador de arquivos do sistema (Files do Google, Meus Arquivos da Samsung etc.)
            Intent(Intent.ACTION_VIEW).setDataAndType(doc, DocumentsContract.Document.MIME_TYPE_DIR),
            Intent(Intent.ACTION_VIEW).setDataAndType(doc, "resource/folder"),
            Intent(Intent.ACTION_VIEW, doc).setPackage("com.google.android.documentsui"),
            Intent(Intent.ACTION_VIEW, doc).setPackage("com.android.documentsui"),
            // último recurso: a tela de downloads do sistema
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS),
        )
        for (i in tentativas) {
            try {
                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                Registro.i("abrindo a pasta com: ${i.action} ${i.type ?: ""} ${i.`package` ?: ""}".trim())
                return
            } catch (_: ActivityNotFoundException) {
            } catch (e: SecurityException) {
                Registro.d("não deu para abrir assim: ${e.message}")
            }
        }
        Registro.w("nenhum gerenciador de arquivos abriu a pasta")
        Toast.makeText(ctx, "Abra o app de arquivos e vá em $CAMINHO", Toast.LENGTH_LONG).show()
    }
}

/** Atalho invisível usado pelo botão "Abrir pasta" das notificações. */
class PastaActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Pastas.abrir(this)
        finish()
    }
}
