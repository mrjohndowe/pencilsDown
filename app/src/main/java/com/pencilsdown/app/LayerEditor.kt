package com.pencilsdown.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
internal fun LayerStyleDialog(layer: InkLayer, dimensions: CanvasDimensions, apply: (InkLayer) -> Unit, dismiss: () -> Unit) {
    var opacity by remember(layer.id) { mutableFloatStateOf(layer.opacity) }
    var blend by remember(layer.id) { mutableStateOf(layer.blend) }
    var effects by remember(layer.id) { mutableStateOf(layer.effects) }
    StudioAlertDialog(
        onDismissRequest = dismiss, title = { Text("${layer.name} — Layer style") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SliderSetting("Layer opacity", opacity, 0f..1f, "${(opacity * 100).roundToInt()}%") { opacity = it }
                StudioPopup(anchor = { open ->
                    OutlinedButton(onClick = open, modifier = Modifier.fillMaxWidth()) { Text("Blend: ${blend.label}") }
                }) { close ->
                    for (mode in LayerBlend.entries) StudioMenuItem(mode.label, close, checked = mode == blend) { blend = mode }
                }
                HorizontalDivider()
                EffectSettings("Color overlay", effects.overlay, dimensions, showSize = false,
                    update = { effects = effects.copy(overlay = it) })
                HorizontalDivider()
                EffectSettings("Outline", effects.outline, dimensions, sizeLabel = "Width",
                    update = { effects = effects.copy(outline = it) })
                HorizontalDivider()
                EffectSettings("Drop shadow", effects.shadow, dimensions, sizeLabel = "Blur", offset = true,
                    update = { effects = effects.copy(shadow = it) })
                HorizontalDivider()
                EffectSettings("Outer glow", effects.glow, dimensions, sizeLabel = "Spread",
                    update = { effects = effects.copy(glow = it) })
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
        confirmButton = { TextButton(onClick = { apply(layer.copy(opacity = opacity, blend = blend, effects = effects)) }) { Text("Apply") } }
    )
}

@Composable
private fun SliderSetting(label: String, value: Float, range: ClosedFloatingPointRange<Float>, caption: String, change: (Float) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(caption, style = MaterialTheme.typography.labelMedium)
    }
    Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = change, valueRange = range)
}

@Composable
private fun EffectSettings(
    title: String, effect: LayerEffect, dimensions: CanvasDimensions, showSize: Boolean = true,
    sizeLabel: String = "Size", offset: Boolean = false, update: (LayerEffect) -> Unit
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
        Switch(effect.enabled, onCheckedChange = { update(effect.copy(enabled = it)) })
    }
    if (!effect.enabled) return
    var hex by remember { mutableStateOf(rgbHex(effect.color)) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(6.dp)).background(Color(effect.color)))
        OutlinedTextField(value = hex, onValueChange = { value ->
            hex = value.take(7)
            val digits = hex.removePrefix("#")
            if (digits.length == 6) digits.toIntOrNull(16)?.let { update(effect.copy(color = it or 0xff000000.toInt())) }
        }, label = { Text("Color hex") }, modifier = Modifier.weight(1f), singleLine = true,
            isError = hex.removePrefix("#").let { it.length != 6 || it.toIntOrNull(16) == null })
    }
    SliderSetting("Effect opacity", effect.opacity, 0f..1f, "${(effect.opacity * 100).roundToInt()}%") { update(effect.copy(opacity = it)) }
    if (showSize) SliderSetting(sizeLabel, effect.size, 0f..0.08f, "${(effect.size * dimensions.edge).roundToInt()} px") { update(effect.copy(size = it)) }
    if (offset) {
        SliderSetting("Horizontal offset", effect.offsetX, -0.08f..0.08f, "${(effect.offsetX * dimensions.edge).roundToInt()} px") { update(effect.copy(offsetX = it)) }
        SliderSetting("Vertical offset", effect.offsetY, -0.08f..0.08f, "${(effect.offsetY * dimensions.edge).roundToInt()} px") { update(effect.copy(offsetY = it)) }
    }
}

@Composable
internal fun LayerGroupDialog(layer: InkLayer, layers: List<InkLayer>, choose: (String?) -> Unit, dismiss: () -> Unit) {
    StudioAlertDialog(onDismissRequest = dismiss, title = { Text("Move ${layer.name}") },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                if (layers.canReparent(layer.id, null)) TextButton(onClick = { choose(null) }) { Text("Top level (no group)") }
                for (group in layers.filter { it.isGroup && layers.canReparent(layer.id, it.id) }) {
                    val path = (layers.ancestors(group.id).asReversed().map { it.name } + group.name).joinToString(" / ")
                    TextButton(onClick = { choose(group.id) }) { Text(path) }
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text("Cancel") } })
}
