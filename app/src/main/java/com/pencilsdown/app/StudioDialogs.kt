package com.pencilsdown.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.widget.VideoView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
internal fun StudioAlertDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties()
) {
    AlertDialog(
        onDismissRequest = onDismissRequest,
        title = title,
        text = text,
        confirmButton = {
            confirmButton()
        },
        dismissButton = dismissButton,
        properties = properties
    )
}

@Composable
internal fun StudioDialog(onDismissRequest: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismissRequest = onDismissRequest) {
        content()
    }
}

private data class SketchThicknessPreview(val weight: Float, val bitmap: Bitmap)

@Composable
internal fun SketchThicknessDialog(
    photo: Bitmap,
    currentSketch: Bitmap,
    currentWeight: Float,
    apply: (Float, Bitmap) -> Unit,
    dismiss: () -> Unit
) {
    var weight by rememberSaveable(currentWeight) { mutableFloatStateOf(currentWeight) }
    var preview by remember(currentSketch, currentWeight) {
        mutableStateOf(SketchThicknessPreview(currentWeight, currentSketch))
    }
    var previewFailed by remember(photo) { mutableStateOf(false) }

    LaunchedEffect(photo, currentSketch, currentWeight) {
        var prepared: PhotoSketch? = null
        snapshotFlow { weight }.collectLatest { requestedWeight ->
            previewFailed = false
            if (requestedWeight == currentWeight) {
                preview = SketchThicknessPreview(currentWeight, currentSketch)
                return@collectLatest
            }

            delay(100)
            try {
                val renderer = prepared ?: withContext(Dispatchers.Default) { PhotoSketch(photo) }
                    .also { prepared = it }
                val bitmap = withContext(Dispatchers.Default) { renderer.render(requestedWeight) }
                preview = SketchThicknessPreview(requestedWeight, bitmap)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                previewFailed = true
            }
        }
    }

    val ready = preview.weight == weight
    val previewImage = remember(preview.bitmap) { preview.bitmap.asImageBitmap() }
    StudioAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Sketch line thickness") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(String.format(Locale.getDefault(), "Thickness %.2f", weight + 1f))
                Slider(
                    value = weight,
                    onValueChange = { weight = quantizeSketchWeight(it) },
                    steps = (MAX_SKETCH_WEIGHT / SKETCH_WEIGHT_STEP).toInt() - 1,
                    valueRange = 0f..MAX_SKETCH_WEIGHT,
                    modifier = Modifier.semantics { contentDescription = "Sketch line thickness" }
                )
                Box(Modifier.fillMaxWidth().height(224.dp).clip(RoundedCornerShape(9.dp)).background(Color(PAPER))) {
                    Image(previewImage, "Sketch preview", Modifier.fillMaxSize(), contentScale = ContentScale.Fit,
                        alpha = SKETCH_GUIDE_ALPHA / 255f)
                    if (!ready && !previewFailed) {
                        CircularProgressIndicator(
                            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).size(20.dp)
                                .semantics { contentDescription = "Updating sketch preview" },
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp
                        )
                    }
                }
                if (previewFailed) {
                    Text("Could not update the sketch preview.", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { apply(preview.weight, preview.bitmap) }, enabled = ready) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }
    )
}

private data class TraceDetailPreview(val detail: Float, val bitmap: Bitmap)

@Composable
internal fun TraceControlsDialog(
    photo: Bitmap, currentTrace: Bitmap, lineWeight: Float, currentDetail: Float, currentOpacity: Float,
    apply: (Float, Float, Bitmap) -> Unit, dismiss: () -> Unit
) {
    var detail by rememberSaveable { mutableFloatStateOf(currentDetail) }
    var opacity by rememberSaveable { mutableFloatStateOf(currentOpacity) }
    var preview by remember { mutableStateOf(TraceDetailPreview(currentDetail, currentTrace)) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(photo, lineWeight) {
        snapshotFlow { detail }.collectLatest { requested ->
            failed = false
            if (requested == currentDetail) {
                preview = TraceDetailPreview(currentDetail, currentTrace)
            } else {
                delay(100)
                try {
                    val bitmap = withContext(Dispatchers.Default) {
                        requireNotNull(PhotoTrace(photo, requested).render(lineWeight))
                    }
                    preview = TraceDetailPreview(requested, bitmap)
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) { failed = true }
            }
        }
    }
    StudioAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Trace line detail") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Detail ${(detail * 100).roundToInt()}%")
                Slider(value = detail, onValueChange = { detail = it },
                    valueRange = 0f..1f, steps = 19,
                    modifier = Modifier.semantics { contentDescription = "Trace line detail" })
                Text("Opacity ${(opacity * 100).roundToInt()}%")
                Slider(value = opacity, onValueChange = { opacity = it },
                    valueRange = 0f..1f, steps = 19)
                Box(Modifier.fillMaxWidth().height(210.dp).background(Color(PAPER))) {
                    Image(remember(preview.bitmap) { preview.bitmap.asImageBitmap() }, "Trace preview",
                        Modifier.fillMaxSize(), contentScale = ContentScale.Fit, alpha = opacity)
                    if (preview.detail != detail && !failed) CircularProgressIndicator(Modifier.align(Alignment.Center))
                }
                if (failed) Text("Could not update preview.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton(onClick = { apply(detail, opacity, preview.bitmap) },
            enabled = preview.detail == detail && !failed) { Text("Apply") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }
    )
}

@Composable
internal fun PenWheel(selected: BrushTool, choose: (BrushTool) -> Unit, dismiss: () -> Unit) {
    StudioDialog(onDismissRequest = dismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = 12.dp
        ) {
            Box(Modifier.size(320.dp)) {
                val tools = penWheelBrushes
                val radius = 112f
                tools.forEachIndexed { index, tool ->
                    val angle = -Math.PI / 2 + index * 2 * Math.PI / tools.size
                    Column(
                        modifier = Modifier.align(Alignment.Center)
                            .offset(x = (cos(angle) * radius - 30).dp, y = (sin(angle) * radius - 38).dp)
                            .width(60.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Surface(
                            onClick = { choose(tool) },
                            shape = CircleShape,
                            color = if (tool == selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f)
                                else MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp,
                                if (tool == selected) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.size(50.dp)
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                StudioIcon(tool.icon, tool.label)
                            }
                        }
                        Text(tool.label, style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Pens", style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = dismiss) { Text("Close") }
                }
            }
        }
    }
}

@Composable
internal fun PenButtonOptions(
    actions: Map<PenButtonGesture, PenButtonAction>,
    choose: (PenButtonGesture, PenButtonAction) -> Unit,
    dismiss: () -> Unit
) {
    StudioAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Pen button gestures") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    "Click the S Pen button once for sketch, twice for trace lines, three times to change pens, or hold it for the pen wheel. You can assign a different action to each gesture.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                for (gesture in PenButtonGesture.entries) {
                    PenButtonActionRow(
                        gesture,
                        actions[gesture] ?: defaultPenButtonAction(gesture),
                        choose
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Done") } }
    )
}

@Composable
private fun PenButtonActionRow(
    gesture: PenButtonGesture,
    action: PenButtonAction,
    choose: (PenButtonGesture, PenButtonAction) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(gesture.label, style = MaterialTheme.typography.labelLarge)
            Text(action.label, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            TextButton(onClick = { expanded = true }) { Text("Change") }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                for (option in PenButtonAction.entries) {
                    DropdownMenuItem(
                        text = { Text(option.label) },
                        onClick = {
                            choose(gesture, option)
                            expanded = false
                        }
                    )
                }
            }
        }
    }
}

internal val BrushTool.icon: StudioGlyph
    get() = when (this) {
        BrushTool.Ballpoint, BrushTool.GelPen -> StudioGlyph.Ballpoint
        BrushTool.Tattoo -> StudioGlyph.Tattoo
        BrushTool.Fountain, BrushTool.FineNibFountain, BrushTool.FineNibFountain2,
        BrushTool.ObliqueNibFountain, BrushTool.HorizontalFlatNibFountain,
        BrushTool.VerticalFlatNibFountain, BrushTool.FineNibFountainClassic -> StudioGlyph.Fountain
        BrushTool.Graphite, BrushTool.MechanicalPencil, BrushTool.Pencil4B,
        BrushTool.Pencil8B, BrushTool.PencilH -> StudioGlyph.Graphite
        BrushTool.SoftPencil, BrushTool.ColoredPencil, BrushTool.ColoredPencil2 -> StudioGlyph.SoftPencil
        BrushTool.Marker -> StudioGlyph.Marker
        BrushTool.Highlighter -> StudioGlyph.Highlighter
        BrushTool.FineAirbrush, BrushTool.Spray3, BrushTool.Spray, BrushTool.Soft -> StudioGlyph.FineAirbrush
        BrushTool.SoftAirbrush, BrushTool.Solid -> StudioGlyph.SoftAirbrush
        BrushTool.Shadow, BrushTool.Clouds, BrushTool.Cloud1, BrushTool.Fade -> StudioGlyph.Shadow
        BrushTool.Crayon, BrushTool.SoftCrayon -> StudioGlyph.SoftPencil
        BrushTool.FadeMarks -> StudioGlyph.FadeMarks
        BrushTool.Eraser -> StudioGlyph.Eraser
        BrushTool.Smudge -> StudioGlyph.Smudge
        BrushTool.Smear -> StudioGlyph.Smear
    }

@Composable
internal fun BrushPicker(selected: BrushTool, select: (BrushTool) -> Unit, dismiss: () -> Unit) {
    var categoryName by rememberSaveable { mutableStateOf<String?>(null) }
    val category = categoryName?.let { name -> BrushCategory.entries.firstOrNull { it.name == name } }
    BackHandler(enabled = category != null) { categoryName = null }
    StudioDialog(onDismissRequest = dismiss) {
        val colors = MaterialTheme.colorScheme
        Surface(shape = RoundedCornerShape(20.dp), color = colors.surfaceContainer) {
            Column(Modifier.fillMaxWidth().heightIn(max = 576.dp).padding(10.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (category != null) {
                        StudioIconButton(StudioGlyph.Back, "Back to brush categories", { categoryName = null })
                    }
                    Text(category?.label ?: "Brushes and tools", Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge)
                    StudioIconButton(StudioGlyph.Close, "Close brushes", dismiss)
                }
                if (category == null) {
                    Text("Choose a category", Modifier.padding(start = 7.dp, bottom = 3.dp),
                        style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp),
                        contentPadding = PaddingValues(bottom = 4.dp)) {
                        items(BrushCategory.entries, key = { it.name }) { item ->
                            BrushCategoryRow(item, selected) { categoryName = item.name }
                        }
                    }
                } else {
                    val tools = remember(category) { BrushTool.entries.filter { it.category == category } }
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(5.dp),
                        contentPadding = PaddingValues(bottom = 4.dp)) {
                        items(tools, key = { it.name }) { tool ->
                            BrushToolRow(tool, tool == selected) { select(tool) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrushCategoryRow(category: BrushCategory, selected: BrushTool, open: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val tools = remember(category) { BrushTool.entries.filter { it.category == category } }
    val current = tools.firstOrNull { it == selected }
    val preview = current ?: tools.first()
    val sample = remember(preview) { brushSample(preview).asImageBitmap() }
    val highlight = current != null
    Surface(
        onClick = open,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Open ${category.label}" },
        shape = RoundedCornerShape(11.dp),
        color = if (highlight) colors.primary.copy(alpha = 0.12f) else colors.surface,
        border = BorderStroke(1.dp, if (highlight) colors.primary else colors.outlineVariant)
    ) {
        Row(
            Modifier.heightIn(min = 62.dp).padding(horizontal = 9.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            StudioIcon(preview.icon)
            Column(Modifier.weight(1f)) {
                Text(category.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                Text(
                    current?.let { "Selected · ${it.label}" }
                        ?: if (category == BrushCategory.Tools) "${tools.size} tools" else "${tools.size} brushes",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant
                )
            }
            Image(sample, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 62.dp, height = 31.dp).clip(RoundedCornerShape(5.dp)))
            Text("›", style = MaterialTheme.typography.titleLarge, color = colors.onSurfaceVariant)
        }
    }
}

@Composable
private fun BrushToolRow(tool: BrushTool, active: Boolean, select: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val image = remember(tool) { brushSample(tool).asImageBitmap() }
    Surface(
        onClick = select,
        modifier = Modifier.fillMaxWidth().semantics { this.selected = active },
        shape = RoundedCornerShape(11.dp),
        color = if (active) colors.primary.copy(alpha = 0.12f) else colors.surface,
        border = BorderStroke(1.dp, if (active) colors.primary else colors.outlineVariant)
    ) {
        Row(
            Modifier.heightIn(min = 60.dp).padding(horizontal = 9.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically
        ) {
            StudioIcon(tool.icon)
            Column(Modifier.weight(1f)) {
                Text(tool.label, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelLarge)
                Text(tool.description, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            Image(image, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.size(width = 78.dp, height = 31.dp).clip(RoundedCornerShape(5.dp)))
        }
    }
}

private fun brushSample(tool: BrushTool): Bitmap {
    val bitmap = Bitmap.createBitmap(260, 100, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(PAPER)
    val ink = 0xff394967.toInt()
    val path = List(43) { index ->
        val fraction = index / 42f
        Dot(0.13f + 0.74f * fraction, 0.19f + 0.047f * sin(fraction * 6.28f),
            0.23f + 0.75f * sin(fraction * 3.14f))
    }
    val strokes = when (tool) {
        BrushTool.Eraser, BrushTool.FadeMarks -> listOf(
            Stroke(ink, 0.087f, path),
            Stroke(ink, 0.052f, listOf(Dot(0.43f, 0.09f), Dot(0.57f, 0.29f)), tool = tool, opacity = if (tool == BrushTool.FadeMarks) 0.5f else 1f)
        )
        BrushTool.Smudge, BrushTool.Smear -> listOf(
            Stroke(0xff8673ac.toInt(), 0.14f, listOf(Dot(0.43f, 0.18f))),
            Stroke(0xff419a94.toInt(), 0.11f, listOf(Dot(0.39f, 0.23f))),
            Stroke(ink, 0.076f, listOf(Dot(0.42f, 0.19f), Dot(0.78f, 0.21f)), tool = tool)
        )
        else -> {
            val color = if (tool == BrushTool.Highlighter) 0xffdc8521.toInt() else ink
            listOf(Stroke(color, 0.045f, path, tool = tool))
        }
    }
    paintInk(canvas, strokes, bitmap.width.toFloat())
    return bitmap
}

internal fun rgbHex(color: Int): String = String.format(Locale.ROOT, "#%06X", color and 0x00ffffff)

@Composable
internal fun RgbColorPicker(ink: Int, recentColors: List<Int>, choose: (Int) -> Unit, dismiss: () -> Unit) {
    var red by rememberSaveable { mutableStateOf(((ink ushr 16) and 255).toString()) }
    var green by rememberSaveable { mutableStateOf(((ink ushr 8) and 255).toString()) }
    var blue by rememberSaveable { mutableStateOf((ink and 255).toString()) }
    val channels = listOf(red, green, blue).map { it.toIntOrNull()?.takeIf { channel -> channel in 0..255 } }
    val rgb = if (channels.all { it != null }) {
        android.graphics.Color.rgb(requireNotNull(channels[0]), requireNotNull(channels[1]), requireNotNull(channels[2]))
    } else null
    StudioAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("RGB color") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Surface(Modifier.size(42.dp), shape = RoundedCornerShape(8.dp), color = Color(rgb ?: ink),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)) {}
                    Text(
                        rgb?.let(::rgbHex) ?: "Use 0 to 255 for each channel.",
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                RgbChannel("Red", red) { red = it }
                RgbChannel("Green", green) { green = it }
                RgbChannel("Blue", blue) { blue = it }
                Text("Recent colors", style = MaterialTheme.typography.labelLarge)
                if (recentColors.isEmpty()) {
                    Text("Colors you use will appear here.", style = MaterialTheme.typography.bodySmall)
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (recent in recentColors) {
                            val isSelected = recent == rgb
                            Surface(
                                onClick = {
                                    red = ((recent ushr 16) and 255).toString()
                                    green = ((recent ushr 8) and 255).toString()
                                    blue = (recent and 255).toString()
                                },
                                modifier = Modifier.size(44.dp).semantics {
                                    contentDescription = "Recent color ${rgbHex(recent)}"
                                    selected = isSelected
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = Color(recent),
                                border = BorderStroke(if (isSelected) 3.dp else 1.dp,
                                    if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline)
                            ) {}
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = { rgb?.let(choose) }, enabled = rgb != null) { Text("Use color") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } }
    )
}

@Composable
private fun RgbChannel(name: String, value: String, change: (String) -> Unit) {
    val channel = value.toIntOrNull()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
        Slider(
            value = (channel ?: 0).coerceIn(0, 255).toFloat(),
            onValueChange = { change(it.roundToInt().toString()) },
            modifier = Modifier.weight(1f).semantics { contentDescription = "$name channel" },
            valueRange = 0f..255f
        )
        OutlinedTextField(
            value = value,
            onValueChange = { input -> if (input.length <= 3 && input.all { it in '0'..'9' }) change(input) },
            label = { Text(name) },
            modifier = Modifier.width(82.dp).semantics { contentDescription = "$name value" },
            isError = channel == null || channel !in 0..255,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
        )
    }
}

@Composable
internal fun RecordingPreview(
    file: File, saving: Boolean, saveError: String?, save: () -> Unit, discard: () -> Unit
) {
    var view by remember(file) { mutableStateOf<VideoView?>(null) }
    var ready by remember(file) { mutableStateOf(false) }
    var playing by remember(file) { mutableStateOf(false) }
    var finished by remember(file) { mutableStateOf(false) }
    var playbackError by remember(file) { mutableStateOf(false) }

    StudioAlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text("Time-lapse preview") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(9.dp)).background(Color(PAPER)),
                    contentAlignment = Alignment.Center) {
                    AndroidView(
                        factory = { context ->
                            VideoView(context).apply {
                                setOnPreparedListener {
                                    ready = true
                                    playing = true
                                    start()
                                }
                                setOnCompletionListener {
                                    playing = false
                                    finished = true
                                }
                                setOnErrorListener { _, _, _ ->
                                    playbackError = true
                                    playing = false
                                    true
                                }
                                setVideoPath(file.absolutePath)
                                view = this
                            }
                        },
                        modifier = Modifier.fillMaxSize().semantics { contentDescription = "Time-lapse playback" },
                        onRelease = { it.stopPlayback() }
                    )
                    if (!ready && !playbackError) CircularProgressIndicator(Modifier.size(26.dp))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(onClick = {
                        view?.let { player ->
                            if (playing) {
                                player.pause()
                                playing = false
                            } else {
                                if (finished) player.seekTo(0)
                                player.start()
                                playing = true
                                finished = false
                            }
                        }
                    }, enabled = ready && !playbackError) { Text(if (playing) "Pause" else "Play") }
                    TextButton(onClick = {
                        view?.seekTo(0)
                        view?.start()
                        playing = true
                        finished = false
                    }, enabled = ready && !playbackError) { Text("Replay") }
                }
                if (playbackError) Text("The preview could not play.", color = MaterialTheme.colorScheme.error)
                if (saveError != null) Text(saveError, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { Button(onClick = save, enabled = !saving) { Text(if (saving) "Saving…" else "Save video") } },
        dismissButton = { TextButton(onClick = discard, enabled = !saving) { Text("Discard") } }
    )
}
