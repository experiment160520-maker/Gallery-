package app.aurora.gallery.ui

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.ui.geometry.Offset
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

enum class MarkKind(val label: String) { PEN("Pen"), HIGHLIGHT("Highlighter"), ARROW("Arrow"), TEXT("Text") }

/** One drawing. Points are fractions of the picture; [size] is a fraction of its shorter side. */
data class Mark(val kind: MarkKind, val points: List<Offset>, val color: Int, val size: Float, val text: String = "")

/** Draws on a picture that occupies [width] × [height] starting at ([left], [top]). Used for preview and saving. */
fun drawMarks(canvas: Canvas, marks: List<Mark>, left: Float, top: Float, width: Float, height: Float) {
    val short = minOf(width, height)
    for (mark in marks) {
        if (mark.points.isEmpty()) continue
        fun x(p: Offset) = left + p.x * width
        fun y(p: Offset) = top + p.y * height
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = mark.color
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = mark.size * short
        }
        val first = mark.points.first()
        val last = mark.points.last()
        when (mark.kind) {
            MarkKind.PEN, MarkKind.HIGHLIGHT -> {
                if (mark.kind == MarkKind.HIGHLIGHT) {
                    paint.alpha = 100
                    paint.strokeWidth *= 4
                    paint.strokeCap = Paint.Cap.SQUARE
                }
                val path = Path().apply {
                    moveTo(x(first), y(first))
                    for (p in mark.points) lineTo(x(p), y(p))
                }
                canvas.drawPath(path, paint)
            }
            MarkKind.ARROW -> {
                canvas.drawLine(x(first), y(first), x(last), y(last), paint)
                val angle = atan2(y(last) - y(first), x(last) - x(first))
                val head = paint.strokeWidth * 4
                for (side in floatArrayOf(2.6f, -2.6f)) {
                    canvas.drawLine(x(last), y(last), x(last) + head * cos(angle + side), y(last) + head * sin(angle + side), paint)
                }
            }
            MarkKind.TEXT -> {
                paint.style = Paint.Style.FILL
                paint.textSize = mark.size * short * 6
                paint.isFakeBoldText = true
                paint.setShadowLayer(paint.textSize / 10, 0f, 0f, if (mark.color == android.graphics.Color.BLACK) android.graphics.Color.WHITE else android.graphics.Color.BLACK)
                canvas.drawText(mark.text, x(first), y(first), paint)
            }
        }
    }
}
