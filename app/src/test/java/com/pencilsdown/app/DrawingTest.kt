package com.pencilsdown.app

import org.junit.Assert.assertEquals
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
}

