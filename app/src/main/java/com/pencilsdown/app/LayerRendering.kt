package com.pencilsdown.app

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.os.Build
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

internal const val MERGE_MAX_EDGE = 2048

private fun layerCompositePaint(layer: InkLayer): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    alpha = (layer.opacity.coerceIn(0f, 1f) * 255).roundToInt()
    // Android 10+ has a correct source-over multiply blend; classic modes support API 23+.
    if (Build.VERSION.SDK_INT >= 29) {
        blendMode = when (layer.blend) {
            LayerBlend.Normal -> BlendMode.SRC_OVER
            LayerBlend.Multiply -> BlendMode.MULTIPLY
            LayerBlend.Screen -> BlendMode.SCREEN
            LayerBlend.Overlay -> BlendMode.OVERLAY
            LayerBlend.Darken -> BlendMode.DARKEN
            LayerBlend.Lighten -> BlendMode.LIGHTEN
            LayerBlend.Add -> BlendMode.PLUS
        }
    } else if (layer.blend != LayerBlend.Normal) {
        xfermode = PorterDuffXfermode(when (layer.blend) {
            LayerBlend.Normal -> PorterDuff.Mode.SRC_OVER
            LayerBlend.Multiply -> PorterDuff.Mode.MULTIPLY
            LayerBlend.Screen -> PorterDuff.Mode.SCREEN
            LayerBlend.Overlay -> PorterDuff.Mode.OVERLAY
            LayerBlend.Darken -> PorterDuff.Mode.DARKEN
            LayerBlend.Lighten -> PorterDuff.Mode.LIGHTEN
            LayerBlend.Add -> PorterDuff.Mode.ADD
        })
    }
}

/** A single compositing path for the canvas, PNG export, layer merges and time-lapse. */
internal class LayerStackRenderer(
    private val cachedInk: Boolean = true,
    private val maxEdge: Int = 1024
) {
    private val renderers = mutableMapOf<String, InkRenderer>()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private data class StyleKey(val layers: List<InkLayer>, val ink: List<List<Stroke>>, val active: Stroke?, val edge: Int)
    private data class StyledBitmap(val key: StyleKey, val bitmap: Bitmap)
    private val styledCache = mutableMapOf<String, StyledBitmap>()

    fun draw(
        canvas: Canvas, layers: List<InkLayer>, ink: Map<String, List<Stroke>>, size: Float,
        active: Stroke? = null, edgeLimit: Int = maxEdge
    ) {
        if (size <= 0f) return
        val visibleIds = layers.visibleLeaves().mapTo(hashSetOf()) { it.id }
        // Hidden ink must not accumulate full-size raster caches indefinitely.
        renderers.keys.retainAll(visibleIds)
        styledCache.keys.retainAll(layers.filter { it.effects.active && layers.isVisible(it.id) }.mapTo(hashSetOf()) { it.id })
        val siblings = layers.groupBy { it.parentId }

        fun renderNode(node: InkLayer, destination: Canvas, edge: Float) {
            if (!node.visible || node.opacity <= 0f) return
            val pending = active?.takeIf { it.layerId == node.id }
            if (!node.isGroup && ink[node.id].isNullOrEmpty() && pending == null) return
            fun renderContent(target: Canvas, contentEdge: Float) {
                if (node.isGroup) {
                    for (child in siblings[node.id].orEmpty()) renderNode(child, target, contentEdge)
                } else {
                    val renderer = renderers.getOrPut(node.id) { InkRenderer(maxLayerEdge = maxEdge) }
                    val strokes = ink[node.id].orEmpty()
                    if (cachedInk) {
                        // Isolated bitmap: eraser, smudge and Fade Marks can never affect other layers.
                        val rasterPending = pending?.takeIf {
                            it.tool.dragsInk || it.tool == BrushTool.Eraser || it.tool == BrushTool.FadeMarks || it.rasterPng != null
                        }
                        renderer.drawCachedLayer(target, node.id, strokes, contentEdge, rasterPending, edgeLimit)
                        // Ordinary live pen strokes need not copy the entire committed raster on every move.
                        if (pending != null && rasterPending == null) renderer.drawStroke(target, pending, contentEdge)
                    } else {
                        renderer.draw(target, if (pending != null) strokes + pending else strokes, contentEdge, pending)
                    }
                }
            }

            // Isolate groups with non-normal child blends; normal source-over groups can render directly.
            val isolateChildren = node.isGroup && siblings[node.id].orEmpty().any { it.blend != LayerBlend.Normal }
            val isolated = isolateChildren || node.opacity < 1f || node.blend != LayerBlend.Normal
            val checkpoint = if (isolated) destination.saveLayer(0f, 0f, edge, edge, layerCompositePaint(node)) else null
            try {
                if (!node.effects.active) {
                    renderContent(destination, edge)
                } else {
                    val ids = if (node.isGroup) layers.subtreeIds(node.id) else setOf(node.id)
                    val previewLimit = if (cachedInk && active?.layerId in ids) 512 else maxEdge
                    val rasterEdge = edge.roundToInt().coerceIn(1, minOf(maxEdge, edgeLimit, previewLimit).coerceAtLeast(1))
                    val descendants = layers.filter { it.id in ids }
                    val key = StyleKey(descendants, descendants.map { ink[it.id].orEmpty() },
                        active?.takeIf { it.layerId in ids }, rasterEdge)
                    val styled = styledCache[node.id]?.takeIf { it.key == key }?.bitmap ?: run {
                        val source = Bitmap.createBitmap(rasterEdge, rasterEdge, Bitmap.Config.ARGB_8888)
                        try {
                            renderContent(Canvas(source), rasterEdge.toFloat())
                            applyEffects(source, node.effects).also { styledCache[node.id] = StyledBitmap(key, it) }
                        } finally { source.recycle() }
                    }
                    destination.drawBitmap(styled, null, RectF(0f, 0f, edge, edge), bitmapPaint)
                }
            } finally {
                if (checkpoint != null) destination.restoreToCount(checkpoint)
            }
        }

        for (node in siblings[null].orEmpty()) renderNode(node, canvas, size)
    }
}

/** Alpha masks follow all existing ink, including eraser/fade marks and merged pixels. */
private fun applyEffects(source: Bitmap, effects: LayerEffects): Bitmap {
    val edge = source.width
    val output = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(output)
    val sourcePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val mask = source.extractAlpha()
    fun colorPaint(effect: LayerEffect) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        color = effect.color or (0xff shl 24)
        alpha = (effect.opacity.coerceIn(0f, 1f) * 255).roundToInt()
    }
    fun blurred(effect: LayerEffect, offsetX: Float, offsetY: Float) {
        if (!effect.enabled || effect.opacity <= 0f) return
        val radius = effect.size * edge
        if (radius < 0.5f) {
            canvas.drawBitmap(mask, offsetX * edge, offsetY * edge, colorPaint(effect))
            return
        }
        val offset = IntArray(2)
        val blur = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
        }
        val softMask = source.extractAlpha(blur, offset)
        try {
            canvas.drawBitmap(softMask, offset[0] + offsetX * edge, offset[1] + offsetY * edge, colorPaint(effect))
        } finally { softMask.recycle() }
    }
    try {
        blurred(effects.shadow, effects.shadow.offsetX, effects.shadow.offsetY)
        blurred(effects.glow, 0f, 0f)
        val outline = effects.outline
        if (outline.enabled && outline.opacity > 0f && outline.size > 0f) {
            val radius = (outline.size * edge).coerceAtLeast(0.5f)
            val checkpoint = canvas.saveLayerAlpha(0f, 0f, edge.toFloat(), edge.toFloat(),
                (outline.opacity.coerceIn(0f, 1f) * 255).roundToInt())
            val paint = colorPaint(outline.copy(opacity = 1f))
            // Offset the silhouette in a circle. Apply opacity once, not per stamp.
            for (ring in 1..2) for (direction in 0 until 24) {
                val angle = direction * 2 * PI / 24
                val distance = radius * ring / 2
                canvas.drawBitmap(mask, (cos(angle) * distance).toFloat(), (sin(angle) * distance).toFloat(), paint)
            }
            canvas.restoreToCount(checkpoint)
        }
        val overlay = effects.overlay
        if (overlay.enabled && overlay.opacity > 0f) {
            val mix = overlay.opacity.coerceIn(0f, 1f)
            val keep = 1f - mix
            // Mix RGB without increasing the alpha of translucent ink.
            sourcePaint.colorFilter = ColorMatrixColorFilter(floatArrayOf(
                keep, 0f, 0f, 0f, Color.red(overlay.color) * mix,
                0f, keep, 0f, 0f, Color.green(overlay.color) * mix,
                0f, 0f, keep, 0f, Color.blue(overlay.color) * mix,
                0f, 0f, 0f, 1f, 0f
            ))
        }
        canvas.drawBitmap(source, 0f, 0f, sourcePaint)
    } finally { mask.recycle() }
    return output
}

/** Bake only the requested layers on transparency, never the reference photo or paper. */
internal fun rasterizeMerge(draft: Draft, plan: MergePlan): String {
    val ids = plan.roots.mapTo(hashSetOf()) { it.id }
    val subset = draft.layers.filter { it.id in plan.ids }.map {
        if (it.id in ids) it.copy(parentId = null) else it
    }
    val edge = draft.dimensions.edge.roundToInt().coerceIn(1, MERGE_MAX_EDGE)
    val bitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        // The normalized square may extend beyond a portrait/landscape paper; clip to its bounds.
        val width = edge * draft.dimensions.widthFraction
        val height = edge * draft.dimensions.heightFraction
        canvas.clipRect((edge - width) / 2, (edge - height) / 2, (edge + width) / 2, (edge + height) / 2)
        LayerStackRenderer(cachedInk = false, maxEdge = MERGE_MAX_EDGE)
            .draw(canvas, subset, draft.strokes.filter { it.layerId in plan.ids }.groupBy(Stroke::layerId), edge.toFloat())
        return ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            Base64.encodeToString(it.toByteArray(), Base64.NO_WRAP)
        }
    } finally { bitmap.recycle() }
}
