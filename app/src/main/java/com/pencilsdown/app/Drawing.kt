package com.pencilsdown.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

data class Dot(val x: Float, val y: Float, val pressure: Float = 1f)

/** Fixed-length view of the points collected so far in an append-only live stroke. */
internal class StrokePointPrefix(private val points: List<Dot>) : AbstractList<Dot>(), RandomAccess {
    override val size = points.size

    override fun get(index: Int): Dot {
        if (index < 0 || index >= size) throw IndexOutOfBoundsException("Point index $index, size $size")
        return points[index]
    }
}

const val BASE_LAYER_ID = "ink"
const val MAX_SKETCH_WEIGHT = 4f
const val SKETCH_WEIGHT_STEP = 0.25f
internal const val SKETCH_GUIDE_ALPHA = 150
const val LEGACY_BRUSH_RENDERING = 1
const val CURRENT_BRUSH_RENDERING = 2

enum class BrushTool(
    val label: String, val description: String, val scale: Float, val opacity: Int,
    val pressureSensitive: Boolean, val sprayFalloff: Float? = null
) {
    Ballpoint("Ballpoint", "Smooth, solid lines", 1f, 255, true),
    Fountain("Fountain pen", "Angled, expressive nib", 1.45f, 245, true),
    Graphite("Graphite pencil", "Fine paper grain", 0.78f, 155, true),
    SoftPencil("Soft pencil", "Soft, grainy shading", 1.3f, 130, true),
    Marker("Marker", "Broad chisel marks", 2.65f, 115, true),
    Highlighter("Highlighter", "Translucent bands", 4.1f, 72, true),
    FineAirbrush("Fine airbrush", "Concentrated mist", 2.8f, 140, true, 0.66f),
    SoftAirbrush("Soft airbrush", "Wide, soft mist", 5.5f, 98, true, 0.34f),
    Shadow("Shadow", "Soft-edged shading", 5.4f, 150, true),
    Eraser("Eraser", "Removes ink", 2.8f, 255, false),
    Smudge("Smudge", "Drags and blends ink", 3.2f, 255, false),
    Smear("Smear", "Pulls existing ink into streaks", 3.2f, 255, false);

    val dragsInk: Boolean get() = this == Smudge || this == Smear
    val isTemporaryTool: Boolean get() = this == Eraser || this == Smudge
}

data class Stroke(
    val color: Int,
    val width: Float,
    val points: List<Dot>,
    val layerId: String = BASE_LAYER_ID,
    val tool: BrushTool = BrushTool.Ballpoint,
    val opacity: Float = 1f,
    val renderVersion: Int = CURRENT_BRUSH_RENDERING
)
data class InkLayer(val id: String, val name: String, val visible: Boolean = true, val locked: Boolean = false)
internal enum class ReferenceMode { Photo, Sketch, Trace }

data class Draft(
    val strokes: List<Stroke> = emptyList(),
    val guide: String = "",
    val hasPhoto: Boolean = false,
    val sketch: Boolean = false,
    val sketchWeight: Float = 0f,
    val layers: List<InkLayer> = listOf(InkLayer(BASE_LAYER_ID, "Ink")),
    val traceLines: Boolean = false,
    val traceWeight: Float = 0f,
    val traceOpacity: Float = 1f
) {
    internal val referenceMode: ReferenceMode
        get() = when {
            traceLines -> ReferenceMode.Trace
            sketch -> ReferenceMode.Sketch
            else -> ReferenceMode.Photo
        }

    fun visibleInk(active: Stroke? = null): List<Stroke> {
        val grouped = strokes.groupBy { it.layerId }
        return buildList {
            for (layer in layers) {
                if (!layer.visible) continue
                grouped[layer.id]?.let(::addAll)
                if (active?.layerId == layer.id) add(active)
            }
        }
    }

    fun recordedInk(from: Int): List<Stroke> {
        val visibleIds = layers.filter { it.visible }.map { it.id }.toSet()
        return strokes.drop(from).filter { it.layerId in visibleIds }
    }
}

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

internal fun paintStrokes(canvas: Canvas, strokes: List<Stroke>, size: Float, erase: PorterDuffXfermode) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    for (stroke in strokes) {
        val first = stroke.points.firstOrNull() ?: continue
        val tool = stroke.tool
        val width = stroke.width * size * tool.scale
        paint.color = stroke.color
        val coverage = (stroke.opacity.coerceIn(0f, 1f) * 255).roundToInt()
        if (tool.dragsInk || (tool != BrushTool.Eraser && coverage == 0)) continue
        if (stroke.renderVersion >= CURRENT_BRUSH_RENDERING && paintSpecialBrush(canvas, stroke, size, width)) continue
        if (tool.sprayFalloff != null) {
            val checkpoint = if (coverage < 255) canvas.saveLayerAlpha(0f, 0f, size, size, coverage) else null
            paintSpray(canvas, stroke, size, width, tool.sprayFalloff)
            if (checkpoint != null) canvas.restoreToCount(checkpoint)
            continue
        }
        paint.alpha = if (tool == BrushTool.Eraser) 255 else (tool.opacity * stroke.opacity.coerceIn(0f, 1f)).roundToInt()
        paint.xfermode = if (tool == BrushTool.Eraser) erase else null
        if (tool.pressureSensitive && stroke.points.any { it.pressure < 1f }) {
            paint.style = Paint.Style.FILL
            canvas.drawPath(pressureStrokePath(stroke.points, size, width), paint)
        } else if (stroke.points.size == 1) {
            paint.style = Paint.Style.FILL
            canvas.drawCircle(first.x * size, first.y * size, width / 2, paint)
        } else {
            paint.strokeWidth = width
            paint.style = Paint.Style.STROKE
            val path = Path().apply {
                moveTo(first.x * size, first.y * size)
                for (index in 1 until stroke.points.size) {
                    val point = stroke.points[index]
                    lineTo(point.x * size, point.y * size)
                }
            }
            canvas.drawPath(path, paint)
        }
    }
}

internal fun pressureStrokePath(points: List<Dot>, size: Float, width: Float): Path {
    val path = Path()
    for ((index, point) in points.withIndex()) {
        val half = width * (0.3f + 0.7f * point.pressure.coerceIn(0f, 1f)) / 2f
        val x = point.x * size
        val y = point.y * size
        path.addCircle(x, y, half, Path.Direction.CW)
        if (index == 0) continue

        val previous = points[index - 1]
        val px = previous.x * size
        val py = previous.y * size
        val dx = x - px
        val dy = y - py
        val length = kotlin.math.sqrt(dx * dx + dy * dy)
        if (length == 0f) continue
        val previousHalf = width * (0.3f + 0.7f * previous.pressure.coerceIn(0f, 1f)) / 2f
        val nx = -dy / length
        val ny = dx / length
        path.moveTo(px + nx * previousHalf, py + ny * previousHalf)
        path.lineTo(px - nx * previousHalf, py - ny * previousHalf)
        path.lineTo(x - nx * half, y - ny * half)
        path.lineTo(x + nx * half, y + ny * half)
        path.close()
    }
    return path
}

private fun paintSpray(canvas: Canvas, stroke: Stroke, size: Float, width: Float, falloff: Float) {
    val color = stroke.color and 0x00ffffff
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = RadialGradient(0f, 0f, 1f,
            intArrayOf(color or (stroke.tool.opacity shl 24), color or ((stroke.tool.opacity / 2) shl 24), color),
            floatArrayOf(0f, falloff, 1f), Shader.TileMode.CLAMP)
    }
    fun stamp(x: Float, y: Float, pressure: Float) {
        val radius = width * (0.3f + 0.7f * pressure.coerceIn(0f, 1f)) / 2f
        canvas.save()
        canvas.translate(x * size, y * size)
        canvas.scale(radius, radius)
        canvas.drawCircle(0f, 0f, 1f, paint)
        canvas.restore()
    }

    var previous = stroke.points.first()
    stamp(previous.x, previous.y, previous.pressure)
    val spacing = maxOf(1f, width / 6)
    var nextStamp = spacing
    for (index in 1 until stroke.points.size) {
        val point = stroke.points[index]
        val distance = hypot(point.x - previous.x, point.y - previous.y) * size
        while (nextStamp <= distance) {
            val fraction = nextStamp / distance
            stamp(previous.x + (point.x - previous.x) * fraction,
                previous.y + (point.y - previous.y) * fraction,
                previous.pressure + (point.pressure - previous.pressure) * fraction)
            nextStamp += spacing
        }
        nextStamp -= distance
        previous = point
    }
}

fun paintGuide(
    canvas: Canvas, size: Float, guide: String, step: Int, reference: Bitmap?, referenceAlpha: Int = 255
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    if (reference != null) {
        val scale = minOf(size / reference.width, size / reference.height)
        val w = reference.width * scale
        val h = reference.height * scale
        paint.alpha = referenceAlpha
        canvas.drawBitmap(reference, null, RectF((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2), paint)
    }
    if (guide.isEmpty()) return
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
            if (count == stroke.points.size && count > 0) add(stroke)
            else if (count > 0) add(stroke.copy(points = stroke.points.take(count)))
            remaining -= count
        }
    }
}

internal fun quantizeSketchWeight(weight: Float): Float {
    if (!weight.isFinite()) return 0f
    return (weight.coerceIn(0f, MAX_SKETCH_WEIGHT) / SKETCH_WEIGHT_STEP).roundToInt() * SKETCH_WEIGHT_STEP
}

fun pencilGray(center: Int, blurred: Int): Int =
    if (blurred == 0) 255 else (center * 255 / blurred).coerceIn(0, 255)

internal fun sketchLines(gray: IntArray, width: Int, height: Int): IntArray {
    val stride = width + 1
    val sums = IntArray(stride * (height + 1))
    for (y in 1..height) {
        var rowSum = 0
        for (x in 1..width) {
            rowSum += gray[(y - 1) * width + x - 1]
            sums[y * stride + x] = rowSum + sums[(y - 1) * stride + x]
        }
    }

    fun meanAt(x: Int, y: Int, radius: Int): Int {
        val left = maxOf(0, x - radius)
        val top = maxOf(0, y - radius)
        val right = minOf(width, x + radius + 1)
        val bottom = minOf(height, y + radius + 1)
        val sum = sums[bottom * stride + right] - sums[top * stride + right] -
            sums[bottom * stride + left] + sums[top * stride + left]
        return sum / ((right - left) * (bottom - top))
    }

    val shortEdge = minOf(width, height)
    val outlineRadius = maxOf(3, shortEdge / 65)
    val detailRadius = maxOf(2, shortEdge / 300)
    val tones = IntArray(gray.size)
    for (y in 0 until height) for (x in 0 until width) {
        val index = y * width + x
        val center = gray[index]
        val outline = pencilGray(center, meanAt(x, y, outlineRadius))
        // Boost faint details near each pixel above a small noise floor.
        val detailContrast = (meanAt(x, y, detailRadius) - center - 2).coerceAtLeast(0)
        val detail = (255 - detailContrast * 8).coerceAtLeast(0)
        tones[index] = minOf(outline, detail)
    }
    return tones
}

internal fun traceLineAlpha(colors: IntArray, width: Int, height: Int): IntArray {
    fun channel(color: Int, shift: Int): Int = (color ushr shift) and 255

    // Clamp the samples to the photo bounds so contours can reach the border.
    val filtered = IntArray(colors.size)
    for (y in 0 until height) {
        val row = y * width
        val above = maxOf(0, y - 1) * width
        val below = minOf(height - 1, y + 1) * width
        for (x in 0 until width) {
            val center = colors[row + x]
            val left = colors[row + maxOf(0, x - 1)]
            val right = colors[row + minOf(width - 1, x + 1)]
            val top = colors[above + x]
            val bottom = colors[below + x]
            var blended = 0
            for (shift in 0..24 step 8) {
                val tone = (4 * channel(center, shift) + channel(left, shift) + channel(right, shift) +
                    channel(top, shift) + channel(bottom, shift) + 4) / 8
                blended = blended or (tone shl shift)
            }
            filtered[row + x] = blended
        }
    }

    val strength = ShortArray(colors.size)
    val direction = ByteArray(colors.size)
    for (y in 0 until height) {
        val row = y * width
        val above = maxOf(0, y - 1) * width
        val below = minOf(height - 1, y + 1) * width
        for (x in 0 until width) {
            val left = maxOf(0, x - 1)
            val right = minOf(width - 1, x + 1)
            val topLeft = filtered[above + left]
            val top = filtered[above + x]
            val topRight = filtered[above + right]
            val middleLeft = filtered[row + left]
            val middleRight = filtered[row + right]
            val bottomLeft = filtered[below + left]
            val bottom = filtered[below + x]
            val bottomRight = filtered[below + right]

            // Find the strongest color or transparency boundary at this pixel.
            var dx = 0
            var dy = 0
            var magnitude = 0
            for (shift in 0..24 step 8) {
                val leftTop = channel(topLeft, shift)
                val rightTop = channel(topRight, shift)
                val leftBottom = channel(bottomLeft, shift)
                val rightBottom = channel(bottomRight, shift)
                val horizontal = rightTop + 2 * channel(middleRight, shift) + rightBottom -
                    leftTop - 2 * channel(middleLeft, shift) - leftBottom
                val vertical = leftBottom + 2 * channel(bottom, shift) + rightBottom -
                    leftTop - 2 * channel(top, shift) - rightTop
                val contrast = abs(horizontal) + abs(vertical)
                if (contrast > magnitude) {
                    dx = horizontal
                    dy = vertical
                    magnitude = contrast
                }
            }
            val horizontal = abs(dx)
            val vertical = abs(dy)
            strength[row + x] = magnitude.toShort()
            direction[row + x] = when {
                vertical * 5 <= horizontal * 2 -> 0
                horizontal * 5 <= vertical * 2 -> 1
                (dx > 0) == (dy > 0) -> 2
                else -> 3
            }.toByte()
        }
    }

    fun strengthAt(x: Int, y: Int): Int =
        if (x in 0 until width && y in 0 until height) strength[y * width + x].toInt() else 0

    // A fixed noise floor keeps faint details near much stronger edges.
    val threshold = 18
    val alpha = IntArray(colors.size)
    for (y in 0 until height) for (x in 0 until width) {
        val index = y * width + x
        val magnitude = strength[index].toInt()
        if (magnitude < threshold) continue
        val axis = direction[index].toInt()
        val stepX = when (axis) {
            1 -> 0
            3 -> -1
            else -> 1
        }
        val stepY = if (axis == 0) 0 else 1
        // Keep one pixel across each ridge of contrast.
        if (magnitude > strengthAt(x - stepX, y - stepY) &&
            magnitude >= strengthAt(x + stepX, y + stepY)) {
            alpha[index] = (150 + (magnitude - threshold) / 5).coerceAtMost(225)
        }
    }
    return alpha
}

internal fun thickenTrace(alpha: IntArray, width: Int, height: Int, weight: Float): IntArray {
    if (weight <= 0f) return alpha
    val inverted = IntArray(alpha.size) { 255 - alpha[it] }
    val expanded = thickenSketch(inverted, width, height, weight)
    return IntArray(expanded.size) { 255 - expanded[it] }
}

internal fun thickenSketch(tones: IntArray, width: Int, height: Int, radius: Float): IntArray {
    val whole = radius.toInt()
    val fraction = radius - whole
    val thinner = thickenSketch(tones, width, height, whole)
    if (fraction == 0f) return thinner

    // Blend the next ring of pixels to give quarter steps visible subpixel coverage.
    val thicker = thickenSketch(tones, width, height, whole + 1)
    for (index in thicker.indices) {
        thicker[index] = (thinner[index] + (thicker[index] - thinner[index]) * fraction).roundToInt()
    }
    return thicker
}


// Expand darker tones in two passes to thicken lines in the generated sketch.
fun thickenSketch(tones: IntArray, width: Int, height: Int, radius: Int): IntArray {
    if (radius <= 0) return tones
    val horizontal = IntArray(tones.size)
    val thickened = IntArray(tones.size)
    for (y in 0 until height) for (x in 0 until width) {
        var darkest = 255
        for (column in maxOf(0, x - radius)..minOf(width - 1, x + radius)) {
            darkest = minOf(darkest, tones[y * width + column])
        }
        horizontal[y * width + x] = darkest
    }
    for (y in 0 until height) for (x in 0 until width) {
        var darkest = 255
        for (row in maxOf(0, y - radius)..minOf(height - 1, y + radius)) {
            darkest = minOf(darkest, horizontal[row * width + x])
        }
        thickened[y * width + x] = darkest
    }
    return thickened
}

