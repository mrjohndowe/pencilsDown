package com.pencilsdown.app

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val studioPalette = listOf(
    "Ink" to 0xff23222c.toInt(), "Berry" to 0xffb9486d.toInt(),
    "Ochre" to 0xffad650a.toInt(), "Fern" to 0xff287853.toInt(),
    "Ocean" to 0xff355db2.toInt(), "Chalk" to 0xfffaf6eb.toInt()
)

internal enum class StudioGlyph(val path: String) {
    Undo("M9 6 L4 11 L9 16 M4 11 H14 C18 11 20 13 20 18"),
    Redo("M15 6 L20 11 L15 16 M20 11 H10 C6 11 4 13 4 18"),
    Layers("M12 3 L21 8 L12 13 L3 8 Z M3 12 L12 17 L21 12 M3 16 L12 21 L21 16"),
    More("M12 5 V6 M12 11.5 V12.5 M12 18 V19"),
    Brush("M20 4 C21 5 21 7 20 8 L11 17 L7 13 L16 4 C17 3 19 3 20 4 Z M7 13 C4 13 5 17 3 19 C6 20 9 20 11 17"),
    Eraser("M4 13 L12.5 4.5 L20 12 L12 20 H9 Z M8 9 L16 17 M12 20 H21"),
    Guide("M4 5 H20 V19 H4 Z M4 16 L8 12 L12 16 L16 11 L20 15 M9 8 V9"),
    Record("M12 4 C16.4 4 20 7.6 20 12 C20 16.4 16.4 20 12 20 C7.6 20 4 16.4 4 12 C4 7.6 7.6 4 12 4 Z M12 10 V14"),
    Stop("M6 6 H18 V18 H6 Z"),
    Browse("M12 3 L21 12 L12 21 L3 12 Z M12 8 L15 12 L12 16 L9 12 Z"),
    Community("M4 5 H20 V16 H13 L8 20 V16 H4 Z M8 10 H16 M8 13 H13"),
    Settings("M5 5 V19 M12 5 V19 M19 5 V19 M3 9 H7 M10 15 H14 M17 10 H21"),
    Add("M12 5 V19 M5 12 H19"),
    Minus("M5 12 H19"),
    Close("M6 6 L18 18 M18 6 L6 18"),
    Eye("M3 12 C7 5 17 5 21 12 C17 19 7 19 3 12 Z M12 9 A3 3 0 1 1 11.99 9 Z"),
    EyeOff("M3 12 C5 9 7 8 9 7.5 M13 7 C16 7 19 9 21 12 C20 14 18 15 17 15.5 M14 17 C10 18 6 16 3 12 M4 4 L20 20"),
    Lock("M6 10 H18 V20 H6 Z M9 10 V7 C9 3 15 3 15 7 V10 M12 14 V16"),
    Unlock("M6 10 H18 V20 H6 Z M9 10 V7 C9 3 14 3 15 6 M12 14 V16"),
    Check("M5 12 L10 17 L19 7")
}

@Composable
internal fun StudioIcon(glyph: StudioGlyph, label: String? = null) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.path).toPath() }
    val color = LocalContentColor.current
    val description = if (label == null) Modifier else Modifier.semantics { contentDescription = label }
    Canvas(Modifier.size(22.dp).then(description)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(path, color,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun StudioIconButton(
    glyph: StudioGlyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, active: Boolean = false
) {
    val colors = MaterialTheme.colorScheme
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(
        containerColor = if (active) colors.primaryContainer else Color.Transparent,
        contentColor = if (active) colors.onPrimaryContainer else colors.onSurface
    )) {
        StudioIcon(glyph, label)
    }
}

@Composable
internal fun StudioPopup(
    modifier: Modifier = Modifier,
    anchor: @Composable (open: () -> Unit) -> Unit,
    content: @Composable (close: () -> Unit) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        anchor { expanded = true }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            content { expanded = false }
        }
    }
}

@Composable
internal fun StudioMenuItem(
    title: String, close: () -> Unit, enabled: Boolean = true, checked: Boolean = false, action: () -> Unit
) {
    DropdownMenuItem(
        text = { Text(title) },
        onClick = { close(); action() },
        enabled = enabled,
        trailingIcon = if (checked) { { StudioIcon(StudioGlyph.Check, "Selected") } } else null
    )
}

@Composable
internal fun StudioHeader(
    canUndo: Boolean, canRedo: Boolean, layersOpen: Boolean,
    undo: () -> Unit, redo: () -> Unit, toggleLayers: () -> Unit,
    options: @Composable (close: () -> Unit) -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                Text("pencilsDown", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            StudioIconButton(StudioGlyph.Undo, "Undo", undo, enabled = canUndo)
            StudioIconButton(StudioGlyph.Redo, "Redo", redo, enabled = canRedo)
            StudioIconButton(StudioGlyph.Layers, if (layersOpen) "Hide layers" else "Show layers",
                toggleLayers, active = layersOpen)
            StudioPopup(anchor = { open -> StudioIconButton(StudioGlyph.More, "Drawing options", open) },
                content = options)
        }
    }
}

@Composable
internal fun StudioToolButton(glyph: StudioGlyph, label: String, action: () -> Unit,
    modifier: Modifier = Modifier, active: Boolean = false, enabled: Boolean = true, accessibleLabel: String = label) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.heightIn(min = 54.dp).semantics {
            role = Role.Button
            selected = active
            if (accessibleLabel != label) contentDescription = accessibleLabel
        },
        onClick = action,
        enabled = enabled,
        color = if (active) colors.primaryContainer else Color.Transparent,
        contentColor = when {
            !enabled -> colors.onSurface.copy(alpha = 0.38f)
            active -> colors.onPrimaryContainer
            else -> colors.onSurface
        },
        shape = RoundedCornerShape(14.dp)
    ) {
        Column(Modifier.padding(horizontal = 3.dp, vertical = 7.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)) {
            StudioIcon(glyph)
            Text(label, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun StudioBackdrop(modifier: Modifier = Modifier) {
    val dot = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
    Canvas(modifier.background(Color(0xff101119))) {
        val interval = 18.dp.toPx()
        var y = interval / 2
        while (y < size.height) {
            var x = interval / 2
            while (x < size.width) {
                drawCircle(dot, radius = 0.65.dp.toPx(), center = Offset(x, y))
                x += interval
            }
            y += interval
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RailSlider(state: SliderState, height: Dp, label: String) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Slider(
            state = state,
            modifier = Modifier.size(width = 48.dp, height = height)
                .layout { measurable, constraints ->
                    val slider = measurable.measure(Constraints.fixed(constraints.maxHeight, constraints.maxWidth))
                    layout(slider.height, slider.width) {
                        slider.placeWithLayer((slider.height - slider.width) / 2, (slider.width - slider.height) / 2) {
                            rotationZ = -90f
                        }
                    }
                }
                .semantics { contentDescription = label }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrushControls(
    size: SliderState, opacity: SliderState, ink: Int, availableHeight: Dp, setInk: (Int) -> Unit,
    hide: () -> Unit, modifier: Modifier = Modifier
) {
    val sliderHeight = ((availableHeight - 149.dp) / 2).coerceIn(48.dp, 128.dp)
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.width(64.dp).heightIn(max = availableHeight),
        shape = RoundedCornerShape(18.dp), color = colors.surfaceContainer,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.62f))
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            StudioIconButton(StudioGlyph.Settings, "Hide brush controls", hide)
            Text("Size", style = MaterialTheme.typography.labelSmall)
            RailSlider(size, sliderHeight, "Brush size")
            Text("Opacity", style = MaterialTheme.typography.labelSmall)
            RailSlider(opacity, sliderHeight, "Ink opacity")
            Text("${(opacity.value * 100).roundToInt()}%", style = MaterialTheme.typography.labelSmall)
            StudioPopup(anchor = { open ->
                IconButton(onClick = open, modifier = Modifier.semantics {
                    contentDescription = "Ink color"
                    stateDescription = studioPalette.firstOrNull { it.second == ink }?.first.orEmpty()
                }) {
                    Surface(Modifier.size(29.dp), shape = CircleShape, color = Color(ink),
                        border = BorderStroke(2.dp, colors.primary)) {}
                }
            }) { close ->
                for ((name, value) in studioPalette) {
                    DropdownMenuItem(
                        text = { Text(name) },
                        leadingIcon = { Surface(Modifier.size(19.dp), shape = CircleShape, color = Color(value)) {} },
                        trailingIcon = if (ink == value) { { StudioIcon(StudioGlyph.Check, "Selected") } } else null,
                        onClick = { setInk(value); close() }
                    )
                }
            }
        }
    }
}

@Composable
internal fun LayerPanel(
    draft: Draft, selectedId: String, busy: Boolean, recording: Boolean,
    close: () -> Unit, select: (String) -> Unit, add: () -> Unit,
    toggleVisibility: (InkLayer) -> Unit, toggleLock: (InkLayer) -> Unit,
    move: (InkLayer, Int) -> Unit, rename: (InkLayer) -> Unit, delete: (InkLayer) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = MaterialTheme.colorScheme
    val inkByLayer = remember(draft.strokes) { draft.strokes.groupBy { it.layerId } }
    val order = remember(draft.layers) { draft.layers.asReversed() }
    val editable = !busy && !recording
    Surface(
        modifier = modifier.width(176.dp),
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainer,
        shadowElevation = 9.dp,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(Modifier.padding(bottom = 8.dp)) {
            Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("Layers", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                StudioIconButton(StudioGlyph.Add, "Add layer", add, enabled = !busy)
                StudioIconButton(StudioGlyph.Close, "Hide layers panel", close)
            }
            LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 7.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                itemsIndexed(order, key = { _, layer -> layer.id }) { index, layer ->
                    LayerTile(
                        layer = layer,
                        ink = inkByLayer[layer.id].orEmpty(),
                        active = layer.id == selectedId,
                        select = { select(layer.id) },
                        editable = editable,
                        toggleVisibility = { toggleVisibility(layer) },
                        toggleLock = { toggleLock(layer) },
                        options = { dismiss ->
                            StudioMenuItem("Move up", dismiss, editable && index > 0) { move(layer, 1) }
                            StudioMenuItem("Move down", dismiss, editable && index < order.lastIndex) { move(layer, -1) }
                            StudioMenuItem("Rename", dismiss, !busy) { rename(layer) }
                            StudioMenuItem("Delete", dismiss, editable && !layer.locked && order.size > 1) { delete(layer) }
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun LayerTile(
    layer: InkLayer, ink: List<Stroke>, active: Boolean, select: () -> Unit, editable: Boolean,
    toggleVisibility: () -> Unit, toggleLock: () -> Unit, options: @Composable (dismiss: () -> Unit) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(13.dp),
        color = if (active) colors.primary.copy(alpha = 0.10f) else colors.surface,
        border = BorderStroke(1.dp, if (active) colors.primary else colors.outlineVariant)
    ) {
        Column {
            Row(Modifier.fillMaxWidth().heightIn(min = 49.dp)
                .semantics { selected = active }
                .clickable(role = Role.RadioButton, onClickLabel = "Select ${layer.name}", onClick = select)
                .padding(start = 8.dp, end = 5.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Canvas(Modifier.size(34.dp).clip(RoundedCornerShape(7.dp))
                    .background(Color(PAPER).copy(alpha = if (layer.visible) 1f else 0.35f))) {
                    paintInk(drawContext.canvas.nativeCanvas, ink, size.width)
                }
                Text(layer.name, style = MaterialTheme.typography.labelLarge, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                StudioIconButton(if (layer.visible) StudioGlyph.Eye else StudioGlyph.EyeOff,
                    if (layer.visible) "Hide ${layer.name}" else "Show ${layer.name}",
                    toggleVisibility, enabled = editable, active = !layer.visible)
                StudioIconButton(if (layer.locked) StudioGlyph.Lock else StudioGlyph.Unlock,
                    if (layer.locked) "Unlock ${layer.name}" else "Lock ${layer.name}",
                    toggleLock, enabled = editable, active = layer.locked)
                StudioPopup(anchor = { open -> StudioIconButton(StudioGlyph.More, "${layer.name} options", open) },
                    content = options)
            }
        }
    }
}

@Composable
internal fun DrawingPad(
    modifier: Modifier,
    draft: Draft, active: Stroke?, step: Int, photo: Bitmap?, ink: Int, brush: Float, enabled: Boolean,
    layer: InkLayer, tool: BrushTool, penOnly: Boolean, opacity: Float, busy: Boolean,
    onActive: (Stroke?) -> Unit, onStroke: (Stroke) -> Unit
) {
    val update by rememberUpdatedState(onActive)
    val complete by rememberUpdatedState(onStroke)
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by rememberSaveable { mutableFloatStateOf(0f) }
    var panY by rememberSaveable { mutableFloatStateOf(0f) }
    var edge by remember { mutableIntStateOf(0) }

    fun transform(target: Float, pivot: Offset, delta: Offset = Offset.Zero) {
        if (edge <= 0) return
        val next = target.coerceIn(1f, 6f)
        val ratio = next / zoom
        val limit = 1f - next
        panX = ((panX - pivot.x / edge) * ratio + (pivot.x + delta.x) / edge).coerceIn(limit, 0f)
        panY = ((panY - pivot.y / edge) * ratio + (pivot.y + delta.y) / edge).coerceIn(limit, 0f)
        zoom = next
    }

    Column(modifier) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            val side = minOf(maxWidth, maxHeight)
            val shape = RoundedCornerShape(12.dp)
            if (side > 0.dp) {
                Canvas(Modifier.size(side).shadow(6.dp, shape).clip(shape).background(Color(PAPER))
                    .semantics { contentDescription = "Drawing canvas" }
                    .onSizeChanged { edge = it.width }
                    .pointerInput(ink, brush, enabled, layer.id, tool, penOnly, opacity) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            down.consume()
                            fun isStylus(change: PointerInputChange) =
                                change.type == PointerType.Stylus || change.type == PointerType.Eraser
                            fun dot(change: PointerInputChange): Dot {
                                val position = change.position
                                val pressure = if (isStylus(change)) change.pressure.coerceIn(0f, 1f) else 1f
                                return Dot(
                                    ((position.x / size.width - panX) / zoom).coerceIn(0f, 1f),
                                    ((position.y / size.height - panY) / zoom).coerceIn(0f, 1f),
                                    pressure
                                )
                            }
                            var driver = down.id.takeIf { enabled && (!penOnly || isStylus(down)) }
                            val points = mutableListOf<Dot>()
                            if (driver != null) {
                                points.add(dot(down))
                                update(Stroke(ink, brush, points.toList(), layer.id, tool, opacity))
                            }
                            var pinch = false
                            try {
                                do {
                                    val event = awaitPointerEvent()
                                    if (penOnly && driver == null && enabled) {
                                        val pen = event.changes.firstOrNull { it.pressed && isStylus(it) }
                                        if (pen != null) {
                                            driver = pen.id
                                            points.add(dot(pen))
                                        }
                                    }
                                    if (event.changes.count { it.pressed } > 1 && (!penOnly || driver == null)) {
                                        if (!pinch) update(null)
                                        pinch = true
                                        driver = null
                                        points.clear()
                                        val center = event.calculateCentroid(useCurrent = false)
                                        if (center != Offset.Unspecified) transform(zoom * event.calculateZoom(), center, event.calculatePan())
                                    }
                                    val change = event.changes.firstOrNull { it.id == driver }
                                    if (change != null) {
                                        if (change.isConsumed) break
                                        if (change.pressed) {
                                            val next = dot(change)
                                            if (next != points.last()) points.add(next)
                                            update(Stroke(ink, brush, points.toList(), layer.id, tool, opacity))
                                        } else {
                                            val finalDot = dot(change).copy(pressure = points.last().pressure)
                                            if (finalDot != points.last()) points.add(finalDot)
                                            complete(Stroke(ink, brush, points.toList(), layer.id, tool, opacity))
                                            update(null)
                                            points.clear()
                                            driver = null
                                        }
                                    }
                                    event.changes.forEach { it.consume() }
                                } while (event.changes.any { it.pressed })
                            } finally {
                                update(null)
                            }
                        }
                    }) {
                    val canvas = drawContext.canvas.nativeCanvas
                    canvas.save()
                    canvas.translate(panX * size.width, panY * size.height)
                    canvas.scale(zoom, zoom)
                    paintGuide(canvas, size.width, draft.guide, step, photo, photoAlpha = if (draft.sketch) 150 else 255)
                    paintInk(canvas, draft.visibleInk(active), size.width)
                    canvas.restore()
                }

            }
        }
        val layerStatus = when {
            busy -> "Working…"
            !layer.visible -> "Hidden layer"
            layer.locked -> "Locked layer"
            else -> tool.label
        }
        Row(Modifier.fillMaxWidth().padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(layer.name, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
                Text(layerStatus, style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            StudioIconButton(StudioGlyph.Minus, "Zoom out", enabled = zoom > 1f,
                onClick = { transform(zoom / 1.5f, Offset(edge / 2f, edge / 2f)) })
            TextButton(onClick = { zoom = 1f; panX = 0f; panY = 0f },
                modifier = Modifier.semantics { contentDescription = "Reset zoom" },
                contentPadding = PaddingValues(horizontal = 5.dp)) {
                Text("${(zoom * 100).roundToInt()}%", maxLines = 1)
            }
            StudioIconButton(StudioGlyph.Add, "Zoom in", enabled = zoom < 6f,
                onClick = { transform(zoom * 1.5f, Offset(edge / 2f, edge / 2f)) })
        }
    }
}
