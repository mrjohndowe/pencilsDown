package com.pencilsdown.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

data class Dot(val x: Float, val y: Float)
data class Stroke(val color: Int, val width: Float, val points: List<Dot>)
data class Draft(val strokes: List<Stroke> = emptyList(), val guide: String = "", val hasPhoto: Boolean = false, val sketch: Boolean = false)
data class Lesson(val title: String, val description: String, val art: String)

val coloring = listOf(
    Lesson("Citrus slice", "Color the rind and eight wedges", "citrus"),
    Lesson("Petal study", "Color six petals and the center", "flower")
)
val templates = listOf(
    Lesson("Composition grid", "Line up the elements of your drawing", "grid"),
    Lesson("Horizon", "Try a one-point perspective sketch", "horizon")
)
val followAlong = listOf(Lesson("Draw a flower", "Follow an animated three-step drawing", "flower"))
val challenges = listOf(Lesson("Something that grows", "Draw something growing where you live", "challenge"))

fun paintInk(canvas: Canvas, strokes: List<Stroke>, size: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for (stroke in strokes) {
        val first = stroke.points.firstOrNull() ?: continue
        paint.color = stroke.color
        paint.strokeWidth = stroke.width * size
        if (stroke.points.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(first.x * size, first.y * size, paint.strokeWidth / 2, paint)
        } else {
            paint.style = Paint.Style.STROKE
            val path = Path().apply {
                moveTo(first.x * size, first.y * size)
                for (p in stroke.points.drop(1)) lineTo(p.x * size, p.y * size)
            }
            canvas.drawPath(path, paint)
        }
    }
}

fun paintGuide(canvas: Canvas, size: Float, guide: String, step: Int, photo: Bitmap?) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (photo != null) {
        val scale = minOf(size / photo.width, size / photo.height)
        val w = photo.width * scale
        val h = photo.height * scale
        paint.alpha = 150
        canvas.drawBitmap(photo, null, RectF((size-w)/2, (size-h)/2, (size+w)/2, (size+h)/2), paint)
    }
    canvas.save()
    canvas.scale(size / 100, size / 100)
    paint.alpha = 255
    paint.color = 0xff848494.toInt()
    paint.strokeWidth = 0.55f
    paint.style = Paint.Style.STROKE
    when (guide) {
        "flower" -> {
            canvas.drawCircle(50f, 44f, 9f, paint)
            if (step >= 2) repeat(6) { index ->
                canvas.save()
                canvas.rotate(index * 60f, 50f, 44f)
                canvas.drawOval(41f, 15f, 59f, 35f, paint)
                canvas.restore()
            }
            if (step >= 3) {
                canvas.drawLine(50f, 73f, 50f, 92f, paint)
                canvas.drawOval(50f, 79f, 65f, 85f, paint)
            }
        }
        "citrus" -> {
            canvas.drawCircle(50f, 50f, 36f, paint)
            canvas.drawCircle(50f, 50f, 31f, paint)
            repeat(8) { index ->
                canvas.save()
                canvas.rotate(index * 45f, 50f, 50f)
                canvas.drawLine(50f, 50f, 50f, 19f, paint)
                canvas.restore()
            }
        }
        "grid" -> for (line in listOf(33f, 67f)) {
            canvas.drawLine(line, 0f, line, 100f, paint)
            canvas.drawLine(0f, line, 100f, line, paint)
        }
        "horizon" -> {
            canvas.drawLine(0f, 45f, 100f, 45f, paint)
            for (x in listOf(2f, 30f, 70f, 98f)) canvas.drawLine(50f, 45f, x, 100f, paint)
        }
    }
    canvas.restore()
}

fun inkFrame(strokes: List<Stroke>, includedPoints: Int): List<Stroke> {
    var remaining = includedPoints
    return buildList {
        for (stroke in strokes) {
            if (remaining <= 0) break
            val count = minOf(remaining, stroke.points.size)
            if (count > 0) add(stroke.copy(points = stroke.points.take(count)))
            remaining -= count
        }
    }
}

fun pencilGray(center: Int, blurred: Int): Int =
    if (blurred == 0) 255 else (center * 255 / blurred).coerceIn(0, 255)

