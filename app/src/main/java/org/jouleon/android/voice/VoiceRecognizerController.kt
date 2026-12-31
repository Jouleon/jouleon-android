package org.jouleon.android.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.jouleon.android.ui.AppLanguage
import org.jouleon.android.ui.AppStrings
import java.util.Locale

data class SpeechUiState(
    val isListening: Boolean = false,
    val partialTranscript: String = "",
    val rmsDb: Float = 0f,
    val errorMessage: String? = null,
)

/**
 * Resilient Android SpeechRecognizer wrapper driving the reactive Voice Orb HUD.
 *
 * Handles regional locales (e.g. `de-LI`, `de-CH`, `de-AT` -> `de-DE`) without forcing offline
 * packs that trigger `ERROR_LANGUAGE_NOT_SUPPORTED (12)` or `ERROR_SERVER_DISCONNECTED (11)`,
 * auto-retries once with system default language, and falls back seamlessly to the system
 * `ACTION_RECOGNIZE_SPEECH` dialog when the headless recognition service is unavailable.
 */
class VoiceRecognizerController(
    context: Context,
    private val onFinalTranscript: (String) -> Unit,
    private val onFallbackToSystemDialog: (Intent) -> Unit = {},
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var retriedWithDefaultLocale = false
    private var currentLanguage: AppLanguage = AppLanguage.fromSystem()

    private val _state = MutableStateFlow(SpeechUiState())
    val state: StateFlow<SpeechUiState> = _state.asStateFlow()

    fun setLanguage(language: AppLanguage) {
        currentLanguage = language
    }

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(appContext)

    fun startListening(languageTag: String = currentLanguage.speechLocale) {
        retriedWithDefaultLocale = false
        startInternal(languageTag)
    }

    fun buildSpeechIntent(languageTag: String?): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, appContext.packageName)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            if (!languageTag.isNullOrBlank()) {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
            }
            putExtra(RecognizerIntent.EXTRA_PROMPT, AppStrings.forLanguage(currentLanguage).speechPrompt)
        }

    private fun startInternal(languageTag: String?) {
        mainHandler.post {
            if (!isAvailable()) {
                // Directly invoke Android's system speech dialog if no headless service is bound.
                onFallbackToSystemDialog(buildSpeechIntent(languageTag))
                return@post
            }
            stopListeningInternal()

            val sr = try {
                SpeechRecognizer.createSpeechRecognizer(appContext)
            } catch (_: Throwable) {
                onFallbackToSystemDialog(buildSpeechIntent(languageTag))
                return@post
            }
            recognizer = sr
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _state.value = SpeechUiState(isListening = true, partialTranscript = "", rmsDb = 0f)
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    _state.value = _state.value.copy(rmsDb = normalized)
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    _state.value = _state.value.copy(isListening = false, rmsDb = 0f)
                }

                override fun onError(error: Int) {
                    // Error 11 (SERVER_DISCONNECTED), 12 (LANGUAGE_NOT_SUPPORTED), 13 (LANGUAGE_UNAVAILABLE)
                    if (error == 11 || error == 12 || error == 13 || error == 14) {
                        if (!retriedWithDefaultLocale) {
                            retriedWithDefaultLocale = true
                            startInternal(null)
                            return
                        }
                        stopListeningInternal()
                        _state.value = SpeechUiState(isListening = false)
                        onFallbackToSystemDialog(buildSpeechIntent(currentLanguage.speechLocale))
                        return
                    }

                    val s = AppStrings.forLanguage(currentLanguage)
                    val msg = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> s.speechErrNoMatch
                        SpeechRecognizer.ERROR_AUDIO -> s.speechErrAudio
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> s.speechErrPermission
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> s.speechErrTimeout
                        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> s.speechErrBusy
                        else -> s.speechErrGeneric(error)
                    }
                    _state.value = SpeechUiState(isListening = false, errorMessage = msg)
                }

                override fun onResults(results: Bundle?) {
                    val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    val best = matches?.firstOrNull().orEmpty().trim()
                    _state.value = SpeechUiState(isListening = false, partialTranscript = best, rmsDb = 0f)
                    if (best.isNotEmpty()) {
                        onFinalTranscript(best)
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()
                    if (partial.isNotEmpty()) {
                        _state.value = _state.value.copy(partialTranscript = partial)
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            try {
                sr.startListening(buildSpeechIntent(languageTag))
            } catch (_: Throwable) {
                stopListeningInternal()
                onFallbackToSystemDialog(buildSpeechIntent(languageTag))
            }
        }
    }

    fun stopListening() {
        mainHandler.post { stopListeningInternal() }
    }

    private fun stopListeningInternal() {
        runCatching {
            recognizer?.stopListening()
            recognizer?.destroy()
        }
        recognizer = null
        _state.value = _state.value.copy(isListening = false, rmsDb = 0f)
    }

    fun release() {
        stopListening()
    }

    companion object {
        /**
         * Maps regional locales without dedicated offline packs (e.g. de-LI, de-CH, de-AT)
         * to their standard speech recognition locale (`de-DE` / `en-US`) to prevent error 12.
         */
        fun normalizeSpeechLocale(locale: Locale): String = when (locale.language.lowercase(Locale.ROOT)) {
            "de" -> "de-DE"
            "en" -> "en-US"
            else -> locale.toLanguageTag().ifBlank { "de-DE" }
        }
    }
}
