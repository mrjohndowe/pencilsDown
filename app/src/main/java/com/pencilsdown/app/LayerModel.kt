package com.pencilsdown.app

import java.util.UUID

/** Bottom-to-top sibling ordering; groups own their children through stable IDs. */
enum class LayerBlend(val label: String) {
    Normal("Normal"), Multiply("Multiply"), Screen("Screen"), Overlay("Overlay"),
    Darken("Darken"), Lighten("Lighten"), Add("Linear dodge (add)")
}

data class LayerEffect(
    val enabled: Boolean = false,
    val color: Int = 0xff000000.toInt(),
    val opacity: Float = 1f,
    val size: Float = 0.01f,
    val offsetX: Float = 0f,
    val offsetY: Float = 0f
)

data class LayerEffects(
    val overlay: LayerEffect = LayerEffect(color = 0xff355db2.toInt()),
    val outline: LayerEffect = LayerEffect(size = 0.006f),
    val shadow: LayerEffect = LayerEffect(opacity = 0.65f, size = 0.012f, offsetX = 0.012f, offsetY = 0.012f),
    val glow: LayerEffect = LayerEffect(color = 0xffffd260.toInt(), opacity = 0.65f, size = 0.025f)
) {
    val active: Boolean get() = listOf(overlay, outline, shadow, glow).any { it.enabled && it.opacity > 0f }
    internal fun scaled(factor: Float) = copy(
        outline = outline.copy(size = outline.size * factor),
        shadow = shadow.copy(size = shadow.size * factor, offsetX = shadow.offsetX * factor, offsetY = shadow.offsetY * factor),
        glow = glow.copy(size = glow.size * factor)
    )
}

internal const val MAX_GROUP_DEPTH = 5
internal data class LayerRow(val layer: InkLayer, val depth: Int)
internal data class MergePlan(val roots: List<InkLayer>, val ids: Set<String>, val parentId: String?, val name: String)

internal fun List<InkLayer>.ancestors(id: String): List<InkLayer> {
    val byId = associateBy { it.id }
    val seen = mutableSetOf(id)
    val result = mutableListOf<InkLayer>()
    var parent = byId[id]?.parentId
    while (parent != null && seen.add(parent)) {
        val node = byId[parent] ?: break
        result.add(node)
        parent = node.parentId
    }
    return result
}

internal fun List<InkLayer>.isVisible(id: String): Boolean =
    firstOrNull { it.id == id }?.let { it.visible && ancestors(id).all(InkLayer::visible) } == true

internal fun List<InkLayer>.isLocked(id: String): Boolean =
    firstOrNull { it.id == id }?.let { it.locked || ancestors(id).any(InkLayer::locked) } != false

internal fun List<InkLayer>.subtreeIds(id: String): Set<String> =
    filter { it.id == id || ancestors(it.id).any { parent -> parent.id == id } }.mapTo(linkedSetOf()) { it.id }

internal fun List<InkLayer>.rows(): List<LayerRow> = buildList {
    val siblings = this@rows.groupBy { it.parentId }
    fun addRows(parent: String?, depth: Int) {
        for (layer in siblings[parent].orEmpty().asReversed()) {
            add(LayerRow(layer, depth))
            if (layer.isGroup && layer.expanded) addRows(layer.id, depth + 1)
        }
    }
    addRows(null, 0)
}

/** Returned leaves follow render order, not panel order. Collapsing a group never hides its ink. */
internal fun List<InkLayer>.visibleLeaves(): List<InkLayer> = buildList {
    val siblings = this@visibleLeaves.groupBy { it.parentId }
    fun visit(parent: String?) {
        for (layer in siblings[parent].orEmpty()) {
            if (!layer.visible || layer.opacity <= 0f) continue
            if (layer.isGroup) visit(layer.id) else add(layer)
        }
    }
    visit(null)
}

internal fun List<InkLayer>.autoLayerName(prefix: String): String =
    generateSequence(1) { it + 1 }.map { "$prefix $it" }.first { name -> none { it.name.equals(name, true) } }

internal fun Draft.newLayer(selectedId: String?, group: Boolean, id: String = UUID.randomUUID().toString()): Pair<Draft, InkLayer> {
    val selected = layers.firstOrNull { it.id == selectedId }
    val candidate = if (selected?.isGroup == true) selected.id else selected?.parentId
    val parent = candidate?.takeIf { !layers.isLocked(it) && layers.ancestors(it).size < MAX_GROUP_DEPTH }
    val layer = InkLayer(id, layers.autoLayerName(if (group) "Group" else "Layer"), parentId = parent, isGroup = group)
    val next = layers.map { if (it.id == parent) it.copy(expanded = true) else it } + layer
    return copy(layers = next) to layer
}

internal fun List<InkLayer>.siblingsOf(layer: InkLayer) = filter { it.parentId == layer.parentId }
internal fun List<InkLayer>.neighbor(layer: InkLayer, offset: Int): InkLayer? {
    val siblings = siblingsOf(layer)
    return siblings.getOrNull(siblings.indexOfFirst { it.id == layer.id } + offset)
}

internal fun Draft.moveLayer(id: String, offset: Int): Draft? {
    val layer = layers.firstOrNull { it.id == id } ?: return null
    val target = layers.neighbor(layer, offset) ?: return null
    if (layers.isLocked(id) || layers.isLocked(target.id)) return null
    val a = layers.indexOf(layer)
    val b = layers.indexOf(target)
    val next = layers.toMutableList().apply { this[a] = target; this[b] = layer }
    return copy(layers = next)
}

internal fun List<InkLayer>.canReparent(id: String, parentId: String?): Boolean {
    val node = firstOrNull { it.id == id } ?: return false
    if (isLocked(id) || node.parentId == parentId) return false
    if (parentId == null) return true
    val parent = firstOrNull { it.id == parentId && it.isGroup } ?: return false
    val subtree = subtreeIds(id)
    if (parent.id in subtree || isLocked(parent.id)) return false
    val height = subtree.maxOf { ancestors(it).size - ancestors(id).size }
    return ancestors(parent.id).size + 1 + height <= MAX_GROUP_DEPTH
}

internal fun Draft.reparentLayer(id: String, parentId: String?): Draft? {
    if (!layers.canReparent(id, parentId)) return null
    val node = layers.first { it.id == id }
    return copy(layers = layers.filterNot { it.id == id }.map {
        if (it.id == parentId) it.copy(expanded = true) else it
    } + node.copy(parentId = parentId))
}

internal fun Draft.mergePlan(id: String, groupOnly: Boolean): MergePlan? {
    val layer = layers.firstOrNull { it.id == id } ?: return null
    val roots = if (groupOnly) {
        if (!layer.isGroup || layers.none { it.parentId == id }) return null
        listOf(layer)
    } else listOf(layers.neighbor(layer, -1) ?: return null, layer)
    if (roots.any { !layers.isVisible(it.id) }) return null
    val ids = roots.flatMap { layers.subtreeIds(it.id) }.toSet()
    if (ids.any { layers.isLocked(it) }) return null
    val parent = roots.first().parentId
    return MergePlan(roots, ids, parent, layers.autoLayerName("Merged"))
}

internal fun Draft.finishMerge(plan: MergePlan, rasterPng: String, id: String = UUID.randomUUID().toString()): Pair<Draft, InkLayer> {
    val merged = InkLayer(id, plan.name, parentId = plan.parentId)
    val anchor = plan.roots.first().id
    val next = layers.flatMap { node ->
        when {
            node.id == anchor -> listOf(merged)
            node.id in plan.ids -> emptyList()
            else -> listOf(node)
        }
    }
    val raster = Stroke(0, 0f, listOf(Dot(0f, 0f), Dot(1f, 1f)), layerId = id, rasterPng = rasterPng)
    return copy(layers = next, strokes = strokes.filterNot { it.layerId in plan.ids } + raster) to merged
}

/** Repair old or malformed hierarchy records without discarding editable ink. */
internal fun List<InkLayer>.normalizedLayers(): List<InkLayer> {
    val unique = distinctBy { it.id }
    val groups = unique.filter { it.isGroup }.mapTo(hashSetOf()) { it.id }
    val byId = unique.associateBy { it.id }
    val cleaned = unique.map { layer ->
        val visited = mutableSetOf(layer.id)
        var cursor = layer.parentId
        var valid = true
        var count = 0
        while (cursor != null) {
            if (cursor !in groups || !visited.add(cursor) || ++count > MAX_GROUP_DEPTH) {
                valid = false
                break
            }
            cursor = byId[cursor]?.parentId
        }
        if (valid) layer else layer.copy(parentId = null)
    }
    return if (cleaned.any { !it.isGroup }) cleaned else cleaned + InkLayer(BASE_LAYER_ID.takeUnless { id -> cleaned.any { it.id == id } } ?: UUID.randomUUID().toString(), cleaned.autoLayerName("Layer"))
}
