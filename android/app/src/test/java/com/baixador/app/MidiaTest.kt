package com.baixador.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MidiaTest {
    @Test fun tokenIgualAoDoSite() {
        // valores de referência gerados com o JavaScript original no Node
        mapOf(
            "1880000000000000000" to "4k26zo2j29f",
            "1234567890123456789" to "2zqic77uqyk",
            "1879123456789012345" to "4jzfuthw195",
            "20" to "6dq1a2xwd93",
        ).forEach { (id, esperado) -> assertEquals("token de $id", esperado, Midia.tokenX(id)) }
    }

    @Test fun reconheceSites() {
        assertEquals(Midia.Site.X, Midia.site("https://x.com/fulano/status/1880000000000000000?s=20"))
        assertEquals(Midia.Site.X, Midia.site("https://twitter.com/fulano/status/123456"))
        assertEquals(Midia.Site.PINTEREST, Midia.site("https://pin.it/3abcDEF"))
        assertEquals(Midia.Site.PINTEREST, Midia.site("https://br.pinterest.com/pin/123456789012345678/"))
        assertNull(Midia.site("https://www.youtube.com/watch?v=abcdefghijk"))
    }

    @Test fun normalizaLinks() {
        assertEquals("https://x.com/fulano/status/188", Midia.normalizar("https://twitter.com/fulano/status/188?s=20&t=abc"))
        assertEquals("https://x.com/fulano/status/188", Midia.normalizar("https://fxtwitter.com/fulano/status/188"))
        assertEquals("https://www.pinterest.com/pin/123456789/", Midia.normalizar("https://br.pinterest.com/pin/receita-de-bolo--123456789/sent/?invite_code=x"))
        assertEquals("https://www.youtube.com/watch?v=abc", Midia.normalizar("https://www.youtube.com/watch?v=abc"))
    }

    @Test fun detectaPostSemVideo() {
        assertTrue(Midia.semVideo("ERROR: [twitter] 188: No video could be found in this tweet"))
        assertTrue(Midia.semVideo("ERROR: [Pinterest] 123: No video formats found!"))
        assertFalse(Midia.semVideo("ERROR: HTTP Error 404: Not Found"))
    }
}
