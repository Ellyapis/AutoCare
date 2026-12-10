package com.example.autocare.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.MotionEvent
import androidx.core.content.ContextCompat
import com.example.autocare.R
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ChartAmount(val label: String, val amount: Long)
data class MonthAmount(val label: String, val total: Long, val date: java.time.LocalDate)

internal val chartPalette = intArrayOf(R.color.ac_primary, R.color.ac_info, R.color.ac_success, R.color.ac_warning, R.color.ac_error)

class ExpenseDonutView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var amounts: List<ChartAmount> = emptyList(); set(value) { field = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val values = amounts.filter { it.amount > 0 }
        if (values.isEmpty()) {
            paint.color = ContextCompat.getColor(context, R.color.ac_text_secondary); paint.textSize = 14f * resources.displayMetrics.scaledDensity
            val message = context.getString(R.string.stats_no_records)
            val x = paddingLeft + (width - paddingLeft - paddingRight - paint.measureText(message)) / 2f
            canvas.drawText(message, x, height / 2f + paint.textSize / 3, paint); return
        }
        val density = resources.displayMetrics.density
        val stroke = 18f * density
        val inset = stroke / 2f + 2f * density
        val contentWidth = (width - paddingLeft - paddingRight).toFloat()
        val contentHeight = (height - paddingTop - paddingBottom).toFloat()
        val diameter = min(112f * density, min(contentWidth, contentHeight) - inset * 2).coerceAtLeast(0f)
        val centerX = paddingLeft + contentWidth / 2f
        val centerY = paddingTop + contentHeight / 2f
        rect.set(centerX - diameter / 2f, centerY - diameter / 2f, centerX + diameter / 2f, centerY + diameter / 2f)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = stroke; paint.strokeCap = Paint.Cap.BUTT
        val total = values.sumOf { it.amount }.toFloat(); var angle = -90f
        values.forEachIndexed { index, item ->
            paint.color = ContextCompat.getColor(context, chartPalette[index % chartPalette.size])
            val sweep = item.amount / total * 360f
            canvas.drawArc(rect, angle, sweep, false, paint); angle += sweep
        }
        paint.style = Paint.Style.FILL
    }
}

class MonthlySpendChartView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    var months: List<MonthAmount> = emptyList(); set(value) { field = value; invalidate() }
    var onMonthSelected: ((MonthAmount) -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var plotLeft = 0f
    private var plotRight = 0f
    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (months.isEmpty()) return
        val density = resources.displayMetrics.density
        val labelSize = 10f * resources.displayMetrics.scaledDensity
        paint.textSize = labelSize; paint.color = ContextCompat.getColor(context, R.color.ac_text_secondary)
        val left = paddingLeft + 34f * density; val right = width - paddingRight - 4f * density
        plotLeft = left; plotRight = right
        val top = paddingTop + 5f * density; val bottom = height - paddingBottom - 25f * density
        val maxValue = max(1L, months.maxOf { it.total }).toFloat()
        paint.strokeWidth = density
        for (tick in 0..3) {
            val y = bottom - (bottom - top) * tick / 3f
            canvas.drawLine(left, y, right, y, paint)
            val value = maxValue * tick / 3f / 100_000f
            val axisLabel = if (value == 0f) "0" else context.getString(R.string.stats_axis_thousands, if (value >= 10) value.roundToInt().toString() else "%.1f".format(java.util.Locale.forLanguageTag("ru-RU"), value))
            canvas.drawText(axisLabel, paddingLeft.toFloat(), y + labelSize / 3, paint)
        }
        val cell = (right - left) / months.size; val barWidth = minOf(22f * density, cell * .58f)
        val maxLabels = ((right - left) / (labelSize * 3.5f)).toInt().coerceAtLeast(1)
        val labelStep = (months.size + maxLabels - 1) / maxLabels
        months.forEachIndexed { index, month ->
            val x = left + cell * (index + .5f)
            if (month.total > 0) {
                val barHeight = (bottom - top) * month.total / maxValue
                paint.color = ContextCompat.getColor(context, R.color.ac_chart_neutral)
                canvas.drawRoundRect(x - barWidth / 2, bottom - barHeight, x + barWidth / 2, bottom, 3f * density, 3f * density, paint)
            }
            paint.color = ContextCompat.getColor(context, R.color.ac_text_secondary)
            if (index % labelStep == 0) {
                val label = month.label
                canvas.drawText(label, x - paint.measureText(label) / 2, height - paddingBottom - 5f * density, paint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP && months.isNotEmpty() && plotRight > plotLeft) {
            val cell = (plotRight - plotLeft) / months.size
            val index = ((event.x - plotLeft) / cell).toInt()
            if (index in months.indices) {
                onMonthSelected?.invoke(months[index])
                performClick()
                return true
            }
        }
        return event.action == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
