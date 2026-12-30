package com.pencilsdown.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.pencilsdown.app.social.LocalSocialRepository
import com.pencilsdown.app.social.Post
import com.pencilsdown.app.social.SocialRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.roundToInt

private const val RECENT_INK_LIMIT = 8
private const val PEN_HOVER_CURSOR_PREF = "pen_hover_cursor"
private const val LAST_BRUSH_PREF = "last_brush"
private const val GALLERY_URL = "https://mrjohndowe.github.io/pencilsDown/"

private val dark = darkColorScheme(
    primary = Color(0xffdbef9d), onPrimary = Color(0xff222b0b),
    background = Color(0xff15161e), surface = Color(0xff1d1f29),
    surfaceContainer = Color(0xff242633), secondary = Color(0xffd4bddf)
)

class MainActivity : ComponentActivity() {
    private var penOnly by mutableStateOf(false)
    private val penInput = PenInputFilter()
    private val penTransform = PenCanvasTransform()
    private val penButton = PenButtonController()
    private var stylusKeySeen = false
    private var motionPenButtonDown = false
    private var appPinnedForPenMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_PencilsDown)
        super.onCreate(savedInstanceState)
        penOnly = savedInstanceState?.getBoolean("penOnly") ?: false
        appPinnedForPenMode = savedInstanceState?.getBoolean("appPinnedForPenMode") ?: false
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0xff15161e.toInt()))
        val library = DraftLibrary(this)
        val community = LocalSocialRepository(this)
        setContent {
            MaterialTheme(colorScheme = dark) {
                CompositionLocalProvider(LocalPenOnly provides penOnly, LocalPenTransform provides penTransform) {
                    var selected by rememberSaveable { mutableStateOf(library.selected()) }
                    key(selected) {
                        val folder = remember { library.directory(selected) }
                        val store = remember { DraftStore(folder) }
                        val photos = remember { LocalPhoto(this, folder) }
                        val restored by produceState<Result<Draft>?>(null, store) {
                            value = withContext(Dispatchers.IO) { runCatching { store.load() } }
                        }
                        val loadedDraft = restored
                        if (loadedDraft == null) {
                            Box(Modifier.fillMaxSize().background(StudioMat), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator()
                            }
                        } else {
                            Studio(
                                store, loadedDraft, photos, community, community::installExamples, library, selected,
                                penButton = penButton,
                                selectDraft = { id -> selected = if (id == null) library.newDrawing() else library.open(id) },
                                togglePenOnly = { enabled, pin ->
                                    if (enabled && pin) {
                                        runCatching { startLockTask() }.onSuccess { appPinnedForPenMode = true }
                                    }
                                    if (!enabled && appPinnedForPenMode) {
                                        runCatching { stopLockTask() }
                                        appPinnedForPenMode = false
                                    }
                                    penOnly = enabled
                                    if (!enabled) penTransform.clearProximity()
                                    applyPenOnlySystemBars()
                                }
                            )
                        }
                    }
                }
            }
        }
        applyPenOnlySystemBars()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyPenOnlySystemBars()
        else { penTransform.clearProximity(); penButton.cancel(); stylusKeySeen = false; motionPenButtonDown = false }
    }

    // Only hide system bars when the user opts into screen pinning.
    private fun applyPenOnlySystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (penOnly && appPinnedForPenMode) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("penOnly", penOnly)
        outState.putBoolean("appPinnedForPenMode", appPinnedForPenMode)
        super.onSaveInstanceState(outState)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (penOnly) {
            penTransform.onEvent(event, resources.displayMetrics.density.coerceAtLeast(0.1f))
        } else penTransform.reset()
        if (!stylusKeySeen && event.hasStylusPointer()) {
            if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                penButton.cancel()
                motionPenButtonDown = false
            } else updatePenButtonState(event)
        }
        return penInput.dispatch(event, penOnly) { super.dispatchTouchEvent(it) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_STYLUS_BUTTON_PRIMARY) {
            stylusKeySeen = true
            when (event.action) {
                KeyEvent.ACTION_DOWN -> if (event.repeatCount == 0) penButton.press()
                KeyEvent.ACTION_UP -> penButton.release()
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (penOnly && event.hasStylusPointer()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> penTransform.setPenHovering(true, event.eventTime)
                MotionEvent.ACTION_HOVER_EXIT -> penTransform.setPenHovering(false, event.eventTime)
            }
        }
        // Some pens only report the barrel button through hover button state.
        // Prefer key events when the device delivers them so one click is not counted twice.
        if (!stylusKeySeen && event.hasStylusPointer()) {
            when (event.actionMasked) {
                MotionEvent.ACTION_BUTTON_PRESS -> if (event.actionButton == MotionEvent.BUTTON_STYLUS_PRIMARY) setMotionPenButton(true)
                MotionEvent.ACTION_BUTTON_RELEASE -> if (event.actionButton == MotionEvent.BUTTON_STYLUS_PRIMARY) setMotionPenButton(false)
                MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> updatePenButtonState(event)
                MotionEvent.ACTION_HOVER_EXIT -> setMotionPenButton(false)
            }
        }
        return (penOnly && event.isOtherPointerMotion()) || super.dispatchGenericMotionEvent(event)
    }

    private fun updatePenButtonState(event: MotionEvent) {
        setMotionPenButton(event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0)
    }

    private fun setMotionPenButton(pressed: Boolean) {
        if (motionPenButtonDown == pressed) return
        motionPenButtonDown = pressed
        if (pressed) penButton.press() else penButton.release()
    }

    private fun MotionEvent.hasStylusPointer(): Boolean = (0 until pointerCount).any {
        getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || getToolType(it) == MotionEvent.TOOL_TYPE_ERASER
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Studio(store: DraftStore, restored: Result<Draft>, photos: LocalPhoto, community: SocialRepository, seed: () -> Unit,
    library: DraftLibrary, selectedDraft: String, penButton: PenButtonController,
    selectDraft: (String?) -> Unit, togglePenOnly: (Boolean, Boolean) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    var draft by remember { mutableStateOf(restored.getOrDefault(Draft())) }
    var photo by remember { mutableStateOf<Bitmap?>(null) }
    var sketch by remember { mutableStateOf<Bitmap?>(null) }
    var traceOverlay by remember(photo) { mutableStateOf<Bitmap?>(null) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val studioSettings = remember(context) { context.getSharedPreferences("studio_settings", Context.MODE_PRIVATE) }
    var lastBrush by remember(studioSettings) {
        val saved = studioSettings.getString(LAST_BRUSH_PREF, null)
        mutableStateOf(BrushTool.entries.firstOrNull { it.name == saved && !it.isTemporaryTool } ?: BrushTool.Ballpoint)
    }
    var temporaryTool by rememberSaveable { mutableStateOf<BrushTool?>(null) }
    val tool = temporaryTool ?: lastBrush
    val startBrushSetting = remember(studioSettings) {
        studioSettings.savedBrushSetting(lastBrush) ?: defaultBrushSetting(lastBrush)
    }
    val brushSizes = BRUSH_SIZE_RANGE
    val sizeSlider = rememberSaveable(saver = SliderState.Saver(onValueChangeFinished = null, valueRange = brushSizes)) {
        SliderState(value = startBrushSetting.size, steps = 9, valueRange = brushSizes)
    }
    val opacitySlider = rememberSaveable(saver = SliderState.Saver(onValueChangeFinished = null, valueRange = BRUSH_OPACITY_RANGE)) {
        SliderState(value = startBrushSetting.opacity, steps = 99)
    }
    val penOnly = LocalPenOnly.current
    var showPenHoverCursor by remember(studioSettings) {
        mutableStateOf(studioSettings.getBoolean(PEN_HOVER_CURSOR_PREF, true))
    }
    var color by rememberSaveable { mutableIntStateOf(studioPalette.first().second) }
    val colorSettings = remember(context) { context.getSharedPreferences("studio_colors", Context.MODE_PRIVATE) }
    var recentColors by remember(colorSettings) {
        mutableStateOf(colorSettings.getString("recent", "").orEmpty().split(',')
            .mapNotNull(String::toIntOrNull).distinct().take(RECENT_INK_LIMIT))
    }
    val drawingInput = remember { MutableStateFlow(false) }
    val drawingGesture by drawingInput.collectAsState()
    var redo by remember { mutableStateOf<List<IndexedValue<Stroke>>>(emptyList()) }
    var selectedLayerId by rememberSaveable { mutableStateOf(draft.layers.last { !it.isGroup }.id) }
    var showLayers by rememberSaveable { mutableStateOf(true) }
    var focusCanvas by rememberSaveable { mutableStateOf(false) }
    var showPenModeDialog by rememberSaveable { mutableStateOf(false) }
    var pinAppOnEntry by remember(studioSettings) { mutableStateOf(studioSettings.getBoolean("pin_pen_mode", false)) }
    var allowZoom by remember(studioSettings) { mutableStateOf(studioSettings.getBoolean("pen_zoom", true)) }
    var allowPan by remember(studioSettings) { mutableStateOf(studioSettings.getBoolean("pen_pan", true)) }
    var blockFingerGestures by remember(studioSettings) { mutableStateOf(studioSettings.getBoolean("pen_block_all_touch", false)) }
    var screenPaper by remember { mutableStateOf(CanvasDimensions(720, 720)) }
    var hasScreenPaper by remember { mutableStateOf(false) }
    var showCanvasSizes by rememberSaveable { mutableStateOf(false) }
    var showReferenceOpacity by rememberSaveable { mutableStateOf(false) }
    var showBrushControls by rememberSaveable { mutableStateOf(true) }
    var brushTabX by rememberSaveable { mutableFloatStateOf(0f) }
    var brushTabY by rememberSaveable { mutableFloatStateOf(0f) }
    var showSketchWeight by rememberSaveable { mutableStateOf(false) }
    var showTraceControls by rememberSaveable { mutableStateOf(false) }
    var availableUpdate by remember { mutableStateOf<AppUpdate?>(null) }
    var showBrushPicker by rememberSaveable { mutableStateOf(false) }
    var showRgbPicker by rememberSaveable { mutableStateOf(false) }
    var showPenWheel by rememberSaveable { mutableStateOf(false) }
    var showPenButtonOptions by rememberSaveable { mutableStateOf(false) }
    var singlePenAction by remember(studioSettings) {
        mutableStateOf(readPenButtonAction(studioSettings, PenButtonGesture.Single))
    }
    var doublePenAction by remember(studioSettings) {
        mutableStateOf(readPenButtonAction(studioSettings, PenButtonGesture.Double))
    }
    var triplePenAction by remember(studioSettings) {
        mutableStateOf(readPenButtonAction(studioSettings, PenButtonGesture.Triple))
    }
    var holdPenAction by remember(studioSettings) {
        mutableStateOf(readPenButtonAction(studioSettings, PenButtonGesture.Hold))
    }
    var renamingLayer by remember { mutableStateOf<InkLayer?>(null) }
    var deletingLayer by remember { mutableStateOf<InkLayer?>(null) }
    var stylingLayer by remember { mutableStateOf<InkLayer?>(null) }
    var groupingLayer by remember { mutableStateOf<InkLayer?>(null) }
    var mergingLayer by remember { mutableStateOf<Pair<InkLayer, Boolean>?>(null) }
    var mergeUndo by remember { mutableStateOf<Pair<Draft, String>?>(null) }
    var mergeRedo by remember { mutableStateOf<Pair<Draft, String>?>(null) }
    val selectedLayer = draft.layers.firstOrNull { it.id == selectedLayerId } ?: draft.layers.last { !it.isGroup }
    val selectedInkIndex = draft.strokes.indexOfLast { it.layerId == selectedLayer.id }
    val selectedRedo = redo.lastOrNull { it.value.layerId == selectedLayer.id }
    var automaticRecording by remember(studioSettings) {
        mutableStateOf(studioSettings.getBoolean("automatic_recording", true))
    }
    var recordFrom by rememberSaveable { mutableIntStateOf(NO_RECORDING) }
    var preparingTimeLapse by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var video by rememberSaveable { mutableStateOf<String?>(null) }
    var recordingPreview by rememberSaveable { mutableStateOf<String?>(null) }
    var previewSaveError by rememberSaveable { mutableStateOf<String?>(null) }
    val recordingPreviews = remember(context) { File(context.cacheDir, "recording-previews") }
    var captionDialog by remember { mutableStateOf(false) }
    var showingDrafts by rememberSaveable { mutableStateOf(false) }
    var lessonVideo by rememberSaveable { mutableStateOf(false) }
    var clearDialog by remember { mutableStateOf(false) }
    var lesson by rememberSaveable { mutableStateOf(false) }
    var step by rememberSaveable { mutableIntStateOf(3) }
    var playing by rememberSaveable { mutableStateOf(false) }
    var posts by remember { mutableStateOf<List<Post>>(emptyList()) }

    fun notify(message: String) { scope.launch { snack.showSnackbar(message) } }
    fun selectTool(next: BrushTool) {
        if (next != tool) {
            studioSettings.saveBrushSetting(tool, brushSetting(sizeSlider.value, opacitySlider.value))
        }
        temporaryTool = next.takeIf { it.isTemporaryTool }
        if (!next.isTemporaryTool && lastBrush != next) {
            lastBrush = next
            studioSettings.edit().putString(LAST_BRUSH_PREF, next.name).apply()
        }
        val saved = studioSettings.savedBrushSetting(next) ?: defaultBrushSetting(next)
        sizeSlider.value = saved.size
        opacitySlider.value = saved.opacity
    }
    LaunchedEffect(tool, sizeSlider.value, opacitySlider.value) {
        studioSettings.saveBrushSetting(tool, brushSetting(sizeSlider.value, opacitySlider.value))
    }
    fun chooseInk(ink: Int) {
        color = ink
        val updated = (listOf(ink) + recentColors.filterNot { it == ink }).take(RECENT_INK_LIMIT)
        if (updated != recentColors) {
            recentColors = updated
            colorSettings.edit().putString("recent", updated.joinToString(",")).apply()
        }
    }
    fun autosave(next: Draft) {
        mergeUndo = null
        mergeRedo = null
        draft = next
        store.autosave(next) { error ->
            notify("Draft could not be saved: ${error.localizedMessage.orEmpty()}")
        }
    }
    suspend fun save(next: Draft): Boolean {
        return try {
            withContext(Dispatchers.IO + NonCancellable) { store.save(next) }
            mergeUndo = null
            mergeRedo = null
            draft = next
            true
        } catch (error: CancellationException) {
            throw error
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
    LaunchedEffect(hasScreenPaper, draft.canvasWidth, draft.canvasHeight) {
        if (hasScreenPaper && (draft.canvasWidth == 0 || draft.canvasHeight == 0)) {
            val savedWidth = studioSettings.getInt("default_canvas_width", 0)
            val savedHeight = studioSettings.getInt("default_canvas_height", 0)
            val next = if (draft.strokes.isEmpty() && !draft.hasPhoto && draft.guide.isEmpty() &&
                savedWidth in 1..MAX_CANVAS_DIMENSION && savedHeight in 1..MAX_CANVAS_DIMENSION) {
                CanvasDimensions(savedWidth, savedHeight)
            } else screenPaper
            autosave(draft.resizePaper(next))
        }
    }
    LaunchedEffect(Unit) {
        if (restored.isFailure) notify("The saved draft could not be opened.")
        try {
            if (draft.hasPhoto) {
                val reference = withContext(Dispatchers.IO) { photos.restore() }
                if (draft.hasPhoto && photo == null) {
                    photo = reference
                    if (reference == null) notify("The saved reference could not be opened.")
                    else if (draft.sketch) {
                        val weight = draft.sketchWeight
                        val restoredSketch = withContext(Dispatchers.Default) { makeSketch(reference, weight) }
                        if (photo === reference && draft.sketch && draft.sketchWeight == weight) sketch = restoredSketch
                    }
                }
            }
            posts = withContext(Dispatchers.IO) { seed(); community.feed() }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            notify(error.localizedMessage ?: "Could not restore app data.")
        }
    }
    LaunchedEffect(photo, draft.traceLines) {
        val reference = photo ?: return@LaunchedEffect
        if (!draft.traceLines || traceOverlay != null) return@LaunchedEffect
        try {
            val generated = withContext(Dispatchers.Default) { makeTraceLines(reference, draft.traceWeight, draft.traceDetail) }
            if (photo !== reference || !draft.traceLines) return@LaunchedEffect
            if (generated == null) {
                autosave(draft.copy(traceLines = false))
                notify("No clear outlines were found in this photo.")
            } else {
                traceOverlay = generated
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (photo === reference && draft.traceLines) {
                autosave(draft.copy(traceLines = false))
                notify(error.localizedMessage ?: "Could not create trace lines.")
            }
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
            if (save(draft.copy(hasPhoto = true, sketch = false, guide = "", traceLines = false,
                referenceVisible = true, referenceOpacity = 1f,
                referenceWidth = draft.dimensions.widthFraction, referenceHeight = draft.dimensions.heightFraction))) {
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
            val source = draft
            withContext(Dispatchers.IO) {
                val data = encodeInk(source)
                requireNotNull(context.contentResolver.openOutputStream(uri)).use { it.write(data) }
            }
        }
    }
    fun applySketch(weight: Float, bitmap: Bitmap) {
        sketch = bitmap
        autosave(draft.copy(sketch = true, sketchWeight = weight, referenceVisible = true))
    }
    fun updateSketch(weight: Float) {
        val reference = photo ?: return
        operation {
            val result = withContext(Dispatchers.Default) { makeSketch(reference, weight) }
            applySketch(weight, result)
        }
    }

    fun beginGuide(item: Lesson, animate: Boolean) = operation {
        if (save(draft.copy(guide = item.art, hasPhoto = false, sketch = false, traceLines = false,
            referenceVisible = true, referenceOpacity = 1f,
            referenceWidth = draft.dimensions.widthFraction, referenceHeight = draft.dimensions.heightFraction))) {
            withContext(Dispatchers.IO) { photos.delete() }
            photo = null
            sketch = null
            lesson = animate
            step = if (animate) 1 else 3
            playing = animate
            tab = 0
        }
    }
    fun previewTimeLapse(
        stopRecording: Boolean = false,
        saveImmediately: Boolean = false,
        afterSaved: (() -> Unit)? = null
    ) {
        if (busy || preparingTimeLapse || recordingPreview != null) return
        val session = if (stopRecording) recordFrom else AUTOMATIC_RECORDING
        val source = draft
        val captured = source.recordingInk(session)
        if (stopRecording) recordFrom = NO_RECORDING
        if (captured.none { it.points.isNotEmpty() }) {
            if (afterSaved != null) afterSaved()
            else notify("Draw on a visible layer to make a time-lapse.")
            return
        }
        preparingTimeLapse = true
        // When switching drafts, finish saving before allowing any more edits or disposing this studio.
        if (afterSaved != null) busy = true
        scope.launch {
            var temporary: File? = null
            var kept = false
            var rendered = false
            try {
                withContext(Dispatchers.IO) {
                    recordingPreviews.mkdirs()
                    temporary = File.createTempFile(
                        "pencilsDown-time-lapse-${System.currentTimeMillis()}-",
                        ".mp4", recordingPreviews
                    )
                }
                val output = requireNotNull(temporary)
                exportInkVideo(captured, output, source.layers, drawingInput, source.dimensions)
                rendered = true
                if (saveImmediately) {
                    video = saveInkRecording(context, output).toString()
                    notify(if (android.os.Build.VERSION.SDK_INT >= 29) {
                        "Time-lapse saved to Movies/pencilsDown"
                    } else {
                        "Time-lapse saved in pencilsDown"
                    })
                    afterSaved?.invoke()
                } else {
                    previewSaveError = null
                    recordingPreview = output.name
                    kept = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (saveImmediately && rendered && temporary?.isFile == true) {
                    // Keep the playable video if publishing failed; the user can retry saving it.
                    previewSaveError = error.localizedMessage ?: "The automatic save failed."
                    recordingPreview = temporary?.name
                    kept = true
                } else {
                    if (stopRecording && recordFrom == NO_RECORDING) recordFrom = session
                    notify(error.localizedMessage ?: "Could not prepare the time-lapse.")
                }
            } finally {
                preparingTimeLapse = false
                if (afterSaved != null) busy = false
                if (!kept) temporary?.delete()
            }
        }
    }

    fun finishRecording(afterSaved: (() -> Unit)? = null) =
        previewTimeLapse(stopRecording = true, saveImmediately = true, afterSaved = afterSaved)

    fun switchDraft(id: String?) {
        val open = {
            runCatching { selectDraft(id) }.onFailure {
                notify(if (id == null) "Could not create a draft." else "Could not open the draft.")
            }
            Unit
        }
        if (recordFrom == AUTOMATIC_RECORDING) finishRecording(open) else open()
    }

    val recording = recordFrom != NO_RECORDING
    val manualRecording = recordFrom >= 0
    val canEditHistory = !busy && !manualRecording && !selectedLayer.isGroup && !draft.layers.isLocked(selectedLayer.id)
    val canUndo = (!busy && !manualRecording && mergeUndo != null) || (canEditHistory && selectedInkIndex >= 0)
    val canRedo = (!busy && !manualRecording && mergeRedo != null) || (canEditHistory && selectedRedo != null)
    val inkByLayer = remember(draft.strokes) { draft.strokes.groupBy(Stroke::layerId) }
    val hasVisibleInk = remember(draft.layers, inkByLayer) {
        draft.layers.visibleLeaves().any { it.id in inkByLayer }
    }

    fun undoMerge() {
        if (busy || manualRecording) return
        val (before, selection) = mergeUndo ?: return
        val after = draft to selectedLayerId
        autosave(before)
        mergeRedo = after
        selectedLayerId = selection
        redo = emptyList()
    }

    fun redoMerge() {
        if (busy || manualRecording) return
        val (after, selection) = mergeRedo ?: return
        val before = draft to selectedLayerId
        autosave(after)
        mergeUndo = before
        selectedLayerId = selection
        redo = emptyList()
    }

    fun undoStroke() {
        // Read the current ink and layer here instead of the indexes captured by the last
        // composition, so a second undo cannot remove at an index the list no longer has.
        if (busy || manualRecording) return
        if (mergeUndo != null) { undoMerge(); return }
        val layer = draft.layers.firstOrNull { it.id == selectedLayerId } ?: return
        if (layer.isGroup || draft.layers.isLocked(layer.id)) return
        val (strokes, entry) = removeLastStroke(draft.strokes, layer.id) ?: return
        autosave(draft.copy(strokes = strokes))
        redo = redo + entry
    }

    fun redoStroke() {
        if (busy || manualRecording) return
        if (mergeRedo != null) { redoMerge(); return }
        val layer = draft.layers.firstOrNull { it.id == selectedLayerId } ?: return
        if (layer.isGroup || draft.layers.isLocked(layer.id)) return
        val entryIndex = redo.indexOfLast { it.value.layerId == layer.id }
        if (entryIndex < 0) return
        val entry = redo[entryIndex]
        autosave(draft.copy(strokes = insertRedoStroke(draft.strokes, entry)))
        redo = redo.filterIndexed { index, _ -> index != entryIndex }
    }

    fun toggleReference() {
        if (!draft.hasPhoto && draft.guide.isEmpty()) {
            notify("Import a reference image first.")
            return
        }
        if (!busy) autosave(draft.toggleReferenceVisibility())
    }

    fun toggleSketch() {
        if (photo == null) {
            notify("Import a photo before showing a sketch.")
            return
        }
        if (sketch == null) {
            if (busy) {
                notify("Wait for the current action to finish.")
                return
            }
            updateSketch(draft.sketchWeight)
            return
        }
        autosave(draft.copy(sketch = !draft.sketch, referenceVisible = true))
    }

    fun toggleTrace() {
        if (photo == null) {
            notify("Import a photo before making trace lines.")
            return
        }
        if (busy) {
            notify("Wait for the current action to finish.")
            return
        }
        autosave(draft.copy(traceLines = !draft.traceLines))
    }

    fun cyclePen() {
        val current = penWheelBrushes.indexOf(lastBrush).coerceAtLeast(0)
        selectTool(penWheelBrushes[(current + 1) % penWheelBrushes.size])
    }

    fun setPenButtonAction(gesture: PenButtonGesture, action: PenButtonAction) {
        savePenButtonAction(studioSettings, gesture, action)
        when (gesture) {
            PenButtonGesture.Single -> singlePenAction = action
            PenButtonGesture.Double -> doublePenAction = action
            PenButtonGesture.Triple -> triplePenAction = action
            PenButtonGesture.Hold -> holdPenAction = action
        }
    }

    val penButtonHandler = rememberUpdatedState<(PenButtonGesture) -> Unit> { gesture ->
        if (showPenWheel) {
            showPenWheel = false
            return@rememberUpdatedState
        }
        val action = when (gesture) {
            PenButtonGesture.Single -> singlePenAction
            PenButtonGesture.Double -> doublePenAction
            PenButtonGesture.Triple -> triplePenAction
            PenButtonGesture.Hold -> holdPenAction
        }
        when (action) {
            PenButtonAction.None -> Unit
            PenButtonAction.ToggleSketch -> toggleSketch()
            PenButtonAction.ToggleReference -> toggleReference()
            PenButtonAction.ToggleTrace -> toggleTrace()
            PenButtonAction.NextBrush -> cyclePen()
            PenButtonAction.PenWheel -> showPenWheel = true
            PenButtonAction.Undo -> undoStroke()
            PenButtonAction.Eraser -> selectTool(BrushTool.Eraser)
            PenButtonAction.TogglePenOnly -> if (penOnly) togglePenOnly(false, false) else showPenModeDialog = true
        }
    }
    DisposableEffect(penButton) {
        penButton.onGesture = { gesture -> penButtonHandler.value(gesture) }
        onDispose {
            penButton.onGesture = null
            penButton.cancel()
        }
    }

    fun addLayer(group: Boolean = false) {
        if (busy || manualRecording) return
        val (next, layer) = draft.newLayer(selectedLayerId, group)
        autosave(next)
        selectedLayerId = layer.id
    }

    fun updateLayer(id: String, change: (InkLayer) -> InkLayer) {
        if (busy) return
        autosave(draft.copy(layers = draft.layers.map { if (it.id == id) change(it) else it }))
    }

    fun moveLayer(layer: InkLayer, change: Int) {
        if (busy || manualRecording) return
        draft.moveLayer(layer.id, change)?.let(::autosave)
    }

    fun mergeLayers(layer: InkLayer, groupOnly: Boolean) {
        if (busy || manualRecording) return
        val plan = draft.mergePlan(layer.id, groupOnly) ?: return
        val before = draft
        val previousSelection = selectedLayerId
        operation("Layers merged") {
            val png = withContext(Dispatchers.Default) { rasterizeMerge(before, plan) }
            check(draft == before) { "The drawing changed during merge; try again." }
            val (next, merged) = before.finishMerge(plan, png)
            autosave(next)
            mergeUndo = before to previousSelection
            selectedLayerId = merged.id
            redo = emptyList()
        }
    }

    BackHandler(enabled = penOnly || tab != 0 || focusCanvas || showLayers) {
        when {
            penOnly -> togglePenOnly(false, false)
            tab != 0 -> tab = 0
            focusCanvas -> focusCanvas = false
            showLayers -> showLayers = false
            else -> Unit
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack, Modifier.padding(bottom = if (tab == 0) 50.dp else 0.dp)) },
        bottomBar = {
            if (tab != 0) {
                NavigationBar {
                    val destinations = listOf("Draw" to StudioGlyph.Brush, "Explore" to StudioGlyph.Browse,
                        "Community" to StudioGlyph.Community)
                    destinations.forEachIndexed { index, item ->
                        NavigationBarItem(selected = tab == index, onClick = { tab = index },
                            icon = { StudioIcon(item.second) }, label = { Text(item.first) })
                    }
                }
            }
        }
    ) { insets ->
        val screen = Modifier.padding(insets).fillMaxSize()
        if (tab == 0) {
            Column(screen.background(StudioMat)) {
                StudioHeader(
                    canUndo = canUndo, canRedo = canRedo, canOpenDrafts = !busy && !manualRecording && !preparingTimeLapse && recordingPreview == null,
                    layersOpen = showLayers && !focusCanvas, focused = focusCanvas,
                    openDrafts = { showingDrafts = true }, undo = ::undoStroke, redo = ::redoStroke,
                    toggleLayers = {
                        if (focusCanvas) {
                            focusCanvas = false
                            showLayers = true
                        } else {
                            showLayers = !showLayers
                        }
                    },
                    toggleFocus = { focusCanvas = !focusCanvas }
                ) { close ->
                    StudioMenuItem(if (showPenHoverCursor) "Hide pen hover cursor" else "Show pen hover cursor", close) {
                        showPenHoverCursor = !showPenHoverCursor
                        studioSettings.edit().putBoolean(PEN_HOVER_CURSOR_PREF, showPenHoverCursor).apply()
                    }
                    StudioMenuItem("Pen button gestures", close) { showPenButtonOptions = true }
                    StudioMenuItem("Check for updates", close, !busy) {
                        operation {
                            val update = withContext(Dispatchers.IO) { AppUpdates.check() }
                            if (update == null) notify("pencilsDown is up to date.")
                            else availableUpdate = update
                        }
                    }
                    StudioMenuItem("Canvas size", close, !busy && !manualRecording && !preparingTimeLapse) { showCanvasSizes = true }
                    StudioMenuItem(if (draft.drawingVisible) "Hide drawing marks" else "Show drawing marks", close, !busy) {
                        autosave(draft.copy(drawingVisible = !draft.drawingVisible))
                    }
                    StudioMenuItem("Automatic recording", close,
                        enabled = !busy && !preparingTimeLapse && recordingPreview == null,
                        checked = automaticRecording) {
                        automaticRecording = !automaticRecording
                        studioSettings.edit().putBoolean("automatic_recording", automaticRecording).apply()
                        if (!automaticRecording && recordFrom == AUTOMATIC_RECORDING) finishRecording()
                    }
                    StudioMenuItem("New drawing", close, !busy && !manualRecording && !preparingTimeLapse && recordingPreview == null) {
                        switchDraft(null)
                    }
                    HorizontalDivider()
                    StudioMenuItem("Save drawing", close, !busy && hasVisibleInk) {
                        saveDrawing.launch("pencilsDown-drawing.png")
                    }
                    StudioMenuItem("Preview time-lapse", close, !busy && !manualRecording && !preparingTimeLapse && recordingPreview == null && hasVisibleInk) {
                        previewTimeLapse()
                    }
                    StudioMenuItem("Post locally", close, !busy && hasVisibleInk) { captionDialog = true }
                    if (draft.sketch && sketch != null) {
                        StudioMenuItem("Share sketch", close, !busy) {
                            val image = requireNotNull(sketch)
                            operation {
                                val file = withContext(Dispatchers.IO) {
                                    File.createTempFile("sketch-", ".png", exports(context)).also { result ->
                                        result.outputStream().use { check(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                                    }
                                }
                                share(context, file, "image/png")
                            }
                        }
                    }
                    video?.let { recordedUri ->
                        StudioMenuItem("Share video", close, !busy) {
                            operation { share(context, android.net.Uri.parse(recordedUri), "video/mp4") }
                        }
                        StudioMenuItem("Save video copy", close, !busy) {
                            download.launch("pencilsDown-drawing.mp4")
                        }
                    }
                    HorizontalDivider()
                    StudioMenuItem("Clear layer", close, canEditHistory && selectedInkIndex >= 0) { clearDialog = true }
                }

                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds().onSizeChanged {
                    if (it.width > 0 && it.height > 0) {
                        screenPaper = fitScreenDimensions(it.width, it.height)
                        hasScreenPaper = true
                    }
                }) {
                    val railHeight = (maxHeight - 16.dp).coerceAtLeast(0.dp)
                    DrawingPad(
                        modifier = Modifier.fillMaxSize(),
                        draft = draft, inkByLayer = inkByLayer, step = if (lesson) step else 3,
                        reference = if (draft.sketch) sketch else photo,
                        referenceAlpha = if (draft.sketch) SKETCH_GUIDE_ALPHA else 255,
                        trace = traceOverlay,
                        ink = color, brush = sizeSlider.value,
                        enabled = !busy && draft.drawingVisible && !selectedLayer.isGroup && draft.layers.isVisible(selectedLayer.id) && !draft.layers.isLocked(selectedLayer.id),
                        layer = selectedLayer, tool = tool, penOnly = penOnly, showPenHoverCursor = showPenHoverCursor,
                        opacity = if (tool == BrushTool.FadeMarks) opacitySlider.value.coerceAtLeast(0.01f) else opacitySlider.value,
                        busy = busy, recording = recording, preparingTimeLapse = preparingTimeLapse,
                        preparingTraceLines = draft.traceLines && photo != null && traceOverlay == null,
                        focused = focusCanvas,
                        allowZoom = allowZoom, allowPan = allowPan, blockFingerGestures = blockFingerGestures,
                        onGestureActive = { drawingInput.value = it },
                        onStroke = { stroke ->
                            val leavesMark = when {
                                stroke.tool == BrushTool.FadeMarks -> stroke.opacity > 0f && draft.strokes.any { it.layerId == stroke.layerId && it.tool != BrushTool.FadeMarks }
                                stroke.tool.dragsInk -> stroke.points.size > 1 && stroke.opacity > 0f
                                else -> true
                            }
                            if (leavesMark && !busy && draft.layers.any { it.id == stroke.layerId && !it.isGroup } && draft.layers.isVisible(stroke.layerId) && !draft.layers.isLocked(stroke.layerId)) {
                                recordFrom = recordingAfterStroke(recordFrom, automaticRecording)
                                autosave(draft.copy(strokes = draft.strokes + stroke))
                                redo = emptyList()
                            }
                        }
                    )
                    if (!focusCanvas) {
                        val brushPosition = Modifier.align(Alignment.CenterStart).padding(start = 6.dp).excludePenGestures()
                        if (showBrushControls) {
                            BrushControls(sizeSlider, opacitySlider, color, railHeight,
                                setInk = ::chooseInk, openRgb = { showRgbPicker = true },
                                hide = { showBrushControls = false },
                                modifier = brushPosition, fading = tool == BrushTool.FadeMarks)
                        } else {
                            val density = LocalDensity.current
                            val startX = with(density) { 6.dp.toPx() }
                            val boxSize = with(density) { 48.dp.toPx() }
                            val maxX = (with(density) { maxWidth.toPx() } - boxSize).coerceAtLeast(0f)
                            val maxY = (with(density) { maxHeight.toPx() } - boxSize).coerceAtLeast(0f)
                            val centerY = maxY / 2f
                            Surface(
                                Modifier.align(Alignment.TopStart)
                                    .offset {
                                        IntOffset(
                                            (startX + brushTabX).coerceIn(0f, maxX).roundToInt(),
                                            (centerY + brushTabY).coerceIn(0f, maxY).roundToInt()
                                        )
                                    }
                                    .excludePenGestures()
                                    .pointerInput(startX, maxX, centerY) {
                                        detectDragGestures { change, drag ->
                                            change.consume()
                                            brushTabX = (brushTabX + drag.x).coerceIn(-startX, maxX - startX)
                                            brushTabY = (brushTabY + drag.y).coerceIn(-centerY, centerY)
                                        }
                                    },
                                shape = RoundedCornerShape(11.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 4.dp
                            ) {
                                StudioIconButton(StudioGlyph.Settings,
                                    "Show brush controls. Drag to move.", { showBrushControls = true })
                            }
                        }
                        if (showLayers) {
                            LayerPanel(
                                draft = draft, inkByLayer = inkByLayer, selectedId = selectedLayer.id,
                                busy = busy, recording = manualRecording,
                                close = { showLayers = false }, select = { selectedLayerId = it },
                                add = { addLayer() }, addGroup = { addLayer(true) },
                                toggleVisibility = { layer -> updateLayer(layer.id) { it.copy(visible = !it.visible) } },
                                toggleLock = { layer -> updateLayer(layer.id) { it.copy(locked = !it.locked) } },
                                toggleExpanded = { layer -> updateLayer(layer.id) { it.copy(expanded = !it.expanded) } },
                                move = ::moveLayer, rename = { renamingLayer = it }, delete = { deletingLayer = it },
                                editStyle = { stylingLayer = it }, changeGroup = { groupingLayer = it },
                                merge = { layer, group -> mergingLayer = layer to group }, canUndoMerge = mergeUndo != null,
                                undoMerge = ::undoMerge,
                                modifier = Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 6.dp)
                                    .heightIn(max = (railHeight - 40.dp).coerceAtLeast(0.dp)).excludePenGestures()
                            )
                        }
                    }

                }

                if (lesson) {
                    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(listOf("Draw the center", "Add six petals", "Finish with the stem and leaf")[step - 1])
                            TextButton(onClick = {
                                if (step == 3 && !playing) { step = 1; playing = true } else playing = !playing
                            }) { Text(if (playing) "Pause" else if (step == 3) "Replay" else "Play") }
                            TextButton(onClick = { step++ }, enabled = step < 3) { Text("Next step") }
                            TextButton(onClick = { playing = false; lessonVideo = true }) { Text("Watch video") }
                        }
                    }
                }

                StudioCommandStrip(buttonCount = 8) {
                    val painting = temporaryTool == null
                    StudioIconButton(lastBrush.icon, if (painting) "Brushes" else "Return to ${lastBrush.label}",
                        { if (painting) showBrushPicker = true else selectTool(lastBrush) }, active = painting)
                    StudioIconButton(StudioGlyph.Eraser, "Eraser", { selectTool(BrushTool.Eraser) },
                        active = tool == BrushTool.Eraser)
                    StudioIconButton(StudioGlyph.Smudge, "Smudge", { selectTool(BrushTool.Smudge) },
                        active = tool == BrushTool.Smudge)
                    StudioIconButton(StudioGlyph.FadeMarks, "Fade existing marks", {
                        selectTool(if (tool == BrushTool.FadeMarks) lastBrush else BrushTool.FadeMarks)
                    }, active = tool == BrushTool.FadeMarks)
                    StudioIconButton(StudioGlyph.Pen, if (penOnly) "Exit Pen mode" else "Enter Pen mode",
                        { if (penOnly) togglePenOnly(false, false) else showPenModeDialog = true }, active = penOnly)
                    StudioPopup(anchor = { open -> StudioIconButton(StudioGlyph.Guide, "Photo and guide tools", open) }) { close ->
                        StudioMenuItem("Import photo", close, !busy) { picker.launch("image/*") }
                        if (draft.hasPhoto || draft.guide.isNotEmpty()) {
                            StudioMenuItem(if (draft.referenceVisible) "Hide reference image" else "Show reference image", close, !busy) {
                                toggleReference()
                            }
                            StudioMenuItem("Reference opacity", close, !busy && draft.hasPhoto) { showReferenceOpacity = true }
                        }
                        if (photo != null) {
                            run {
                                StudioMenuItem(if (draft.sketch) "Show photo" else "Make sketch", close, !busy) {
                                    if (draft.sketch) autosave(draft.copy(sketch = false, referenceVisible = true)) else updateSketch(draft.sketchWeight)
                                }
                                if (draft.sketch) {
                                    StudioMenuItem("Sketch line thickness", close, !busy && sketch != null) {
                                        showSketchWeight = true
                                    }
                                }
                            }
                            val traceAction = when {
                                draft.traceLines -> "Hide trace lines"
                                traceOverlay != null -> "Show trace lines"
                                else -> "Create trace lines"
                            }
                            StudioMenuItem(traceAction, close, !busy) {
                                if (!busy) autosave(draft.copy(traceLines = !draft.traceLines))
                            }
                            if (draft.traceLines && traceOverlay != null) {
                                StudioMenuItem("Trace line detail and opacity", close, !busy) {
                                    showTraceControls = true
                                }
                            }
                        }
                        if (draft.hasPhoto || draft.guide.isNotEmpty()) {
                            StudioMenuItem("Remove guide", close, !busy) {
                                operation {
                                    if (save(draft.copy(hasPhoto = false, sketch = false, guide = "", traceLines = false))) {
                                        withContext(Dispatchers.IO) { photos.delete() }
                                        photo = null
                                        sketch = null
                                        lesson = false
                                        playing = false
                                    }
                                }
                            }
                        }
                    }
                    StudioIconButton(
                        if (recording) StudioGlyph.Stop else StudioGlyph.Record,
                        if (recording) "Stop and save recording" else "Start recording",
                        { if (recording) finishRecording() else recordFrom = if (automaticRecording) AUTOMATIC_RECORDING else draft.strokes.size },
                        active = recording, enabled = !busy && !preparingTimeLapse && recordingPreview == null
                    )
                    StudioPopup(anchor = { open -> StudioIconButton(StudioGlyph.Browse, "Browse", open) }) { close ->
                        StudioMenuItem("Explore", close) { tab = 1 }
                        StudioMenuItem("Community", close) { tab = 2 }
                    }
                }
            }
        } else {
            val scroll = rememberScrollState()
            LaunchedEffect(tab) { scroll.scrollTo(0) }
            Column(screen.verticalScroll(scroll).padding(horizontal = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Spacer(Modifier.height(4.dp))
                Column {
                    Text("pencilsDown", style = MaterialTheme.typography.headlineLarge,
                        fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.primary)
                    Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (tab == 1) {
                    LessonGroup("Coloring books", coloring, !busy) { beginGuide(it, false) }
                    LessonGroup("Templates", templates, !busy) { beginGuide(it, false) }
                    LessonGroup("Live Drawing", followAlong, !busy) { beginGuide(it, true) }
                    LessonGroup("Drawing challenge", challenges, !busy) { beginGuide(it, false); notify(it.description) }
                    Button(enabled = !busy, onClick = { picker.launch("image/*"); tab = 0 }) { Text("Photo Drawing") }
                } else {
                    Text("Trending Works", style = MaterialTheme.typography.headlineSmall)
                    OutlinedButton(onClick = {
                        try {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GALLERY_URL)))
                        } catch (_: android.content.ActivityNotFoundException) {
                            notify("No browser is available.")
                        }
                    }) { Text("Open public gallery") }
                    Text("Community preview · saved on this device", style = MaterialTheme.typography.bodyMedium)
                    for (post in posts) key(post.id) {
                        PostCard(post, !busy, community::loadArtwork,
                            like = { social { community.toggleLike(post.id) } },
                            follow = { social { community.toggleFollow(post.author) } },
                            comment = { message -> social { community.comment(post.id, message) } })
                    }
                }
                Spacer(Modifier.height(18.dp))
            }
        }
    }
    val currentTrace = traceOverlay
    val tracePhoto = photo
    if (showTraceControls && draft.traceLines && tracePhoto != null && currentTrace != null) {
        TraceControlsDialog(tracePhoto, currentTrace, draft.traceWeight, draft.traceDetail, draft.traceOpacity,
            apply = { detail, alpha, bitmap ->
                traceOverlay = bitmap
                autosave(draft.copy(traceDetail = detail, traceOpacity = alpha))
                showTraceControls = false
            }, dismiss = { showTraceControls = false })
    }
    availableUpdate?.let { update ->
        StudioAlertDialog(
            onDismissRequest = { availableUpdate = null },
            title = { Text("Update to ${update.version}?") },
            text = { Text("Download the signed APK and open the Android installer. Your drafts stay intact when the signing key matches.") },
            confirmButton = { TextButton(onClick = {
                availableUpdate = null
                operation {
                    val apk = withContext(Dispatchers.IO) { AppUpdates.download(context, update) }
                    AppUpdates.install(context, apk)
                }
            }) { Text("Download and install") } },
            dismissButton = { TextButton(onClick = { availableUpdate = null }) { Text("Cancel") } }
        )
    }
    if (showBrushPicker) {
        BrushPicker(tool, select = { selectTool(it); showBrushPicker = false }, dismiss = { showBrushPicker = false })
    }
    if (showPenWheel) {
        PenWheel(lastBrush,
            choose = { selectTool(it); showPenWheel = false },
            dismiss = { showPenWheel = false })
    }
    if (showPenButtonOptions) {
        PenButtonOptions(
            actions = mapOf(
                PenButtonGesture.Single to singlePenAction,
                PenButtonGesture.Double to doublePenAction,
                PenButtonGesture.Triple to triplePenAction,
                PenButtonGesture.Hold to holdPenAction
            ),
            choose = ::setPenButtonAction,
            dismiss = { showPenButtonOptions = false }
        )
    }
    if (showRgbPicker) {
        RgbColorPicker(
            ink = color,
            recentColors = recentColors,
            choose = { chooseInk(it); showRgbPicker = false },
            dismiss = { showRgbPicker = false }
        )
    }
    recordingPreview?.takeIf { tab == 0 && !drawingGesture }?.let { filename ->
        val file = remember(filename) { File(recordingPreviews, filename) }
        if (file.isFile) {
            RecordingPreview(
                file, saving = busy, saveError = previewSaveError,
                save = {
                    previewSaveError = null
                    operation {
                        try {
                            video = saveInkRecording(context, file).toString()
                            recordingPreview = null
                            file.delete()
                            notify(if (android.os.Build.VERSION.SDK_INT >= 29) {
                                "Time-lapse saved to Movies/pencilsDown"
                            } else {
                                "Time-lapse saved in pencilsDown"
                            })
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            previewSaveError = error.localizedMessage ?: "The video could not be saved."
                        }
                    }
                },
                discard = {
                    recordingPreview = null
                    previewSaveError = null
                    file.delete()
                }
            )
        } else {
            LaunchedEffect(filename) {
                recordingPreview = null
                notify("This recording preview is no longer available.")
            }
        }
    }
    val sketchPhoto = photo
    val currentSketch = sketch
    if (showSketchWeight && draft.sketch && sketchPhoto != null && currentSketch != null) {
        SketchThicknessDialog(
            photo = sketchPhoto,
            currentSketch = currentSketch,
            currentWeight = draft.sketchWeight,
            apply = { weight, preview ->
                applySketch(weight, preview)
                showSketchWeight = false
            },
            dismiss = { showSketchWeight = false }
        )
    }
    renamingLayer?.let { layer ->
        TextDialog("Rename layer", "Name", "Rename", initial = layer.name, dismiss = { renamingLayer = null }) { name ->
            updateLayer(layer.id) { it.copy(name = name) }
            renamingLayer = null
        }
    }
    stylingLayer?.let { layer ->
        LayerStyleDialog(layer, draft.dimensions, apply = { updated ->
            updateLayer(layer.id) { updated }
            stylingLayer = null
        }, dismiss = { stylingLayer = null })
    }
    groupingLayer?.let { layer ->
        LayerGroupDialog(layer, draft.layers, choose = { parent ->
            draft.reparentLayer(layer.id, parent)?.let(::autosave)
            groupingLayer = null
        }, dismiss = { groupingLayer = null })
    }
    mergingLayer?.let { (layer, groupOnly) ->
        val plan = draft.mergePlan(layer.id, groupOnly)
        if (plan != null) {
            StudioAlertDialog(onDismissRequest = { mergingLayer = null },
                title = { Text(if (groupOnly) "Merge group?" else "Merge layers?") },
                text = {
                    Text("Combine ${plan.roots.joinToString(" + ") { it.name }} into ${plan.name}. Effects and opacity are baked into transparent ink; hidden children are omitted. Blend modes that depend on layers outside this selection may look different. Merged ink is rasterized at up to ${MERGE_MAX_EDGE}px. Undo merge is available until your next edit.")
                }, dismissButton = { TextButton(onClick = { mergingLayer = null }) { Text("Cancel") } },
                confirmButton = { TextButton(onClick = {
                    mergingLayer = null
                    mergeLayers(layer, groupOnly)
                }) { Text("Merge") } })
        }
    }
    deletingLayer?.let { layer ->
        StudioAlertDialog(onDismissRequest = { deletingLayer = null }, title = { Text("Delete ${layer.name}?") },
            text = { Text(if (layer.isGroup) "This removes the group, its layers, and their ink." else "This removes the layer and all its strokes.") },
            dismissButton = { TextButton(onClick = { deletingLayer = null }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                val ids = draft.layers.subtreeIds(layer.id)
                val next = draft.layers.filterNot { it.id in ids }
                if (next.any { !it.isGroup } && ids.none { draft.layers.isLocked(it) }) {
                    autosave(draft.copy(layers = next, strokes = draft.strokes.filterNot { it.layerId in ids }))
                    if (selectedLayerId in ids) selectedLayerId = next.last { !it.isGroup }.id
                    redo = emptyList()
                }
                deletingLayer = null
            }) { Text("Delete") } })
    }
    if (showingDrafts) {
        val entries = remember { library.list() }
        val dateFormat = remember { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT) }
        StudioAlertDialog(onDismissRequest = { showingDrafts = false }, title = { Text("Local drafts") },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    if (entries.isEmpty()) Text("Your saved drawings will appear here.")
                    for (entry in entries) {
                        TextButton(enabled = entry.id != selectedDraft, onClick = {
                            showingDrafts = false
                            switchDraft(entry.id)
                        }) {
                            Text(dateFormat.format(java.util.Date(entry.edited)) + if (entry.id == selectedDraft) " · Open" else "")
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showingDrafts = false }) { Text("Close") } })
    }
    if (lessonVideo) {
        StudioAlertDialog(onDismissRequest = { lessonVideo = false }, title = { Text("Draw a flower") },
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
    if (showCanvasSizes) {
        CanvasSizeDialog(draft.dimensions, screenPaper, apply = { size, fit ->
            autosave(draft.resizePaper(size))
            redo = emptyList()
            studioSettings.edit().putInt("default_canvas_width", if (fit) 0 else size.width)
                .putInt("default_canvas_height", if (fit) 0 else size.height).apply()
            showCanvasSizes = false
        }, dismiss = { showCanvasSizes = false })
    }
    if (showReferenceOpacity) {
        StudioAlertDialog(onDismissRequest = { showReferenceOpacity = false },
            title = { Text("Reference opacity") },
            text = {
                Column {
                    Text("${(draft.referenceOpacity * 100).roundToInt()}%")
                    Slider(draft.referenceOpacity, { autosave(draft.copy(referenceOpacity = it)) })
                }
            }, confirmButton = { TextButton(onClick = { showReferenceOpacity = false }) { Text("Done") } })
    }
    if (showPenModeDialog) {
        StudioAlertDialog(
            onDismissRequest = { showPenModeDialog = false },
            title = { Text("Enter Pen mode") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Only the stylus operates drawing and menus. Two narrow fingers can zoom or pan when the pen is away from the screen. Block all finger gestures for maximum palm rejection.")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = pinAppOnEntry, onCheckedChange = {
                            pinAppOnEntry = it
                            studioSettings.edit().putBoolean("pin_pen_mode", it).apply()
                        })
                        Text("Pin the app while drawing")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(allowZoom, { allowZoom = it; studioSettings.edit().putBoolean("pen_zoom", it).apply() }, enabled = !blockFingerGestures)
                        Text("Two-finger zoom")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(allowPan, { allowPan = it; studioSettings.edit().putBoolean("pen_pan", it).apply() }, enabled = !blockFingerGestures)
                        Text("Two-finger pan")
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(blockFingerGestures, { blockFingerGestures = it; studioSettings.edit().putBoolean("pen_block_all_touch", it).apply() })
                        Text("Block all finger gestures")
                    }
                    if (pinAppOnEntry) {
                        Text("Android may ask you to confirm screen pinning. Exit Pen mode with the on-screen pen button to unpin.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            dismissButton = { TextButton(onClick = { showPenModeDialog = false }) { Text("Cancel") } },
            confirmButton = {
                TextButton(onClick = {
                    showPenModeDialog = false
                    togglePenOnly(true, pinAppOnEntry)
                }) { Text("Start Pen mode") }
            })
    }
    if (captionDialog) {
        PostDrawingDialog(dismiss = { captionDialog = false }) { caption, nsfw ->
            captionDialog = false
            val source = draft
            social { community.publish(caption, encodeInk(source), nsfw) }
            tab = 2
        }
    }
    if (clearDialog) {
        StudioAlertDialog(onDismissRequest = { clearDialog = false }, title = { Text("Clear ${selectedLayer.name}?") },
            text = { Text("All strokes on this layer will be removed.") },
            dismissButton = { TextButton(onClick = { clearDialog = false }) { Text("Cancel") } },
            confirmButton = { TextButton(onClick = {
                autosave(draft.copy(strokes = draft.strokes.filterNot { it.layerId == selectedLayer.id }))
                redo = emptyList()
                clearDialog = false
            }) { Text("Clear layer") } })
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
    var revealed by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(post.author, fontWeight = FontWeight.Bold)
            if (post.nsfw) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("NSFW", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.Bold)
                    TextButton(onClick = { revealed = !revealed }) {
                        Text(if (revealed) "Hide drawing" else "Show drawing")
                    }
                }
            }
            if (!post.nsfw || revealed) {
                PostPreview(post, loadArtwork)
                if (post.caption.isNotBlank()) Text(post.caption)
                post.comments.forEach { Text("You · $it", style = MaterialTheme.typography.bodySmall) }
            }
            ActionRow {
                TextButton(enabled = enabled, onClick = like) { Text("${if (post.liked) "♥" else "♡"} ${post.reactions}") }
                TextButton(enabled = enabled && (!post.nsfw || revealed), onClick = { commenting = true }) { Text("Comment") }
                if (post.author != "You") TextButton(enabled = enabled, onClick = follow) {
                    Text(if (post.following) "Following" else "Follow")
                }
            }
        }
    }
    if (commenting) TextDialog("Comment on drawing", "Comment", "Send", dismiss = { commenting = false }) {
        commenting = false
        comment(it)
    }
}

@Composable
private fun PostPreview(post: Post, loadArtwork: suspend (Post) -> ByteArray?) {
    val artwork by produceState<Bitmap?>(null, post.artwork) {
        value = withContext(Dispatchers.IO) {
            try {
                loadArtwork(post)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
            } catch (_: java.io.IOException) {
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
}

@Composable
private fun PostDrawingDialog(dismiss: () -> Unit, submit: (String, Boolean) -> Unit) {
    var caption by rememberSaveable { mutableStateOf("") }
    var nsfw by rememberSaveable { mutableStateOf(false) }
    StudioAlertDialog(onDismissRequest = dismiss, title = { Text("Post your drawing") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(caption, { caption = it.take(280) }, label = { Text("Caption") })
                FilterChip(selected = nsfw, onClick = { nsfw = !nsfw }, label = { Text("NSFW") })
            }
        },
        confirmButton = { TextButton(onClick = { submit(caption.trim(), nsfw) }) { Text("Post locally") } },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}

@Composable
private fun TextDialog(title: String, label: String, action: String,
    initial: String = "", dismiss: () -> Unit, submit: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    StudioAlertDialog(onDismissRequest = dismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(280) }, label = { Text(label) }) },
        confirmButton = { TextButton(enabled = text.isNotBlank(), onClick = { submit(text.trim()) }) { Text(action) } },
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

private fun encodeInk(draft: Draft): ByteArray {
    val dimensions = draft.dimensions
    val bitmap = Bitmap.createBitmap(dimensions.width, dimensions.height, Bitmap.Config.ARGB_8888)
    val canvas = android.graphics.Canvas(bitmap)
    canvas.drawColor(PAPER)
    canvas.paperSquare(dimensions.width.toFloat(), dimensions.height.toFloat()) { paper, edge ->
        LayerStackRenderer(cachedInk = false, maxEdge = MERGE_MAX_EDGE).draw(paper, draft.layers, draft.strokes.groupBy(Stroke::layerId), edge)
    }
    return try {
        ByteArrayOutputStream().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
            it.toByteArray()
        }
    } finally {
        bitmap.recycle()
    }
}






