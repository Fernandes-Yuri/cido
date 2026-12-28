package br.com.cido.assistant

import org.junit.Assert.*
import org.junit.Test

class LocalSpeechVoicePolicyTest {
    @Test
    fun `higher quality network voice never replaces an installed Brazilian offline voice`() {
        val local = SpeechVoiceOption("local-br", "pt", "BR", false, 100, 10)
        val remote = local.copy(id = "network-br", networkRequired = true, quality = 500)
        val foreign = local.copy(id = "local-en", language = "en", country = "US", quality = 600)
        assertEquals(local, LocalSpeechVoicePolicy.select(listOf(remote, foreign, local)))
    }

    @Test
    fun `no silent fallback when there is no installed offline Brazilian voice`() {
        assertNull(LocalSpeechVoicePolicy.select(emptyList()))
        assertNull(LocalSpeechVoicePolicy.select(listOf(
            SpeechVoiceOption("network", "pt", "BR", true, 100, 10),
            SpeechVoiceOption("portugal", "pt", "PT", false, 100, 10),
        )))
    }
}
