package com.pencilsdown.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

private const val MAX_LAYER_EDGE = 1024
private const val MAX_CACHED_LAYERS = 4

fun paintInk(canvas: Canvas, strokes: List<Stroke>, size: Float) {
    InkRenderer().draw(canvas, strokes, size)
}

/** Smudge reads from a transparent raster of the current layer, never from the paper or other layers. */
internal class InkRenderer {
    private val layers = LinkedHashMap<String, RasterLayer>(MAX_CACHED_LAYERS, 0.75f, true)
    private val erase = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var preview: RasterLayer? = null
    private var previewBase: RasterLayer? = null
    private var previewRevision = -1
    private var previewStroke: Stroke? = null
    private var pixels = IntArray(0)

    fun drawStroke(canvas: Canvas, stroke: Stroke, size: Float) {
        paintStrokes(canvas, listOf(stroke), size, erase)
    }

    fun draw(canvas: Canvas, strokes: List<Stroke>, size: Float, active: Stroke? = null) {
        if (size <= 0f) return
        if (active == null) previewStroke = null
        var start = 0
        while (start < strokes.size) {
            val id = strokes[start].layerId
            var end = start + 1
            while (end < strokes.size && strokes[end].layerId == id) end++
            val layer = strokes.subList(start, end)
            when {
                layer.any { it.tool == BrushTool.Smudge } -> {
                    val edge = size.roundToInt().coerceIn(1, MAX_LAYER_EDGE)
                    val raster = layerRaster(id, edge)
                    val pending = active.takeIf { layer.last() === it }
                    val committed = if (pending == null) layer else layer.subList(0, layer.lastIndex)
                    redraw(raster, committed)
                    val drawable = if (pending == null) raster else drawPreview(raster, pending)
                    canvas.drawBitmap(drawable.bitmap, null, RectF(0f, 0f, size, size), bitmapPaint)
                }
                layer.any { it.tool == BrushTool.Eraser } -> {
                    val checkpoint = canvas.saveLayer(0f, 0f, size, size, null)
                    paintStrokes(canvas, layer, size, erase)
                    canvas.restoreToCount(checkpoint)
                }
                else -> paintStrokes(canvas, layer, size, erase)
            }
            start = end
        }
    }

    private fun layerRaster(id: String, edge: Int): RasterLayer {
        layers[id]?.takeIf { it.edge == edge }?.let { return it }
        if (id !in layers && layers.size == MAX_CACHED_LAYERS) layers.remove(layers.keys.first())
        return RasterLayer(edge).also { layers[id] = it }
    }

    private fun redraw(raster: RasterLayer, strokes: List<Stroke>) {
        val previous = raster.strokes
        if (previous == strokes) return
        val append = previous.size <= strokes.size && previous.indices.all { previous[it] == strokes[it] }
        val start = if (append) previous.size else 0
        if (!append) raster.bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
        for (index in start until strokes.size) apply(raster, strokes[index])
        raster.strokes = strokes.toList()
        raster.revision++
    }

    private fun drawPreview(base: RasterLayer, stroke: Stroke): RasterLayer {
        val raster = preview?.takeIf { it.edge == base.edge } ?: RasterLayer(base.edge).also {
            preview = it
            previewBase = null
        }
        val prior = previewStroke
        val append = stroke.tool == BrushTool.Smudge && previewBase === base && previewRevision == base.revision &&
            prior != null && prior.copy(points = stroke.points) == stroke &&
            prior.points.size <= stroke.points.size && prior.points.indices.all { prior.points[it] == stroke.points[it] }
        if (!append) {
            raster.bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            raster.canvas.drawBitmap(base.bitmap, 0f, 0f, null)
        }
        apply(raster, stroke, if (append) requireNotNull(prior).points.size.coerceAtLeast(1) else 1)
        previewBase = base
        previewRevision = base.revision
        previewStroke = stroke
        return raster
    }

    private fun apply(raster: RasterLayer, stroke: Stroke, firstSegment: Int = 1) {
        if (stroke.tool != BrushTool.Smudge) {
            drawStroke(raster.canvas, stroke, raster.edge.toFloat())
            return
        }
        if (stroke.opacity <= 0f || firstSegment >= stroke.points.size) return
        val edge = raster.edge
        if (pixels.size < edge * edge) pixels = IntArray(edge * edge)
        raster.bitmap.getPixels(pixels, 0, edge, 0, 0, edge, edge)
        val radius = (stroke.width * stroke.tool.scale * edge / 2f).coerceIn(1f, edge.toFloat())
        smudgePixels(pixels, edge, stroke.points, radius, stroke.opacity, firstSegment)
        raster.bitmap.setPixels(pixels, 0, edge, 0, 0, edge, edge)
    }

    private class RasterLayer(val edge: Int) {
        val bitmap: Bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var strokes = emptyList<Stroke>()
        var revision = 0
    }
}

internal fun smudgePixels(
    pixels: IntArray, edge: Int, points: List<Dot>, radius: Float, strength: Float, firstSegment: Int = 1
) {
    if (points.size < 2 || radius <= 0f || strength <= 0f) return
    val reach = ceil(radius).toInt()
    val patch = IntArray((reach * 2 + 1) * (reach * 2 + 1))
    val radiusSquared = radius * radius
    val amount = strength.coerceIn(0f, 1f) * 0.90f

    for (index in firstSegment.coerceAtLeast(1) until points.size) {
        val from = points[index - 1]
        val to = points[index]
        val dx = (to.x - from.x) * edge
        val dy = (to.y - from.y) * edge
        val steps = ceil(hypot(dx, dy) / maxOf(1f, radius * 0.45f)).toInt()
        var oldX = (from.x * edge).roundToInt().coerceIn(0, edge - 1)
        var oldY = (from.y * edge).roundToInt().coerceIn(0, edge - 1)
        for (step in 1..steps) {
            val x = (from.x * edge + dx * step / steps).roundToInt().coerceIn(0, edge - 1)
            val y = (from.y * edge + dy * step / steps).roundToInt().coerceIn(0, edge - 1)
            val shiftX = x - oldX
            val shiftY = y - oldY
            if (shiftX == 0 && shiftY == 0) continue

            val left = maxOf(0, x - reach)
            val right = minOf(edge - 1, x + reach)
            val top = maxOf(0, y - reach)
            val bottom = minOf(edge - 1, y + reach)
            val rowWidth = right - left + 1
            for (row in top..bottom) for (column in left..right) {
                val localX = column - x
                val localY = row - y
                val falloff = 1f - (localX * localX + localY * localY) / radiusSquared
                val destination = pixels[row * edge + column]
                val sampleX = column - shiftX
                val sampleY = row - shiftY
                val mixed = if (falloff > 0f && sampleX in 0 until edge && sampleY in 0 until edge) {
                    val source = pixels[sampleY * edge + sampleX]
                    mixInk(destination, source, amount * falloff * falloff)
                } else destination
                patch[(row - top) * rowWidth + column - left] = mixed
            }
            for (row in top..bottom) {
                val offset = (row - top) * rowWidth
                patch.copyInto(pixels, row * edge + left, offset, offset + rowWidth)
            }
            oldX = x
            oldY = y
        }
    }
}

// Blend with alpha-weighted channels so transparency does not pull ink toward black.
private fun mixInk(from: Int, to: Int, amount: Float): Int {
    if (from == to) return from
    val a = (from ushr 24) * (1f - amount)
    val b = (to ushr 24) * amount
    val total = a + b
    if (total < 0.5f) return 0
    fun channel(shift: Int) =
        ((((from ushr shift) and 255) * a + ((to ushr shift) and 255) * b) / total).roundToInt()
    return (total.roundToInt() shl 24) or (channel(16) shl 16) or (channel(8) shl 8) or channel(0)
}

internal fun paintSpecialBrush(canvas: Canvas, stroke: Stroke, size: Float, width: Float): Boolean {
    when (stroke.tool) {
        BrushTool.Fountain -> paintNib(canvas, stroke, size, width, angle = -42f, thickness = 0.24f,
            alpha = 245, round = true)
        BrushTool.Marker -> paintNib(canvas, stroke, size, width, angle = -58f, thickness = 0.48f,
            alpha = 210, round = false)
        BrushTool.Highlighter -> paintNib(canvas, stroke, size, width, angle = 78f, thickness = 0.37f,
            alpha = 85, round = false)
        BrushTool.Graphite -> paintGrain(canvas, stroke, size, width, soft = false)
        BrushTool.SoftPencil -> paintGrain(canvas, stroke, size, width, soft = true)
        else -> return false
    }
    return true
}

private fun paintNib(
    canvas: Canvas, stroke: Stroke, size: Float, width: Float, angle: Float, thickness: Float,
    alpha: Int, round: Boolean
) {
    val nib = Path().apply {
        if (round) addOval(-0.5f, -thickness / 2, 0.5f, thickness / 2, Path.Direction.CW)
        else addRoundRect(-0.5f, -thickness / 2, 0.5f, thickness / 2, 0.06f, 0.06f, Path.Direction.CW)
    }
    val mark = Path()
    val matrix = Matrix()
    val spacing = maxOf(0.45f, width * 0.065f)
    sampleStroke(stroke.points, size, spacing) { x, y, pressure ->
        val scale = width * (0.45f + 0.55f * pressure)
        matrix.setScale(scale, scale)
        matrix.postRotate(angle)
        matrix.postTranslate(x, y)
        mark.addPath(nib, matrix)
    }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = stroke.color
        this.alpha = (alpha * stroke.opacity.coerceIn(0f, 1f)).roundToInt()
    }
    // One path keeps a translucent stroke at the same opacity where its nib stamps overlap.
    canvas.drawPath(mark, paint)
}

private fun paintGrain(canvas: Canvas, stroke: Stroke, size: Float, width: Float, soft: Boolean) {
    val start = stroke.points.first()
    val random = Random(start.x.toBits() xor start.y.toBits())
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stroke.color }
    val spacing = maxOf(0.55f, width * if (soft) 0.11f else 0.17f)
    val opacity = stroke.opacity.coerceIn(0f, 1f)
    sampleStroke(stroke.points, size, spacing) { x, y, pressure ->
        val radius = width * (0.26f + 0.24f * pressure)
        val grains = if (soft) 13 else 8
        repeat(grains) {
            val offsetX = random.nextFloat() * 2f - 1f
            val offsetY = random.nextFloat() * 2f - 1f
            val distance = sqrt(offsetX * offsetX + offsetY * offsetY)
            if (distance <= 1f) {
                val edge = if (soft) 1f - 0.82f * distance else 1f - 0.35f * distance
                paint.alpha = (opacity * edge * (0.36f + pressure * 0.64f) *
                    (0.38f + 0.62f * random.nextFloat()) * if (soft) 94 else 166).roundToInt()
                val grain = maxOf(0.32f, width * (0.045f + 0.085f * random.nextFloat()))
                canvas.drawCircle(x + offsetX * radius, y + offsetY * radius, grain, paint)
            }
        }
    }
}

private inline fun sampleStroke(points: List<Dot>, size: Float, spacing: Float, sample: (Float, Float, Float) -> Unit) {
    val first = points.first()
    sample(first.x * size, first.y * size, first.pressure)
    var remaining = spacing
    for (index in 1 until points.size) {
        val from = points[index - 1]
        val to = points[index]
        val length = hypot(to.x - from.x, to.y - from.y) * size
        while (remaining <= length) {
            val t = remaining / length
            sample(
                (from.x + (to.x - from.x) * t) * size,
                (from.y + (to.y - from.y) * t) * size,
                from.pressure + (to.pressure - from.pressure) * t
            )
            remaining += spacing
        }
        remaining -= length
    }
    val last = points.last()
    if (last != first) sample(last.x * size, last.y * size, last.pressure)
}
