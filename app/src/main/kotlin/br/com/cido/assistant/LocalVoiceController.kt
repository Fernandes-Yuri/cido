package br.com.cido.assistant

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import br.com.cido.core.domain.normalize.PtBrNormalizer
import java.util.Locale

/**
 * On-demand local Android voice controller (dictation + TTS).
 *
 * Strictly headless-safe: never instantiates [SpeechRecognizer] or [TextToSpeech] automatically
 * on screen open; only initializes inside `runCatching` when the user taps mic or "Ouvir".
 * Releases the microphone immediately on completion, error, cancellation, or dispose.
 */
class LocalVoiceController(private val context: Context) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var textToSpeech: TextToSpeech? = null

    fun startDictation(
        onResult: (String) -> Unit,
        onError: (String) -> Unit,
        onListeningChanged: (Boolean) -> Unit,
        onPartialResult: (String) -> Unit = {},
    ) {
        stopDictation()
        runCatching {
            if (android.os.Build.VERSION.SDK_INT < 31 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                onError("Reconhecimento de voz offline não disponível neste aparelho. Você pode digitar normalmente.")
                return
            }
            var lastPartial = ""
            val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            speechRecognizer = recognizer
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = onListeningChanged(true)
                override fun onBeginningOfSpeech() = onListeningChanged(true)
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = onListeningChanged(false)
                override fun onError(error: Int) {
                    if (speechRecognizer !== recognizer) return
                    onListeningChanged(false)
                    stopDictation()
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
                            "Permissão de microfone negada. Continue digitando ou libere nas Configurações."
                        SpeechRecognizer.ERROR_NETWORK,
                        SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE,
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED,
                        -> "Pacote de voz offline em português indisponível. Continue digitando normalmente."
                        SpeechRecognizer.ERROR_NO_MATCH -> "Não entendi a fala. Tente novamente ou digite."
                        else -> "Ditado indisponível agora. Você pode continuar por texto."
                    }
                    onError(msg)
                }

                override fun onResults(results: Bundle?) {
                    if (speechRecognizer !== recognizer) return
                    onListeningChanged(false)
                    val rawText = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    val text = rawText.ifBlank { lastPartial }
                    stopDictation()
                    if (text.isNotBlank()) onResult(text) else onError("Nenhuma fala reconhecida.")
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    if (speechRecognizer !== recognizer) return
                    val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (text.isNotBlank()) {
                        lastPartial = text
                        onPartialResult(text)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "pt-BR")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            recognizer.startListening(intent)
        }.onFailure {
            onListeningChanged(false)
            stopDictation()
            onError("Reconhecimento de voz indisponível neste aparelho. Continue por texto.")
        }
    }

    fun stopDictation() {
        val active = speechRecognizer ?: return
        speechRecognizer = null
        runCatching { active.cancel() }
        runCatching { active.destroy() }
    }

    fun speak(
        rawText: String,
        hideBalances: Boolean,
        onUnavailable: (String) -> Unit,
    ) {
        val textToSpeak = prepareSpokenText(rawText, hideBalances)
        runCatching {
            val existing = textToSpeech
            if (existing != null) {
                val res = existing.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, null, "cido-tts-${System.nanoTime()}")
                if (res == TextToSpeech.ERROR) onUnavailable("Leitura em voz alta indisponível.")
                return
            }
            var created: TextToSpeech? = null
            created = TextToSpeech(context.applicationContext) { status ->
                val engine = created ?: return@TextToSpeech
                if (status != TextToSpeech.SUCCESS) {
                    onUnavailable("Síntese de voz local indisponível neste aparelho.")
                    return@TextToSpeech
                }
                val langStatus = engine.setLanguage(Locale.forLanguageTag("pt-BR"))
                if (langStatus == TextToSpeech.LANG_MISSING_DATA || langStatus == TextToSpeech.LANG_NOT_SUPPORTED) {
                    onUnavailable("Voz em português offline não instalada neste aparelho.")
                    return@TextToSpeech
                }
                engine.speak(textToSpeak, TextToSpeech.QUEUE_FLUSH, null, "cido-tts-${System.nanoTime()}")
            }
            textToSpeech = created
        }.onFailure {
            onUnavailable("Síntese de voz indisponível neste aparelho.")
        }
    }

    fun release() {
        stopDictation()
        runCatching {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        }
        textToSpeech = null
    }

    companion object {
        fun prepareSpokenText(rawText: String, hideBalances: Boolean): String =
            if (hideBalances) {
                PtBrNormalizer.maskMonetaryAmountsInText(rawText)
                    .replace("R$ •••,••", "valor oculto")
                    .replace("•••,••", "valor oculto")
            } else {
                rawText
            }
    }
}
