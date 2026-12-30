package com.baixador.app

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Mantém os downloads rodando com a tela desligada ou o app em segundo plano. */
class DownloadService : Service() {
    companion object {
        private const val ID = 1
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observador: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val tipo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        ServiceCompat.startForeground(this, ID, notificacao("Preparando downloads…", null), tipo)

        if (wakeLock == null) {
            wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Baixador:downloads")
                .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }
        if (observador == null) {
            Registro.i("serviço de downloads iniciado (notificações ${if (Notificacoes.ativadas(this)) "ativadas" else "desativadas"})")
            observador = scope.launch {
                Fila.jobs.collectLatest { lista ->
                    val ativos = lista.filter { it.status.ativo }
                    val fila = lista.count { it.status == Status.FILA }
                    if (ativos.isEmpty() && fila == 0) {
                        encerrar(lista)
                        return@collectLatest
                    }
                    val pct = ativos.mapNotNull { it.pct }.takeIf { it.isNotEmpty() }?.average()?.toInt()
                    val titulo = ativos.firstOrNull()?.titulo ?: "Baixando…"
                    val texto = buildString {
                        append("${ativos.size} baixando")
                        if (fila > 0) append(" · $fila na fila")
                        pct?.let { append(" · $it%") }
                    }
                    atualizar(notificacao(titulo, texto, pct))
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun encerrar(lista: List<com.baixador.app.Job>) {
        Registro.d("serviço de downloads encerrado")
        // cada download já ganha sua própria notificação de concluído/erro (Notificacoes)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun atualizar(n: Notification, id: Int = ID) {
        runCatching { NotificationManagerCompat.from(this).notify(id, n) }
    }

    private fun notificacao(titulo: String, texto: String?, pct: Int? = null, fixa: Boolean = true): Notification {
        val abrir = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, Notificacoes.CANAL_PROGRESSO)
            .setSmallIcon(R.drawable.ic_notif)
            .setColor(Notificacoes.COR)
            .setLargeIcon(Notificacoes.iconeGrande(this))
            .setContentTitle(titulo)
            .setContentText(texto)
            .setContentIntent(abrir)
            .setOnlyAlertOnce(true)
            .setOngoing(fixa)
            .setAutoCancel(!fixa)
            // sem setSilent: notificações "silenciosas" vão para a seção de baixo em muitos celulares.
            // O canal já não tem som nem vibração, e setOnlyAlertOnce evita aparecer de novo a cada %.
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setShowWhen(false)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { if (fixa) setProgress(100, pct ?: 0, pct == null) }
            .build()
    }

    override fun onDestroy() {
        observador?.cancel()
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}
