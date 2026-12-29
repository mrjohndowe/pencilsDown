package com.pencilsdown.app

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

internal enum class PenButtonGesture(val label: String) {
    Single("Single click"),
    Double("Double click"),
    Triple("Triple click"),
    Hold("Hold")
}

internal enum class PenButtonAction(val label: String) {
    None("Nothing"),
    ToggleReference("Show or hide reference image"),
    ToggleSketch("Switch between photo and sketch"),
    ToggleTrace("Show or hide trace lines"),
    NextBrush("Next pen"),
    PenWheel("Open pen wheel"),
    Undo("Undo"),
    Eraser("Eraser"),
    TogglePenOnly("Toggle Pen only")
}

internal fun defaultPenButtonAction(gesture: PenButtonGesture): PenButtonAction = when (gesture) {
    PenButtonGesture.Single -> PenButtonAction.ToggleReference
    PenButtonGesture.Double -> PenButtonAction.ToggleTrace
    PenButtonGesture.Triple -> PenButtonAction.NextBrush
    PenButtonGesture.Hold -> PenButtonAction.PenWheel
}

private fun penButtonPreference(gesture: PenButtonGesture) = "pen_button_${gesture.name.lowercase()}"

internal fun readPenButtonAction(settings: SharedPreferences, gesture: PenButtonGesture): PenButtonAction {
    val saved = settings.getString(penButtonPreference(gesture), null)
    return PenButtonAction.entries.firstOrNull { it.name == saved } ?: defaultPenButtonAction(gesture)
}

internal fun savePenButtonAction(
    settings: SharedPreferences, gesture: PenButtonGesture, action: PenButtonAction
) {
    settings.edit().putString(penButtonPreference(gesture), action.name).apply()
}

/** Curated brushes offered by the radial pen wheel and triple-click cycling. */
internal val penWheelBrushes: List<BrushTool> = listOf(
    BrushTool.Ballpoint,
    BrushTool.FineNibFountain,
    BrushTool.FineNibFountain2,
    BrushTool.ObliqueNibFountain,
    BrushTool.HorizontalFlatNibFountain,
    BrushTool.VerticalFlatNibFountain,
    BrushTool.FineNibFountainClassic,
    BrushTool.GelPen,
    BrushTool.Tattoo,
    BrushTool.Fountain
)

/**
 * Turns stylus barrel-button presses into single, double, triple and hold gestures.
 * The hold fires while the button is still down so the pen wheel can open without
 * waiting for the user to release the pen.
 */
internal class PenButtonController(
    private val handler: Handler = Handler(Looper.getMainLooper())
) {
    var onGesture: ((PenButtonGesture) -> Unit)? = null
    var enabled: Boolean = true

    private var pressed = false
    private var holdFired = false
    private var clicks = 0
    private var lastReleaseAt = 0L
    private var swallowRelease = false

    private val fireHold = Runnable {
        if (!pressed) return@Runnable
        holdFired = true
        clicks = 0
        handler.removeCallbacks(resolveClicks)
        onGesture?.invoke(PenButtonGesture.Hold)
    }

    private val resolveClicks = Runnable {
        val count = clicks
        clicks = 0
        when {
            count <= 0 -> Unit
            count == 1 -> onGesture?.invoke(PenButtonGesture.Single)
            count == 2 -> onGesture?.invoke(PenButtonGesture.Double)
            else -> onGesture?.invoke(PenButtonGesture.Triple)
        }
    }

    fun press() {
        if (!enabled) return
        // A pen can report one click as both a hover button change and a key
        // event. Ignore the duplicate press when it follows a release closely.
        if (!pressed && SystemClock.uptimeMillis() - lastReleaseAt < DUPLICATE_WINDOW_MS) {
            swallowRelease = true
            return
        }
        if (pressed) return
        pressed = true
        holdFired = false
        handler.removeCallbacks(resolveClicks)
        handler.postDelayed(fireHold, HOLD_DELAY_MS)
    }

    fun release() {
        if (swallowRelease) {
            swallowRelease = false
            return
        }
        if (!pressed) return
        pressed = false
        lastReleaseAt = SystemClock.uptimeMillis()
        handler.removeCallbacks(fireHold)
        if (holdFired) {
            holdFired = false
            return
        }
        clicks = (clicks + 1).coerceAtMost(3)
        handler.removeCallbacks(resolveClicks)
        handler.postDelayed(resolveClicks, CLICK_TIMEOUT_MS)
    }

    fun cancel() {
        handler.removeCallbacks(fireHold)
        handler.removeCallbacks(resolveClicks)
        pressed = false
        holdFired = false
        clicks = 0
        swallowRelease = false
        lastReleaseAt = 0L
    }

    private companion object {
        const val CLICK_TIMEOUT_MS = 320L
        const val HOLD_DELAY_MS = 500L
        const val DUPLICATE_WINDOW_MS = 80L
    }
}
