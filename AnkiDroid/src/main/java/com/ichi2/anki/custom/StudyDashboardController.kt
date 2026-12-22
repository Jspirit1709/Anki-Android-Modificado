// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.custom

import android.content.Context
import android.view.View
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.lifecycle.LifecycleCoroutineScope
import com.ichi2.anki.CollectionManager.withCol
import com.ichi2.anki.R
import kotlinx.coroutines.launch
import timber.log.Timber
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * Populates the DeckPicker Activity Calendar Heatmap and Today's Stats card directly
 * from the Anki collection's `revlog` table, so all PC reviews synced via AnkiWeb appear here.
 */
class StudyDashboardController(
    private val context: Context,
    private val rootView: View,
    private val lifecycleScope: LifecycleCoroutineScope,
) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val headerView: View? = rootView.findViewById(R.id.custom_dashboard_header)
    private val bodyView: View? = rootView.findViewById(R.id.custom_dashboard_body)
    private val toggleIcon: TextView? = rootView.findViewById(R.id.custom_dash_toggle_icon)
    private val streakText: TextView? = rootView.findViewById(R.id.custom_dash_streak)
    private val studiedText: TextView? = rootView.findViewById(R.id.custom_dash_studied)
    private val timeText: TextView? = rootView.findViewById(R.id.custom_dash_time)
    private val paceText: TextView? = rootView.findViewById(R.id.custom_dash_pace)
    private val retentionText: TextView? = rootView.findViewById(R.id.custom_dash_retention)
    private val heatmapView: ActivityHeatmapView? = rootView.findViewById(R.id.custom_dash_heatmap)

    private var collapsed: Boolean = prefs.getBoolean(KEY_COLLAPSED, false)

    init {
        applyCollapsedState()
        headerView?.setOnClickListener {
            collapsed = !collapsed
            prefs.edit().putBoolean(KEY_COLLAPSED, collapsed).apply()
            applyCollapsedState()
        }
    }

    private fun applyCollapsedState() {
        bodyView?.isVisible = !collapsed
        toggleIcon?.text = if (collapsed) "▸" else "▾"
    }

    fun refresh() {
        if (heatmapView == null) return
        lifecycleScope.launch {
            try {
                val stats = queryDashboardStats()
                applyStats(stats)
            } catch (e: Exception) {
                Timber.w(e, "StudyDashboardController: failed to load revlog stats")
            }
        }
    }

    private suspend fun queryDashboardStats(): DashboardStats = withCol {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val dayCutoffMs = sched.dayCutoff * 1000L
        val startOfTodayMs = dayCutoffMs - MS_PER_DAY
        val earliestMs = dayCutoffMs - (LOOKBACK_DAYS * MS_PER_DAY)

        val counts = HashMap<LocalDate, Int>()
        var studiedToday = 0
        var timeTodayMs = 0L
        var passedToday = 0

        db.query(
            "SELECT id, ease, time FROM revlog WHERE id >= ? ORDER BY id ASC",
            earliestMs,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val revIdMs = cursor.getLong(0)
                val ease = cursor.getInt(1)
                val timeMs = cursor.getLong(2)

                val date = Instant.ofEpochMilli(revIdMs).atZone(zone).toLocalDate()
                counts[date] = (counts[date] ?: 0) + 1

                if (revIdMs >= startOfTodayMs) {
                    studiedToday += 1
                    timeTodayMs += timeMs.coerceAtLeast(0L)
                    if (ease >= 2) {
                        passedToday += 1
                    }
                }
            }
        }

        val streak = computeStreak(counts, today)
        val minutes = timeTodayMs / 60_000.0
        val paceSec = if (studiedToday > 0) (timeTodayMs / 1000.0) / studiedToday else 0.0
        val retentionPct = if (studiedToday > 0) (passedToday * 100) / studiedToday else 0

        DashboardStats(
            studiedToday = studiedToday,
            minutesToday = minutes,
            paceSeconds = paceSec,
            retentionPct = retentionPct,
            streakDays = streak,
            countsByDate = counts,
            today = today,
        )
    }

    private fun computeStreak(counts: Map<LocalDate, Int>, today: LocalDate): Int {
        var streak = 0
        var cursor = if ((counts[today] ?: 0) > 0) today else today.minusDays(1)
        while ((counts[cursor] ?: 0) > 0) {
            streak += 1
            cursor = cursor.minusDays(1)
        }
        return streak
    }

    private fun applyStats(stats: DashboardStats) {
        studiedText?.text = context.getString(R.string.custom_dash_cards_value, stats.studiedToday)
        timeText?.text = String.format(Locale.US, context.getString(R.string.custom_dash_time_value), stats.minutesToday)
        paceText?.text = String.format(Locale.US, context.getString(R.string.custom_dash_pace_value), stats.paceSeconds)
        retentionText?.text = context.getString(R.string.custom_dash_retention_value, stats.retentionPct)
        streakText?.text = when (stats.streakDays) {
            0 -> context.getString(R.string.custom_dash_streak_zero)
            1 -> context.getString(R.string.custom_dash_streak_one)
            else -> context.getString(R.string.custom_dash_streak_many, stats.streakDays)
        }
        heatmapView?.setData(stats.countsByDate, stats.today)
    }

    private data class DashboardStats(
        val studiedToday: Int,
        val minutesToday: Double,
        val paceSeconds: Double,
        val retentionPct: Int,
        val streakDays: Int,
        val countsByDate: Map<LocalDate, Int>,
        val today: LocalDate,
    )

    companion object {
        private const val PREFS_NAME = "anki_custom_dashboard"
        private const val KEY_COLLAPSED = "collapsed"
        private const val MS_PER_DAY = 86_400_000L
        private const val LOOKBACK_DAYS = 140L
    }
}
