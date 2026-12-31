package com.baixador.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MidiaApiTest {
    private fun recurso(nome: String) = javaClass.classLoader!!.getResource(nome)!!.readText()

    @Test fun xComOitoFotos() {
        val p = Midia.lerFxtwitter(recurso("fxtwitter_8_fotos.json"), "2138102782305726606")
        assertEquals(8, p.imagens.size)   // o vídeo fica de fora (vai pelo yt-dlp)
        assertEquals("https://pbs.twimg.com/media/HawQ5CpakAE4bZ6?format=jpg&name=orig", p.imagens.first())
        assertEquals("https://pbs.twimg.com/media/HawRDW3asAEWWgJ?format=jpg&name=orig", p.imagens.last())
        assertTrue(p.titulo!!.startsWith("@hey_sucheol - "))
        assertTrue(!p.titulo!!.contains("t.co"))
    }

    @Test fun xSensivelPeloVxtwitter() {
        val p = Midia.lerVxtwitter(recurso("vxtwitter_14_fotos.json"), "2136601992051196404")
        assertEquals(14, p.imagens.size)
        assertEquals("https://pbs.twimg.com/media/Haa8DlPXoAAViZe?format=jpg&name=orig", p.imagens.first())
        assertTrue(p.titulo!!.startsWith("@FusionFur - Thank you all"))
        assertTrue(!p.titulo!!.contains("t.co"))
    }

    @Test fun pinterestOriginalComReserva() {
        val p = Midia.lerPinResource(recurso("pinresource.json"), "1047790669580237352")
        assertEquals(listOf("https://i.pinimg.com/originals/5d/35/48/5d35.jpg"), p.imagens)
        assertEquals("https://i.pinimg.com/736x/5d/35/48/5d35.jpg", p.alternativas[p.imagens.first()])
        assertEquals("Süße kunst | Coole pokemon", p.titulo)
    }
}
