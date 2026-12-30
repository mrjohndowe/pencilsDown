package com.pencilsdown.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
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

/** Ink-drag tools sample a transparent raster of the current layer. */
internal class InkRenderer(
    private val cacheCommittedLayers: Boolean = false,
    private val maxLayerEdge: Int = MAX_LAYER_EDGE
) {
    private val mergedImages = LinkedHashMap<Pair<String, Int>, Bitmap>(2, 0.75f, true)
    private val layers = LinkedHashMap<String, RasterLayer>(MAX_CACHED_LAYERS, 0.75f, true)
    private val erase = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val bitmapDestination = RectF()
    private var preview: RasterLayer? = null
    private var previewBase: RasterLayer? = null
    private var previewRevision = -1
    private var previewStroke: Stroke? = null
    private var pixels = IntArray(0)
    private var dragPatch = IntArray(0)

    fun drawStroke(canvas: Canvas, stroke: Stroke, size: Float) {
        val png = stroke.rasterPng
        if (png != null) {
            if (stroke.points.size < 2) return
            val target = size.roundToInt().coerceAtLeast(1)
            val key = png to target
            val bitmap = mergedImages[key] ?: run {
                val bytes = Base64.decode(png, Base64.DEFAULT)
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
                var sample = 1
                while (maxOf(options.outWidth, options.outHeight) / (sample * 2) >= target) sample *= 2
                options.inJustDecodeBounds = false
                options.inSampleSize = sample
                val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return
                if (mergedImages.size >= 2) mergedImages.remove(mergedImages.keys.first())
                mergedImages[key] = decoded
                decoded
            }
            val a = stroke.points.first()
            val b = stroke.points.last()
            canvas.drawBitmap(bitmap, null, RectF(a.x * size, a.y * size, b.x * size, b.y * size), bitmapPaint)
            return
        }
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
                cacheCommittedLayers || layer.any { it.tool.dragsInk || it.rasterPng != null } -> {
                    val pending = active.takeIf { layer.last() === it }
                    val committed = if (pending == null) layer else layer.subList(0, layer.lastIndex)
                    drawCachedLayer(canvas, id, committed, size, active = pending, edgeLimit = maxLayerEdge)
                }
                layer.any { it.tool == BrushTool.Eraser || it.tool == BrushTool.FadeMarks } -> {
                    val checkpoint = canvas.saveLayer(0f, 0f, size, size, null)
                    paintStrokes(canvas, layer, size, erase)
                    canvas.restoreToCount(checkpoint)
                }
                else -> paintStrokes(canvas, layer, size, erase)
            }
            start = end
        }
    }

    fun drawCachedLayer(
        canvas: Canvas, layerId: String, strokes: List<Stroke>, size: Float,
        active: Stroke? = null, edgeLimit: Int = MAX_LAYER_EDGE
    ) {
        if (size <= 0f || (strokes.isEmpty() && active == null)) return
        val edge = size.roundToInt().coerceIn(1, minOf(edgeLimit, maxLayerEdge))
        val raster = layerRaster(layerId, edge)
        redraw(raster, strokes)
        val drawable = if (active == null) {
            if (previewBase === raster) previewStroke = null
            raster
        } else drawPreview(raster, active)
        bitmapDestination.set(0f, 0f, size, size)
        canvas.drawBitmap(drawable.bitmap, null, bitmapDestination, bitmapPaint)
    }

    private fun layerRaster(id: String, edge: Int): RasterLayer {
        layers[id]?.takeIf { it.edge == edge }?.let { return it }
        if (id !in layers && layers.size == MAX_CACHED_LAYERS) layers.remove(layers.keys.first())
        return RasterLayer(edge).also { layers[id] = it }
    }

    private fun redraw(raster: RasterLayer, strokes: List<Stroke>) {
        val previous = raster.strokes
        if (previous == strokes) {
            raster.strokes = strokes
            return
        }
        val append = previous.size <= strokes.size && previous.indices.all { previous[it] == strokes[it] }
        val start = if (append) previous.size else 0
        if (!append) raster.bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
        for (index in start until strokes.size) apply(raster, strokes[index])
        // Callers provide a committed stroke snapshot for each layer.
        raster.strokes = strokes
        raster.revision++
    }

    private fun drawPreview(base: RasterLayer, stroke: Stroke): RasterLayer {
        val raster = preview?.takeIf { it.edge == base.edge } ?: RasterLayer(base.edge).also {
            preview = it
            previewBase = null
        }
        val prior = previewStroke
        val append = stroke.tool.dragsInk && previewBase === base && previewRevision == base.revision &&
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
        if (!stroke.tool.dragsInk) {
            drawStroke(raster.canvas, stroke, raster.edge.toFloat())
            return
        }
        if (stroke.opacity <= 0f || firstSegment >= stroke.points.size) return
        val edge = raster.edge
        val radius = (stroke.width * stroke.tool.scale * edge / 2f).coerceIn(1f, edge.toFloat())
        val reach = ceil(radius).toInt()
        val bounds = inkDragBounds(stroke.points, edge, reach, firstSegment)
        val pixelCount = bounds.width * bounds.height
        if (pixels.size < pixelCount) pixels = IntArray(maxOf(pixelCount, pixels.size * 2).coerceAtMost(edge * edge))
        val patchSize = minOf(bounds.width, reach * 2 + 1) * minOf(bounds.height, reach * 2 + 1)
        if (dragPatch.size < patchSize) dragPatch = IntArray(patchSize)
        raster.bitmap.getPixels(pixels, 0, bounds.width, bounds.left, bounds.top, bounds.width, bounds.height)
        dragInkPixels(pixels, edge, stroke.points, radius, stroke.opacity, stroke.tool, firstSegment, bounds, dragPatch)
        raster.bitmap.setPixels(pixels, 0, bounds.width, bounds.left, bounds.top, bounds.width, bounds.height)
    }

    private class RasterLayer(val edge: Int) {
        val bitmap: Bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        var strokes = emptyList<Stroke>()
        var revision = 0
    }
}

internal data class InkDragBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left + 1
    val height: Int get() = bottom - top + 1
}

internal fun inkDragBounds(points: List<Dot>, edge: Int, reach: Int, firstSegment: Int): InkDragBounds {
    var left = edge - 1
    var right = 0
    var top = edge - 1
    var bottom = 0
    for (index in firstSegment.coerceAtLeast(1) - 1 until points.size) {
        val point = points[index]
        val x = (point.x * edge).roundToInt().coerceIn(0, edge - 1)
        val y = (point.y * edge).roundToInt().coerceIn(0, edge - 1)
        left = minOf(left, x)
        top = minOf(top, y)
        right = maxOf(right, x)
        bottom = maxOf(bottom, y)
    }
    // Sampling reads from the previous center as well as writing around the new one.
    val padding = reach + 1
    return InkDragBounds(
        maxOf(0, left - padding), maxOf(0, top - padding),
        minOf(edge - 1, right + padding), minOf(edge - 1, bottom + padding)
    )
}

internal fun dragInkPixels(
    pixels: IntArray, edge: Int, points: List<Dot>, radius: Float, strength: Float,
    tool: BrushTool, firstSegment: Int = 1,
    bounds: InkDragBounds = InkDragBounds(0, 0, edge - 1, edge - 1), scratch: IntArray? = null
) {
    if (points.size < 2 || radius <= 0f || strength <= 0f) return
    val smear = tool == BrushTool.Smear
    val reach = ceil(radius).toInt()
    val stride = bounds.width
    val diameter = reach * 2 + 1
    val patch = scratch ?: IntArray(minOf(stride, diameter) * minOf(bounds.height, diameter))
    val radiusSquared = radius * radius
    val amount = strength.coerceIn(0f, 1f) * if (smear) 0.98f else 0.90f

    for (index in firstSegment.coerceAtLeast(1) until points.size) {
        val from = points[index - 1]
        val to = points[index]
        val dx = (to.x - from.x) * edge
        val dy = (to.y - from.y) * edge
        val distance = hypot(dx, dy)
        if (distance == 0f) continue
        val steps = ceil(distance / maxOf(1f, radius * 0.45f)).toInt()
        val directionX = if (smear) dx / distance else 0f
        val directionY = if (smear) dy / distance else 0f
        var oldX = (from.x * edge).roundToInt().coerceIn(0, edge - 1)
        var oldY = (from.y * edge).roundToInt().coerceIn(0, edge - 1)
        for (step in 1..steps) {
            val x = (from.x * edge + dx * step / steps).roundToInt().coerceIn(0, edge - 1)
            val y = (from.y * edge + dy * step / steps).roundToInt().coerceIn(0, edge - 1)
            val shiftX = x - oldX
            val shiftY = y - oldY
            if (shiftX == 0 && shiftY == 0) continue

            val left = maxOf(bounds.left, x - reach)
            val right = minOf(bounds.right, x + reach)
            val top = maxOf(bounds.top, y - reach)
            val bottom = minOf(bounds.bottom, y + reach)
            val rowWidth = right - left + 1
            for (row in top..bottom) for (column in left..right) {
                val localX = column - x
                val localY = row - y
                val radialDistance = localX * localX + localY * localY
                val falloff = if (smear) {
                    // Narrow the footprint across the drag so it leaves a directional streak.
                    val across = localX * directionY - localY * directionX
                    1f - (radialDistance + 1.8f * across * across) / radiusSquared
                } else 1f - radialDistance / radiusSquared
                val destination = pixels[(row - bounds.top) * stride + column - bounds.left]
                val sampleX = column - shiftX
                val sampleY = row - shiftY
                val mixed = if (falloff > 0f && sampleX in bounds.left..bounds.right && sampleY in bounds.top..bounds.bottom) {
                    val source = pixels[(sampleY - bounds.top) * stride + sampleX - bounds.left]
                    val transfer = if (smear) amount * minOf(1f, falloff * 2f) else amount * falloff * falloff
                    mixInk(destination, source, transfer)
                } else destination
                patch[(row - top) * rowWidth + column - left] = mixed
            }
            for (row in top..bottom) {
                val offset = (row - top) * rowWidth
                patch.copyInto(pixels, (row - bounds.top) * stride + left - bounds.left, offset, offset + rowWidth)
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
    val style = stroke.tool.style
    if (style is NibStyle) {
        paintNib(canvas, stroke, size, width, style.angle, style.thickness, style.alpha, style.round)
        return true
    }
    if (style is GrainStyle) {
        if (style.crayon) paintCrayon(canvas, stroke, size, width, soft = style.soft)
        else paintGrain(canvas, stroke, size, width, soft = style.soft)
        return true
    }
    when (stroke.tool) {
        BrushTool.Fade -> paintFade(canvas, stroke, size, width)
        BrushTool.Fountain -> paintNib(canvas, stroke, size, width, angle = -42f, thickness = 0.24f,
            alpha = 245, round = true)
        BrushTool.Marker -> paintNib(canvas, stroke, size, width, angle = -58f, thickness = 0.48f,
            alpha = 210, round = false)
        BrushTool.Highlighter -> paintNib(canvas, stroke, size, width, angle = 78f, thickness = 0.37f,
            alpha = 85, round = false)
        BrushTool.Graphite -> paintGrain(canvas, stroke, size, width, soft = false)
        BrushTool.SoftPencil -> paintGrain(canvas, stroke, size, width, soft = true)
        BrushTool.Shadow -> paintShadow(canvas, stroke, size, width)
        else -> return false
    }
    return true
}

private fun paintFade(canvas: Canvas, stroke: Stroke, size: Float, width: Float) {
    val points = stroke.points
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = stroke.color
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    val strength = stroke.opacity.coerceIn(0f, 1f)
    if (points.size == 1) {
        paint.alpha = (255f * strength).roundToInt()
        val point = points.first()
        canvas.drawCircle(point.x * size, point.y * size, width / 2f, paint)
        return
    }
    val lengths = FloatArray(points.size)
    for (index in 1 until points.size) {
        lengths[index] = lengths[index - 1] + hypot(
            (points[index].x - points[index - 1].x) * size,
            (points[index].y - points[index - 1].y) * size
        )
    }
    val total = lengths.last().coerceAtLeast(1f)
    for (index in 1 until points.size) {
        val from = points[index - 1]
        val to = points[index]
        val progress = ((lengths[index - 1] + lengths[index]) / (2f * total)).coerceIn(0f, 1f)
        val pressure = (from.pressure + to.pressure) / 2f
        paint.alpha = (255f * strength * (1f - progress) * pressure.coerceIn(0f, 1f)).roundToInt()
        paint.strokeWidth = width * (0.35f + 0.65f * pressure)
        canvas.drawLine(from.x * size, from.y * size, to.x * size, to.y * size, paint)
    }
}

private fun paintShadow(canvas: Canvas, stroke: Stroke, size: Float, width: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = stroke.color }
    val opacity = stroke.opacity.coerceIn(0f, 1f) * stroke.tool.opacity / 255f
    val bands = 8
    var appliedOpacity = 0f
    for (band in bands downTo 1) {
        val depth = (bands - band + 1) / bands.toFloat()
        val targetOpacity = opacity * depth * depth
        // Composite each band up to its target alpha to keep the shading even through overlaps.
        val alpha = ((targetOpacity - appliedOpacity) / (1f - appliedOpacity) * 255f).roundToInt()
        if (alpha <= 0) continue
        paint.alpha = alpha
        canvas.drawPath(pressureStrokePath(stroke.points, size, width * band / bands), paint)
        appliedOpacity += (1f - appliedOpacity) * (alpha / 255f)
    }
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

private fun paintCrayon(canvas: Canvas, stroke: Stroke, size: Float, width: Float, soft: Boolean) {
    val start = stroke.points.first()
    val random = Random(start.x.toBits() xor start.y.toBits() xor if (soft) 0x5a17 else 0x2c9b)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = stroke.color
        strokeCap = Paint.Cap.ROUND
    }
    val spacing = maxOf(0.6f, width * if (soft) 0.085f else 0.07f)
    val opacity = stroke.opacity.coerceIn(0f, 1f)
    sampleStroke(stroke.points, size, spacing) { x, y, pressure ->
        val radius = width * (0.3f + 0.2f * pressure)
        repeat(if (soft) 11 else 9) {
            val offsetX = random.nextFloat() * 2f - 1f
            val offsetY = random.nextFloat() * 2f - 1f
            val distance = sqrt(offsetX * offsetX + offsetY * offsetY)
            if (distance > 1f) return@repeat
            val edge = 1f - 0.55f * distance
            paint.alpha = (opacity * edge * (0.45f + 0.55f * random.nextFloat()) *
                if (soft) 78 else 102).roundToInt()
            val grain = width * (0.09f + 0.1f * random.nextFloat())
            canvas.drawCircle(x + offsetX * radius, y + offsetY * radius, grain, paint)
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
