package com.baixador.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Rule
import org.junit.Test

/** Capturas de tela do menu de compartilhar (renderizadas sem celular). */
class TelasTest {
    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, theme = "android:Theme.Material.NoActionBar")

    private val resumo = Resumo(
        titulo = "Como fazer pão caseiro fofinho — receita completa passo a passo",
        canal = "Cozinha da Vó",
        duracao = 754,
        thumb = null,
        qualidades = listOf(
            Qualidade(2160, 512_000_000, 30), Qualidade(1440, 260_000_000, 30), Qualidade(1080, 118_000_000, 60),
            Qualidade(720, 64_000_000, 30), Qualidade(480, 31_000_000, 30), Qualidade(360, 19_000_000, 30),
        ),
        audioBytes = 12_100_000,
    )

    private fun folha(audio: Boolean, analise: Analise) = paparazzi.snapshot {
        TemaBaixador {
            Box(Modifier.fillMaxSize().background(Color(0xFF3A3A3A))) {
                Column(
                    Modifier.align(Alignment.BottomCenter)
                        .background(Cor.painel, RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                        .padding(top = 22.dp)
                ) {
                    CorpoMenu(listOf("https://youtu.be/abcdefghijk"), analise, {}, {}, audioInicial = audio)
                }
            }
        }
    }

    @Test fun video() = folha(false, Analise.Pronta(resumo))
    @Test fun audio() = folha(true, Analise.Pronta(resumo))
    @Test fun cookies() = paparazzi.snapshot {
        TemaBaixador {
            Box(Modifier.fillMaxSize().background(Cor.fundo).padding(16.dp)) {
                CaixaCookies(info = null, usar = true, aoUsar = {}, aoCarregar = {}, aoRemover = {}, aoAjuda = {})
            }
        }
    }
    @Test fun avisos() = paparazzi.snapshot {
        TemaBaixador {
            Column(Modifier.fillMaxSize().background(Cor.fundo).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                FaixaAtualizacao(Atualizacao.Estado.Disponivel(Atualizacao.Nova(11, "1.7.0", "Baixa vídeos do Pinterest e avisa quando o YouTube muda.", "x"))) {}
                FaixaAtualizacao(Atualizacao.Estado.Baixando(Atualizacao.Nova(11, "1.7.0", "Correções.", "x"), 42)) {}
                Faixa("⚠ O download do YouTube parou de funcionar",
                    "O YouTube mudou algo do lado dele (não é problema no seu celular nem no vídeo). O app já está atualizando o yt-dlp e procurando versão nova no GitHub; tente de novo daqui a pouco. Desde 30/12 15:20.",
                    Color(0xFFFFD24D), Color(0x1AFFC400), Color(0x73FFC400))
            }
        }
    }
    @Test fun carregando() = folha(false, Analise.Carregando)
}
