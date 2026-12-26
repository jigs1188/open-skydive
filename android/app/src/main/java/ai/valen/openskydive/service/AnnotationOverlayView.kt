package ai.valen.openskydive.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import ai.valen.openskydive.agent.ActionParser
import ai.valen.openskydive.model.AgentAction
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

class AnnotationOverlayView(context: Context) : View(context) {
    private val marks = mutableListOf<AgentAction>()
    private var pendingTarget: Pair<Int, Int>? = null

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        strokeCap = Paint.Cap.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 34f
        isFakeBoldText = true
    }

    private val labelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(220, 17, 24, 39)
    }

    fun setPendingTarget(normX: Int?, normY: Int?) {
        pendingTarget = if (normX != null && normY != null) normX to normY else null
        postInvalidate()
    }

    fun addAnnotation(action: AgentAction) {
        if (action is AgentAction.ClearMarks) {
            marks.clear()
        } else {
            marks.add(action)
        }
        postInvalidate()
    }

    fun clearAll() {
        marks.clear()
        pendingTarget = null
        postInvalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width
        val h = height
        if (w <= 0 || h <= 0) return

        for (action in marks) {
            when (action) {
                is AgentAction.Mark -> drawMark(canvas, action, w, h)
                is AgentAction.Arrow -> drawArrow(canvas, action, w, h)
                else -> {}
            }
        }

        pendingTarget?.let { (nx, ny) ->
            val cx = ActionParser.toScreenPx(nx, w)
            val cy = ActionParser.toScreenPx(ny, h)
            strokePaint.color = Color.parseColor("#205DE8")
            strokePaint.strokeWidth = 7f
            fillPaint.color = Color.argb(50, 32, 93, 232)
            canvas.drawCircle(cx, cy, 46f, fillPaint)
            canvas.drawCircle(cx, cy, 46f, strokePaint)
            canvas.drawCircle(cx, cy, 10f, strokePaint)
        }
    }

    private fun drawMark(canvas: Canvas, mark: AgentAction.Mark, w: Int, h: Int) {
        val cx = ActionParser.toScreenPx(mark.x, w)
        val cy = ActionParser.toScreenPx(mark.y, h)
        val bw = ActionParser.toScreenPx(mark.width, w).coerceAtLeast(48f)
        val bh = ActionParser.toScreenPx(mark.height, h).coerceAtLeast(48f)
        val color = parseColor(mark.color)
        strokePaint.color = color
        strokePaint.strokeWidth = 6f
        fillPaint.color = Color.argb(38, Color.red(color), Color.green(color), Color.blue(color))

        when (mark.shape) {
            "circle" -> {
                val r = maxOf(bw, bh) / 2f
                canvas.drawCircle(cx, cy, r, fillPaint)
                canvas.drawCircle(cx, cy, r, strokePaint)
            }
            "label" -> {
                canvas.drawCircle(cx, cy, 16f, strokePaint)
            }
            else -> {
                val rect = RectF(cx - bw / 2f, cy - bh / 2f, cx + bw / 2f, cy + bh / 2f)
                canvas.drawRoundRect(rect, 18f, 18f, fillPaint)
                canvas.drawRoundRect(rect, 18f, 18f, strokePaint)
            }
        }

        if (mark.label.isNotEmpty()) {
            drawBadge(canvas, cx, (cy - bh / 2f - 18f).coerceAtLeast(48f), mark.label)
        }
    }

    private fun drawArrow(canvas: Canvas, arrow: AgentAction.Arrow, w: Int, h: Int) {
        val x1 = ActionParser.toScreenPx(arrow.x, w)
        val y1 = ActionParser.toScreenPx(arrow.y, h)
        val x2 = ActionParser.toScreenPx(arrow.x2, w)
        val y2 = ActionParser.toScreenPx(arrow.y2, h)
        strokePaint.color = parseColor(arrow.color)
        strokePaint.strokeWidth = 7f
        canvas.drawLine(x1, y1, x2, y2, strokePaint)

        val angle = atan2((y2 - y1).toDouble(), (x2 - x1).toDouble())
        val headLen = 28.0
        val headPath = Path().apply {
            moveTo(x2, y2)
            lineTo(
                (x2 - headLen * cos(angle - Math.PI / 6)).toFloat(),
                (y2 - headLen * sin(angle - Math.PI / 6)).toFloat()
            )
            moveTo(x2, y2)
            lineTo(
                (x2 - headLen * cos(angle + Math.PI / 6)).toFloat(),
                (y2 - headLen * sin(angle + Math.PI / 6)).toFloat()
            )
        }
        canvas.drawPath(headPath, strokePaint)
        if (arrow.label.isNotEmpty()) {
            drawBadge(canvas, (x1 + x2) / 2f, (y1 + y2) / 2f - 20f, arrow.label)
        }
    }

    private fun drawBadge(canvas: Canvas, cx: Float, cy: Float, text: String) {
        val tw = labelPaint.measureText(text)
        val padH = 18f
        val rect = RectF(cx - tw / 2f - padH, cy - 34f, cx + tw / 2f + padH, cy + 12f)
        canvas.drawRoundRect(rect, 14f, 14f, labelBgPaint)
        canvas.drawText(text, cx - tw / 2f, cy - 2f, labelPaint)
    }

    private fun parseColor(name: String): Int = when (name) {
        "red" -> Color.parseColor("#DC2626")
        "green" -> Color.parseColor("#16A34A")
        "amber" -> Color.parseColor("#D97706")
        "white" -> Color.WHITE
        "black" -> Color.BLACK
        else -> Color.parseColor("#205DE8")
    }
}
