// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.custom

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.appcompat.app.AlertDialog
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import java.text.Normalizer
import java.util.Locale

/**
 * Hands-free Spanish voice command controller using Android's SpeechRecognizer.
 * Exact commands match the desktop addon:
 * - mostrar / mostrar respuesta / mostrar respuestas
 * - otra / otra vez
 * - difícil
 * - bien
 * - fácil
 */
class VoiceCommandController(
    private val context: Context,
    private val onShowAnswer: () -> Unit,
    private val onAnswer: (VoiceRating) -> Unit,
    private val onStateChanged: (Boolean) -> Unit,
) {
    enum class VoiceRating { AGAIN, HARD, GOOD, EASY }

    private val handler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var active: Boolean = false
    private var pausedByLifecycle: Boolean = false

    val isActive: Boolean
        get() = active

    private val restartRunnable = Runnable {
        if (active && !pausedByLifecycle) {
            startListeningInternal()
        }
    }

    fun toggle() {
        if (active) {
            stop(notifyUser = true)
        } else {
            start()
        }
    }

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            showThemedToast(context, context.getString(R.string.custom_voice_not_available), false)
            return
        }
        active = true
        pausedByLifecycle = false
        onStateChanged(true)
        showThemedToast(context, context.getString(R.string.custom_voice_active), true)
        startListeningInternal()
    }

    fun stop(notifyUser: Boolean = true) {
        active = false
        handler.removeCallbacks(restartRunnable)
        destroyRecognizer()
        onStateChanged(false)
        if (notifyUser) {
            showThemedToast(context, context.getString(R.string.custom_voice_stopped), true)
        }
    }

    fun onPause() {
        if (active) {
            pausedByLifecycle = true
            handler.removeCallbacks(restartRunnable)
            destroyRecognizer()
        }
    }

    fun onResume() {
        if (active && pausedByLifecycle) {
            pausedByLifecycle = false
            scheduleRestart(300L)
        }
    }

    fun destroy() {
        active = false
        handler.removeCallbacks(restartRunnable)
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        try {
            speechRecognizer?.stopListening()
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
        } catch (_: Exception) {
        }
        speechRecognizer = null
    }

    private fun startListeningInternal() {
        if (!active || pausedByLifecycle) return
        try {
            if (speechRecognizer == null) {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                    setRecognitionListener(listener)
                }
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "es-ES")
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            }
            speechRecognizer?.startListening(intent)
        } catch (_: Exception) {
            scheduleRestart(900L)
        }
    }

    private fun scheduleRestart(delayMs: Long) {
        handler.removeCallbacks(restartRunnable)
        if (active && !pausedByLifecycle) {
            handler.postDelayed(restartRunnable, delayMs)
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onError(error: Int) {
            val delay = when (error) {
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 600L
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                    stop(notifyUser = false)
                    showThemedToast(
                        context,
                        context.getString(R.string.custom_voice_permission_denied),
                        false,
                    )
                    return
                }
                else -> 350L
            }
            scheduleRestart(delay)
        }

        override fun onResults(results: Bundle?) {
            val candidates = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
            handleCandidates(candidates)
            scheduleRestart(250L)
        }
    }

    private fun handleCandidates(candidates: List<String>) {
        val action = matchCommand(candidates) ?: return
        when (action) {
            "show" -> onShowAnswer()
            "again" -> onAnswer(VoiceRating.AGAIN)
            "difficult" -> onAnswer(VoiceRating.HARD)
            "good" -> onAnswer(VoiceRating.GOOD)
            "easy" -> onAnswer(VoiceRating.EASY)
        }
    }

    companion object {
        private val COMMAND_PAIRS: List<Pair<String, String>> = listOf(
            "mostrar respuestas" to "show",
            "mostrar respuesta" to "show",
            "otra vez" to "again",
            "mostrar" to "show",
            "dificil" to "difficult",
            "facil" to "easy",
            "otra" to "again",
            "bien" to "good",
        )
        private val EXACT_MAP: Map<String, String> = COMMAND_PAIRS.toMap()

        fun normalizeText(raw: String): String {
            if (raw.isBlank()) return ""
            val lower = raw.lowercase(Locale.ROOT).trim()
            val decomposed = Normalizer.normalize(lower, Normalizer.Form.NFD)
            val withoutMarks = decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            return withoutMarks
                .replace(Regex("[^a-z0-9\\s]+"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
        }

        fun matchCommand(candidates: List<String>): String? {
            // Pass 1: exact match across top alternatives
            for (cand in candidates) {
                val norm = normalizeText(cand)
                val exact = EXACT_MAP[norm]
                if (exact != null) return exact
            }
            // Pass 2: whole-phrase match inside a short utterance (<= 4 words)
            for (cand in candidates) {
                val norm = normalizeText(cand)
                if (norm.isEmpty() || norm.split(' ').size > 4) continue
                val padded = " $norm "
                for ((phrase, action) in COMMAND_PAIRS) {
                    if (padded.contains(" $phrase ")) return action
                }
            }
            return null
        }

        fun showCommandsDialog(context: Context) {
            AlertDialog.Builder(context)
                .setTitle(R.string.custom_voice_commands_title)
                .setMessage(R.string.custom_voice_commands_body)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        }
    }
}
