package com.pencilsdown.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertArrayEquals
import org.junit.Test

class DrawingTest {
    private val first = Stroke(1, 0.01f, listOf(Dot(0f, 0f), Dot(0.5f, 0.5f)))
    private val second = Stroke(2, 0.02f, listOf(Dot(1f, 1f), Dot(0.8f, 0.8f)))

    @Test fun replayStartsOnBlankPaper() {
        assertEquals(emptyList<Stroke>(), inkFrame(listOf(first, second), 0))
    }

    @Test fun replayKeepsStrokeOrderAndPartialPoints() {
        assertEquals(listOf(first, second.copy(points = second.points.take(1))),
            inkFrame(listOf(first, second), 3))
    }

    @Test fun replayRetainsAllFinalInk() {
        assertEquals(listOf(first, second), inkFrame(listOf(first, second), 10))
    }

    @Test fun sketchMakesUniformAreasLightAndEdgesDark() {
        assertEquals(255, pencilGray(180, 180))
        assertEquals(255, pencilGray(0, 0))
        assertEquals(51, pencilGray(20, 100))
        assertEquals(255, pencilGray(240, 200))
    }

    @Test fun thickerSketchExpandsDarkLinesWithClippedEdges() {
        val seed = intArrayOf(255, 12, 255, 255, 255, 255, 255, 255)
        assertArrayEquals(seed, thickenSketch(seed, 4, 2, 0))
        assertArrayEquals(intArrayOf(12, 12, 12, 255, 12, 12, 12, 255), thickenSketch(seed, 4, 2, 1))
    }

    @Test fun visibleInkHonorsLayerOrderAndOmitsHiddenInk() {
        val front = first.copy(layerId = "front")
        val hidden = second.copy(layerId = "hidden")
        val draft = Draft(strokes = listOf(front, hidden, second),
            layers = listOf(InkLayer(BASE_LAYER_ID, "Ink"), InkLayer("hidden", "Hidden", false), InkLayer("front", "Front")))
        val pending = first.copy(tool = BrushTool.Graphite)
        assertEquals(listOf(second, pending, front), draft.visibleInk(pending))
        assertEquals(listOf(second), draft.recordedInk(1))
    }

    @Test fun replayRetainsBrushAndPressureOnPartialStroke() {
        val stroke = first.copy(tool = BrushTool.Fountain, points = listOf(Dot(0f, 0f, 0.25f), Dot(1f, 1f, 0.8f)))
        assertEquals(listOf(stroke.copy(points = stroke.points.take(1))), inkFrame(listOf(stroke), 1))
    }
}
