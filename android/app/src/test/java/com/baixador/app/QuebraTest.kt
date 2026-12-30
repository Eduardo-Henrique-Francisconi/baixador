package com.baixador.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuebraTest {
    @Test fun mudancasDoYoutube() {
        assertTrue(Quebra.ehQuebra("unable to download video data: HTTP Error 403: Forbidden"))
        assertTrue(Quebra.ehQuebra("[youtube] abc: nsig extraction failed: Some formats may be missing"))
        assertTrue(Quebra.ehQuebra("Requested format is not available. Use --list-formats for a list of available formats"))
        assertTrue(Quebra.ehQuebra("[youtube] abc: Signature extraction failed"))
    }
    @Test fun problemasDoUsuarioOuDoVideo() {
        assertFalse(Quebra.ehQuebra("Sign in to confirm your age. This video may be inappropriate for some users."))
        assertFalse(Quebra.ehQuebra("Sign in to confirm you’re not a bot. Use --cookies-from-browser or --cookies"))
        assertFalse(Quebra.ehQuebra("Private video. Sign in if you've been granted access to this video"))
        assertFalse(Quebra.ehQuebra("Unable to resolve host \"www.youtube.com\""))
        assertFalse(Quebra.ehQuebra("Video unavailable. This video has been removed by the uploader"))
    }
}
