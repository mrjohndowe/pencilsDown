package com.pencilsdown.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageFormat
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private const val SIZE = 480
private const val FPS = 24
private val timeLapseDispatcher = drawingExecutor("pencilsDown-time-lapse").asCoroutineDispatcher()
const val PAPER = 0xfffaf6eb.toInt()

// Manual sessions use a stroke index. Automatic sessions replay the whole draft,
// allowing its ink and layer history to change without invalidating a start index.
internal const val NO_RECORDING = -1
internal const val AUTOMATIC_RECORDING = -2

internal fun recordingAfterStroke(recordFrom: Int, automatic: Boolean): Int =
    if (automatic && recordFrom == NO_RECORDING) AUTOMATIC_RECORDING else recordFrom

internal fun Draft.recordingInk(recordFrom: Int): List<Stroke> =
    if (recordFrom == NO_RECORDING) emptyList() else recordedInk(recordFrom.coerceAtLeast(0))

internal fun timeLapseFramePoints(strokes: List<Stroke>): IntArray {
    val activeSteps = IntArray(strokes.sumOf { it.points.size })
    var steps = 0
    var includedPoints = 0
    for (stroke in strokes) {
        var previous: Dot? = null
        for (point in stroke.points) {
            if (previous == null || previous.x != point.x || previous.y != point.y) steps++
            includedPoints++
            // Retain pressure changes in the drawing while advancing playback only on movement.
            activeSteps[steps - 1] = includedPoints
            previous = point
        }
    }

    if (steps == 0) return IntArray(0)
    // A second timed sample gives a single tap a playable clip duration.
    if (steps == 1) return intArrayOf(includedPoints, includedPoints)
    val frames = (steps / 3).coerceIn(FPS, FPS * 25).coerceAtMost(steps)
    return IntArray(frames) { frame ->
        val step = (frame.toLong() * (steps - 1) / (frames - 1)).toInt()
        activeSteps[step]
    }
}

// Export accepts only stroke data. The editor's guide renderer is outside this path.
internal suspend fun exportInkVideo(
    strokes: List<Stroke>, output: File, layerOrder: List<String>, drawingActive: StateFlow<Boolean>, dimensions: CanvasDimensions = CanvasDimensions(SIZE, SIZE)
) = withContext(timeLapseDispatcher) {
    val coroutine = currentCoroutineContext()
    val replay = strokes.filter { it.points.isNotEmpty() }
    val inkRenderer = InkRenderer(cacheCommittedLayers = true)
    val layerRanks = layerOrder.withIndex().associate { it.value to it.index }
    val framePoints = timeLapseFramePoints(replay)
    require(framePoints.isNotEmpty())
    // Align encoder dimensions while maintaining the selected paper ratio as closely as possible.
    val width = ((SIZE * dimensions.widthFraction / 16).toInt().coerceAtLeast(1)) * 16
    val height = ((SIZE * dimensions.heightFraction / 16).toInt().coerceAtLeast(1)) * 16
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val pixels = IntArray(width * height)
    val lumaRow = ByteArray(width)
    val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_BIT_RATE, 1_800_000)
        setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
    }
    val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    var muxer: MediaMuxer? = null
    var track = -1
    try {
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        val writer = MediaMuxer(output.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        muxer = writer
        val info = MediaCodec.BufferInfo()
        var frame = 0
        var done = false
        var lastProgress = android.os.SystemClock.elapsedRealtime()
        while (!done) {
            coroutine.ensureActive()
            if (drawingActive.value) {
                do {
                    drawingActive.first { !it }
                    delay(120)
                } while (drawingActive.value)
                lastProgress = android.os.SystemClock.elapsedRealtime()
            }
            if (frame <= framePoints.size) {
                val input = codec.dequeueInputBuffer(5_000)
                if (input >= 0) {
                    val pts = frame * 1_000_000L / FPS
                    if (frame == framePoints.size) {
                        codec.queueInputBuffer(input, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    } else {
                        canvas.drawColor(PAPER)
                        val frameInk = inkFrame(replay, framePoints[frame])
                        val partial = frameInk.lastOrNull()?.takeUnless { it === replay[frameInk.lastIndex] }
                        canvas.paperSquare(width.toFloat(), height.toFloat()) { paper, edge ->
                            inkRenderer.draw(paper, frameInk.sortedBy { layerRanks.getValue(it.layerId) }, edge, partial)
                        }
                        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                        requireNotNull(codec.getInputImage(input)).use { writeYuv(it, pixels, lumaRow, width, height) }
                        codec.queueInputBuffer(input, 0, width * height * 3 / 2, pts, 0)
                    }
                    frame++
                    lastProgress = android.os.SystemClock.elapsedRealtime()
                }
            }
            when (val index = codec.dequeueOutputBuffer(info, 5_000)) {
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    track = writer.addTrack(codec.outputFormat)
                    writer.start()
                    lastProgress = android.os.SystemClock.elapsedRealtime()
                }
                else -> if (index >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        val data = requireNotNull(codec.getOutputBuffer(index))
                        data.position(info.offset)
                        data.limit(info.offset + info.size)
                        writer.writeSampleData(track, data, info)
                    }
                    done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    codec.releaseOutputBuffer(index, false)
                    lastProgress = android.os.SystemClock.elapsedRealtime()
                }
            }
            check(android.os.SystemClock.elapsedRealtime() - lastProgress < 15_000) { "Video encoder stopped responding." }
        }
        check(track >= 0)
        writer.stop()
    } finally {
        try {
            muxer?.release()
        } finally {
            codec.release()
            bitmap.recycle()
        }
    }
}

private fun writeYuv(image: Image, pixels: IntArray, lumaRow: ByteArray, width: Int, height: Int) {
    check(image.format == ImageFormat.YUV_420_888)
    val planes = image.planes
    val luma = planes[0]
    val u = planes[1]
    val v = planes[2]
    val lumaBuffer = luma.buffer
    val uBuffer = u.buffer
    val vBuffer = v.buffer
    val lumaStride = luma.rowStride
    val uStride = u.rowStride
    val vStride = v.rowStride
    val uPixelStride = u.pixelStride
    val vPixelStride = v.pixelStride
    for (y in 0 until height) {
        val hasChroma = y % 2 == 0
        for (x in 0 until width) {
            val color = pixels[y * width + x]
            val r = color shr 16 and 255
            val g = color shr 8 and 255
            val b = color and 255
            lumaRow[x] = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).toByte()
            if (hasChroma && x % 2 == 0) {
                uBuffer.put(y / 2 * uStride + x / 2 * uPixelStride,
                    (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).toByte())
                vBuffer.put(y / 2 * vStride + x / 2 * vPixelStride,
                    (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).toByte())
            }
        }
        lumaBuffer.position(y * lumaStride)
        lumaBuffer.put(lumaRow)
    }
}


private val recordingSaveLock = Mutex()

suspend fun saveInkRecording(context: Context, source: File): Uri = withContext(Dispatchers.IO) {
    recordingSaveLock.withLock {
        val name = source.name
        if (Build.VERSION.SDK_INT < 29) {
            val folder = File(context.filesDir, "recordings").apply { mkdirs() }
            val output = File(folder, name)
            if (!output.isFile) {
                val pending = File.createTempFile(".recording-", ".part", folder)
                try {
                    source.copyTo(pending, overwrite = true)
                    check(pending.renameTo(output)) { "Could not finish saving the video." }
                } finally {
                    pending.delete()
                }
            }
            return@withLock FileProvider.getUriForFile(context, "${context.packageName}.exports", output)
        }

        val resolver = context.contentResolver
        val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        val folder = "${Environment.DIRECTORY_MOVIES}/pencilsDown/"
        // Each preview has a unique filename. A retry after recreation can reuse a completed save.
        val saved = resolver.query(
            videos,
            arrayOf(MediaStore.Video.Media._ID),
            "${MediaStore.Video.Media.DISPLAY_NAME} = ? AND ${MediaStore.Video.Media.RELATIVE_PATH} = ? " +
                "AND ${MediaStore.Video.Media.IS_PENDING} = 0",
            arrayOf(name, folder),
            null
        )?.use { rows ->
            if (rows.moveToFirst()) ContentUris.withAppendedId(videos, rows.getLong(0)) else null
        }
        if (saved != null) return@withLock saved

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, folder)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val uri = requireNotNull(resolver.insert(videos, values)) {
            "Could not create the video in Movies."
        }
        try {
            requireNotNull(resolver.openOutputStream(uri)).use { output ->
                source.inputStream().use { it.copyTo(output) }
            }
            val published = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            check(resolver.update(uri, published, null, null) == 1) { "Could not finish saving the video." }
            uri
        } catch (error: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            throw error
        }
    }
}
