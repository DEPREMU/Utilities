package com.package.name.keyboard.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import com.package.name.R
import com.package.name.common.Logger as Log

class VoiceInputController(
    private val context: Context,
    private val uiHandler: Handler,
    private val isVoiceEnabled: () -> Boolean,
    private val onResultText: (String) -> Unit,
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceListening: Boolean = false

    fun toggle() {
        if (isVoiceListening) {
            stop()
        } else {
            start()
        }
    }

    fun start() {
        if (!isVoiceEnabled()) return
        if (context.checkCallingOrSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(
                context,
                context.getString(R.string.permission_required_voice_input),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        uiHandler.post {
            try {
                if (speechRecognizer == null) {
                    speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                        setRecognitionListener(createRecognitionListener())
                    }
                }
                isVoiceListening = true
                speechRecognizer?.startListening(intent)
                Toast.makeText(context, context.getString(R.string.listening_voice_input), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Log.w(TAG, "Failed to start speech recognizer", e)
                isVoiceListening = false
                Toast.makeText(context, context.getString(R.string.voice_input_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun stop() {
        isVoiceListening = false
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.cancel() }
        Toast.makeText(context, context.getString(R.string.voice_input_stopped), Toast.LENGTH_SHORT).show()
    }

    fun destroy() {
        isVoiceListening = false
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.cancel() }
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                isVoiceListening = false
            }

            override fun onError(error: Int) {
                isVoiceListening = false
                Toast.makeText(
                    context,
                    context.getString(R.string.error_voice_input, error),
                    Toast.LENGTH_SHORT,
                ).show()
            }

            override fun onResults(results: Bundle?) {
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                if (!matches.isNullOrEmpty()) {
                    onResultText("${matches[0]} ")
                }
                isVoiceListening = false
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    private companion object {
        private const val TAG = "VoiceInputController"
    }
}
