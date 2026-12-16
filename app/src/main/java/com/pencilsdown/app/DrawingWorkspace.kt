package com.pencilsdown.app

import android.graphics.Bitmap
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke as OutlineStroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.sin

internal val StudioMat = Color(0xff32343e)
private val StudioChrome = Color(0xff1f2028)
private const val EDITOR_INK_CACHE_PIXELS = 12 * 1024 * 1024

private fun PointerInputChange.isPen(): Boolean = type == PointerType.Stylus || type == PointerType.Eraser

internal val studioPalette = listOf(
    "Ink" to 0xff23222c.toInt(), "Berry" to 0xffb9486d.toInt(),
    "Ochre" to 0xffad650a.toInt(), "Fern" to 0xff287853.toInt(),
    "Ocean" to 0xff355db2.toInt(), "Chalk" to 0xfffaf6eb.toInt()
)

internal enum class StudioGlyph(val path: String) {
    Ballpoint("M5 19 L7 13 L17 3 L21 7 L11 17 Z M7 13 L11 17 M14 5 L18 9 M14 8 L20 14"),
    Tattoo("M8 4 H15 L17 8 L14 11 H9 L7 8 Z M9 5 V9 M13 5 V9 M12 11 V16 M10 16 H14 M11 16 L12 21 L13 16"),
    Fountain("M12 3 L20 10 L17 19 L12 21 L7 19 L4 10 Z M12 4 V14 M10 15 A2 2 0 1 0 14 15 A2 2 0 1 0 10 15"),
    Graphite("M4 20 L6 13 L16 3 L21 8 L11 18 Z M6 13 L11 18 M13 6 L18 11 M9 14 L17 6"),
    SoftPencil("M4 20 L6 13 L15 4 Q17 2 19 4 L20 5 Q22 7 20 9 L11 18 Z M6 13 L11 18 M13 6 L18 11 M4 20 L8 19"),
    Marker("M6 18 L5 14 L14 5 Q16 3 18 5 L20 7 Q22 9 20 11 L11 20 Z M8 11 L14 17 M5 14 L3 18 L6 21 L10 20"),
    Highlighter("M7 5 H17 L18 8 V15 L16 18 H8 L6 15 V8 Z M6 14 H18 M9 18 V21 H15 V18 M10 8 H14"),
    FineAirbrush("M3 11 H8 L10 8 H17 L19 10 L14 13 H10 L8 16 H5 L7 13 H3 Z M13 8 V5 H16 V8 M20 9 H22 M20 12 H22"),
    SoftAirbrush("M3 13 H8 L10 9 H16 L18 11 L14 14 H10 L8 18 H5 L7 14 H3 Z M12 9 V5 H16 V9 M19 6 L21 4 M20 11 H23 M19 16 L21 18"),
    Shadow("M5 13 C5 8 19 8 19 13 C19 18 5 18 5 13 Z M8 13 C8 11 16 11 16 13 C16 15 8 15 8 13 Z M3 13 C3 6 21 6 21 13 C21 20 3 20 3 13 Z"),
    Smudge("M5 15 L10 7 Q11 5 13 6 Q15 7 14 9 L11 13 L17 12 Q20 12 20 15 V16 Q19 20 15 20 H10 Q7 20 5 18 Z M3 7 H7 M2 11 H6 M2 16 H4"),
    Smear("M4 8 C8 5 13 11 20 7 M4 12 C9 9 13 15 21 11 M4 16 C8 14 11 18 17 16 M4 19 C7 18 9 20 13 19"),
    Drafts("M5 4 H14 L19 9 V20 H5 Z M14 4 V9 H19 M8 13 H16 M8 16 H14"),
    Focus("M9 4 H4 V9 M15 4 H20 V9 M4 15 V20 H9 M20 15 V20 H15"),
    ExitFocus("M4 9 H9 V4 M15 4 V9 H20 M9 20 V15 H4 M20 15 H15 V20"),
    Pen("M5 19 L7 13 L16 4 L20 8 L11 17 Z M13 7 L17 11 M7 13 L11 17"),
    Undo("M9 6 L4 11 L9 16 M4 11 H14 C18 11 20 13 20 18"),
    Redo("M15 6 L20 11 L15 16 M20 11 H10 C6 11 4 13 4 18"),
    Layers("M12 3 L21 8 L12 13 L3 8 Z M3 12 L12 17 L21 12 M3 16 L12 21 L21 16"),
    More("M12 5 V6 M12 11.5 V12.5 M12 18 V19"),
    Brush("M20 4 C21 5 21 7 20 8 L11 17 L7 13 L16 4 C17 3 19 3 20 4 Z M7 13 C4 13 5 17 3 19 C6 20 9 20 11 17"),
    FadeMarks("M12 3 C9 8 5 12 5 16 A7 7 0 0 0 19 16 C19 12 15 8 12 3 Z M8 16 H16"),
    Eraser("M4 13 L12.5 4.5 L20 12 L12 20 H9 Z M8 9 L16 17 M12 20 H21"),
    Guide("M4 5 H20 V19 H4 Z M4 16 L8 12 L12 16 L16 11 L20 15 M9 8 V9"),
    Record("M12 4 C16.4 4 20 7.6 20 12 C20 16.4 16.4 20 12 20 C7.6 20 4 16.4 4 12 C4 7.6 7.6 4 12 4 Z M12 10 V14"),
    Stop("M6 6 H18 V18 H6 Z"),
    Browse("M12 3 L21 12 L12 21 L3 12 Z M12 8 L15 12 L12 16 L9 12 Z"),
    Community("M4 5 H20 V16 H13 L8 20 V16 H4 Z M8 10 H16 M8 13 H13"),
    Settings("M5 5 V19 M12 5 V19 M19 5 V19 M3 9 H7 M10 15 H14 M17 10 H21"),
    Add("M12 5 V19 M5 12 H19"),
    Close("M6 6 L18 18 M18 6 L6 18"),
    Back("M15 5 L8 12 L15 19"),
    Eye("M3 12 C7 5 17 5 21 12 C17 19 7 19 3 12 Z M12 9 A3 3 0 1 1 11.99 9 Z"),
    EyeOff("M3 12 C5 9 7 8 9 7.5 M13 7 C16 7 19 9 21 12 C20 14 18 15 17 15.5 M14 17 C10 18 6 16 3 12 M4 4 L20 20"),
    Lock("M6 10 H18 V20 H6 Z M9 10 V7 C9 3 15 3 15 7 V10 M12 14 V16"),
    Unlock("M6 10 H18 V20 H6 Z M9 10 V7 C9 3 14 3 15 6 M12 14 V16"),
    Check("M5 12 L10 17 L19 7")
}

@Composable
internal fun StudioIcon(glyph: StudioGlyph, label: String? = null, iconSize: Dp = 22.dp) {
    val path = remember(glyph) { PathParser().parsePathString(glyph.path).toPath() }
    val color = LocalContentColor.current
    val description = if (label == null) Modifier else Modifier.semantics { contentDescription = label }
    Canvas(Modifier.size(iconSize).then(description)) {
        scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) {
            drawPath(path, color,
                style = androidx.compose.ui.graphics.drawscope.Stroke(1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
internal fun StudioIconButton(
    glyph: StudioGlyph, label: String, onClick: () -> Unit, modifier: Modifier = Modifier,
    enabled: Boolean = true, active: Boolean = false, iconSize: Dp = 22.dp
) {
    val colors = MaterialTheme.colorScheme
    val tint = LocalContentColor.current
    IconButton(onClick = onClick, modifier = modifier, enabled = enabled, colors = IconButtonDefaults.iconButtonColors(
        containerColor = if (active) colors.primary.copy(alpha = 0.16f) else Color.Transparent,
        contentColor = if (active) colors.primary else tint,
        disabledContentColor = tint.copy(alpha = 0.38f)
    )) {
        StudioIcon(glyph, label, iconSize)
    }
}

@Composable
internal fun StudioPopup(
    modifier: Modifier = Modifier,
    anchor: @Composable (open: () -> Unit) -> Unit,
    content: @Composable (close: () -> Unit) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val close = { expanded = false }
    Box(modifier) {
        anchor { expanded = true }
        if (LocalPenOnly.current) {
            if (expanded) {
                StudioDialog(onDismissRequest = close) {
                    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.widthIn(min = 176.dp, max = 328.dp).heightIn(max = 440.dp).padding(vertical = 4.dp)) {
                            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                                content(close)
                            }
                            TextButton(onClick = close, modifier = Modifier.align(Alignment.End).padding(end = 8.dp)) {
                                Text("Close")
                            }
                        }
                    }
                }
            }
        } else {
            DropdownMenu(expanded = expanded, onDismissRequest = close) {
                content(close)
            }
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
internal fun StudioCommandStrip(buttonCount: Int, content: @Composable RowScope.() -> Unit) {
    Surface(color = StudioChrome) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val width = maxOf(maxWidth, (buttonCount * 48).dp)
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()).width(width).heightIn(min = 50.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
                content = content
            )
        }
    }
}

@Composable
internal fun StudioHeader(
    canUndo: Boolean, canRedo: Boolean, canOpenDrafts: Boolean, layersOpen: Boolean, focused: Boolean,
    openDrafts: () -> Unit, undo: () -> Unit, redo: () -> Unit,
    toggleLayers: () -> Unit, toggleFocus: () -> Unit,
    options: @Composable (close: () -> Unit) -> Unit
) {
    StudioCommandStrip(buttonCount = 6) {
        StudioIconButton(StudioGlyph.Drafts, "Drafts", openDrafts, enabled = canOpenDrafts)
        StudioIconButton(StudioGlyph.Undo, "Undo", undo, enabled = canUndo)
        StudioIconButton(StudioGlyph.Redo, "Redo", redo, enabled = canRedo)
        StudioIconButton(StudioGlyph.Layers, if (layersOpen) "Hide layers" else "Show layers",
            toggleLayers, active = layersOpen)
        StudioIconButton(if (focused) StudioGlyph.ExitFocus else StudioGlyph.Focus,
            if (focused) "Show tool panels" else "Focus canvas", toggleFocus, active = focused)
        StudioPopup(anchor = { open -> StudioIconButton(StudioGlyph.More, "Drawing options", open) }) { close ->
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("pencilsDown", style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium)
            }
            HorizontalDivider()
            options(close)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private fun SliderState.percent(): Int {
    val span = valueRange.endInclusive - valueRange.start
    return if (span <= 0f) 0
    else (((value - valueRange.start) / span) * 100).roundToInt().coerceIn(0, 100)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RailSlider(state: SliderState, height: Dp, label: String) {
    val accent = MaterialTheme.colorScheme.primary
    val steps = state.steps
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
                .semantics { contentDescription = label },
            thumb = {
                Box(Modifier.size(width = 11.dp, height = 25.dp)
                    .background(Color(0xffe4e4ee), RoundedCornerShape(4.dp)))
            },
            track = { position ->
                val range = position.valueRange
                val fraction = ((position.value - range.start) / (range.endInclusive - range.start)).coerceIn(0f, 1f)
                Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                    val radius = CornerRadius(size.height / 2)
                    drawRoundRect(Color(0xff252733), cornerRadius = radius)
                    if (fraction > 0f) {
                        drawRoundRect(accent.copy(alpha = 0.72f),
                            size = Size(size.width * fraction, size.height), cornerRadius = radius)
                    }
                    val tickColor = Color(0xffe4e4ee).copy(alpha = 0.38f)
                    for (tick in 1..steps) {
                        val x = size.width * tick / (steps + 1)
                        drawLine(tickColor, Offset(x, 1.dp.toPx()), Offset(x, size.height - 1.dp.toPx()),
                            strokeWidth = 1.dp.toPx())
                    }
                }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BrushControls(
    size: SliderState, opacity: SliderState, ink: Int, availableHeight: Dp, setInk: (Int) -> Unit,
    openRgb: () -> Unit, hide: () -> Unit, modifier: Modifier = Modifier, fading: Boolean = false
) {
    val sliderHeight = ((availableHeight - 162.dp) / 2).coerceIn(48.dp, 132.dp)
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.width(48.dp).heightIn(max = availableHeight),
        shape = RoundedCornerShape(12.dp), color = Color(0xff434651),
        shadowElevation = 5.dp, border = BorderStroke(1.dp, Color(0xff555967))
    ) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(top = 9.dp, bottom = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(if (fading) "Radius" else "Size", style = MaterialTheme.typography.labelSmall)
            Text("${size.percent()}%", style = MaterialTheme.typography.labelSmall,
                color = colors.primary)
            RailSlider(size, sliderHeight, if (fading) "Fade radius" else "Brush size")
            Text(if (fading) "Strength" else "Opacity", style = MaterialTheme.typography.labelSmall)
            Text("${if (fading) opacity.percent().coerceAtLeast(1) else opacity.percent()}%", style = MaterialTheme.typography.labelSmall,
                color = colors.primary)
            RailSlider(opacity, sliderHeight, if (fading) "Fade strength" else "Ink opacity")
            StudioPopup(anchor = { open ->
                IconButton(onClick = open, modifier = Modifier.semantics {
                    contentDescription = "Ink color"
                    stateDescription = studioPalette.firstOrNull { it.second == ink }?.first ?: rgbHex(ink)
                }) {
                    Surface(Modifier.size(26.dp), shape = CircleShape, color = Color(ink),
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
                HorizontalDivider()
                StudioMenuItem("RGB color…", close, action = openRgb)
            }
            StudioIconButton(StudioGlyph.Close, "Hide brush controls", hide, iconSize = 19.dp)
        }
    }
}

@Composable
internal fun LayerPanel(
    layers: List<InkLayer>, inkByLayer: Map<String, List<Stroke>>, selectedId: String, busy: Boolean, recording: Boolean,
    close: () -> Unit, select: (String) -> Unit, add: () -> Unit,
    toggleVisibility: (InkLayer) -> Unit, toggleLock: (InkLayer) -> Unit,
    move: (InkLayer, Int) -> Unit, rename: (InkLayer) -> Unit, delete: (InkLayer) -> Unit,
    modifier: Modifier = Modifier
) {
    val order = remember(layers) { layers.asReversed() }
    val editable = !busy && !recording
    Surface(
        modifier = modifier.width(100.dp),
        shape = RoundedCornerShape(14.dp),
        color = StudioChrome,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, Color(0xff424550))
    ) {
        Column(Modifier.padding(bottom = 6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically) {
                StudioIconButton(StudioGlyph.Add, "Add layer", add, enabled = !busy)
                StudioIconButton(StudioGlyph.Close, "Hide layers panel", close, iconSize = 18.dp)
            }
            LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 5.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LayerTile(
    layer: InkLayer, ink: List<Stroke>, active: Boolean, select: () -> Unit, editable: Boolean,
    toggleVisibility: () -> Unit, toggleLock: () -> Unit, options: @Composable (dismiss: () -> Unit) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val paper = if (layer.visible) Color(0xffeeeae0) else Color(0xffa9a7b2)
    val inkRenderer = remember { InkRenderer() }
    StudioPopup(anchor = { open ->
        Surface(
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            shape = RoundedCornerShape(9.dp),
            color = paper, contentColor = Color(0xff252630),
            border = BorderStroke(if (active) 2.dp else 1.dp, if (active) colors.primary else Color(0xff6a6c77))
        ) {
            Box {
                Canvas(Modifier.matchParentSize().padding(3.dp)) {
                    inkRenderer.drawCachedLayer(drawContext.canvas.nativeCanvas, layer.id, ink, size.width)
                }
                Box(Modifier.matchParentSize()
                    .combinedClickable(
                        role = Role.RadioButton,
                        onClickLabel = "Select ${layer.name}", onClick = select,
                        onLongClickLabel = "Layer options", onLongClick = open
                    )
                    .semantics {
                        contentDescription = layer.name
                        selected = active
                    })
                StudioIconButton(
                    if (layer.visible) StudioGlyph.Eye else StudioGlyph.EyeOff,
                    if (layer.visible) "Hide ${layer.name}" else "Show ${layer.name}",
                    toggleVisibility, modifier = Modifier.align(Alignment.TopEnd).size(44.dp),
                    enabled = editable, iconSize = 17.dp
                )
                StudioIconButton(
                    if (layer.locked) StudioGlyph.Lock else StudioGlyph.Unlock,
                    if (layer.locked) "Unlock ${layer.name}" else "Lock ${layer.name}",
                    toggleLock, modifier = Modifier.align(Alignment.BottomEnd).size(44.dp),
                    enabled = editable, iconSize = 17.dp
                )
                Text(
                    layer.name, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.align(Alignment.BottomStart).padding(start = 5.dp, bottom = 6.dp, end = 36.dp)
                        .background(paper.copy(alpha = 0.90f), RoundedCornerShape(4.dp))
                        .padding(horizontal = 3.dp, vertical = 1.dp)
                )
            }
        }
    }, content = options)
}

@Composable
internal fun DrawingPad(
    modifier: Modifier,
    draft: Draft, inkByLayer: Map<String, List<Stroke>>, step: Int,
    reference: Bitmap?, referenceAlpha: Int, trace: Bitmap?, ink: Int, brush: Float, enabled: Boolean,
    layer: InkLayer, tool: BrushTool, penOnly: Boolean, showPenHoverCursor: Boolean, opacity: Float, busy: Boolean,
    recording: Boolean, preparingTimeLapse: Boolean, preparingTraceLines: Boolean, focused: Boolean,
    allowZoom: Boolean, allowPan: Boolean, allowRotation: Boolean,
    onGestureActive: (Boolean) -> Unit, onStroke: (Stroke) -> Unit
) {
    val gesture by rememberUpdatedState(onGestureActive)
    val complete by rememberUpdatedState(onStroke)
    val liveStroke = remember { mutableStateOf<Stroke?>(null, referentialEqualityPolicy()) }
    val hoverEnabled = penOnly && enabled && showPenHoverCursor
    val penHover = remember(hoverEnabled) { mutableStateOf(Offset.Unspecified) }
    val visibleLayers = remember(draft.layers, draft.drawingVisible) { draft.layers.filter { it.visible && draft.drawingVisible } }
    val rasterEdgeLimit = remember(visibleLayers, inkByLayer) {
        val inkLayers = visibleLayers.count { it.id in inkByLayer }.coerceAtLeast(1)
        // Each layer can hold its saved raster, a drag preview, and scratch pixels.
        sqrt(EDITOR_INK_CACHE_PIXELS.toFloat() / (inkLayers * 3)).toInt().coerceAtLeast(1)
    }
    val paper = draft.dimensions
    var zoom by rememberSaveable(paper.width, paper.height) { mutableFloatStateOf(1f) }
    val zoomPercent by remember { derivedStateOf { (zoom * 100).roundToInt() } }
    var panX by rememberSaveable(paper.width, paper.height) { mutableFloatStateOf(0f) }
    var panY by rememberSaveable(paper.width, paper.height) { mutableFloatStateOf(0f) }
    var angle by rememberSaveable(paper.width, paper.height) { mutableFloatStateOf(0f) }
    var viewport by remember { mutableStateOf(Size.Zero) }

    fun rotated(point: Offset, degrees: Float): Offset {
        val radians = degrees * Math.PI / 180
        val c = cos(radians).toFloat()
        val s = sin(radians).toFloat()
        return Offset(point.x * c - point.y * s, point.x * s + point.y * c)
    }

    fun transform(target: Float, pivot: Offset, delta: Offset = Offset.Zero, turn: Float = 0f) {
        if (viewport.width <= 0f || viewport.height <= 0f) return
        val next = target.coerceIn(1f, 6f)
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        val oldPan = Offset(panX * viewport.width, panY * viewport.height)
        val anchor = pivot - center - oldPan
        val newPan = pivot + delta - center - rotated(anchor * (next / zoom), turn)
        angle = (angle + turn) % 360f
        val limit = if (angle == 0f) (next - 1f) / 2f else next
        panX = (newPan.x / viewport.width).coerceIn(-limit, limit)
        panY = (newPan.y / viewport.height).coerceIn(-limit, limit)
        zoom = next
    }

    val penTransform = LocalPenTransform.current
    SideEffect {
        penTransform?.transform = if (penOnly) { ratio, pivot, delta, turn ->
            transform(zoom * if (allowZoom) ratio else 1f, pivot,
                if (allowPan) delta else Offset.Zero, if (allowRotation) turn else 0f)
        } else null
    }
    DisposableEffect(penTransform) {
        onDispose {
            penTransform?.bounds = null
            penTransform?.transform = null
            penTransform?.reset()
        }
    }

    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val roomWidth = maxWidth
        val roomHeight = maxHeight
        val width = minOf(roomWidth, roomHeight * paper.aspect)
        val height = width / paper.aspect
        val shape = RoundedCornerShape(3.dp)
        if (width > 0.dp && height > 0.dp) {
            Box(Modifier.size(width, height).shadow(3.dp, shape).clip(shape).background(Color(PAPER))
                .semantics { contentDescription = "Drawing canvas" }
                .onSizeChanged { viewport = Size(it.width.toFloat(), it.height.toFloat()) }
                .onGloballyPositioned { penTransform?.bounds = it.boundsInWindow() }
                .pointerInput(hoverEnabled) {
                    if (!hoverEnabled) return@pointerInput
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            val hovering = if (event.type == PointerEventType.Exit || event.changes.any { it.pressed }) {
                                null
                            } else event.changes.firstOrNull { it.isPen() && !it.previousPressed }
                            penHover.value = hovering?.position ?: Offset.Unspecified
                        }
                    }
                }
                .pointerInput(ink, brush, enabled, layer.id, tool, penOnly, opacity, paper, allowZoom, allowPan, allowRotation) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun dot(change: PointerInputChange): Dot {
                            val position = change.position
                            val pressure = if (change.isPen()) change.pressure.coerceIn(0f, 1f) else 1f
                            val center = Offset(size.width / 2f, size.height / 2f)
                            val pan = Offset(panX * size.width, panY * size.height)
                            val local = rotated(position - center - pan, -angle) / zoom
                            val edge = maxOf(size.width, size.height).toFloat()
                            return Dot(
                                0.5f + local.x.coerceIn(-center.x, center.x) / edge,
                                0.5f + local.y.coerceIn(-center.y, center.y) / edge,
                                pressure
                            )
                        }
                        var driver = down.id.takeIf { enabled && (!penOnly || down.isPen()) }
                        var points = ArrayList<Dot>()
                        fun showStroke() {
                            liveStroke.value = Stroke(ink, brush, StrokePointPrefix(points), layer.id, tool, opacity)
                        }
                        if (driver != null) {
                            points.add(dot(down))
                            showStroke()
                        }
                        try {
                            gesture(!penOnly || driver != null)
                            do {
                                val event = awaitPointerEvent()
                                if (penOnly && driver == null && enabled) {
                                    val pen = event.changes.firstOrNull { it.pressed && it.isPen() }
                                    if (pen != null) {
                                        driver = pen.id
                                        points.add(dot(pen))
                                        showStroke()
                                    }
                                }
                                val transforming = !penOnly && event.changes.count { it.pressed && it.type == PointerType.Touch } == 2
                                if (transforming) {
                                    if (driver != null) {
                                        liveStroke.value = null
                                        points = ArrayList()
                                        driver = null
                                    }
                                    val center = event.calculateCentroid(useCurrent = false)
                                    if (center != Offset.Unspecified) transform(
                                        zoom * if (!penOnly || allowZoom) event.calculateZoom() else 1f, center,
                                        if (!penOnly || allowPan) event.calculatePan() else Offset.Zero,
                                        if (!penOnly || allowRotation) event.calculateRotation() else 0f)
                                }
                                val change = event.changes.firstOrNull { it.id == driver }
                                if (change != null) {
                                    if (change.isConsumed) break
                                    if (change.pressed) {
                                        val next = dot(change)
                                        if (next != points.last()) {
                                            points.add(next)
                                            showStroke()
                                        }
                                    } else {
                                        val finalDot = dot(change).copy(pressure = points.last().pressure)
                                        if (finalDot != points.last()) points.add(finalDot)
                                        complete(Stroke(ink, brush, points.toList(), layer.id, tool, opacity))
                                        liveStroke.value = null
                                        points = ArrayList()
                                        driver = null
                                    }
                                }
                                if (penOnly) gesture(driver != null || transforming)
                                event.changes.forEach { it.consume() }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            liveStroke.value = null
                            gesture(false)
                        }
                    }
                }) {
                // Keep touch coordinates on the fixed viewport and transform the drawing layer.
                Box(Modifier.matchParentSize().graphicsLayer {
                    transformOrigin = TransformOrigin.Center
                    rotationZ = angle
                    translationX = panX * size.width
                    translationY = panY * size.height
                    scaleX = zoom
                    scaleY = zoom
                }) {
                    if (reference != null || trace != null || draft.guide.isNotEmpty()) {
                        Canvas(Modifier.matchParentSize().graphicsLayer()) {
                            drawContext.canvas.nativeCanvas.paperSquare(size.width, size.height) { canvas, edge ->
                                paintReference(canvas, edge, draft, step, reference, referenceAlpha, trace)
                            }
                        }
                    }
                    for (visibleLayer in visibleLayers) {
                        key(visibleLayer.id) {
                            val inkRenderer = remember { InkRenderer() }
                            val strokes = inkByLayer[visibleLayer.id].orEmpty()
                            val editing = visibleLayer.id == layer.id
                            if (editing && (tool.dragsInk || tool == BrushTool.FadeMarks)) {
                                // Ink-drag tools sample existing ink on this layer.
                                Canvas(Modifier.matchParentSize().graphicsLayer()) {
                                    val pending = liveStroke.value?.takeIf { it.layerId == visibleLayer.id && (it.tool == BrushTool.FadeMarks || it.points.size > 1) }
                                    if (strokes.isNotEmpty()) {
                                        drawContext.canvas.nativeCanvas.paperSquare(size.width, size.height) { canvas, edge ->
                                            inkRenderer.drawCachedLayer(canvas, visibleLayer.id, strokes, edge, pending, rasterEdgeLimit)
                                        }
                                    }
                                }
                            } else {
                                val layerModifier = Modifier.matchParentSize()
                                val composite = if (editing && tool == BrushTool.Eraser) {
                                    layerModifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                } else layerModifier
                                Box(composite) {
                                    if (strokes.isNotEmpty()) {
                                        Canvas(Modifier.matchParentSize().graphicsLayer()) {
                                            drawContext.canvas.nativeCanvas.paperSquare(size.width, size.height) { canvas, edge ->
                                                inkRenderer.drawCachedLayer(canvas, visibleLayer.id, strokes, edge, edgeLimit = rasterEdgeLimit)
                                            }
                                        }
                                    }
                                    if (editing) {
                                        // Read the live stroke in the draw pass and keep the saved ink recorded.
                                        Canvas(Modifier.matchParentSize()) {
                                            liveStroke.value?.takeIf { it.layerId == visibleLayer.id }?.let { stroke ->
                                                drawContext.canvas.nativeCanvas.paperSquare(size.width, size.height) { canvas, edge ->
                                                    inkRenderer.drawStroke(canvas, stroke, edge)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (hoverEnabled) {
                    Canvas(Modifier.matchParentSize().graphicsLayer()) {
                        val center = penHover.value
                        if (center != Offset.Unspecified) {
                            val footprint = brushFootprint(tool, brush, maxOf(size.width, size.height), zoom)
                            val radius = footprint.width / 2f
                            if (radius > 0f) {
                                val outline = (radius * 0.16f).coerceIn(0.8f, 2.dp.toPx())
                                val inner = (outline * 0.45f).coerceAtLeast(0.5f)
                                val dark = Color.Black.copy(alpha = 0.88f)
                                val light = Color.White.copy(alpha = 0.95f)
                                fun outlineShape(width: Float, height: Float, oval: Boolean) {
                                    val topLeft = Offset(center.x - width / 2f, center.y - height / 2f)
                                    val shape = Size(width, height)
                                    if (oval) {
                                        drawOval(dark, topLeft, shape, style = OutlineStroke(outline))
                                        drawOval(light, topLeft, shape, style = OutlineStroke(inner))
                                    } else {
                                        val corners = CornerRadius(height * 0.15f)
                                        drawRoundRect(dark, topLeft, shape, corners,
                                            style = OutlineStroke(outline))
                                        drawRoundRect(light, topLeft, shape, corners,
                                            style = OutlineStroke(inner))
                                    }
                                }
                                if (footprint.angle + angle != 0f) {
                                    rotate(footprint.angle + angle, center) {
                                        outlineShape(footprint.width, footprint.height, footprint.oval)
                                    }
                                } else {
                                    outlineShape(footprint.width, footprint.height, footprint.oval)
                                }
                                if (tool.sprayFalloff != null || tool == BrushTool.Shadow) {
                                    drawCircle(dark, radius * 0.55f, center,
                                        style = OutlineStroke(outline * 0.75f))
                                }
                                val centerDot = (radius * 0.14f).coerceIn(0.6f, 1.2.dp.toPx())
                                drawCircle(Color.Black, centerDot, center)
                                drawCircle(Color.White, centerDot * 0.5f, center)
                            }
                        }
                    }
                }
            }
        }
        val status = when {
            busy -> "Working…"
            preparingTimeLapse -> "Preparing time-lapse"
            recording -> "Recording"
            preparingTraceLines -> "Preparing trace lines"
            !layer.visible -> "Hidden layer"
            layer.locked -> "Locked layer"
            else -> null
        }
        if (status != null) {
            Surface(Modifier.align(Alignment.BottomStart).padding(8.dp),
                shape = RoundedCornerShape(8.dp), color = StudioChrome) {
                Text(status, Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
        if (!focused) {
            StudioPopup(modifier = Modifier.align(Alignment.BottomEnd).padding(end = 4.dp).excludePenGestures(), anchor = { open ->
                TextButton(onClick = open, modifier = Modifier.semantics { contentDescription = "Canvas zoom" }) {
                    Text("$zoomPercent%")
                }
            }) { close ->
                StudioMenuItem("Zoom in", close, zoom < 6f) { transform(zoom * 1.5f, Offset(viewport.width / 2f, viewport.height / 2f)) }
                StudioMenuItem("Zoom out", close, zoom > 1f) { transform(zoom / 1.5f, Offset(viewport.width / 2f, viewport.height / 2f)) }
                StudioMenuItem("Reset view", close, zoom != 1f || angle != 0f || panX != 0f || panY != 0f) {
                    zoom = 1f; angle = 0f; panX = 0f; panY = 0f
                }
            }
        }
    }
}
