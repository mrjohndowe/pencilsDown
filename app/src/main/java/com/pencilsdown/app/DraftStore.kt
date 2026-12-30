package com.pencilsdown.app

import android.content.Context
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.AtomicFile
import android.util.JsonWriter
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

private val draftSaveExecutor = drawingExecutor("pencilsDown-draft-save")
private val draftWrites = DraftSaveQueue { work ->
    // Briefly group rapid edits before serializing the whole draft.
    draftSaveExecutor.schedule(work, 250, TimeUnit.MILLISECONDS)
}

class DraftStore(directory: File) {
    private val file = File(directory, "draft.json").absoluteFile
    private val document = AtomicFile(file)

    fun load(): Draft = draftWrites.load(file, ::readDraft)

    fun save(draft: Draft) = draftWrites.save(file, draft, ::writeDraft)

    fun autosave(draft: Draft, onError: (Exception) -> Unit) =
        draftWrites.enqueue(file, draft, ::writeDraft, onError)

    private fun readDraft(): Draft {
        if (!document.baseFile.exists()) return Draft()
        val json = JSONObject(document.readFully().decodeToString())
        return Draft(
            strokes = json.getJSONArray("ink").objects { stroke ->
                Stroke(stroke.getInt("color"), stroke.getDouble("width").toFloat(),
                    stroke.getJSONArray("points").objects { point ->
                        Dot(point.getDouble("x").toFloat(), point.getDouble("y").toFloat(),
                            point.optDouble("pressure", 1.0).toFloat().coerceIn(0f, 1f))
                    }, stroke.optString("layer", BASE_LAYER_ID),
                    BrushTool.entries.firstOrNull { it.name == stroke.optString("tool") } ?: BrushTool.Ballpoint,
                    stroke.optDouble("opacity", 1.0).toFloat().coerceIn(0f, 1f),
                    stroke.optInt("renderVersion", LEGACY_BRUSH_RENDERING),
                    stroke.optString("rasterPng").takeIf { it.isNotBlank() && it != "null" })
            },
            guide = json.optString("guide"),
            hasPhoto = json.optBoolean("photo"),
            sketch = json.optBoolean("sketch"),
            sketchWeight = quantizeSketchWeight(json.optDouble("sketchWeight", 0.0).toFloat()),
            traceLines = json.optBoolean("traceLines"),
            traceWeight = quantizeSketchWeight(json.optDouble("traceWeight", 0.0).toFloat()),
            traceDetail = traceDetailFromStorage(
                json.optDouble("traceDetail", DEFAULT_TRACE_DETAIL.toDouble()).toFloat(),
                json.optInt("traceDetailVersion", 0)
            ),
            traceOpacity = json.optDouble("traceOpacity", 1.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
            referenceVisible = json.optBoolean("referenceVisible", !json.optBoolean("traceLines")),
            referenceOpacity = json.optDouble("referenceOpacity", 1.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 1f) else 1f },
            drawingVisible = json.optBoolean("drawingVisible", true),
            canvasWidth = json.optInt("canvasWidth", 0).coerceIn(0, MAX_CANVAS_DIMENSION),
            canvasHeight = json.optInt("canvasHeight", 0).coerceIn(0, MAX_CANVAS_DIMENSION),
            referenceWidth = json.optDouble("referenceWidth", 1.0).toFloat().coerceIn(0.01f, 1f),
            referenceHeight = json.optDouble("referenceHeight", 1.0).toFloat().coerceIn(0.01f, 1f),
            layers = json.optJSONArray("layers")?.objects { layer ->
                InkLayer(layer.getString("id"), layer.getString("name"), layer.optBoolean("visible", true),
                    layer.optBoolean("locked", false),
                    layer.finiteFloat("opacity", 1f, 0f, 1f),
                    LayerBlend.entries.firstOrNull { it.name == layer.optString("blend") } ?: LayerBlend.Normal,
                    layer.optJSONObject("effects").readLayerEffects(),
                    layer.optString("parentId").takeIf { it.isNotBlank() && it != "null" },
                    layer.optBoolean("isGroup"), layer.optBoolean("expanded", true))
            }?.normalizedLayers() ?: Draft().layers
        )
    }

    private fun writeDraft(draft: Draft) {
        val output = document.startWrite()
        try {
            val json = JsonWriter(output.bufferedWriter(Charsets.UTF_8))
            json.beginObject()
            json.name("layers").beginArray()
            for (layer in draft.layers) {
                json.beginObject()
                json.name("id").value(layer.id)
                json.name("name").value(layer.name)
                json.name("visible").value(layer.visible)
                json.name("locked").value(layer.locked)
                json.name("opacity").value(layer.opacity.toDouble())
                json.name("blend").value(layer.blend.name)
                json.name("isGroup").value(layer.isGroup)
                json.name("expanded").value(layer.expanded)
                layer.parentId?.let { json.name("parentId").value(it) }
                json.name("effects").beginObject()
                json.writeLayerEffect("overlay", layer.effects.overlay)
                json.writeLayerEffect("outline", layer.effects.outline)
                json.writeLayerEffect("shadow", layer.effects.shadow)
                json.writeLayerEffect("glow", layer.effects.glow)
                json.endObject()
                json.endObject()
            }
            json.endArray()
            json.name("ink").beginArray()
            for (stroke in draft.strokes) {
                json.beginObject()
                json.name("color").value(stroke.color.toLong())
                json.name("width").value(stroke.width.toDouble())
                json.name("points").beginArray()
                for (point in stroke.points) {
                    json.beginObject()
                    json.name("x").value(point.x.toDouble())
                    json.name("y").value(point.y.toDouble())
                    json.name("pressure").value(point.pressure.toDouble())
                    json.endObject()
                }
                json.endArray()
                json.name("layer").value(stroke.layerId)
                json.name("tool").value(stroke.tool.name)
                json.name("opacity").value(stroke.opacity.toDouble())
                json.name("renderVersion").value(stroke.renderVersion.toLong())
                stroke.rasterPng?.let { json.name("rasterPng").value(it) }
                json.endObject()
            }
            json.endArray()
            json.name("guide").value(draft.guide)
            json.name("photo").value(draft.hasPhoto)
            json.name("sketch").value(draft.sketch)
            json.name("sketchWeight").value(draft.sketchWeight.toDouble())
            json.name("traceLines").value(draft.traceLines)
            json.name("traceWeight").value(draft.traceWeight.toDouble())
            json.name("traceDetail").value(draft.traceDetail.toDouble())
            json.name("traceDetailVersion").value(TRACE_DETAIL_STORAGE_VERSION.toLong())
            json.name("traceOpacity").value(draft.traceOpacity.toDouble())
            json.name("referenceVisible").value(draft.referenceVisible)
            json.name("referenceOpacity").value(draft.referenceOpacity.toDouble())
            json.name("drawingVisible").value(draft.drawingVisible)
            json.name("canvasWidth").value(draft.canvasWidth.toLong())
            json.name("canvasHeight").value(draft.canvasHeight.toLong())
            json.name("referenceWidth").value(draft.referenceWidth.toDouble())
            json.name("referenceHeight").value(draft.referenceHeight.toDouble())
            json.endObject()
            json.flush()
            document.finishWrite(output)
        } catch (error: Exception) {
            document.failWrite(output)
            throw error
        }
    }

    private fun <T> JSONArray.objects(transform: (JSONObject) -> T): List<T> =
        List(length()) { transform(getJSONObject(it)) }
}

private fun JSONObject.finiteFloat(key: String, fallback: Float, min: Float, max: Float): Float =
    optDouble(key, fallback.toDouble()).toFloat().let { if (it.isFinite()) it.coerceIn(min, max) else fallback }

private fun JSONObject?.readLayerEffects(): LayerEffects {
    val defaults = LayerEffects()
    fun effect(key: String, default: LayerEffect): LayerEffect {
        val json = this?.optJSONObject(key) ?: return default
        return LayerEffect(json.optBoolean("enabled", default.enabled), json.optInt("color", default.color),
            json.finiteFloat("opacity", default.opacity, 0f, 1f),
            json.finiteFloat("size", default.size, 0f, 0.1f),
            json.finiteFloat("offsetX", default.offsetX, -0.1f, 0.1f),
            json.finiteFloat("offsetY", default.offsetY, -0.1f, 0.1f))
    }
    return LayerEffects(effect("overlay", defaults.overlay), effect("outline", defaults.outline),
        effect("shadow", defaults.shadow), effect("glow", defaults.glow))
}

private fun JsonWriter.writeLayerEffect(key: String, effect: LayerEffect) {
    name(key).beginObject()
    name("enabled").value(effect.enabled)
    name("color").value(effect.color.toLong())
    name("opacity").value(effect.opacity.toDouble())
    name("size").value(effect.size.toDouble())
    name("offsetX").value(effect.offsetX.toDouble())
    name("offsetY").value(effect.offsetY.toDouble())
    endObject()
}

class LocalPhoto(private val context: Context, directory: File) {
    private val file = AtomicFile(File(directory, "reference.jpg"))

    fun restore(): Bitmap? = if (file.baseFile.exists()) {
        file.openRead().use { BitmapFactory.decodeStream(it) }
    } else null

    fun import(uri: Uri): Bitmap {
        val resolver = context.contentResolver
        val bitmap = if (android.os.Build.VERSION.SDK_INT >= 28) {
            val source = android.graphics.ImageDecoder.createSource(resolver, uri)
            android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                val sample = maxOf(1, (maxOf(info.size.width, info.size.height) + 1199) / 1200)
                decoder.setTargetSampleSize(sample)
                decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
            }
        } else decodeLegacy(resolver, uri)
        val output = file.startWrite()
        try {
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, output))
            file.finishWrite(output)
        } catch (error: Exception) {
            file.failWrite(output)
            throw error
        }
        return bitmap
    }

    fun delete() = file.delete()

    private fun decodeLegacy(resolver: ContentResolver, uri: Uri): Bitmap {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        options.inJustDecodeBounds = false
        var sample = 1
        while (maxOf(options.outWidth, options.outHeight) / sample > 1200) sample *= 2
        options.inSampleSize = sample
        return requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }) {
            "This image could not be opened."
        }
    }
}

internal class PhotoSketch(bitmap: Bitmap) {
    private val width = bitmap.width
    private val height = bitmap.height
    private val tones = sketchLines(bitmap.grayPixels(), width, height)

    fun render(weight: Float): Bitmap {
        val thickness = weight * maxOf(1f, minOf(width, height) / 600f)
        val lines = thickenSketch(tones, width, height, thickness)
        val pixels = if (lines === tones) lines.copyOf() else lines
        for (index in pixels.indices) {
            val tone = pixels[index]
            pixels[index] = Color.rgb(tone, tone, tone)
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}

fun makeSketch(bitmap: Bitmap, weight: Float): Bitmap = PhotoSketch(bitmap).render(weight)

internal class PhotoTrace(bitmap: Bitmap, detail: Float = DEFAULT_TRACE_DETAIL) {
    private val width = bitmap.width
    private val height = bitmap.height
    private val alpha = traceLineAlpha(bitmap.colorPixels(), width, height, detail)

    fun render(weight: Float): Bitmap? {
        if (alpha.none { it > 0 }) return null
        val radius = weight * maxOf(1f, minOf(width, height) / 600f)
        val lines = thickenTrace(alpha, width, height, radius)
        val pixels = IntArray(lines.size)
        for (index in pixels.indices) {
            val alpha = lines[index]
            if (alpha > 0) pixels[index] = (alpha shl 24) or 0x00436ea8
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }
}

internal fun makeTraceLines(
    bitmap: Bitmap, weight: Float = 0f, detail: Float = DEFAULT_TRACE_DETAIL
): Bitmap? = PhotoTrace(bitmap, detail).render(weight)

private fun Bitmap.colorPixels(): IntArray =
    IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }

private fun Bitmap.grayPixels(): IntArray {
    val gray = colorPixels()
    for (index in gray.indices) {
        val color = gray[index]
        gray[index] = (Color.red(color) * 30 + Color.green(color) * 59 + Color.blue(color) * 11) / 100
    }
    return gray
}


data class DraftEntry(val id: String, val edited: Long)

class DraftLibrary(context: Context) {
    private val folder = File(context.filesDir, "drawings").apply { mkdirs() }
    private val prefs = context.getSharedPreferences("drawings", Context.MODE_PRIVATE)

    fun selected(): String = prefs.getString("active", "first") ?: "first"

    fun directory(id: String): File = File(folder, id).apply { mkdirs() }

    fun open(id: String): String {
        check(prefs.edit().putString("active", id).commit())
        return id
    }

    fun newDrawing(): String {
        val id = java.util.UUID.randomUUID().toString()
        DraftStore(directory(id)).save(Draft())
        return open(id)
    }

    fun list(): List<DraftEntry> =
        folder.listFiles().orEmpty().mapNotNull { directory ->
            val file = File(directory, "draft.json")
            if (file.isFile) DraftEntry(directory.name, file.lastModified()) else null
        }.sortedByDescending { it.edited }
}
