// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.custom

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import java.time.LocalDateTime

/**
 * Native reviewer-menu Pomodoro controls.
 * Persists remaining time, phase (Focus / Break), and completed cycles in SharedPreferences.
 * Automatically starts when entering review when auto-start is enabled.
 */
class PomodoroOverlayController(
    private val context: Context,
) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val handler = Handler(Looper.getMainLooper())

    private var focusMinutes: Int = prefs.getInt(KEY_FOCUS_MINUTES, 25)
    private var breakMinutes: Int = prefs.getInt(KEY_BREAK_MINUTES, 5)
    private var autoStart: Boolean = prefs.getBoolean(KEY_AUTO_START, true)
    private var remainingSeconds: Int = prefs.getInt(KEY_REMAINING_SECONDS, focusMinutes * 60)
    private var isBreakPhase: Boolean = prefs.getBoolean(KEY_IS_BREAK, false)
    private var completedCycles: Int = prefs.getInt(KEY_COMPLETED_CYCLES, 0)
    private var isRunning: Boolean = false
    private var timerText: TextView? = null
    private var phaseText: TextView? = null
    private var startPauseButton: Button? = null
    private var controlsDialog: AlertDialog? = null
    private var pausedByUser: Boolean = false
    private var stateListener: ((isBreak: Boolean, running: Boolean, time: String) -> Unit)? = null

    /** El ciclo vuelve a empezar cada día. Como en Anki, el día cambia a las 4 a. m. */
    private fun resetIfNewDay() {
        val today = LocalDateTime.now().minusHours(4).toLocalDate().toString()
        if (prefs.getString(KEY_DAY, null) == today) return
        prefs.edit().putString(KEY_DAY, today).apply()
        isBreakPhase = false
        remainingSeconds = focusMinutes * 60
        completedCycles = 0
        pausedByUser = false
        saveState()
    }

    fun setStateListener(listener: ((isBreak: Boolean, running: Boolean, time: String) -> Unit)?) {
        stateListener = listener
        renderDialog()
    }

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            if (remainingSeconds > 0) {
                remainingSeconds -= 1
                saveState()
                renderDialog()
                handler.postDelayed(this, 1000L)
            } else {
                onPhaseFinished()
            }
        }
    }

    fun showControlsDialog() {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 12, 24, 8)
        }
        phaseText = TextView(context).apply {
            textSize = 14f
            gravity = android.view.Gravity.CENTER
        }
        timerText = TextView(context).apply {
            textSize = 36f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = android.view.Gravity.CENTER
            setPadding(0, 12, 0, 16)
        }
        content.addView(phaseText)
        content.addView(timerText)

        val mainActions = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        startPauseButton = actionButton(context.getString(if (isRunning) R.string.custom_pomodoro_pause else R.string.custom_pomodoro_start)) {
            pausedByUser = isRunning
            if (isRunning) pause() else start()
            renderDialog()
        }
        mainActions.addView(startPauseButton)
        mainActions.addView(actionButton(context.getString(R.string.custom_pomodoro_reset)) {
            remainingSeconds = (if (isBreakPhase) breakMinutes else focusMinutes) * 60
            saveState()
            renderDialog()
        })
        mainActions.addView(actionButton(context.getString(R.string.custom_pomodoro_skip)) {
            advancePhase(notify = false)
        })
        content.addView(mainActions)

        val settingsAction = Button(context).apply {
            text = context.getString(R.string.custom_pomodoro_settings)
            setOnClickListener { showDurationSettings() }
        }
        content.addView(settingsAction)

        controlsDialog = AlertDialog.Builder(context)
            .setTitle(R.string.custom_pomodoro_title)
            .setView(content)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        controlsDialog?.setOnDismissListener {
            timerText = null
            phaseText = null
            startPauseButton = null
            controlsDialog = null
        }
        renderDialog()
        controlsDialog?.show()
    }

    private fun actionButton(label: String, onClick: () -> Unit) =
        Button(context).apply {
            text = label
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { onClick() }
        }

    private fun showDurationSettings() {
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 8, 24, 0)
        }
        val focusPicker = NumberPicker(context).apply {
            minValue = 1
            maxValue = 120
            value = focusMinutes
            contentDescription = "Minutos de concentración"
        }
        val breakPicker = NumberPicker(context).apply {
            minValue = 1
            maxValue = 60
            value = breakMinutes
            contentDescription = "Minutos de descanso"
        }
        content.addView(TextView(context).apply { text = "Concentración (minutos)" })
        content.addView(focusPicker)
        content.addView(TextView(context).apply { text = "Descanso (minutos)" })
        content.addView(breakPicker)
        val autoStartToggle = CheckBox(context).apply {
            text = context.getString(R.string.custom_pomodoro_auto_start)
            isChecked = autoStart
        }
        content.addView(autoStartToggle)
        AlertDialog.Builder(context)
            .setTitle(R.string.custom_pomodoro_settings)
            .setView(content)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                focusMinutes = focusPicker.value
                breakMinutes = breakPicker.value
                autoStart = autoStartToggle.isChecked
                remainingSeconds = (if (isBreakPhase) breakMinutes else focusMinutes) * 60
                prefs.edit()
                    .putInt(KEY_FOCUS_MINUTES, focusMinutes)
                    .putInt(KEY_BREAK_MINUTES, breakMinutes)
                    .putBoolean(KEY_AUTO_START, autoStart)
                    .apply()
                saveState()
                if (autoStart && !isRunning) start()
                if (!autoStart && isRunning) pause()
                renderDialog()
            }
            .show()
    }

    fun onResume() {
        resetIfNewDay()
        renderDialog()
        if (autoStart && !pausedByUser) start()
    }

    fun onPause() {
        pause()
    }

    fun onDestroy() {
        handler.removeCallbacks(tickRunnable)
        saveState()
    }

    private fun start() {
        if (isRunning) return
        isRunning = true
        handler.removeCallbacks(tickRunnable)
        handler.postDelayed(tickRunnable, 1000L)
        renderDialog()
    }

    private fun pause() {
        isRunning = false
        handler.removeCallbacks(tickRunnable)
        saveState()
        renderDialog()
    }

    private fun onPhaseFinished() {
        advancePhase(notify = true)
    }

    private fun advancePhase(notify: Boolean) {
        if (!isBreakPhase) {
            completedCycles = (completedCycles + 1) % 4
            isBreakPhase = true
            remainingSeconds = breakMinutes * 60
            if (notify) {
                showThemedToast(context, context.getString(R.string.custom_pomodoro_focus_done), false)
            }
        } else {
            isBreakPhase = false
            remainingSeconds = focusMinutes * 60
            if (notify) {
                showThemedToast(context, context.getString(R.string.custom_pomodoro_break_done), false)
            }
        }
        saveState()
        renderDialog()
        if (isRunning) {
            handler.removeCallbacks(tickRunnable)
            handler.postDelayed(tickRunnable, 1000L)
        }
    }

    private fun saveState() {
        prefs.edit()
            .putInt(KEY_REMAINING_SECONDS, remainingSeconds)
            .putBoolean(KEY_IS_BREAK, isBreakPhase)
            .putInt(KEY_COMPLETED_CYCLES, completedCycles)
            .apply()
    }

    private fun renderDialog() {
        val time = String.format("%02d:%02d", remainingSeconds / 60, remainingSeconds % 60)
        stateListener?.invoke(isBreakPhase, isRunning, time)
        phaseText?.setText(if (isBreakPhase) R.string.custom_pomodoro_break else R.string.custom_pomodoro_focus)
        timerText?.text = time
        startPauseButton?.setText(if (isRunning) R.string.custom_pomodoro_pause else R.string.custom_pomodoro_start)
    }

    companion object {
        private const val PREFS_NAME = "anki_custom_pomodoro"
        private const val KEY_REMAINING_SECONDS = "remaining_seconds"
        private const val KEY_FOCUS_MINUTES = "focus_minutes"
        private const val KEY_BREAK_MINUTES = "break_minutes"
        private const val KEY_AUTO_START = "auto_start"
        private const val KEY_IS_BREAK = "is_break"
        private const val KEY_DAY = "day"
        private const val KEY_COMPLETED_CYCLES = "completed_cycles"
    }
}
