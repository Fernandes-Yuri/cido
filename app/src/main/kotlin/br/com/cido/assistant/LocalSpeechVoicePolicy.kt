package br.com.cido.assistant

data class SpeechVoiceOption(
    val id: String,
    val language: String,
    val country: String,
    val networkRequired: Boolean,
    val quality: Int,
    val latency: Int,
)

object LocalSpeechVoicePolicy {
    fun select(voices: List<SpeechVoiceOption>): SpeechVoiceOption? = voices
        .filter { !it.networkRequired && it.language == "pt" && it.country == "BR" }
        .sortedWith(compareByDescending<SpeechVoiceOption> { it.quality }.thenBy { it.latency }.thenBy { it.id })
        .firstOrNull()
}
