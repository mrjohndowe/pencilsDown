package com.pencilsdown.app

import android.content.Context
import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

private val draftWrites = DraftSaveQueue(drawingExecutor("pencilsDown-draft-save"))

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
                    stroke.optInt("renderVersion", LEGACY_BRUSH_RENDERING))
            },
            guide = json.optString("guide"),
            hasPhoto = json.optBoolean("photo"),
            sketch = json.optBoolean("sketch"),
            sketchWeight = quantizeSketchWeight(json.optDouble("sketchWeight", 0.0).toFloat()),
            layers = json.optJSONArray("layers")?.objects { layer ->
                InkLayer(layer.getString("id"), layer.getString("name"), layer.optBoolean("visible", true),
                    layer.optBoolean("locked", false))
            }?.ifEmpty { Draft().layers } ?: Draft().layers
        )
    }

    private fun writeDraft(draft: Draft) {
        val ink = JSONArray()
        for (stroke in draft.strokes) {
            val points = JSONArray()
            for (point in stroke.points) {
                points.put(JSONObject().put("x", point.x.toDouble()).put("y", point.y.toDouble()).put("pressure", point.pressure.toDouble()))
            }
            ink.put(JSONObject().put("color", stroke.color).put("width", stroke.width.toDouble())
                .put("points", points).put("layer", stroke.layerId).put("tool", stroke.tool.name)
                .put("opacity", stroke.opacity.toDouble()).put("renderVersion", stroke.renderVersion))
        }
        val layers = JSONArray()
        for (layer in draft.layers) layers.put(
            JSONObject().put("id", layer.id).put("name", layer.name)
                .put("visible", layer.visible).put("locked", layer.locked)
        )
        val json = JSONObject().put("layers", layers).put("ink", ink).put("guide", draft.guide)
            .put("photo", draft.hasPhoto).put("sketch", draft.sketch).put("sketchWeight", draft.sketchWeight.toDouble())
        val output = document.startWrite()
        try {
            output.write(json.toString().encodeToByteArray())
            document.finishWrite(output)
        } catch (error: Exception) {
            document.failWrite(output)
            throw error
        }
    }

    private fun <T> JSONArray.objects(transform: (JSONObject) -> T): List<T> =
        List(length()) { transform(getJSONObject(it)) }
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
    private val tones = run {
        val gray = IntArray(width * height)
        bitmap.getPixels(gray, 0, width, 0, 0, width, height)
        for (index in gray.indices) {
            val color = gray[index]
            gray[index] = (Color.red(color) * 30 + Color.green(color) * 59 + Color.blue(color) * 11) / 100
        }
        sketchLines(gray, width, height)
    }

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
