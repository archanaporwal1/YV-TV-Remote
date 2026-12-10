package com.example.remote.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

class AndroidSpeechRecognizerController(
  context: Context,
  private val onReady: () -> Unit,
  private val onRmsChanged: (Float) -> Unit,
  private val onPartialResult: (String) -> Unit,
  private val onFinalResult: (String) -> Unit,
  private val onError: (String) -> Unit,
) {
  private val appContext = context.applicationContext ?: context
  private val mainHandler = Handler(Looper.getMainLooper())
  private var recognizer: SpeechRecognizer? = null
  private var isCurrentlyListening = false
  @Volatile private var isDestroyed = false
  private val sessionGeneration = AtomicLong(0L)

  fun isAvailable(): Boolean =
    runCatching { SpeechRecognizer.isRecognitionAvailable(appContext) }.getOrDefault(false)

  fun startListening() {
    val requestedGen = sessionGeneration.incrementAndGet()
    isDestroyed = false
    mainHandler.post {
      if (isDestroyed || sessionGeneration.get() != requestedGen) return@post
      try {
        if (!isAvailable()) {
          onError("Speech recognition service is unavailable on this phone.")
          return@post
        }
        stopInternal()
        val sr = SpeechRecognizer.createSpeechRecognizer(appContext)
        if (sr == null) {
          onError("Unable to initialize speech recognizer on this device.")
          return@post
        }
        recognizer = sr
        sr.setRecognitionListener(
          object : RecognitionListener {
            private fun isStale(): Boolean = isDestroyed || sessionGeneration.get() != requestedGen

            override fun onReadyForSpeech(params: Bundle?) {
              if (isStale()) return
              isCurrentlyListening = true
              runCatching { onReady() }
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
              if (isStale()) return
              val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
              runCatching { onRmsChanged(normalized) }
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
              if (isStale()) return
              runCatching { onRmsChanged(0f) }
            }

            override fun onError(error: Int) {
              if (isStale()) return
              isCurrentlyListening = false
              runCatching { onRmsChanged(0f) }
              runCatching { onError(mapErrorMessage(error)) }
            }

            override fun onResults(results: Bundle?) {
              if (isStale()) return
              isCurrentlyListening = false
              runCatching { onRmsChanged(0f) }
              val matches =
                runCatching { results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION) }
                  .getOrNull()
              val top = matches?.firstOrNull()?.trim().orEmpty()
              if (top.isNotEmpty()) {
                runCatching { onFinalResult(top) }
              } else {
                runCatching { onError("Didn't catch that. Try saying \"Volume up\", \"Pause\", or \"Open Netflix\".") }
              }
            }

            override fun onPartialResults(partialResults: Bundle?) {
              if (isStale()) return
              val partial =
                runCatching {
                  partialResults
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                }.getOrDefault("")
              if (partial.isNotEmpty()) {
                runCatching { onPartialResult(partial) }
              }
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
          }
        )

        val intent =
          Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
          }
        sr.startListening(intent)
      } catch (t: Throwable) {
        isCurrentlyListening = false
        stopInternal()
        runCatching { onError(t.message ?: "Unable to start microphone recognition.") }
      }
    }
  }

  fun stopListening() {
    sessionGeneration.incrementAndGet()
    mainHandler.post {
      if (isCurrentlyListening) {
        runCatching { recognizer?.stopListening() }
      }
      isCurrentlyListening = false
    }
  }

  fun destroy() {
    isDestroyed = true
    sessionGeneration.incrementAndGet()
    mainHandler.post { stopInternal() }
  }

  private fun stopInternal() {
    isCurrentlyListening = false
    val current = recognizer
    recognizer = null
    if (current != null) {
      runCatching { current.cancel() }
      runCatching { current.destroy() }
    }
  }

  companion object {
    fun buildFallbackActivityIntent(): Intent =
      Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak a TV voice command")
      }

    private fun mapErrorMessage(errorCode: Int): String =
      when (errorCode) {
        SpeechRecognizer.ERROR_AUDIO -> "Microphone audio error on phone."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK,
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Voice recognition needs network or offline speech pack."
        SpeechRecognizer.ERROR_NO_MATCH -> "No speech recognized."
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No speech heard."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy."
        else -> "Voice recognition unavailable (code $errorCode)."
      }
  }
}
