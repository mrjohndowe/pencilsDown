package com.pencilsdown.app

import android.content.SharedPreferences

internal val BRUSH_SIZE_RANGE = 0.003f..0.065f
internal val BRUSH_OPACITY_RANGE = 0f..1f

internal data class BrushSetting(val size: Float, val opacity: Float)

internal val DEFAULT_BRUSH_SETTING = BrushSetting(size = 0.009f, opacity = 1f)
internal fun defaultBrushSetting(tool: BrushTool): BrushSetting =
    if (tool == BrushTool.FadeMarks) BrushSetting(0.018f, 0.35f) else DEFAULT_BRUSH_SETTING

/** Keeps saved values usable even if a preference came from an older or broken build. */
internal fun brushSetting(size: Float, opacity: Float): BrushSetting = BrushSetting(
    size = if (size.isFinite()) size.coerceIn(BRUSH_SIZE_RANGE) else DEFAULT_BRUSH_SETTING.size,
    opacity = if (opacity.isFinite()) opacity.coerceIn(BRUSH_OPACITY_RANGE) else DEFAULT_BRUSH_SETTING.opacity
)

private fun sizeKey(tool: BrushTool) = "${tool.name}.size"

private fun opacityKey(tool: BrushTool) = "${tool.name}.opacity"

/** Returns null until the brush has settings of its own. */
internal fun SharedPreferences.savedBrushSetting(tool: BrushTool): BrushSetting? {
    if (!contains(sizeKey(tool)) && !contains(opacityKey(tool))) return null
    return brushSetting(
        getFloat(sizeKey(tool), DEFAULT_BRUSH_SETTING.size),
        getFloat(opacityKey(tool), DEFAULT_BRUSH_SETTING.opacity)
    )
}

internal fun SharedPreferences.saveBrushSetting(tool: BrushTool, setting: BrushSetting) {
    val normalized = brushSetting(setting.size, setting.opacity)
    edit()
        .putFloat(sizeKey(tool), normalized.size)
        .putFloat(opacityKey(tool), normalized.opacity)
        .apply()
}
