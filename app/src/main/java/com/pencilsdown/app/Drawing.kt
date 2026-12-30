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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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

enum class BrushCategory(val label: String) {
    Pencils("Pencils"),
    Airbrushes("Airbrushes"),
    Markers("Markers"),
    Crayons("Crayons"),
    Pens("Pens"),
    Tools("Tools")
}

/** Optional rendering profile that makes a brush behave differently from a plain solid stroke. */
sealed interface BrushStyle

/** Flat or rounded nib that stamps along the stroke at a fixed angle. */
data class NibStyle(
    val angle: Float, val thickness: Float, val alpha: Int = 245, val round: Boolean = true
) : BrushStyle

/** Grainy media; crayons use larger waxy grains than pencils. */
data class GrainStyle(val soft: Boolean, val crayon: Boolean = false) : BrushStyle

enum class BrushTool(
    val label: String, val description: String, val scale: Float, val opacity: Int,
    val pressureSensitive: Boolean, val category: BrushCategory,
    val sprayFalloff: Float? = null, val style: BrushStyle? = null
) {
    // Pens
    Ballpoint("Ballpoint", "Smooth, solid lines", 1f, 255, true, BrushCategory.Pens),
    Tattoo("Tattoo pen", "Crisp, even liner", 0.9f, 255, false, BrushCategory.Pens),
    Fountain("Fountain pen", "Angled, expressive nib", 1.45f, 245, true, BrushCategory.Pens),
    FineNibFountain(
        "Fine nib Fountain Pen", "Fine, flexible line", 1.25f, 245, true, BrushCategory.Pens,
        style = NibStyle(-42f, 0.18f)
    ),
    FineNibFountain2(
        "Fine nib Fountain Pen 2", "Ultra-fine hairlines", 1.15f, 235, true, BrushCategory.Pens,
        style = NibStyle(-42f, 0.13f, alpha = 235)
    ),
    ObliqueNibFountain(
        "Oblique Nib Fountain Pen", "Angled calligraphy strokes", 1.35f, 245, true, BrushCategory.Pens,
        style = NibStyle(-62f, 0.22f, round = false)
    ),
    HorizontalFlatNibFountain(
        "Horizontal Flat Nib Fountain Pen", "Broad horizontal strokes", 1.5f, 245, true,
        BrushCategory.Pens, style = NibStyle(0f, 0.38f, round = false)
    ),
    VerticalFlatNibFountain(
        "Vertical Flat Nib Fountain Pen", "Broad vertical strokes", 1.5f, 245, true,
        BrushCategory.Pens, style = NibStyle(90f, 0.38f, round = false)
    ),
    FineNibFountainClassic(
        "Fine nib fountain pen", "Light, responsive hairlines", 1.2f, 240, true,
        BrushCategory.Pens, style = NibStyle(-38f, 0.16f, alpha = 240)
    ),
    GelPen("Gel Pen", "Smooth, even gel lines", 0.7f, 235, true, BrushCategory.Pens),
    // Pencils
    Graphite("Graphite pencil", "Fine paper grain", 0.78f, 155, true, BrushCategory.Pencils),
    SoftPencil("Soft pencil", "Soft, grainy shading", 1.3f, 130, true, BrushCategory.Pencils),
    MechanicalPencil("Mechanical Pencil", "Crisp 0.5 mm lines", 0.62f, 220, true, BrushCategory.Pencils),
    ColoredPencil(
        "Colored Pencil", "Waxy color with grain", 0.95f, 210, true, BrushCategory.Pencils,
        style = GrainStyle(soft = false)
    ),
    ColoredPencil2(
        "Colored Pencil 2", "Soft, blendable color", 1.1f, 185, true, BrushCategory.Pencils,
        style = GrainStyle(soft = true)
    ),
    Pencil4B(
        "4B Mechanical Pencil", "Dark, smooth shading", 0.85f, 255, true, BrushCategory.Pencils,
        style = GrainStyle(soft = false)
    ),
    Pencil8B(
        "8B Mechanical Pencil", "Extra-dark soft shading", 1.05f, 255, true, BrushCategory.Pencils,
        style = GrainStyle(soft = true)
    ),
    PencilH("H Mechanical Pencil", "Light, hard lines", 0.5f, 145, true, BrushCategory.Pencils),
    // Airbrushes
    FineAirbrush(
        "Fine airbrush", "Concentrated mist", 2.8f, 140, true, BrushCategory.Airbrushes,
        sprayFalloff = 0.66f
    ),
    SoftAirbrush(
        "Soft airbrush", "Wide, soft mist", 5.5f, 98, true, BrushCategory.Airbrushes,
        sprayFalloff = 0.34f
    ),
    Spray3("Spray 3", "Medium speckled mist", 3.8f, 115, true, BrushCategory.Airbrushes, 0.5f),
    Soft("Soft", "Wide, gentle mist", 6.5f, 75, true, BrushCategory.Airbrushes, 0.22f),
    Spray("Spray", "Speckled airbrush mist", 3.2f, 130, true, BrushCategory.Airbrushes, 0.7f),
    Solid("Solid", "Even soft-edged coverage", 4.8f, 170, true, BrushCategory.Airbrushes, 0.92f),
    Shadow("Shadow", "Soft-edged shading", 5.4f, 150, true, BrushCategory.Airbrushes),
    Clouds("Clouds", "Large, billowy puffs", 9.5f, 55, true, BrushCategory.Airbrushes, 0.12f),
    Cloud1("Cloud 1", "Very wide cloud wash", 13f, 42, true, BrushCategory.Airbrushes, 0.18f),
    // Markers
    Marker("Marker", "Broad chisel marks", 2.65f, 115, true, BrushCategory.Markers),
    Highlighter("Highlighter", "Translucent bands", 4.1f, 72, true, BrushCategory.Markers),
    // Crayons
    Crayon(
        "Crayon", "Waxy, textured color", 2.2f, 190, true, BrushCategory.Crayons,
        style = GrainStyle(soft = false, crayon = true)
    ),
    SoftCrayon(
        "Soft Crayon", "Soft, smudgy wax", 3f, 150, true, BrushCategory.Crayons,
        style = GrainStyle(soft = true, crayon = true)
    ),
    // Tools
    Fade("Fade", "Fades from opaque to transparent", 1.8f, 255, true, BrushCategory.Tools),
    FadeMarks("Fade Tool", "Lightens existing ink on the selected layer", 3.2f, 255, true, BrushCategory.Tools),
    Eraser("Eraser", "Removes ink", 2.8f, 255, false, BrushCategory.Tools),
    Smudge("Smudge", "Drags and blends ink", 3.2f, 255, false, BrushCategory.Tools),
    Smear("Smear", "Pulls existing ink into streaks", 3.2f, 255, false, BrushCategory.Tools);

    val dragsInk: Boolean get() = this == Smudge || this == Smear
    val isTemporaryTool: Boolean get() = this == Eraser || this == Smudge || this == FadeMarks
}

internal data class BrushFootprint(val width: Float, val height: Float, val angle: Float, val oval: Boolean)

/** The mark a brush leaves at full pressure, in screen pixels at the current zoom. */
internal fun brushFootprint(tool: BrushTool, brush: Float, canvas: Float, zoom: Float): BrushFootprint {
    val diameter = (brush * tool.scale * canvas * zoom).coerceAtLeast(0f)
    val nib = tool.style as? NibStyle
    return when {
        tool == BrushTool.Fountain -> BrushFootprint(diameter, diameter * 0.24f, -42f, true)
        tool == BrushTool.Marker -> BrushFootprint(diameter, diameter * 0.48f, -58f, false)
        tool == BrushTool.Highlighter -> BrushFootprint(diameter, diameter * 0.37f, 78f, false)
        nib != null -> BrushFootprint(diameter, diameter * nib.thickness, nib.angle, nib.round)
        else -> BrushFootprint(diameter, diameter, 0f, true)
    }
}

data class Stroke(
    val color: Int,
    val width: Float,
    val points: List<Dot>,
    val layerId: String = BASE_LAYER_ID,
    val tool: BrushTool = BrushTool.Ballpoint,
    val opacity: Float = 1f,
    val renderVersion: Int = CURRENT_BRUSH_RENDERING,
    val rasterPng: String? = null
)
data class InkLayer(
    val id: String, val name: String, val visible: Boolean = true, val locked: Boolean = false,
    val opacity: Float = 1f,
    val blend: LayerBlend = LayerBlend.Normal,
    val effects: LayerEffects = LayerEffects(),
    val parentId: String? = null,
    val isGroup: Boolean = false,
    val expanded: Boolean = true
)

/** Removes the newest stroke on [layerId], returning the new ink and the removed stroke. */
internal fun removeLastStroke(strokes: List<Stroke>, layerId: String): Pair<List<Stroke>, IndexedValue<Stroke>>? {
    val index = strokes.indexOfLast { it.layerId == layerId }
    if (index < 0) return null
    val next = strokes.toMutableList()
    val removed = next.removeAt(index)
    return next to IndexedValue(index, removed)
}

/** Re-inserts a redone stroke near its old position without indexing past the ink list. */
internal fun insertRedoStroke(strokes: List<Stroke>, entry: IndexedValue<Stroke>): List<Stroke> =
    strokes.toMutableList().apply { add(entry.index.coerceIn(0, size), entry.value) }
internal enum class ReferenceMode { Photo, Sketch, Trace }

data class Draft(
    val strokes: List<Stroke> = emptyList(),
    val guide: String = "",
    val hasPhoto: Boolean = false,
    val sketch: Boolean = false,
    val sketchWeight: Float = 0f,
    val layers: List<InkLayer> = listOf(InkLayer(BASE_LAYER_ID, "Layer 1")),
    val traceLines: Boolean = false,
    val traceWeight: Float = 0f,
    val traceDetail: Float = DEFAULT_TRACE_DETAIL,
    val traceOpacity: Float = 1f,
    val referenceVisible: Boolean = true,
    val referenceOpacity: Float = 1f,
    val drawingVisible: Boolean = true,
    val canvasWidth: Int = 0,
    val canvasHeight: Int = 0,
    val referenceWidth: Float = 1f,
    val referenceHeight: Float = 1f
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
            for (layer in layers.visibleLeaves()) {
                grouped[layer.id]?.let(::addAll)
                if (active?.layerId == layer.id) add(active)
            }
        }
    }

    fun recordedInk(from: Int): List<Stroke> {
        val visibleIds = layers.visibleLeaves().map { it.id }.toSet()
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
        if (tool == BrushTool.FadeMarks) {
            // Destination-out affects only existing pixels of the isolated ink layer.
            val fade = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                alpha = coverage
                xfermode = PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_OUT)
            }
            canvas.drawPath(pressureStrokePath(stroke.points, size, width), fade)
            continue
        }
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

private const val TRACE_DIRECTIONS = 256
private val traceCos = FloatArray(TRACE_DIRECTIONS) { cos(it * 2.0 * Math.PI / TRACE_DIRECTIONS).toFloat() }
private val traceSin = FloatArray(TRACE_DIRECTIONS) { sin(it * 2.0 * Math.PI / TRACE_DIRECTIONS).toFloat() }

internal const val DEFAULT_TRACE_DETAIL = 0.25f
internal const val TRACE_DETAIL_STORAGE_VERSION = 2
internal const val MAX_TRACE_DETAIL_LEVEL = 1.75f

/**
 * Drafts saved before the detail scale changed stored 1.0 for the original
 * full trace. On the new scale that is the starting 25%, so migrate it once.
 */
internal fun traceDetailFromStorage(detail: Float, version: Int): Float {
    val safe = if (detail.isFinite()) detail.coerceIn(0f, 1f) else DEFAULT_TRACE_DETAIL
    return if (version < TRACE_DETAIL_STORAGE_VERSION && safe >= 1f) DEFAULT_TRACE_DETAIL else safe
}

/**
 * Slider 25% keeps the original full trace. Lower values drop more detail;
 * higher values add finer lines than the original trace could show.
 */
internal fun traceDetailLevel(detail: Float): Float {
    val fraction = if (detail.isFinite()) detail.coerceIn(0f, 1f) else 1f
    if (fraction <= DEFAULT_TRACE_DETAIL) return fraction / DEFAULT_TRACE_DETAIL
    val aboveStart = (fraction - DEFAULT_TRACE_DETAIL) / (1f - DEFAULT_TRACE_DETAIL)
    return 1f + aboveStart * (MAX_TRACE_DETAIL_LEVEL - 1f)
}

internal fun traceLineAlpha(
    colors: IntArray, width: Int, height: Int, detail: Float = DEFAULT_TRACE_DETAIL
): IntArray {
    fun channel(color: Int, shift: Int): Int = (color ushr shift) and 255

    require(width > 0 && height > 0 && colors.size == width * height)
    val level = traceDetailLevel(detail)
    // Smooth at a scale relative to the photo, not a fixed number of pixels.
    // Two separable box passes approximate a Gaussian and suppress pores,
    // grain, fine hair, and other small texture before detecting contours.
    val shortEdge = minOf(width, height)
    val radius = maxOf(1, shortEdge / 240)
    val horizontal = IntArray(colors.size)
    val filtered = IntArray(colors.size)
    fun blur(input: IntArray, output: IntArray, across: Boolean) {
        val lines = if (across) height else width
        val length = if (across) width else height
        val count = radius * 2 + 1
        val totals = IntArray(4)
        for (line in 0 until lines) {
            totals.fill(0)
            fun index(position: Int): Int =
                if (across) line * width + position else position * width + line
            fun add(position: Int, sign: Int) {
                val color = input[index(position.coerceIn(0, length - 1))]
                for (channelIndex in 0..3) totals[channelIndex] += sign * channel(color, channelIndex * 8)
            }
            for (position in -radius..radius) add(position, 1)
            for (position in 0 until length) {
                var color = 0
                for (channelIndex in 0..3) {
                    val tone = (totals[channelIndex] + count / 2) / count
                    color = color or (tone shl (channelIndex * 8))
                }
                output[index(position)] = color
                add(position - radius, -1)
                add(position + radius + 1, 1)
            }
        }
    }
    blur(colors, horizontal, true)
    blur(horizontal, filtered, false)
    blur(filtered, horizontal, true)
    blur(horizontal, filtered, false)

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
            strength[row + x] = (magnitude * (radius + 1)).coerceAtMost(32767).toShort()
            // Store the gradient direction so suppression can follow the true
            // edge normal instead of snapping to horizontal, vertical or 45°.
            direction[row + x] = (atan2(dy.toDouble(), dx.toDouble()) *
                (TRACE_DIRECTIONS / (2.0 * Math.PI))).roundToInt().toByte()
        }
    }

    fun sampledStrength(x: Float, y: Float): Float {
        if (x < 0f || y < 0f || x > width - 1f || y > height - 1f) return 0f
        val left = x.toInt()
        val top = y.toInt()
        val right = minOf(left + 1, width - 1)
        val bottom = minOf(top + 1, height - 1)
        val fractionX = x - left
        val fractionY = y - top
        val topRow = strength[top * width + left].toInt() * (1f - fractionX) +
            strength[top * width + right].toInt() * fractionX
        val bottomRow = strength[bottom * width + left].toInt() * (1f - fractionX) +
            strength[bottom * width + right].toInt() * fractionX
        return topRow * (1f - fractionY) + bottomRow * fractionY
    }

    // Keep thin contrast ridges, then retain only strong, extended contours.
    // Hysteresis allows a weaker segment to continue a strong feature without
    // bringing back disconnected low-contrast background edges. Comparing
    // interpolated neighbours keeps curved ridges smooth rather than blocky.
    // Detail raises the thresholds and minimum feature size at the low end so
    // faint texture and tiny marks drop out, while the high end keeps the
    // original sensitive contour detection.
    val weakThreshold = (160f - 80f * level).roundToInt()
    val strongThreshold = (225f - 80f * level).roundToInt()
    val candidates = ByteArray(colors.size)
    for (y in 0 until height) for (x in 0 until width) {
        // The crop frame is not part of the photo, so never trace its border.
        if (x == 0 || y == 0 || x == width - 1 || y == height - 1) continue
        val index = y * width + x
        val magnitude = strength[index].toInt()
        if (magnitude < weakThreshold) continue
        val angle = direction[index].toInt() and (TRACE_DIRECTIONS - 1)
        val normalX = traceCos[angle]
        val normalY = traceSin[angle]
        if (magnitude > sampledStrength(x - normalX, y - normalY) &&
            magnitude >= sampledStrength(x + normalX, y + normalY)) {
            candidates[index] = if (magnitude >= strongThreshold) 2 else 1
        }
    }

    val minimumLength = maxOf(5, (shortEdge / (8f + 8f * level)).roundToInt())
    val minimumSpan = maxOf(3, (shortEdge / (14f + 14f * level)).roundToInt())
    val queue = IntArray(colors.size)
    val alpha = IntArray(colors.size)
    for (start in candidates.indices) {
        if (candidates[start].toInt() != 2) continue
        var head = 0
        var tail = 1
        queue[0] = start
        candidates[start] = 0
        var left = start % width
        var right = left
        var top = start / width
        var bottom = top
        while (head < tail) {
            val index = queue[head++]
            val x = index % width
            val y = index / width
            left = minOf(left, x)
            right = maxOf(right, x)
            top = minOf(top, y)
            bottom = maxOf(bottom, y)
            for (ny in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                for (nx in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                    val neighbor = ny * width + nx
                    if (candidates[neighbor].toInt() == 0) continue
                    candidates[neighbor] = 0
                    queue[tail++] = neighbor
                }
            }
        }
        if (tail < minimumLength || maxOf(right - left + 1, bottom - top + 1) < minimumSpan) continue
        for (i in 0 until tail) {
            val index = queue[i]
            alpha[index] = (150 + (strength[index].toInt() - weakThreshold) / 5).coerceAtMost(225)
        }
    }
    return alpha
}

internal fun thickenTrace(alpha: IntArray, width: Int, height: Int, weight: Float): IntArray {
    if (weight <= 0f) return alpha
    require(width > 0 && height > 0 && alpha.size == width * height)
    // Nearest-ridge transform. Each pixel records the offset to the closest
    // traced pixel, so thickness grows as a round anti-aliased stroke with
    // soft edges and round ends instead of a hard square stamp.
    val unreachable = 1 shl 14
    val offsetX = IntArray(alpha.size)
    val offsetY = IntArray(alpha.size)
    for (index in alpha.indices) {
        if (alpha[index] > 0) continue
        offsetX[index] = unreachable
        offsetY[index] = unreachable
    }
    val forward = intArrayOf(-1, -1, 0, -1, 1, -1, -1, 0)
    val backward = intArrayOf(1, 1, 0, 1, -1, 1, 1, 0)
    for (pass in 0..1) {
        val directions = if (pass == 0) forward else backward
        val rows = if (pass == 0) 0 until height else height - 1 downTo 0
        for (y in rows) {
            val columns = if (pass == 0) 0 until width else width - 1 downTo 0
            for (x in columns) {
                val index = y * width + x
                var bestX = offsetX[index]
                var bestY = offsetY[index]
                if (bestX == 0 && bestY == 0) continue
                var best = bestX * bestX + bestY * bestY
                for (direction in 0 until 4) {
                    val neighborX = x + directions[direction * 2]
                    val neighborY = y + directions[direction * 2 + 1]
                    if (neighborX !in 0 until width || neighborY !in 0 until height) continue
                    val neighbor = neighborY * width + neighborX
                    if (offsetX[neighbor] == unreachable || offsetY[neighbor] == unreachable) continue
                    val candidateX = offsetX[neighbor] + neighborX - x
                    val candidateY = offsetY[neighbor] + neighborY - y
                    val distance = candidateX * candidateX + candidateY * candidateY
                    if (distance < best) {
                        best = distance
                        bestX = candidateX
                        bestY = candidateY
                    }
                }
                offsetX[index] = bestX
                offsetY[index] = bestY
            }
        }
    }
    val expanded = IntArray(alpha.size)
    val edge = weight + 1f
    for (y in 0 until height) for (x in 0 until width) {
        val index = y * width + x
        val dx = offsetX[index]
        val dy = offsetY[index]
        if (dx == unreachable || dy == unreachable) continue
        val distance = sqrt((dx * dx + dy * dy).toDouble())
        val coverage = (edge - distance).coerceIn(0.0, 1.0)
        if (coverage <= 0.0) continue
        val seedX = x + dx
        val seedY = y + dy
        if (seedX !in 0 until width || seedY !in 0 until height) continue
        val source = alpha[seedY * width + seedX]
        if (source > 0) expanded[index] = (source * coverage).roundToInt()
    }
    return expanded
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

