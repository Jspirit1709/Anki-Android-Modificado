// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.custom

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.isVisible
import com.ichi2.anki.R
import com.ichi2.anki.common.utils.android.showThemedToast
import kotlin.math.abs

/**
 * Floating draggable Pomodoro timer for the Reviewer screen.
 * Persists remaining time, phase (Focus / Break), and completed cycles in SharedPreferences.
 * Automatically pauses when leaving the Reviewer and resumes when returning.
 */
class PomodoroOverlayController(
    private val context: Context,
    private val rootView: View,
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
    private var isWidgetVisible: Boolean = true

    private val widgetRoot: View? = rootView.findViewById(R.id.pomodoro_widget_root)
    private val modeLabel: TextView? = rootView.findViewById(R.id.pomodoro_mode_label)
    private val timeText: TextView? = rootView.findViewById(R.id.pomodoro_time_text)
    private val cyclesDots: TextView? = rootView.findViewById(R.id.pomodoro_cycles_dots)
    private val playPauseBtn: TextView? = rootView.findViewById(R.id.pomodoro_play_pause_btn)
    private val resetBtn: TextView? = rootView.findViewById(R.id.pomodoro_reset_btn)
    private val skipBtn: TextView? = rootView.findViewById(R.id.pomodoro_skip_btn)
    private val closeBtn: TextView? = rootView.findViewById(R.id.pomodoro_close_btn)
    private val settingsBtn: TextView? = rootView.findViewById(R.id.pomodoro_settings_btn)

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!isRunning) return
            if (remainingSeconds > 0) {
                remainingSeconds -= 1
                saveState()
                render()
                handler.postDelayed(this, 1000L)
            } else {
                onPhaseFinished()
            }
        }
    }

    init {
        setupListeners()
        restorePosition()
        render()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupListeners() {
        modeLabel?.setOnClickListener { showDurationSettings() }
        settingsBtn?.setOnClickListener { showDurationSettings() }
        playPauseBtn?.setOnClickListener {
            if (isRunning) pause() else start()
        }
        resetBtn?.setOnClickListener {
            remainingSeconds = if (isBreakPhase) breakMinutes * 60 else focusMinutes * 60
            saveState()
            render()
        }
        skipBtn?.setOnClickListener {
            advancePhase(notify = false)
        }
        closeBtn?.setOnClickListener {
            isWidgetVisible = false
            pause()
            saveState()
            render()
        }

        // Allow dragging the widget smoothly anywhere on screen
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0f
        var startY = 0f
        var dragging = false
        widgetRoot?.setOnTouchListener { view, event ->
            val parent = view.parent as? ViewGroup ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = view.x
                    startY = view.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (dragging || abs(dx) > 8f || abs(dy) > 8f) {
                        dragging = true
                        val maxX = (parent.width - view.width).coerceAtLeast(0).toFloat()
                        val maxY = (parent.height - view.height).coerceAtLeast(0).toFloat()
                        view.x = (startX + dx).coerceIn(0f, maxX)
                        view.y = (startY + dy).coerceIn(0f, maxY)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        prefs.edit()
                            .putFloat(KEY_POS_X, view.x)
                            .putFloat(KEY_POS_Y, view.y)
                            .apply()
                    }
                    dragging
                }
                else -> false
            }
        }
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
                render()
            }
            .show()
    }
    private fun restorePosition() {
        val view = widgetRoot ?: return
        if (!prefs.contains(KEY_POS_X) || !prefs.contains(KEY_POS_Y)) return
        val savedX = prefs.getFloat(KEY_POS_X, 0f)
        val savedY = prefs.getFloat(KEY_POS_Y, 0f)
        view.post {
            val parent = view.parent as? ViewGroup ?: return@post
            val maxX = (parent.width - view.width).coerceAtLeast(0).toFloat()
            val maxY = (parent.height - view.height).coerceAtLeast(0).toFloat()
            view.x = savedX.coerceIn(0f, maxX)
            view.y = savedY.coerceIn(0f, maxY)
        }
    }

    fun toggleVisibility() {
        isWidgetVisible = !isWidgetVisible
        if (isWidgetVisible) {
            if (!isRunning) start()
        } else {
            pause()
        }
        saveState()
        render()
    }

    fun onResume() {
        if (isWidgetVisible) {
            widgetRoot?.isVisible = true
            if (autoStart) start()
        }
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
        render()
    }

    private fun pause() {
        isRunning = false
        handler.removeCallbacks(tickRunnable)
        saveState()
        render()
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
        render()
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
            .putBoolean(KEY_WIDGET_VISIBLE, isWidgetVisible)
            .apply()
    }

    private fun render() {
        widgetRoot?.apply {
            isVisible = isWidgetVisible
            bringToFront()
        }
        modeLabel?.setText(
            if (isBreakPhase) R.string.custom_pomodoro_break else R.string.custom_pomodoro_focus,
        )
        val mins = remainingSeconds / 60
        val secs = remainingSeconds % 60
        timeText?.text = String.format("%02d:%02d", mins, secs)
        playPauseBtn?.text = if (isRunning) "⏸" else "▶"
        val filled = completedCycles.coerceIn(0, 4)
        cyclesDots?.text = buildString {
            for (i in 0 until 4) {
                if (i > 0) append(' ')
                append(if (i < filled) '●' else '○')
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "anki_custom_pomodoro"
        private const val KEY_REMAINING_SECONDS = "remaining_seconds"
        private const val KEY_FOCUS_MINUTES = "focus_minutes"
        private const val KEY_BREAK_MINUTES = "break_minutes"
        private const val KEY_AUTO_START = "auto_start"
        private const val KEY_IS_BREAK = "is_break"
        private const val KEY_COMPLETED_CYCLES = "completed_cycles"
        private const val KEY_WIDGET_VISIBLE = "widget_visible"
        private const val KEY_POS_X = "pos_x"
        private const val KEY_POS_Y = "pos_y"
        private const val FOCUS_SECONDS = 25 * 60
        private const val BREAK_SECONDS = 5 * 60
    }
}
