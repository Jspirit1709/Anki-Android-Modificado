// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.custom

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlin.math.min

/**
 * Compact GitHub/Anki-style calendar heatmap matching the Onigiri dark lavender theme.
 * Displays the last [WEEKS] weeks (Monday top row through Sunday bottom row) with month labels.
 */
class ActivityHeatmapView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val todayStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
        color = Color.parseColor("#B4BEFE")
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#9399B2")
        textSize = 9.5f * density * resources.configuration.fontScale
    }
    private val rect = RectF()

    private var countsByDate: Map<LocalDate, Int> = emptyMap()
    private var today: LocalDate = LocalDate.now()

    fun setData(counts: Map<LocalDate, Int>, todayDate: LocalDate = LocalDate.now()) {
        countsByDate = counts
        today = todayDate
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredHeight = (108f * density).toInt() + paddingTop + paddingBottom
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = resolveSize(desiredHeight, heightMeasureSpec)
        setMeasuredDimension(width, height)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val availWidth = (width - paddingLeft - paddingRight).toFloat()
        val availHeight = (height - paddingTop - paddingBottom).toFloat()
        if (availWidth <= 0f || availHeight <= 0f) return

        val dayLabelWidth = 16f * density
        val monthLabelHeight = 14f * density
        val gap = 2.5f * density

        val maxCellW = (availWidth - dayLabelWidth - gap * (WEEKS - 1)) / WEEKS
        val maxCellH = (availHeight - monthLabelHeight - gap * (DAYS - 1)) / DAYS
        val cellSize = min(maxCellW, maxCellH).coerceAtLeast(3f * density)

        val gridWidth = WEEKS * cellSize + (WEEKS - 1) * gap
        val startX = paddingLeft + dayLabelWidth + ((availWidth - dayLabelWidth - gridWidth).coerceAtLeast(0f) / 2f)
        val startY = paddingTop + monthLabelHeight

        // Draw weekday letters on the left
        val dayLabels = arrayOf("L", "M", "X", "J", "V", "S", "D")
        val textOffsetY = (labelPaint.descent() + labelPaint.ascent()) / 2f
        for (row in 0 until DAYS) {
            val cy = startY + row * (cellSize + gap) + cellSize / 2f - textOffsetY
            canvas.drawText(dayLabels[row], paddingLeft.toFloat(), cy, labelPaint)
        }

        // First cell corresponds to the Monday of (WEEKS - 1) weeks before today's week
        val currentWeekMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val firstDate = currentWeekMonday.minusWeeks((WEEKS - 1).toLong())
        val monthNames = arrayOf("ene", "feb", "mar", "abr", "may", "jun", "jul", "ago", "sept", "oct", "nov", "dic")
        var lastMonth = -1
        val corner = cellSize * 0.25f

        for (col in 0 until WEEKS) {
            val colMonday = firstDate.plusWeeks(col.toLong())
            val month = colMonday.monthValue
            if (month != lastMonth) {
                lastMonth = month
                val labelX = startX + col * (cellSize + gap)
                canvas.drawText(monthNames[month - 1], labelX, paddingTop + 10f * density, labelPaint)
            }

            for (row in 0 until DAYS) {
                val date = colMonday.plusDays(row.toLong())
                if (date.isAfter(today)) continue

                val count = countsByDate[date] ?: 0
                cellPaint.color = colorForCount(count)
                val left = startX + col * (cellSize + gap)
                val top = startY + row * (cellSize + gap)
                rect.set(left, top, left + cellSize, top + cellSize)
                canvas.drawRoundRect(rect, corner, corner, cellPaint)
                if (date == today) {
                    canvas.drawRoundRect(rect, corner, corner, todayStrokePaint)
                }
            }
        }
    }

    private fun colorForCount(count: Int): Int = when {
        count <= 0 -> Color.parseColor("#25283D")
        count < 10 -> Color.parseColor("#47558C")
        count < 25 -> Color.parseColor("#677FD0")
        count < 50 -> Color.parseColor("#89B4FA")
        else -> Color.parseColor("#B4BEFE")
    }

    companion object {
        private const val WEEKS = 18
        private const val DAYS = 7
    }
}
