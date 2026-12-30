package com.baixador.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File

/** Copia os arquivos prontos para a pasta pública Download/Baixador. */
object Salvar {
    const val PASTA = "Baixador"

    fun mime(nome: String): String {
        val ext = nome.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: when (ext) {
            "srt", "vtt" -> "text/plain"
            "m4a" -> "audio/mp4"
            else -> "application/octet-stream"
        }
    }

    /** Devolve o Uri (Android 10+) ou o caminho do arquivo salvo. */
    fun publicar(ctx: Context, origem: File): String {
        val nome = origem.name
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val valores = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, nome)
                put(MediaStore.Downloads.MIME_TYPE, mime(nome))
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$PASTA")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val cr = ctx.contentResolver
            val uri: Uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, valores)
                ?: error("Não consegui criar o arquivo em Download/$PASTA")
            try {
                cr.openOutputStream(uri)!!.use { out -> origem.inputStream().use { it.copyTo(out, 1 shl 16) } }
                cr.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (t: Throwable) {
                cr.delete(uri, null, null)
                throw t
            }
            Registro.i("salvo em Download/$PASTA/$nome")
            uri.toString()
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), PASTA)
            dir.mkdirs()
            var destino = File(dir, nome)
            var n = 1
            while (destino.exists()) destino = File(dir, "${origem.nameWithoutExtension} ($n).${origem.extension}").also { n++ }
            origem.copyTo(destino)
            MediaScannerConnection.scanFile(ctx, arrayOf(destino.absolutePath), null, null)
            Registro.i("salvo em ${destino.absolutePath}")
            destino.absolutePath
        }
    }
}
