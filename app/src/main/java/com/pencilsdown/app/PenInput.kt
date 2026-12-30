package com.pencilsdown.app

import android.view.InputDevice
import android.view.MotionEvent
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import kotlin.math.hypot
import androidx.compose.ui.window.DialogWindowProvider

internal val LocalPenOnly = staticCompositionLocalOf { false }
internal val LocalPenTransform = staticCompositionLocalOf<PenCanvasTransform?> { null }

// Only narrow, deliberate contacts may enter the separate canvas gesture handler.
internal const val MAX_FINGER_MAJOR_DP = 64f
internal const val MAX_SECOND_FINGER_DELAY_MS = 300L
internal const val PEN_CLEAR_DELAY_MS = 750L
internal const val MIN_FINGER_SPACING_DP = 36f

internal fun isGestureFinger(tool: Int, touchMajorDp: Float, toolMajorDp: Float): Boolean =
    tool == MotionEvent.TOOL_TYPE_FINGER &&
        touchMajorDp.isFinite() && toolMajorDp.isFinite() &&
        touchMajorDp in 0f..MAX_FINGER_MAJOR_DP && toolMajorDp in 0f..MAX_FINGER_MAJOR_DP

/** Keep newly resting palms out of gestures even as the pen leaves hover range. */
internal class PenProximityGate {
    private var hovering = false
    private var lastPenTime: Long? = null

    fun hover(near: Boolean, time: Long) {
        hovering = near
        lastPenTime = time
    }

    fun contact(time: Long) {
        hovering = false
        lastPenTime = time
    }

    fun blocksFingers(time: Long): Boolean =
        hovering || lastPenTime?.let { time - it < PEN_CLEAR_DELAY_MS } == true

    fun reset() { hovering = false; lastPenTime = null }
}

/** A gesture must start with two eligible fingers, close together in time, on the paper.
 * Any extra contact or pen cancels it until all fingers are lifted. */
internal class PenGestureGate {
    private var firstId: Int? = null
    private var firstDownTime = 0L
    private var pair: Set<Int>? = null

    fun reset() { firstId = null; pair = null; firstDownTime = 0L }

    fun firstDown(id: Int, eligible: Boolean, time: Long) {
        reset()
        if (eligible) { firstId = id; firstDownTime = time }
    }

    fun secondDown(ids: Set<Int>, eligible: Boolean, time: Long): Boolean {
        val first = firstId
        firstId = null
        val accepted = first != null && ids.size == 2 && first in ids && eligible &&
            time - firstDownTime in 0..MAX_SECOND_FINGER_DELAY_MS
        pair = ids.takeIf { accepted }
        return accepted
    }

    fun move(ids: Set<Int>, eligible: Boolean): Boolean {
        if (!eligible || ids != pair) { reset(); return false }
        return pair != null
    }

    // A rejected first contact must never turn into a gesture by moving into the paper.
    fun waitingForSecond(id: Int, eligible: Boolean): Boolean {
        if (!eligible || firstId != id) reset()
        return firstId == id
    }
}

internal class PenCanvasTransform {
    var bounds: Rect? = null
    var transform: ((Float, Offset, Offset) -> Unit)? = null
    val exclusions = mutableMapOf<Any, Rect>()
    private val gate = PenGestureGate()
    private data class Sample(val center: Offset, val distance: Float)
    private var previous: Sample? = null
    private val proximity = PenProximityGate()

    fun setPenHovering(hovering: Boolean, time: Long) {
        proximity.hover(hovering, time)
        reset()
    }

    fun reset() { previous = null; gate.reset() }

    fun clearProximity() { reset(); proximity.reset() }

    fun onEvent(event: MotionEvent, density: Float) {
        if (event.hasPenContact()) {
            proximity.contact(event.eventTime)
            reset()
            return
        }
        val canvas = bounds
        if (canvas == null || transform == null || proximity.blocksFingers(event.eventTime) ||
            event.actionMasked == MotionEvent.ACTION_CANCEL ||
            event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_POINTER_UP ||
            event.pointerCount > 2) {
            reset()
            return
        }
        val points = List(event.pointerCount) { Offset(event.getX(it), event.getY(it)) }
        val fingers = (0 until event.pointerCount).all { i ->
            isGestureFinger(event.getToolType(i), event.getTouchMajor(i) / density, event.getToolMajor(i) / density)
        }
        val onPaper = points.all { point -> canvas.contains(point) && exclusions.values.none { it.contains(point) } }
        val spaced = points.size != 2 || (points[0] - points[1]).getDistance() >= MIN_FINGER_SPACING_DP * density
        val ids = (0 until event.pointerCount).map(event::getPointerId).toSet()
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            gate.firstDown(event.getPointerId(0), fingers && onPaper, event.eventTime)
            previous = null
            return
        }
        if (event.pointerCount == 1) {
            gate.waitingForSecond(event.getPointerId(0), fingers && onPaper)
            previous = null
            return
        }
        val accepted = when (event.actionMasked) {
            MotionEvent.ACTION_POINTER_DOWN -> gate.secondDown(ids, fingers && onPaper && spaced, event.eventTime)
            MotionEvent.ACTION_MOVE -> gate.move(ids, fingers && onPaper && spaced)
            else -> false
        }
        if (!accepted) { previous = null; return }
        val a = points[0]
        val b = points[1]
        val center = (a + b) / 2f - canvas.topLeft
        val distance = hypot(a.x - b.x, a.y - b.y).coerceAtLeast(1f)
        previous?.let { old ->
            if (event.actionMasked == MotionEvent.ACTION_MOVE) {
                transform?.invoke(distance / old.distance, old.center, center - old.center)
            }
        }
        previous = Sample(center, distance)
    }
}

/** Floating controls cover part of the paper but must not start a canvas gesture. */
@Composable
internal fun Modifier.excludePenGestures(): Modifier {
    val canvas = LocalPenTransform.current ?: return this
    val key = remember { Any() }
    DisposableEffect(canvas, key) {
        onDispose { canvas.exclusions.remove(key) }
    }
    return onGloballyPositioned { canvas.exclusions[key] = it.boundsInWindow() }
}

internal enum class ContactKind { Pen, Finger, Other }
internal data class Contact(val id: Int, val kind: ContactKind)
internal enum class ContactChange { Press, Move, Release, Cancel }
internal enum class TouchAction { Down, Move, Up, Cancel }
internal data class TouchDelivery(val action: TouchAction, val pointers: List<Int>, val changed: Int? = null)

internal class PenTouchSequence {
    private var delivered: Int? = null

    fun tracksPen(id: Int): Boolean = delivered == id

    fun reset() { delivered = null }

    fun advance(contacts: List<Contact>, change: ContactChange, changed: Int? = null): List<TouchDelivery> {
        val current = delivered
        if (change == ContactChange.Cancel) {
            reset()
            return current?.let { listOf(TouchDelivery(TouchAction.Cancel, listOf(it))) }.orEmpty()
        }
        // A finger or a palm must never produce a synthetic DOWN, even with another finger.
        // Only a newly pressed real stylus can start a control or drawing interaction.
        if (current == null) {
            val pen = contacts.firstOrNull { it.kind == ContactKind.Pen && it.id == changed }
            if (change != ContactChange.Press || pen == null) return emptyList()
            delivered = pen.id
            return listOf(TouchDelivery(TouchAction.Down, listOf(pen.id), pen.id))
        }
        if (change == ContactChange.Release && changed == current) {
            reset()
            return listOf(TouchDelivery(TouchAction.Up, listOf(current), current))
        }
        if (contacts.none { it.id == current && it.kind == ContactKind.Pen }) {
            reset()
            return listOf(TouchDelivery(TouchAction.Cancel, listOf(current)))
        }
        return if (change == ContactChange.Move) listOf(TouchDelivery(TouchAction.Move, listOf(current))) else emptyList()
    }
}

internal class PenInputFilter {
    private val sequence = PenTouchSequence()
    private var filtering = false
    private var downTime = 0L

    fun dispatch(event: MotionEvent, penOnly: Boolean, forward: (MotionEvent) -> Boolean): Boolean {
        if (penOnly && event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            val qualified = event.hasPenContact()
            return !qualified || forward(event)
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            filtering = penOnly
            sequence.reset()
        }
        if (!filtering && penOnly) {
            // Pen Mode may be enabled by the barrel button during an existing touch.
            // Cancel that unfiltered sequence instead of forwarding the remaining palm events.
            val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
            try { forward(cancel) } finally { cancel.recycle() }
            filtering = true
            sequence.reset()
        }
        if (!filtering) return forward(event)
        if (event.actionMasked == MotionEvent.ACTION_MOVE && event.pointerCount == 1 &&
            downTime == event.downTime && sequence.tracksPen(event.getPointerId(0)) && event.isPenContact(0)) {
            forward(event)
            return true
        }
        val canceledPen = (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_POINTER_UP) &&
            event.flags and MotionEvent.FLAG_CANCELED != 0 && event.isPenContact(event.actionIndex)
        val change = if (canceledPen) ContactChange.Cancel else when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> ContactChange.Press
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> ContactChange.Release
            MotionEvent.ACTION_MOVE -> ContactChange.Move
            MotionEvent.ACTION_CANCEL -> ContactChange.Cancel
            else -> return true
        }
        val changed = when (change) {
            ContactChange.Press, ContactChange.Release -> event.getPointerId(event.actionIndex)
            else -> null
        }
        val contacts = List(event.pointerCount) { index ->
            Contact(event.getPointerId(index), contactKindForTool(event.getToolType(index)))
        }
        for (delivery in sequence.advance(contacts, change, changed)) {
            send(event, delivery, forward)
        }
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) filtering = false
        return true
    }

    private fun send(event: MotionEvent, delivery: TouchDelivery, forward: (MotionEvent) -> Boolean) {
        val action = when (delivery.action) {
            TouchAction.Down -> MotionEvent.ACTION_DOWN
            TouchAction.Up -> MotionEvent.ACTION_UP
            TouchAction.Move -> MotionEvent.ACTION_MOVE
            TouchAction.Cancel -> MotionEvent.ACTION_CANCEL

        }
        if (delivery.action == TouchAction.Down) downTime = event.eventTime
        val indices = delivery.pointers.map(event::findPointerIndex)
        if (action == event.action && downTime == event.downTime &&
            indices.size == event.pointerCount && indices.indices.all { indices[it] == it }) {
            forward(event)
            return
        }

        val filtered = if (indices.any { it < 0 }) {
            MotionEvent.obtain(event).apply { this.action = MotionEvent.ACTION_CANCEL }
        } else {
            val properties = Array(indices.size) { index ->
                MotionEvent.PointerProperties().also { event.getPointerProperties(indices[index], it) }
            }
            // Compose reads both screen and window positions when hit-testing a dialog.
            val windowX = event.rawX - event.x
            val windowY = event.rawY - event.y
            val coordinates = Array(indices.size) { index ->
                MotionEvent.PointerCoords().also {
                    event.getPointerCoords(indices[index], it)
                    it.x += windowX
                    it.y += windowY
                }
            }
            MotionEvent.obtain(
                downTime, event.eventTime, action, indices.size, properties, coordinates,
                event.metaState, event.buttonState, event.xPrecision, event.yPrecision,
                event.deviceId, event.edgeFlags, event.source, event.flags
            ).apply { offsetLocation(-windowX, -windowY) }
        }
        try {
            forward(filtered)
        } finally {
            filtered.recycle()
        }
    }
}

// Finger and palm contacts intentionally stay out of the control tree. PenCanvasTransform
// applies two-finger canvas gestures before this filter, so only the stylus reaches controls.
internal fun contactKindForTool(toolType: Int): ContactKind = when (toolType) {
    MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER -> ContactKind.Pen
    else -> ContactKind.Other
}

private fun MotionEvent.isPenContact(index: Int): Boolean {
    val tool = getToolType(index)
    return tool == MotionEvent.TOOL_TYPE_STYLUS || tool == MotionEvent.TOOL_TYPE_ERASER
}

private fun MotionEvent.hasPenContact(): Boolean = (0 until pointerCount).any {
    isPenContact(it)
}

internal fun MotionEvent.isOtherPointerMotion(): Boolean =
    isFromSource(InputDevice.SOURCE_CLASS_POINTER) && !hasPenContact()

@Composable
internal fun PenDialogInput() {
    val view = LocalView.current
    val penOnly by rememberUpdatedState(LocalPenOnly.current)
    val window = remember(view) {
        generateSequence(view.parent) { it.parent }
            .filterIsInstance<DialogWindowProvider>()
            .firstOrNull()?.window
    }
    DisposableEffect(window) {
        val original = window?.callback
        if (window == null || original == null) return@DisposableEffect onDispose {}
        val filter = PenInputFilter()
        val callback = object : Window.Callback by original {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean =
                filter.dispatch(event, penOnly, original::dispatchTouchEvent)

            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
                (penOnly && event.isOtherPointerMotion()) || original.dispatchGenericMotionEvent(event)
        }
        window.callback = callback
        onDispose {
            if (window.callback === callback) window.callback = original
        }
    }
}
