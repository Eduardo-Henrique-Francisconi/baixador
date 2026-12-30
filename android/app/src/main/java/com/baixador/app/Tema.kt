package com.baixador.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Cor {
    val fundo = Color(0xFF0E0F12)
    val painel = Color(0xFF16181D)
    val painel2 = Color(0xFF1C1F25)
    val campo = Color(0xFF0F1115)
    val linha = Color(0xFF272A32)
    val texto = Color(0xFFECEBE7)
    val apagado = Color(0xFF8D909A)
    val fraco = Color(0xFF5C5F68)
    val laranja = Color(0xFFFF8A3D)
    val laranja2 = Color(0xFFFFB36B)
    val vermelho2 = Color(0xFFFF5A5A)
    val ok = Color(0xFF4FD18B)
    val erro = Color(0xFFFF5F6D)
    val info = Color(0xFF6AA7FF)
}

@Composable
fun TemaBaixador(conteudo: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Cor.laranja,
            onPrimary = Color(0xFF1A0D05),
            secondary = Cor.laranja2,
            background = Cor.fundo,
            onBackground = Cor.texto,
            surface = Cor.painel,
            onSurface = Cor.texto,
            surfaceVariant = Cor.painel2,
            onSurfaceVariant = Cor.apagado,
            outline = Cor.linha,
            outlineVariant = Cor.linha,
            error = Cor.erro,
            surfaceContainer = Cor.painel,
            surfaceContainerHigh = Cor.painel2,
            surfaceContainerHighest = Cor.painel2,
        ),
        content = conteudo,
    )
}
