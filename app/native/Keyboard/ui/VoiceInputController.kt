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
import java.util.concurrent.atomic.AtomicLong

sealed class VoiceSessionState {
    object Idle : VoiceSessionState()
    data class Listening(val rmsDb: Float, val partialText: String) : VoiceSessionState()
    object Processing : VoiceSessionState()
    data class Error(val errorCode: Int, val messageResId: Int) : VoiceSessionState()
}

class VoiceInputController(
    private val context: Context,
    private val uiHandler: Handler,
    private val isVoiceEnabled: () -> Boolean,
    private val onResultText: (String) -> Unit,
    private val onPartialText: (String) -> Unit = {},
    private val onCancelComposing: () -> Unit = {},
    private val onFinishComposing: () -> Unit = {},
    private val onStateChanged: (VoiceSessionState) -> Unit = {},
) {
    private var speechRecognizer: SpeechRecognizer? = null
    private var isVoiceListening: Boolean = false
    private var currentRmsDb: Float = 0f
    private var lastPartialText: String = ""
    private val sessionToken = AtomicLong(0L)
    private var activeListenerToken: Long = 0L
    private var pendingStartRunnable: Runnable? = null

    var currentState: VoiceSessionState = VoiceSessionState.Idle
        private set

    fun isSessionActive(): Boolean {
        return isVoiceListening ||
            lastPartialText.isNotEmpty() ||
            pendingStartRunnable != null ||
            currentState is VoiceSessionState.Listening ||
            currentState is VoiceSessionState.Processing
    }

    fun toggle() {
        if (isSessionActive()) {
            stop()
        } else {
            start()
        }
    }

    fun start() {
        if (!isVoiceEnabled()) return
        if (context.checkCallingOrSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            emitState(VoiceSessionState.Error(-1, R.string.permission_required_voice_input))
            Toast.makeText(
                context,
                context.getString(R.string.permission_required_voice_input),
                Toast.LENGTH_SHORT,
            ).show()
            return
        }

        clearPendingStartRunnable()
        val token = sessionToken.incrementAndGet()
        activeListenerToken = token

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        val startRunnable = object : Runnable {
            override fun run() {
                if (pendingStartRunnable === this) {
                    pendingStartRunnable = null
                }
                if (sessionToken.get() != token || !isVoiceEnabled()) {
                    return
                }
                try {
                    if (speechRecognizer == null) {
                        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                            setRecognitionListener(createRecognitionListener())
                        }
                    }
                    lastPartialText = ""
                    currentRmsDb = 0f
                    isVoiceListening = true
                    emitState(VoiceSessionState.Listening(0f, ""))
                    speechRecognizer?.startListening(intent)
                    Toast.makeText(context, context.getString(R.string.listening_voice_input), Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to start speech recognizer", e)
                    isVoiceListening = false
                    emitState(VoiceSessionState.Error(-2, R.string.voice_input_failed))
                    Toast.makeText(context, context.getString(R.string.voice_input_failed), Toast.LENGTH_SHORT).show()
                }
            }
        }
        pendingStartRunnable = startRunnable
        uiHandler.post(startRunnable)
    }

    fun stop() {
        val hadActiveSession = isSessionActive()
        sessionToken.incrementAndGet()
        clearPendingStartRunnable()
        isVoiceListening = false
        lastPartialText = ""
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.cancel() }
        if (hadActiveSession) {
            onCancelComposing()
        }
        emitState(VoiceSessionState.Idle)
    }

    fun finalizeAndStop() {
        val hasPartial = lastPartialText.isNotEmpty()
        val wasActive = isSessionActive()
        if (!wasActive && currentState !is VoiceSessionState.Error) return

        sessionToken.incrementAndGet()
        clearPendingStartRunnable()
        isVoiceListening = false
        lastPartialText = ""
        runCatching { speechRecognizer?.stopListening() }
        runCatching { speechRecognizer?.cancel() }
        if (hasPartial) {
            onFinishComposing()
        }
        emitState(VoiceSessionState.Idle)
    }

    fun destroy() {
        stop()
        clearPendingStartRunnable()
        runCatching { speechRecognizer?.destroy() }
        speechRecognizer = null
    }

    private fun clearPendingStartRunnable() {
        pendingStartRunnable?.let { uiHandler.removeCallbacks(it) }
        pendingStartRunnable = null
    }

    internal fun hasPendingStartRunnableForTesting(): Boolean = pendingStartRunnable != null

    internal fun simulateStartForTesting() {
        clearPendingStartRunnable()
        activeListenerToken = sessionToken.incrementAndGet()
        isVoiceListening = true
        lastPartialText = ""
        currentRmsDb = 0f
        emitState(VoiceSessionState.Listening(0f, ""))
    }

    internal fun simulatePartialForTesting(partial: String, rmsDb: Float = 12f) {
        if (!isVoiceListening) return
        currentRmsDb = rmsDb
        handlePartialTranscript(partial)
    }

    internal fun simulateProcessingForTesting() {
        isVoiceListening = false
        emitState(VoiceSessionState.Processing)
    }

    internal fun simulateResultsForTesting(finalRaw: String) {
        handleFinalTranscript(finalRaw)
    }

    internal fun simulateErrorForTesting(errorCode: Int) {
        handleSpeechError(errorCode)
    }

    private fun handlePartialTranscript(partial: String) {
        val cleaned = partial.trim()
        if (cleaned.isEmpty()) return
        lastPartialText = cleaned
        emitState(VoiceSessionState.Listening(currentRmsDb, cleaned))
        onPartialText(cleaned)
    }

    private fun handleFinalTranscript(raw: String) {
        isVoiceListening = false
        lastPartialText = ""
        val formatted = applyAutoPunctuation(raw)
        if (formatted.isNotEmpty()) {
            onResultText(formatted)
        } else {
            onCancelComposing()
        }
        emitState(VoiceSessionState.Idle)
    }

    private fun handleSpeechError(error: Int) {
        isVoiceListening = false
        lastPartialText = ""
        onCancelComposing()
        emitState(VoiceSessionState.Error(error, R.string.error_voice_input))
    }

    private fun emitState(state: VoiceSessionState) {
        currentState = state
        onStateChanged(state)
    }

    private fun createRecognitionListener(): RecognitionListener {
        return object : RecognitionListener {
            private fun isCurrentSession(): Boolean = sessionToken.get() == activeListenerToken

            override fun onReadyForSpeech(params: Bundle?) {
                if (isCurrentSession() && isVoiceListening) {
                    emitState(VoiceSessionState.Listening(currentRmsDb, lastPartialText))
                }
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {
                if (!isCurrentSession() || !isVoiceListening) return
                currentRmsDb = rmsdB
                emitState(VoiceSessionState.Listening(rmsdB, lastPartialText))
            }

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                if (isCurrentSession() && isVoiceListening) {
                    isVoiceListening = false
                    emitState(VoiceSessionState.Processing)
                }
            }

            override fun onError(error: Int) {
                if (!isCurrentSession()) return
                handleSpeechError(error)
                Toast.makeText(
                    context,
                    context.getString(R.string.error_voice_input, error),
                    Toast.LENGTH_SHORT,
                ).show()
            }

            override fun onResults(results: Bundle?) {
                if (!isCurrentSession()) return
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val top = matches?.firstOrNull().orEmpty()
                handleFinalTranscript(top)
            }

            override fun onPartialResults(partialResults: Bundle?) {
                if (!isCurrentSession()) return
                val partials = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val text = partials?.firstOrNull() ?: return
                handlePartialTranscript(text)
            }

            override fun onEvent(eventType: Int, params: Bundle?) {}
        }
    }

    companion object {
        private const val TAG = "VoiceInputController"
        private val TERMINAL_PUNCTUATION = setOf('.', '?', '!')

        fun applyAutoPunctuation(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val capitalized = trimmed.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.uppercaseChar() else ch
            }
            val punctuated = if (capitalized.last() in TERMINAL_PUNCTUATION) {
                capitalized
            } else {
                "$capitalized."
            }
            return "$punctuated "
        }
    }
}
