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
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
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
    var color by rememberSaveable { mutableIntStateOf(palette[0].second) }
    var active by remember { mutableStateOf<Stroke?>(null) }
    var redo by remember { mutableStateOf<List<Stroke>>(emptyList()) }
    var recordFrom by rememberSaveable { mutableIntStateOf(-1) }
    var busy by remember { mutableStateOf(false) }
    var video by remember { mutableStateOf<File?>(null) }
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
                if (draft.sketch) sketch = withContext(Dispatchers.Default) { photo?.let(::makeSketch) }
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
                    source.inputStream().use { it.copyTo(output) }
                }
            }
        }
    }
    val saveDrawing = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) operation("Drawing saved") {
            val strokes = draft.strokes
            withContext(Dispatchers.IO) {
                val data = encodeInk(strokes)
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(data) }
            }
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
        val captured = draft.strokes.drop(recordFrom.coerceAtLeast(0))
        recordFrom = -1
        if (captured.isEmpty()) {
            notify("Draw a stroke while recording to make a video.")
            return
        }
        operation("Drawing video ready") {
            video = withContext(Dispatchers.IO) {
                val output = File.createTempFile("drawing-", ".mp4", exports(context))
                try {
                    exportInkVideo(captured, output)
                    output
                } catch (error: Exception) {
                    output.delete()
                    throw error
                }
            }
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
                        Text(if (recordFrom >= 0) "● Recording new ink" else "Your drawing", style = MaterialTheme.typography.titleMedium)
                        Text(if (busy) "Working…" else "Local draft", style = MaterialTheme.typography.labelMedium)
                    }
                    DrawingPad(draft.strokes, active, draft.guide, if (lesson) step else 3,
                        if (draft.sketch) sketch else photo, color, width, !busy,
                        onActive = { active = it },
                        onStroke = { if (save(draft.copy(strokes = draft.strokes + it))) redo = emptyList() })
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
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for ((name, value) in palette) {
                            Box(Modifier.size(44.dp).clip(CircleShape)
                                .background(Color(value))
                                .border(if (color == value) 3.dp else 1.dp, Color(0xffdbef9d), CircleShape)
                                .semantics { contentDescription = name }.clickable { color = value })
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Brush size")
                        Slider(value = width, onValueChange = { width = it },
                            valueRange = 0.003f..0.065f, modifier = Modifier.weight(1f))
                    }
                    ActionRow {
                        OutlinedButton(enabled = draft.strokes.isNotEmpty() && recordFrom < 0 && !busy, onClick = {
                            val last = draft.strokes.last()
                            if (save(draft.copy(strokes = draft.strokes.dropLast(1)))) redo = redo + last
                        }) { Text("Undo") }
                        OutlinedButton(enabled = redo.isNotEmpty() && recordFrom < 0 && !busy, onClick = {
                            if (save(draft.copy(strokes = draft.strokes + redo.last()))) redo = redo.dropLast(1)
                        }) { Text("Redo") }
                        OutlinedButton(enabled = draft.strokes.isNotEmpty() && recordFrom < 0 && !busy, onClick = { clearDialog = true }) { Text("Clear ink") }
                    }
                    ActionRow {
                        OutlinedButton(enabled = !busy, onClick = { picker.launch("image/*") }) { Text("Import photo") }
                        if (photo != null) {
                            OutlinedButton(enabled = !busy, onClick = {
                                operation {
                                    if (!draft.sketch && sketch == null) sketch = withContext(Dispatchers.Default) { makeSketch(requireNotNull(photo)) }
                                    save(draft.copy(sketch = !draft.sketch))
                                }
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
                    ActionRow {
                        Button(enabled = !busy, onClick = {
                            if (recordFrom < 0) recordFrom = draft.strokes.size else stopRecording()
                        }) { Text(if (recordFrom < 0) "Record new ink" else "Stop & make video") }
                        OutlinedButton(enabled = !busy && draft.strokes.isNotEmpty(), onClick = { captionDialog = true }) {
                            Text("Post locally")
                        }
                        OutlinedButton(enabled = !busy && draft.strokes.isNotEmpty(),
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
                    video?.let { file ->
                        ActionRow {
                            OutlinedButton(enabled = !busy, onClick = { operation { share(context, file, "video/mp4") } }) { Text("Share video") }
                            OutlinedButton(enabled = !busy, onClick = { download.launch("pencilsDown-drawing.mp4") }) { Text("Save MP4") }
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
            val strokes = draft.strokes
            social { community.publish(caption, encodeInk(strokes)) }
            tab = 2
        }
    }
    if (clearDialog) {
        AlertDialog(onDismissRequest = { clearDialog = false }, title = { Text("Clear this drawing?") },
            text = { Text("The current pen strokes will be removed.") },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                if (save(draft.copy(strokes = emptyList()))) redo = emptyList()
                clearDialog = false
            }) { Text("Clear ink") } })
    }
}

@Composable
private fun DrawingPad(
    strokes: List<Stroke>, active: Stroke?, guide: String, step: Int, photo: Bitmap?,
    ink: Int, brush: Float, enabled: Boolean, onActive: (Stroke?) -> Unit, onStroke: (Stroke) -> Unit
) {
    val update by rememberUpdatedState(onActive)
    val complete by rememberUpdatedState(onStroke)
    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp))
        .background(Color(PAPER)).semantics { contentDescription = "Drawing canvas" }
        .pointerInput(ink, brush, enabled) {
            if (!enabled) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                fun dot(x: Float, y: Float) = Dot((x / size.width).coerceIn(0f, 1f), (y / size.height).coerceIn(0f, 1f))
                val points = mutableListOf(dot(down.position.x, down.position.y))
                update(Stroke(ink, brush, points.toList()))
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (change.isConsumed) break
                        val next = dot(change.position.x, change.position.y)
                        if (next != points.last()) {
                            points.add(next)
                            update(Stroke(ink, brush, points.toList()))
                        }
                        change.consume()
                        if (!change.pressed) {
                            complete(Stroke(ink, brush, points.toList()))
                            break
                        }
                    }
                } finally {
                    update(null)
                }
            }
        }) {
        val canvas = drawContext.canvas.nativeCanvas
        paintGuide(canvas, size.width, guide, step, photo)
        paintInk(canvas, strokes, size.width)
        active?.let { paintInk(canvas, listOf(it), size.width) }
    }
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
    dismiss: () -> Unit, submit: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(280) }, label = { Text(label) }) },
        confirmButton = { TextButton(enabled = allowBlank || text.isNotBlank(), onClick = { submit(text.trim()) }) { Text(action) } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

private fun exports(context: Context) = File(context.cacheDir, "exports").apply { mkdirs() }

private fun share(context: Context, file: File, type: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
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






