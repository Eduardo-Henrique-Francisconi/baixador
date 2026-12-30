package com.baixador.app

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

/** Canais e notificações do app (progresso, concluído, erro). */
object Notificacoes {
    // ids novos: a prioridade de um canal não muda depois de criado, então trocar o id é o jeito de subir
    const val CANAL_PROGRESSO = "progresso_alta"
    const val CANAL_FIM = "concluidos_alta"

    /** Cor da silhueta na barra de notificações e ícone colorido grande (o mesmo do app). */
    const val COR = 0xFFEC5C1E.toInt()
    private var iconeGrande: android.graphics.Bitmap? = null
    fun iconeGrande(ctx: Context): android.graphics.Bitmap? = iconeGrande ?: runCatching {
        android.graphics.BitmapFactory.decodeResource(ctx.resources, R.drawable.icone_colorido)
    }.getOrNull().also { iconeGrande = it }

    fun criarCanalAtualizacao(ctx: Context, id: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(id, "Atualizações do app", NotificationManager.IMPORTANCE_DEFAULT))
    }

    fun criarCanais(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        // canal antigo da 1.0/1.1 tinha prioridade baixa e ficava escondido em vários celulares
        listOf("downloads", "progresso", "concluidos").forEach { nm.deleteNotificationChannel(it) }
        nm.createNotificationChannel(
            NotificationChannel(CANAL_PROGRESSO, "Progresso dos downloads", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Barra de progresso enquanto baixa"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CANAL_FIM, "Downloads concluídos", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Avisa quando um vídeo ou música termina de baixar"
                setSound(null, null)
                enableVibration(false)
            }
        )
    }

    fun ativadas(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val canal = nm.getNotificationChannel(CANAL_PROGRESSO)
            if (canal != null && canal.importance == NotificationManager.IMPORTANCE_NONE) return false
        }
        return true
    }

    fun abrirConfiguracoes(ctx: Context) {
        val i = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        else Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
        ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun piAbrirPasta(ctx: Context, req: Int): PendingIntent = PendingIntent.getActivity(
        ctx, req, Intent(ctx, PastaActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun piApp(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun concluido(ctx: Context, job: Job, arquivo: String?) {
        val req = job.id.hashCode()
        val abrir = arquivo?.takeIf { it.startsWith("content://") }?.let { a ->
            val uri = Uri.parse(a)
            val tipo = runCatching { ctx.contentResolver.getType(uri) }.getOrNull() ?: Salvar.mime(a)
            PendingIntent.getActivity(
                ctx, req,
                Intent(Intent.ACTION_VIEW).setDataAndType(uri, tipo)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        }
        val n = NotificationCompat.Builder(ctx, CANAL_FIM)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(COR)
            .setLargeIcon(iconeGrande(ctx))
            .setContentTitle(if (job.imagem) "Imagem baixada" else if (job.opcoes.audio) "Música baixada" else "Vídeo baixado")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentText(job.titulo ?: job.url)
            .setStyle(NotificationCompat.BigTextStyle().bigText(job.titulo ?: job.url))
            .setContentIntent(abrir ?: piAbrirPasta(ctx, req))
            .setAutoCancel(true)
            .addAction(0, "Abrir pasta", piAbrirPasta(ctx, req + 1))
            .apply { if (abrir != null) addAction(0, if (job.imagem) "Ver" else if (job.opcoes.audio) "Tocar" else "Assistir", abrir) }
            .build()
        enviar(ctx, req, n)
    }

    fun erro(ctx: Context, job: Job) {
        val n = NotificationCompat.Builder(ctx, CANAL_FIM)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(COR)
            .setLargeIcon(iconeGrande(ctx))
            .setContentTitle("Não foi possível baixar")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ERROR)
            .setContentText(job.titulo ?: job.url)
            .setStyle(NotificationCompat.BigTextStyle().bigText(listOfNotNull(job.titulo ?: job.url, job.dica?.let { "💡 $it" }).joinToString("\n")))
            .setContentIntent(piApp(ctx))
            .setAutoCancel(true)
            .build()
        enviar(ctx, job.id.hashCode(), n)
    }

    fun enviar(ctx: Context, id: Int, n: android.app.Notification) {
        if (!ativadas(ctx)) {
            Registro.w("notificações desativadas: a notificação $id não aparece")
            return
        }
        try {
            NotificationManagerCompat.from(ctx).notify(id, n)
        } catch (e: SecurityException) {
            Registro.w("sem permissão de notificação: ${e.message}")
        }
    }
}
