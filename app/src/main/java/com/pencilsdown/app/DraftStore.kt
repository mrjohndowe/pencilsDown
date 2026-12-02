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

class DraftStore(directory: File) {
    private val document = AtomicFile(File(directory, "draft.json"))

    fun load(): Draft {
        if (!document.baseFile.exists()) return Draft()
        val json = JSONObject(document.readFully().decodeToString())
        return Draft(
            strokes = json.getJSONArray("ink").objects { stroke ->
                Stroke(stroke.getInt("color"), stroke.getDouble("width").toFloat(),
                    stroke.getJSONArray("points").objects { point ->
                        Dot(point.getDouble("x").toFloat(), point.getDouble("y").toFloat())
                    })
            },
            guide = json.optString("guide"),
            hasPhoto = json.optBoolean("photo"),
            sketch = json.optBoolean("sketch")
        )
    }

    fun save(draft: Draft) {
        val ink = JSONArray()
        for (stroke in draft.strokes) {
            val points = JSONArray()
            for (point in stroke.points) {
                points.put(JSONObject().put("x", point.x.toDouble()).put("y", point.y.toDouble()))
            }
            ink.put(JSONObject().put("color", stroke.color).put("width", stroke.width.toDouble()).put("points", points))
        }
        val json = JSONObject().put("ink", ink).put("guide", draft.guide)
            .put("photo", draft.hasPhoto).put("sketch", draft.sketch)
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

fun makeSketch(bitmap: Bitmap): Bitmap {
    val w = bitmap.width
    val h = bitmap.height
    val pixels = IntArray(w * h)
    bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
    val gray = IntArray(pixels.size) {
        val c = pixels[it]
        (Color.red(c) * 30 + Color.green(c) * 59 + Color.blue(c) * 11) / 100
    }
    val stride = w + 1
    val sums = IntArray(stride * (h + 1))
    for (y in 1..h) {
        var row = 0
        for (x in 1..w) {
            row += gray[(y - 1) * w + x - 1]
            sums[y * stride + x] = row + sums[(y - 1) * stride + x]
        }
    }
    val radius = maxOf(3, minOf(w, h) / 65)
    for (y in 0 until h) for (x in 0 until w) {
        val left = maxOf(0, x - radius)
        val top = maxOf(0, y - radius)
        val right = minOf(w, x + radius + 1)
        val bottom = minOf(h, y + radius + 1)
        val sum = sums[bottom * stride + right] - sums[top * stride + right] -
            sums[bottom * stride + left] + sums[top * stride + left]
        val mean = sum / ((right - left) * (bottom - top))
        val tone = pencilGray(gray[y * w + x], mean)
        pixels[y * w + x] = Color.rgb(tone, tone, tone)
    }
    return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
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
