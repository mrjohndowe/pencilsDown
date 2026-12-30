package com.pencilsdown.app

import org.junit.Assert.*
import org.junit.Test

class LayerModelTest {
    private val base = InkLayer("base", "Layer 1")
    private val group = InkLayer("group", "Group 1", isGroup = true)
    private val child = InkLayer("child", "Layer 2", parentId = group.id)
    private val top = InkLayer("top", "Layer 3")
    private fun stroke(id: String) = Stroke(0xff000000.toInt(), 0.02f, listOf(Dot(0.5f, 0.5f)), layerId = id)

    @Test fun newLayersAndGroupsAutomaticallyGetUniqueNames() {
        val initial = Draft(layers = listOf(base, group, child))
        val (nested, added) = initial.newLayer(group.id, false, "new")
        assertEquals("Layer 3", added.name)
        assertEquals(group.id, added.parentId)
        val (_, newGroup) = nested.newLayer(base.id, true, "new-group")
        assertEquals("Group 2", newGroup.name)
        assertTrue(newGroup.isGroup)
    }

    @Test fun collapseOnlyChangesPanelNotVisibilityOrRenderOrder() {
        val stack = listOf(base, group.copy(expanded = false), child, top)
        assertEquals(listOf("top", "group", "base"), stack.rows().map { it.layer.id })
        assertEquals(listOf("base", "child", "top"), stack.visibleLeaves().map { it.id })
        val open = stack.map { if (it.id == group.id) it.copy(expanded = true) else it }
        assertEquals(listOf("top", "group", "child", "base"), open.rows().map { it.layer.id })
        assertEquals(1, open.rows().first { it.layer.id == child.id }.depth)
    }

    @Test fun groupVisibilityOpacityAndLockAreInherited() {
        val hidden = listOf(base, group.copy(visible = false, locked = true), child, top)
        assertFalse(hidden.isVisible(child.id))
        assertTrue(hidden.isLocked(child.id))
        assertEquals(listOf(base, top), hidden.visibleLeaves())
        val transparent = listOf(base, group.copy(opacity = 0f), child)
        assertEquals(listOf(base), transparent.visibleLeaves())
        val draft = Draft(layers = hidden, strokes = listOf(stroke(base.id), stroke(child.id), stroke(top.id)))
        assertEquals(listOf(base.id, top.id), draft.visibleInk().map { it.layerId })
        assertEquals(listOf(base.id, top.id), draft.recordingInk(AUTOMATIC_RECORDING).map { it.layerId })
    }

    @Test fun reparentPreventsCyclesAndPreservesGroupChildren() {
        val nestedGroup = InkLayer("nested", "Group 2", parentId = group.id, isGroup = true)
        val draft = Draft(layers = listOf(base, group, child, nestedGroup, top))
        assertNull(draft.reparentLayer(group.id, nestedGroup.id))
        assertNull(draft.reparentLayer(group.id, group.id))
        assertNull(draft.reparentLayer(top.id, base.id))
        val moved = requireNotNull(draft.reparentLayer(child.id, nestedGroup.id))
        assertEquals(nestedGroup.id, moved.layers.first { it.id == child.id }.parentId)
        assertEquals(listOf(nestedGroup.id, group.id), moved.layers.ancestors(child.id).map { it.id })
        val root = requireNotNull(moved.reparentLayer(child.id, null))
        assertNull(root.layers.first { it.id == child.id }.parentId)
    }

    @Test fun siblingReorderingNeverDetachesChildren() {
        val draft = Draft(layers = listOf(base, group, child, top))
        val moved = requireNotNull(draft.moveLayer(group.id, 1))
        assertEquals(listOf("base", "top", "child"), moved.layers.visibleLeaves().map { it.id })
        assertEquals(group.id, moved.layers.first { it.id == child.id }.parentId)
        assertNull(draft.moveLayer(child.id, 1))
    }

    @Test fun mergeDownReplacesOnlySelectedAdjacentSiblingsAndTheirChildren() {
        val draft = Draft(layers = listOf(base, group, child, top),
            strokes = listOf(stroke(base.id), stroke(top.id), stroke(child.id)), hasPhoto = true, traceLines = true)
        val plan = requireNotNull(draft.mergePlan(top.id, false))
        assertEquals(setOf(group.id, child.id, top.id), plan.ids)
        val (merged, layer) = draft.finishMerge(plan, "png-placeholder", "merged")
        assertEquals(listOf(base.id, layer.id), merged.layers.map { it.id })
        assertEquals(listOf(base.id, layer.id), merged.strokes.map { it.layerId })
        assertEquals("Merged 1", layer.name)
        assertEquals("png-placeholder", merged.strokes.last().rasterPng)
        assertTrue(merged.hasPhoto)
        assertTrue(merged.traceLines)
        assertEquals(3, draft.strokes.size)
    }

    @Test fun mergingGroupRespectsParentAndRefusesLockedInputs() {
        val inner = group.copy(id = "inner", parentId = group.id, name = "Group 2")
        val nestedChild = child.copy(parentId = inner.id)
        val draft = Draft(layers = listOf(base, group, inner, nestedChild, top))
        val plan = requireNotNull(draft.mergePlan(inner.id, true))
        val (next, merged) = draft.finishMerge(plan, "png", "merged")
        assertEquals(group.id, merged.parentId)
        assertEquals(setOf(base.id, group.id, merged.id, top.id), next.layers.map { it.id }.toSet())
        assertNull(draft.copy(layers = draft.layers.map { if (it.id == child.id) it.copy(locked = true) else it }).mergePlan(inner.id, true))
    }

    @Test fun legacyAndInvalidGroupDataAreRepaired() {
        val invalid = listOf(base, group.copy(parentId = "nested"),
            InkLayer("nested", "Group 2", parentId = group.id, isGroup = true), child.copy(parentId = "missing"))
        val repaired = invalid.normalizedLayers()
        assertTrue(repaired.all { it.parentId == null })
        assertEquals(invalid.map { it.id }, repaired.map { it.id })
        assertTrue(listOf(group).normalizedLayers().any { !it.isGroup })
    }

    @Test fun rasterMergeAndEffectGeometryScaleWhenPaperResizes() {
        val styled = base.copy(effects = LayerEffects(outline = LayerEffect(enabled = true, size = 0.02f)))
        val raster = Stroke(0, 0f, listOf(Dot(0f, 0f), Dot(1f, 1f)), layerId = base.id, rasterPng = "png")
        val draft = Draft(layers = listOf(styled), strokes = listOf(raster))
        val resized = draft.resizePaper(CanvasDimensions(1080, 1920))
        assertEquals(0.01125f, resized.layers.single().effects.outline.size, 0.00001f)
        assertEquals(0.21875f, resized.strokes.single().points.first().x, 0.00001f)
        assertEquals("png", resized.strokes.single().rasterPng)
    }
}
