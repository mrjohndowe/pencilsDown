package com.pencilsdown.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PenButtonTest {
    @Test fun defaultGesturesMatchTheRequestedActions() {
        assertEquals(PenButtonAction.ToggleReference, defaultPenButtonAction(PenButtonGesture.Single))
        assertEquals(PenButtonAction.ToggleTrace, defaultPenButtonAction(PenButtonGesture.Double))
        assertEquals(PenButtonAction.NextBrush, defaultPenButtonAction(PenButtonGesture.Triple))
        assertEquals(PenButtonAction.PenWheel, defaultPenButtonAction(PenButtonGesture.Hold))
    }

    @Test fun everyGestureHasAConfigurableAction() {
        assertEquals(4, PenButtonGesture.entries.size)
        for (gesture in PenButtonGesture.entries) {
            assertTrue(PenButtonAction.entries.any { it == defaultPenButtonAction(gesture) })
        }
        assertTrue(PenButtonAction.entries.any { it == PenButtonAction.ToggleReference })
        assertTrue(PenButtonAction.entries.any { it == PenButtonAction.ToggleSketch })
        assertTrue(PenButtonAction.entries.any { it == PenButtonAction.Undo })
        assertTrue(PenButtonAction.entries.any { it == PenButtonAction.Eraser })
        assertTrue(PenButtonAction.entries.any { it == PenButtonAction.TogglePenOnly })
    }

    @Test fun penWheelSkipsTemporaryToolsAndIncludesTheTattooPen() {
        assertFalse(penWheelBrushes.any { it.isTemporaryTool })
        assertFalse(BrushTool.Eraser in penWheelBrushes)
        assertFalse(BrushTool.Smudge in penWheelBrushes)
        assertTrue(BrushTool.Tattoo in penWheelBrushes)
        assertTrue(BrushTool.Ballpoint in penWheelBrushes)
    }
}
