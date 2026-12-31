package com.baixador.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.util.zip.ZipFile

class ZipTest {
    @Test fun juntaAsImagensEApagaAsOriginais() {
        val pasta = createTempDir()
        val imgs = (1..3).map { i -> File(pasta, "@hey_sucheol - foto ($i).jpg").apply { writeBytes(ByteArray(1000 + i) { (it * i).toByte() }) } }
        val conteudos = imgs.map { it.readBytes() }
        val zip = Midia.zipar(imgs, File(pasta, "@hey_sucheol - foto.zip"))
        imgs.forEach { assertFalse(it.exists()) }
        ZipFile(zip).use { z ->
            val nomes = z.entries().toList().map { it.name }
            assertEquals(listOf("@hey_sucheol - foto (1).jpg", "@hey_sucheol - foto (2).jpg", "@hey_sucheol - foto (3).jpg"), nomes)
            nomes.forEachIndexed { i, n -> assertEquals(conteudos[i].toList(), z.getInputStream(z.getEntry(n)).readBytes().toList()) }
        }
        pasta.deleteRecursively()
    }
}
