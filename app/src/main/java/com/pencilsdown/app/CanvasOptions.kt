package com.pencilsdown.app

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal const val MAX_CANVAS_DIMENSION = 4096
internal data class CanvasDimensions(val width: Int, val height: Int) {
    val edge get() = maxOf(width, height).toFloat()
    val widthFraction get() = width / edge
    val heightFraction get() = height / edge
    val aspect get() = width.toFloat() / height
}
internal val Draft.dimensions: CanvasDimensions get() =
    if (canvasWidth > 0 && canvasHeight > 0) CanvasDimensions(canvasWidth, canvasHeight)
    else CanvasDimensions(720, 720)

internal fun fitScreenDimensions(width: Int, height: Int): CanvasDimensions {
    val scale = minOf(1f, MAX_CANVAS_DIMENSION.toFloat() / maxOf(width, height, 1))
    return CanvasDimensions((width * scale).roundToInt().coerceAtLeast(1),
        (height * scale).roundToInt().coerceAtLeast(1))
}

/** The photo/guide can be hidden without changing trace lines, artwork, or sketch mode. */
internal fun Draft.toggleReferenceVisibility(): Draft =
    if (hasPhoto || guide.isNotEmpty()) copy(referenceVisible = !referenceVisible) else this

/** Keep the entire existing sheet centered and uniformly scaled inside its new bounds. */
internal fun Draft.resizePaper(next: CanvasDimensions): Draft {
    if (dimensions == next && canvasWidth > 0) return this
    val old = dimensions
    val scale = minOf(next.widthFraction / old.widthFraction, next.heightFraction / old.heightFraction)
    val hasReference = hasPhoto || guide.isNotEmpty()
    return copy(
        canvasWidth = next.width, canvasHeight = next.height,
        referenceWidth = if (hasReference) referenceWidth * scale else next.widthFraction,
        referenceHeight = if (hasReference) referenceHeight * scale else next.heightFraction,
        layers = layers.map { it.copy(effects = it.effects.scaled(scale)) },
        strokes = strokes.map { stroke ->
            stroke.copy(width = stroke.width * scale,
                points = stroke.points.map { p -> p.copy(x = 0.5f + (p.x - 0.5f) * scale, y = 0.5f + (p.y - 0.5f) * scale) })
        }
    )
}

/** Coordinates remain in a centered square to preserve round brushes and legacy draft geometry. */
internal inline fun Canvas.paperSquare(width: Float, height: Float, block: (Canvas, Float) -> Unit) {
    val edge = maxOf(width, height)
    val checkpoint = save()
    try {
        translate((width - edge) / 2f, (height - edge) / 2f)
        block(this, edge)
    } finally {
        restoreToCount(checkpoint)
    }
}

internal fun paintReference(canvas: Canvas, edge: Float, draft: Draft, step: Int,
    reference: Bitmap?, referenceAlpha: Int, trace: Bitmap?) {
    val frameWidth = edge * draft.referenceWidth
    val frameHeight = edge * draft.referenceHeight
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    fun image(bitmap: Bitmap, alpha: Int) {
        val scale = minOf(frameWidth / bitmap.width, frameHeight / bitmap.height)
        val w = bitmap.width * scale
        val h = bitmap.height * scale
        paint.alpha = alpha.coerceIn(0, 255)
        canvas.drawBitmap(bitmap, null, RectF((edge - w) / 2, (edge - h) / 2, (edge + w) / 2, (edge + h) / 2), paint)
    }
    if (draft.referenceVisible) {
        reference?.let { image(it, (referenceAlpha * draft.referenceOpacity).roundToInt()) }
        if (draft.guide.isNotEmpty()) {
            val side = minOf(frameWidth, frameHeight)
            val checkpoint = canvas.save()
            canvas.translate((edge - side) / 2, (edge - side) / 2)
            paintGuide(canvas, side, draft.guide, step, null)
            canvas.restoreToCount(checkpoint)
        }
    }
    if (draft.traceLines) trace?.let { image(it, (draft.traceOpacity * 255).roundToInt()) }
}

private val presets = listOf(
    "Square" to CanvasDimensions(1080, 1080),
    "Portrait" to CanvasDimensions(1080, 1920),
    "Landscape / Full HD" to CanvasDimensions(1920, 1080),
    "HD" to CanvasDimensions(1280, 720),
    "A4 portrait" to CanvasDimensions(2480, 3508),
    "A4 landscape" to CanvasDimensions(3508, 2480),
    "4K UHD" to CanvasDimensions(3840, 2160)
)

@Composable
internal fun CanvasSizeDialog(current: CanvasDimensions, screen: CanvasDimensions,
    apply: (CanvasDimensions, Boolean) -> Unit, dismiss: () -> Unit) {
    var width by remember { mutableStateOf(current.width.toString()) }
    var height by remember { mutableStateOf(current.height.toString()) }
    var lock by remember { mutableStateOf(false) }
    var fit by remember { mutableStateOf(false) }
    val w = width.toIntOrNull()?.takeIf { it in 1..MAX_CANVAS_DIMENSION }
    val h = height.toIntOrNull()?.takeIf { it in 1..MAX_CANVAS_DIMENSION }
    val ratio = w?.let { a -> h?.let { a.toFloat() / it } } ?: current.aspect
    fun choose(size: CanvasDimensions, fitScreen: Boolean = false) {
        width = size.width.toString(); height = size.height.toString(); fit = fitScreen
    }
    StudioAlertDialog(
        onDismissRequest = dismiss, title = { Text("Canvas size") },
        text = {
            Column(Modifier.heightIn(max = 510.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Choose paper dimensions. Existing artwork is fitted without stretching.")
                for ((label, size) in listOf("Fit screen" to screen) + presets) {
                    OutlinedButton(onClick = { choose(size, label == "Fit screen") }, modifier = Modifier.fillMaxWidth()) {
                        Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                            Box(Modifier.size((40 * size.widthFraction).dp, (40 * size.heightFraction).dp)
                                .background(Color(PAPER)))
                        }
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(label); Text("${size.width} x ${size.height} px", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
                Text("Custom dimensions", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(width, { value ->
                        width = value.filter(Char::isDigit).take(4); fit = false
                        if (lock) width.toIntOrNull()?.takeIf { it > 0 }?.let {
                            height = (it / ratio).roundToInt().coerceAtLeast(1).toString()
                        }
                    }, modifier = Modifier.weight(1f), label = { Text("Width") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                    OutlinedTextField(height, { value ->
                        height = value.filter(Char::isDigit).take(4); fit = false
                        if (lock) height.toIntOrNull()?.takeIf { it > 0 }?.let {
                            width = (it * ratio).roundToInt().coerceAtLeast(1).toString()
                        }
                    }, modifier = Modifier.weight(1f), label = { Text("Height") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(lock, { lock = it })
                    Text("Lock ratio", Modifier.weight(1f))
                    TextButton(onClick = { val old = width; width = height; height = old; fit = false }) { Text("Swap") }
                }
                if (w != null && h != null) {
                    val size = CanvasDimensions(w, h)
                    Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size((100 * size.widthFraction).dp, (100 * size.heightFraction).dp)
                            .background(Color(PAPER)))
                    }
                } else Text("Enter dimensions from 1 to $MAX_CANVAS_DIMENSION pixels.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(enabled = w != null && h != null, onClick = {
            if (w != null && h != null) apply(CanvasDimensions(w, h), fit)
        }) { Text("Apply") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }
    )
}
