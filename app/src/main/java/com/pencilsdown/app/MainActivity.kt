package com.pencilsdown.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import com.pencilsdown.app.social.LocalSocialRepository
import com.pencilsdown.app.social.Post
import com.pencilsdown.app.social.SocialRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

private val palette = listOf(
    "Ink" to 0xff23222c.toInt(), "Berry" to 0xffb9486d.toInt(),
    "Ochre" to 0xffad650a.toInt(), "Fern" to 0xff287853.toInt(),
    "Ocean" to 0xff355db2.toInt(), "Chalk" to 0xfffaf6eb.toInt()
)
private val dark = darkColorScheme(
    primary = Color(0xffdbef9d), onPrimary = Color(0xff222b0b),
    background = Color(0xff15161e), surface = Color(0xff1d1f29),
    surfaceContainer = Color(0xff242633), secondary = Color(0xffd4bddf)
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0xff15161e.toInt()))
        val library = DraftLibrary(this)
        val community = LocalSocialRepository(this)
        setContent {
            MaterialTheme(colorScheme = dark) {
                var selected by rememberSaveable { mutableStateOf(library.selected()) }
                key(selected) {
                    val folder = remember { library.directory(selected) }
                    val store = remember { DraftStore(folder) }
                    val photos = remember { LocalPhoto(this, folder) }
                    Studio(store, photos, community, community::installExamples, library, selected,
                        selectDraft = { id -> selected = if (id == null) library.newDrawing() else library.open(id) })
                }
            }
        }
    }
}

@Composable
private fun Studio(store: DraftStore, photos: LocalPhoto, community: SocialRepository, seed: () -> Unit,
    library: DraftLibrary, selectedDraft: String, selectDraft: (String?) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val restored = remember { runCatching { store.load() } }
    var draft by remember { mutableStateOf(restored.getOrDefault(Draft())) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var sketch by remember { mutableStateOf<Bitmap?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var width by rememberSaveable { mutableFloatStateOf(0.009f) }
    var tool by rememberSaveable { mutableStateOf(BrushTool.Ballpoint) }
    var brushMenu by remember { mutableStateOf(false) }
    var opacity by rememberSaveable { mutableFloatStateOf(1f) }
    var penOnly by rememberSaveable { mutableStateOf(false) }
    var color by rememberSaveable { mutableIntStateOf(palette[0].second) }
    var active by remember { mutableStateOf<Stroke?>(null) }
    var redo by remember { mutableStateOf<List<IndexedValue<Stroke>>>(emptyList()) }
    var selectedLayerId by rememberSaveable { mutableStateOf(draft.layers.last().id) }
    var showLayers by rememberSaveable { mutableStateOf(false) }
    var renamingLayer by remember { mutableStateOf<InkLayer?>(null) }
    var deletingLayer by remember { mutableStateOf<InkLayer?>(null) }
    val selectedLayer = draft.layers.firstOrNull { it.id == selectedLayerId } ?: draft.layers.last()
    val selectedInkIndex = draft.strokes.indexOfLast { it.layerId == selectedLayer.id }
    val selectedRedo = redo.lastOrNull { it.value.layerId == selectedLayer.id }
    var sketchWeight by remember { mutableIntStateOf(draft.sketchWeight) }
    var recordFrom by rememberSaveable { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var video by rememberSaveable { mutableStateOf<String?>(null) }
    var captionDialog by remember { mutableStateOf(false) }
    var showingDrafts by rememberSaveable { mutableStateOf(false) }
    var lessonVideo by rememberSaveable { mutableStateOf(false) }
    var clearDialog by remember { mutableStateOf(false) }
    var lesson by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableIntStateOf(3) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var posts by remember { mutableStateOf<List<Post>>(emptyList()) }

    fun notify(message: String) { scope.launch { snack.showSnackbar(message) } }
    fun save(next: Draft): Boolean {
        return try {
            store.save(next)
            draft = next
            true
        } catch (error: Exception) {
            notify("Draft could not be saved: ${error.localizedMessage.orEmpty()}")
            false
        }
    }
    fun operation(success: String? = null, task: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                task()
                success?.let(::notify)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                notify(error.localizedMessage ?: "The action could not be completed.")
            } finally {
                busy = false
            }
        }
    }
    fun social(task: suspend () -> Unit) = operation {
        posts = withContext(Dispatchers.IO) { task(); community.feed() }
    }
    LaunchedEffect(Unit) {
        if (restored.isFailure) notify("The saved draft could not be opened.")
        try {
            if (draft.hasPhoto) {
                photo = withContext(Dispatchers.IO) { photos.restore() }
                if (draft.sketch) sketch = withContext(Dispatchers.Default) { photo?.let { makeSketch(it, draft.sketchWeight) } }
                if (photo == null) notify("The saved reference could not be opened.")
            }
            posts = withContext(Dispatchers.IO) { seed(); community.feed() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            notify(error.localizedMessage ?: "Could not restore app data.")
        }
    }
    LaunchedEffect(playing, lesson, step, tab) {
        if (playing && lesson && tab == 0) {
            delay(1350)
            if (step < 3) step++ else playing = false
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) operation {
            val imported = withContext(Dispatchers.IO) { photos.import(uri) }
            if (save(draft.copy(hasPhoto = true, sketch = false, guide = ""))) {
                photo = imported
                sketch = null
                lesson = false
                playing = false
            }
        }
    }
    val download = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val source = video
        if (uri != null && source != null) operation("Video saved") {
            withContext(Dispatchers.IO) {
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { output ->
                    requireNotNull(context.contentResolver.openInputStream(android.net.Uri.parse(source))).use {
                        it.copyTo(output)
                    }
                }
            }
        }
    }
    val saveDrawing = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) operation("Drawing saved") {
            val strokes = draft.visibleInk()
            withContext(Dispatchers.IO) {
                val data = encodeInk(strokes)
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(data) }
            }
        }
    }
    fun updateSketch(weight: Int) {
        val reference = photo ?: return
        operation {
            val result = withContext(Dispatchers.Default) { makeSketch(reference, weight) }
            if (save(draft.copy(sketch = true, sketchWeight = weight))) sketch = result
            sketchWeight = draft.sketchWeight
        }
    }

    fun beginGuide(item: Lesson, animate: Boolean) {
        if (save(draft.copy(guide = item.art, hasPhoto = false, sketch = false))) {
            photos.delete()
            photo = null
            sketch = null
            lesson = animate
            step = if (animate) 1 else 3
            playing = animate
            tab = 0
        }
    }
    fun stopRecording() {
        val captured = draft.recordedInk(recordFrom.coerceAtLeast(0))
        val layerOrder = draft.layers.map { it.id }
        if (captured.isEmpty()) {
            recordFrom = -1
            notify("Draw a stroke while recording to make a video.")
            return
        }
        val savedMessage = if (android.os.Build.VERSION.SDK_INT >= 29) {
            "Time-lapse saved to Movies/pencilsDown"
        } else {
            "Time-lapse saved in pencilsDown"
        }
        operation(savedMessage) {
            video = withContext(Dispatchers.IO) {
                val output = File.createTempFile("drawing-", ".mp4", exports(context))
                try {
                    exportInkVideo(captured, output, layerOrder)
                    saveInkRecording(context, output).toString()
                } finally {
                    output.delete()
                }
            }
            recordFrom = -1
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            NavigationBar {
                listOf("Draw" to "✎", "Explore" to "▦", "Community" to "♡").forEachIndexed { index, item ->
                    NavigationBarItem(selected = tab == index, onClick = { tab = index },
                        icon = { Text(item.second, style = MaterialTheme.typography.titleLarge) },
                        label = { Text(item.first) })
                }
            }
        }
    ) { insets ->
        val scroll = rememberScrollState()
        LaunchedEffect(tab) { scroll.scrollTo(0) }
        Column(
            Modifier.padding(insets).fillMaxSize().verticalScroll(scroll).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Spacer(Modifier.height(4.dp))
            Text("pencilsDown", style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
            when (tab) {
                0 -> {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(if (busy) "Working…" else if (recordFrom >= 0) "● Recording" else "Local draft",
                            style = MaterialTheme.typography.titleMedium)
                        Button(enabled = !busy, onClick = {
                            if (recordFrom < 0) recordFrom = draft.strokes.size else stopRecording()
                        }) { Text(if (recordFrom < 0) "Start recording" else "Stop recording") }
                    }
                    ActionRow {
                        FilterChip(selected = penOnly, onClick = { penOnly = !penOnly }, label = { Text("Pen only") })
                        FilterChip(selected = tool == BrushTool.Eraser, onClick = { tool = BrushTool.Eraser },
                            label = { Text("Eraser") })
                        Box {
                            TextButton(onClick = { brushMenu = !brushMenu }) {
                                Text(if (tool == BrushTool.Eraser) "Brushes" else "Brushes · ${tool.label}")
                            }
                            DropdownMenu(expanded = brushMenu, onDismissRequest = { brushMenu = false }) {
                                for (choice in BrushTool.entries) {
                                    if (choice == BrushTool.Eraser) continue
                                    DropdownMenuItem(text = { Text(choice.label) }, onClick = {
                                        tool = choice
                                        brushMenu = false
                                    }, trailingIcon = { if (choice == tool) Text("✓") })
                                }
                            }
                        }
                    }
                    DrawingPad(draft, active, if (lesson) step else 3,
                        if (draft.sketch) sketch else photo, color, width, !busy && selectedLayer.visible,
                        layer = selectedLayer, tool = tool, penOnly = penOnly,
                        opacity = opacity, selectOpacity = { opacity = it }, selectColor = { color = it },
                        openLayers = { showLayers = true },
                        onActive = { active = it },
                        onStroke = { if (save(draft.copy(strokes = draft.strokes + it))) redo = emptyList() })
                    if (!selectedLayer.visible) Text("Show the selected layer to draw on it.")
                    if (video != null) {
                        ActionRow {
                            OutlinedButton(enabled = !busy, onClick = {
                                operation { share(context, android.net.Uri.parse(requireNotNull(video)), "video/mp4") }
                            }) { Text("Share video") }
                            OutlinedButton(enabled = !busy, onClick = { download.launch("pencilsDown-drawing.mp4") }) { Text("Save a copy") }
                        }
                    }
                    ActionRow {
                        TextButton(enabled = recordFrom < 0 && !busy, onClick = { showingDrafts = true }) { Text("Drafts") }
                        TextButton(enabled = recordFrom < 0 && !busy, onClick = {
                            runCatching { selectDraft(null) }.onFailure { notify("Could not create a draft.") }
                        }) { Text("New drawing") }
                    }
                    if (lesson) {
                        Text(listOf("Draw the center", "Add six petals", "Finish with the stem and leaf")[step - 1])
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = {
                                if (step == 3 && !playing) { step = 1; playing = true } else playing = !playing
                            }) { Text(if (playing) "Pause" else if (step == 3) "Replay" else "Play") }
                            OutlinedButton(enabled = step < 3, onClick = { playing = false; step++ }) { Text("Next step") }
                            TextButton(onClick = { playing = false; lessonVideo = true }) { Text("Watch video") }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Brush size")
                        Slider(value = width, onValueChange = { width = it },
                            valueRange = 0.003f..0.065f, modifier = Modifier.weight(1f))
                    }
                    ActionRow {
                        OutlinedButton(enabled = selectedInkIndex >= 0 && recordFrom < 0 && !busy, onClick = {
                            val index = selectedInkIndex
                            val last = draft.strokes[index]
                            val next = draft.strokes.toMutableList().apply { removeAt(index) }
                            if (save(draft.copy(strokes = next))) redo = redo + IndexedValue(index, last)
                        }) { Text("Undo") }
                        OutlinedButton(enabled = selectedRedo != null && recordFrom < 0 && !busy, onClick = {
                            selectedRedo?.let { entry ->
                                val next = draft.strokes.toMutableList().apply { add(entry.index.coerceAtMost(size), entry.value) }
                                if (save(draft.copy(strokes = next))) redo = redo - entry
                            }
                        }) { Text("Redo") }
                        OutlinedButton(enabled = selectedInkIndex >= 0 && recordFrom < 0 && !busy,
                            onClick = { clearDialog = true }) { Text("Clear layer") }
                    }
                    ActionRow {
                        OutlinedButton(enabled = !busy, onClick = { picker.launch("image/*") }) { Text("Import photo") }
                        if (photo != null) {
                            OutlinedButton(enabled = !busy, onClick = {
                                if (draft.sketch) save(draft.copy(sketch = false))
                                else updateSketch(sketchWeight)
                            }) { Text(if (draft.sketch) "Show photo" else "Make sketch") }
                        }
                        if (draft.hasPhoto || draft.guide.isNotEmpty()) {
                            OutlinedButton(enabled = !busy, onClick = {
                                if (save(draft.copy(hasPhoto = false, sketch = false, guide = ""))) {
                                    photos.delete(); photo = null; sketch = null; lesson = false; playing = false
                                }
                            }) { Text("Remove guide") }
                        }
                    }
                    if (draft.sketch && photo != null) {
                        Text("Sketch line thickness: ${sketchWeight + 1}")
                        Slider(value = sketchWeight.toFloat(), enabled = !busy, steps = MAX_SKETCH_WEIGHT - 1,
                            valueRange = 0f..MAX_SKETCH_WEIGHT.toFloat(),
                            onValueChange = { sketchWeight = it.roundToInt() },
                            onValueChangeFinished = {
                                if (sketchWeight != draft.sketchWeight) updateSketch(sketchWeight)
                            },
                            modifier = Modifier.semantics { contentDescription = "Sketch line thickness" })
                    }
                    ActionRow {
                        OutlinedButton(enabled = !busy && draft.visibleInk().isNotEmpty(), onClick = { captionDialog = true }) {
                            Text("Post locally")
                        }
                        OutlinedButton(enabled = !busy && draft.visibleInk().isNotEmpty(),
                            onClick = { saveDrawing.launch("pencilsDown-drawing.png") }) { Text("Save drawing") }
                        if (draft.sketch && sketch != null) {
                            OutlinedButton(enabled = !busy, onClick = {
                                operation {
                                    val file = withContext(Dispatchers.IO) {
                                        File.createTempFile("sketch-", ".png", exports(context)).also { result ->
                                            result.outputStream().use { check(requireNotNull(sketch).compress(Bitmap.CompressFormat.PNG, 100, it)) }
                                        }
                                    }
                                    share(context, file, "image/png")
                                }
                            }) { Text("Share sketch") }
                        }
                    }

                }
                1 -> {
                    LessonGroup("Coloring books", coloring, !busy) { beginGuide(it, false) }
                    LessonGroup("Templates", templates, !busy) { beginGuide(it, false) }
                    LessonGroup("Live Drawing", followAlong, !busy) { beginGuide(it, true) }
                    LessonGroup("Drawing challenge", challenges, !busy) { beginGuide(it, false); notify(it.description) }
                    Button(enabled = !busy, onClick = { picker.launch("image/*"); tab = 0 }) { Text("Photo Drawing") }
                }
                2 -> {
                    Text("Trending Works", style = MaterialTheme.typography.headlineSmall)
                    Text("Community preview · saved on this device", style = MaterialTheme.typography.bodyMedium)
                    for (post in posts) key(post.id) {
                        PostCard(post, !busy, community::loadArtwork,
                            like = { social { community.toggleLike(post.id) } },
                            follow = { social { community.toggleFollow(post.author) } },
                            comment = { message -> social { community.comment(post.id, message) } })
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
        }
    }
    if (showLayers) {
        LayerDialog(draft.layers, selectedLayer.id, busy, recordFrom >= 0,
            dismiss = { showLayers = false },
            select = { selectedLayerId = it },
            add = {
                val suffix = generateSequence(1) { it + 1 }.first { n -> draft.layers.none { it.name == "Layer $n" } }
                val layer = InkLayer(java.util.UUID.randomUUID().toString(), "Layer $suffix")
                if (save(draft.copy(layers = draft.layers + layer))) selectedLayerId = layer.id
            },
            toggle = { layer ->
                save(draft.copy(layers = draft.layers.map { if (it.id == layer.id) it.copy(visible = !it.visible) else it }))
            },
            move = { layer, change ->
                val index = draft.layers.indexOf(layer)
                val next = draft.layers.toMutableList().apply { add(index + change, removeAt(index)) }
                save(draft.copy(layers = next))
            },
            rename = { renamingLayer = it },
            delete = { deletingLayer = it })
    }
    renamingLayer?.let { layer ->
        TextDialog("Rename layer", "Name", "Rename", initial = layer.name, dismiss = { renamingLayer = null }) { name ->
            if (save(draft.copy(layers = draft.layers.map { if (it.id == layer.id) it.copy(name = name) else it }))) {
                renamingLayer = null
            }
        }
    }
    deletingLayer?.let { layer ->
        AlertDialog(onDismissRequest = { deletingLayer = null }, title = { Text("Delete ${layer.name}?") },
            text = { Text("This removes the layer and all its strokes.") },
            dismissButton = { TextButton(onClick = { deletingLayer = null }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                val next = draft.layers.filterNot { it.id == layer.id }
                if (save(draft.copy(layers = next, strokes = draft.strokes.filterNot { it.layerId == layer.id }))) {
                    if (selectedLayerId == layer.id) selectedLayerId = next.last().id
                    redo = emptyList()
                    deletingLayer = null
                }
            }) { Text("Delete layer") } })
    }
    if (showingDrafts) {
        val entries = remember { library.list() }
        val dateFormat = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
        AlertDialog(onDismissRequest = { showingDrafts = false }, title = { Text("Local drafts") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    if (entries.isEmpty()) Text("Your saved drawings will appear here.")
                    for (entry in entries) {
                        TextButton(enabled = entry.id != selectedDraft, onClick = {
                            showingDrafts = false
                            runCatching { selectDraft(entry.id) }.onFailure { notify("Could not open the draft.") }
                        }) {
                            Text(dateFormat.format(java.util.Date(entry.edited)) + if (entry.id == selectedDraft) " · Open" else "")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showingDrafts = false }) { Text("Close") } })
    }
    if (lessonVideo) {
        AlertDialog(onDismissRequest = { lessonVideo = false }, title = { Text("Draw a flower") },
            text = {
                AndroidView(
                    factory = { viewContext ->
                        android.widget.VideoView(viewContext).apply {
                            setVideoURI(android.net.Uri.parse("android.resource://${context.packageName}/${R.raw.flower_lesson}"))
                            setOnPreparedListener { start() }
                            setOnCompletionListener { seekTo(0) }
                            setOnErrorListener { _, _, _ -> notify("The lesson video could not be played."); true }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().aspectRatio(1f),
                    onRelease = { it.stopPlayback() }
                )
            },
            confirmButton = { TextButton(onClick = { lessonVideo = false }) { Text("Back to drawing") } })
    }
    if (captionDialog) {
        TextDialog("Post your drawing", "Caption", "Post", allowBlank = true, dismiss = { captionDialog = false }) { caption ->
            captionDialog = false
            val strokes = draft.visibleInk()
            social { community.publish(caption, encodeInk(strokes)) }
            tab = 2
        }
    }
    if (clearDialog) {
        AlertDialog(onDismissRequest = { clearDialog = false }, title = { Text("Clear ${selectedLayer.name}?") },
            text = { Text("All strokes on this layer will be removed.") },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                if (save(draft.copy(strokes = draft.strokes.filterNot { it.layerId == selectedLayer.id }))) redo = emptyList()
                clearDialog = false
            }) { Text("Clear layer") } })
    }
}

@Composable
private fun DrawingPad(
    draft: Draft, active: Stroke?, step: Int, photo: Bitmap?, ink: Int, brush: Float, enabled: Boolean,
    layer: InkLayer, tool: BrushTool, penOnly: Boolean, opacity: Float, selectOpacity: (Float) -> Unit,
    selectColor: (Int) -> Unit, openLayers: () -> Unit, onActive: (Stroke?) -> Unit, onStroke: (Stroke) -> Unit
) {
    val update by rememberUpdatedState(onActive)
    val complete by rememberUpdatedState(onStroke)
    var zoom by rememberSaveable { mutableFloatStateOf(1f) }
    var panX by rememberSaveable { mutableFloatStateOf(0f) }
    var panY by rememberSaveable { mutableFloatStateOf(0f) }
    var edge by remember { mutableIntStateOf(0) }
    var colorsOpen by remember { mutableStateOf(false) }

    fun transform(target: Float, pivot: Offset, delta: Offset = Offset.Zero) {
        if (edge <= 0) return
        val next = target.coerceIn(1f, 6f)
        val ratio = next / zoom
        val limit = 1f - next
        panX = ((panX - pivot.x / edge) * ratio + (pivot.x + delta.x) / edge).coerceIn(limit, 0f)
        panY = ((panY - pivot.y / edge) * ratio + (pivot.y + delta.y) / edge).coerceIn(limit, 0f)
        zoom = next
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = zoom > 1f, onClick = { transform(zoom / 1.5f, Offset(edge / 2f, edge / 2f)) }) {
                Text("−", modifier = Modifier.semantics { contentDescription = "Zoom out" })
            }
            TextButton(onClick = { zoom = 1f; panX = 0f; panY = 0f },
                modifier = Modifier.semantics { contentDescription = "Reset zoom" }) { Text("${(zoom * 100).toInt()}%") }
            IconButton(enabled = zoom < 6f, onClick = { transform(zoom * 1.5f, Offset(edge / 2f, edge / 2f)) }) {
                Text("+", modifier = Modifier.semantics { contentDescription = "Zoom in" })
            }
        }
        Row {
            TextButton(onClick = openLayers) { Text("Layers (${draft.layers.size})") }
            Box {
                TextButton(onClick = { colorsOpen = !colorsOpen }) {
                    Box(Modifier.size(14.dp).background(Color(ink), CircleShape))
                    Spacer(Modifier.width(6.dp))
                    Text("Colors")
                }
                DropdownMenu(expanded = colorsOpen, onDismissRequest = { colorsOpen = false }, modifier = Modifier.width(220.dp)) {
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text("Ink opacity ${(opacity * 100).roundToInt()}%")
                        Slider(value = opacity, onValueChange = selectOpacity,
                            modifier = Modifier.semantics { contentDescription = "Ink opacity" })
                    }
                    for ((name, value) in palette) {
                        DropdownMenuItem(
                            text = { Text(if (ink == value) "$name ✓" else name) },
                            leadingIcon = { Box(Modifier.size(20.dp).background(Color(value), CircleShape)) },
                            onClick = { selectColor(value) }
                        )
                    }
                    DropdownMenuItem(text = { Text("Close colors") }, onClick = { colorsOpen = false })
                }
            }
        }
    }
    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp))
        .background(Color(PAPER)).semantics { contentDescription = "Drawing canvas" }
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
    Text(layer.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
}

@Composable
private fun LayerDialog(layers: List<InkLayer>, selection: String, busy: Boolean, recording: Boolean,
    dismiss: () -> Unit, select: (String) -> Unit, add: () -> Unit, toggle: (InkLayer) -> Unit,
    move: (InkLayer, Int) -> Unit, rename: (InkLayer) -> Unit, delete: (InkLayer) -> Unit) {
    AlertDialog(onDismissRequest = dismiss, title = { Text("Layers") }, text = {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
            if (recording) Text("Visibility, order, and deletion are locked while recording.")
            for (index in layers.indices.reversed()) {
                val layer = layers[index]
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = layer.id == selection, onClick = { select(layer.id) },
                        modifier = Modifier.semantics { contentDescription = "Select ${layer.name}" })
                    Text(layer.name, modifier = Modifier.weight(1f))
                    TextButton(onClick = { toggle(layer) }, enabled = !busy && !recording) {
                        Text(if (layer.visible) "Hide" else "Show")
                    }
                }
                if (layer.id == selection) {
                    ActionRow {
                        TextButton(onClick = { move(layer, 1) }, enabled = !busy && !recording && index < layers.lastIndex) { Text("Move up") }
                        TextButton(onClick = { move(layer, -1) }, enabled = !busy && !recording && index > 0) { Text("Move down") }
                        TextButton(onClick = { rename(layer) }, enabled = !busy) { Text("Rename") }
                        TextButton(onClick = { delete(layer) }, enabled = !busy && !recording && layers.size > 1) { Text("Delete") }
                    }
                }
                HorizontalDivider()
            }
        }
    }, dismissButton = { TextButton(onClick = add, enabled = !busy) { Text("Add layer") } },
        confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}

@Composable
private fun ActionRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@Composable
private fun LessonGroup(title: String, lessons: List<Lesson>, enabled: Boolean, open: (Lesson) -> Unit) {
    Text(title, style = MaterialTheme.typography.titleLarge)
    for (lesson in lessons) {
        Card(onClick = { open(lesson) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Canvas(Modifier.size(54.dp).clip(RoundedCornerShape(8.dp)).background(Color(PAPER))) {
                    paintGuide(drawContext.canvas.nativeCanvas, size.width, lesson.art, 3, null)
                }
                Column {
                    Text(lesson.title, fontWeight = FontWeight.SemiBold)
                    Text(lesson.description, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun PostCard(post: Post, enabled: Boolean, loadArtwork: suspend (Post) -> ByteArray?, like: () -> Unit, follow: () -> Unit, comment: (String) -> Unit) {
    var commenting by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(post.author, fontWeight = FontWeight.Bold)
            val artwork by produceState<Bitmap?>(null, post.artwork) {
                value = withContext(Dispatchers.IO) {
                    try {
                        loadArtwork(post)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    } catch (error: java.io.IOException) {
                        null
                    }
                }
            }
            val image = artwork
            if (image != null) {
                androidx.compose.foundation.Image(image.asImageBitmap(), "Drawing by ${post.author}",
                    Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(10.dp)))
            } else if (post.artwork == null) {
                Canvas(Modifier.fillMaxWidth().aspectRatio(1.7f).clip(RoundedCornerShape(10.dp)).background(Color(PAPER))) {
                    val native = drawContext.canvas.nativeCanvas
                    native.save()
                    native.translate((size.width - size.height) / 2, 0f)
                    paintGuide(native, size.height, if (post.id == "demo-flower") "flower" else "citrus", 3, null)
                    native.restore()
                }
            }
            if (post.caption.isNotBlank()) Text(post.caption)
            ActionRow {
                TextButton(enabled = enabled, onClick = like) { Text("${if (post.liked) "♥" else "♡"} ${post.reactions}") }
                TextButton(enabled = enabled, onClick = { commenting = true }) { Text("Comment") }
                if (post.author != "You") TextButton(enabled = enabled, onClick = follow) {
                    Text(if (post.following) "Following" else "Follow")
                }
            }
            post.comments.forEach { Text("You · $it", style = MaterialTheme.typography.bodySmall) }
        }
    }
    if (commenting) TextDialog("Comment on drawing", "Comment", "Send", dismiss = { commenting = false }) {
        commenting = false
        comment(it)
    }
}

@Composable
private fun TextDialog(title: String, label: String, action: String, allowBlank: Boolean = false,
    initial: String = "", dismiss: () -> Unit, submit: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(280) }, label = { Text(label) }) },
        confirmButton = { TextButton(enabled = allowBlank || text.isNotBlank(), onClick = { submit(text.trim()) }) { Text(action) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

private fun exports(context: Context) = File(context.cacheDir, "exports").apply { mkdirs() }

private fun share(context: Context, file: File, type: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
    share(context, uri, type)
}

private fun share(context: Context, uri: android.net.Uri, type: String) {
    val send = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, null))
}

private fun encodeInk(strokes: List<Stroke>): ByteArray {
    val bitmap = Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(PAPER)
    paintInk(canvas, strokes, 720f)
    return try {
        ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}






