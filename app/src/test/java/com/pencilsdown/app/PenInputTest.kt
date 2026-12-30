package com.pencilsdown.app

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// MotionEvent.TOOL_TYPE_PALM is hidden from the public test stubs; 5 is the platform value.
private const val PALM_TOOL_TYPE = 5

class PenInputTest {
    @Test fun onlyNarrowActualFingersCanTransform() {
        assertTrue(isGestureFinger(MotionEvent.TOOL_TYPE_FINGER, 45f, 55f))
        assertTrue(!isGestureFinger(MotionEvent.TOOL_TYPE_FINGER, 70f, 55f))
        assertTrue(!isGestureFinger(MotionEvent.TOOL_TYPE_FINGER, 160f, 55f))
        assertTrue(!isGestureFinger(MotionEvent.TOOL_TYPE_FINGER, 45f, 160f))
        assertTrue(!isGestureFinger(PALM_TOOL_TYPE, 30f, 30f))
        assertTrue(!isGestureFinger(MotionEvent.TOOL_TYPE_STYLUS, 0f, 0f))
        assertTrue(!isGestureFinger(MotionEvent.TOOL_TYPE_FINGER, Float.NaN, 0f))
    }

    @Test fun rawGestureRequiresTwoEligibleContactsStartingTogether() {
        val gate = PenGestureGate()
        gate.firstDown(1, true, 1000)
        assertTrue(gate.waitingForSecond(1, true))
        assertTrue(gate.secondDown(setOf(1, 2), true, 1200))
        assertTrue(gate.move(setOf(1, 2), true))
        assertTrue(!gate.move(setOf(1, 2, 3), true))
        assertTrue(!gate.move(setOf(1, 2), true))
        assertTrue(!gate.secondDown(setOf(1, 2), true, 1250))
    }

    @Test fun rejectsPalmThenFingerAndInterruptedGestures() {
        val gate = PenGestureGate()
        gate.firstDown(1, false, 0)
        assertTrue(!gate.secondDown(setOf(1, 2), true, 100))
        gate.firstDown(1, true, 0)
        assertTrue(!gate.secondDown(setOf(1, 2), true, 800))
        gate.firstDown(1, true, 1000)
        assertTrue(!gate.waitingForSecond(1, false))
        assertTrue(!gate.secondDown(setOf(1, 2), true, 1200))
        gate.firstDown(1, true, 2000)
        assertTrue(gate.secondDown(setOf(1, 2), true, 2100))
        assertTrue(!gate.move(setOf(1, 2), false))
        assertTrue(!gate.move(setOf(1, 2), true))
    }

    @Test fun cancelledStylusCannotRestartFromMove() {
        val input = PenTouchSequence()
        input.advance(listOf(pen), ContactChange.Press, pen.id)
        assertEquals(listOf(TouchDelivery(TouchAction.Cancel, listOf(pen.id))),
            input.advance(listOf(pen), ContactChange.Cancel))
        assertTrue(input.advance(listOf(pen), ContactChange.Move).isEmpty())
        assertTrue(input.advance(listOf(pen), ContactChange.Press, pen.id).isNotEmpty())
    }

    private val first = Contact(1, ContactKind.Finger)
    private val second = Contact(2, ContactKind.Finger)
    private val pen = Contact(3, ContactKind.Pen)
    private val mouse = Contact(4, ContactKind.Other)

    @Test fun ignoresOneFingerAndMixedNonPenContacts() {
        val input = PenTouchSequence()

        assertTrue(input.advance(listOf(first), ContactChange.Press, first.id).isEmpty())
        assertTrue(input.advance(listOf(first, mouse), ContactChange.Press, mouse.id).isEmpty())
        assertTrue(input.advance(listOf(first, mouse), ContactChange.Move).isEmpty())
        assertTrue(input.advance(listOf(first), ContactChange.Release, first.id).isEmpty())
    }

    @Test fun twoOrMoreFingersNeverReachControlsEvenWhenClassifiedAsFingers() {
        val input = PenTouchSequence()
        val pair = listOf(first, second)
        val third = Contact(5, ContactKind.Finger)
        assertTrue(input.advance(listOf(first), ContactChange.Press, first.id).isEmpty())
        assertTrue(input.advance(pair, ContactChange.Press, second.id).isEmpty())
        assertTrue(input.advance(pair, ContactChange.Move).isEmpty())
        assertTrue(input.advance(pair + third, ContactChange.Press, third.id).isEmpty())
        assertTrue(input.advance(pair + third, ContactChange.Release, first.id).isEmpty())
        assertTrue(input.advance(listOf(second, third), ContactChange.Move).isEmpty())
        assertTrue(input.advance(listOf(second, third), ContactChange.Release, third.id).isEmpty())
        assertTrue(input.advance(listOf(second), ContactChange.Release, second.id).isEmpty())
    }

    @Test fun repeatedFingerTapsNeverReachControlsWhileAnotherContactRests() {
        val input = PenTouchSequence()
        val pair = listOf(first, second)
        input.advance(listOf(first), ContactChange.Press, first.id)
        repeat(5) {
            assertTrue(input.advance(pair, ContactChange.Press, second.id).isEmpty())
            assertTrue(input.advance(pair, ContactChange.Release, second.id).isEmpty())
        }
    }

    @Test fun penTakesPriorityAndIgnoresExtraContactsWithoutInterruptingInk() {
        val input = PenTouchSequence()
        val pair = listOf(first, second)
        input.advance(pair, ContactChange.Press, second.id)
        val mixed = pair + pen + mouse
        assertEquals(listOf(TouchDelivery(TouchAction.Down, listOf(3), 3)),
            input.advance(mixed, ContactChange.Press, pen.id))
        assertTrue(input.advance(mixed, ContactChange.Press, mouse.id).isEmpty())
        assertEquals(listOf(TouchDelivery(TouchAction.Move, listOf(3))), input.advance(mixed, ContactChange.Move))
        assertTrue(input.advance(mixed, ContactChange.Release, second.id).isEmpty())
        assertEquals(listOf(TouchDelivery(TouchAction.Up, listOf(3), 3)), input.advance(mixed, ContactChange.Release, pen.id))
        assertTrue(input.advance(pair, ContactChange.Move).isEmpty())
        assertTrue(input.advance(pair, ContactChange.Press, first.id).isEmpty())
    }

    @Test fun penProximityBlocksFingerGesturesDuringHoverAndForCooldownAfterwards() {
        val proximity = PenProximityGate()
        assertTrue(!proximity.blocksFingers(1000))
        proximity.hover(true, 1000)
        assertTrue(proximity.blocksFingers(4000))
        proximity.hover(false, 4000)
        assertTrue(proximity.blocksFingers(4749))
        assertTrue(!proximity.blocksFingers(4750))
        proximity.contact(5000)
        assertTrue(proximity.blocksFingers(5749))
        assertTrue(!proximity.blocksFingers(5750))
        proximity.contact(6000)
        proximity.reset()
        assertTrue(!proximity.blocksFingers(6001))
    }

    @Test fun secondFingerMustArriveWithinTightenedTimeWindow() {
        val gate = PenGestureGate()
        gate.firstDown(1, true, 1000)
        assertTrue(!gate.secondDown(setOf(1, 2), true, 1301))
        gate.firstDown(1, true, 2000)
        assertTrue(gate.secondDown(setOf(1, 2), true, 2300))
    }

    @Test fun productionTouchKindsBlockFingersAndPalms() {
        assertEquals(ContactKind.Pen, contactKindForTool(MotionEvent.TOOL_TYPE_STYLUS))
        assertEquals(ContactKind.Pen, contactKindForTool(MotionEvent.TOOL_TYPE_ERASER))
        assertEquals(ContactKind.Other, contactKindForTool(MotionEvent.TOOL_TYPE_FINGER))
        assertEquals(ContactKind.Other, contactKindForTool(PALM_TOOL_TYPE))
        assertEquals(ContactKind.Other, contactKindForTool(MotionEvent.TOOL_TYPE_MOUSE))
    }

    @Test fun singleFingerAndPalmNeverReachControls() {
        val input = PenTouchSequence()
        val finger = Contact(1, contactKindForTool(MotionEvent.TOOL_TYPE_FINGER))
        val palm = Contact(2, contactKindForTool(PALM_TOOL_TYPE))

        assertTrue(input.advance(listOf(finger), ContactChange.Press, finger.id).isEmpty())
        assertTrue(input.advance(listOf(finger), ContactChange.Move).isEmpty())
        assertTrue(input.advance(listOf(finger), ContactChange.Release, finger.id).isEmpty())
        assertTrue(input.advance(listOf(palm), ContactChange.Press, palm.id).isEmpty())
        assertTrue(input.advance(listOf(palm), ContactChange.Move).isEmpty())
        assertTrue(input.advance(listOf(palm), ContactChange.Release, palm.id).isEmpty())
    }

    @Test fun threeFingerContactsNeverReachControls() {
        val input = PenTouchSequence()
        val fingers = (1..3).map { Contact(it, contactKindForTool(MotionEvent.TOOL_TYPE_FINGER)) }

        for (finger in fingers) {
            assertTrue(input.advance(fingers, ContactChange.Press, finger.id).isEmpty())
        }
        assertTrue(input.advance(fingers, ContactChange.Move).isEmpty())
    }

    @Test fun stylusReachesControlsAndTakesPriorityOverPalm() {
        val input = PenTouchSequence()
        val palm = Contact(1, contactKindForTool(PALM_TOOL_TYPE))
        val stylus = Contact(3, contactKindForTool(MotionEvent.TOOL_TYPE_STYLUS))

        assertTrue(input.advance(listOf(palm), ContactChange.Press, palm.id).isEmpty())
        assertEquals(
            listOf(TouchDelivery(TouchAction.Down, listOf(3), 3)),
            input.advance(listOf(palm, stylus), ContactChange.Press, stylus.id)
        )
        assertEquals(
            listOf(TouchDelivery(TouchAction.Move, listOf(3))),
            input.advance(listOf(palm, stylus), ContactChange.Move)
        )
        assertEquals(
            listOf(TouchDelivery(TouchAction.Up, listOf(3), 3)),
            input.advance(listOf(palm, stylus), ContactChange.Release, stylus.id)
        )
    }

    @Test fun tracksPenWithAPalmAlreadyOnTheScreen() {
        val input = PenTouchSequence()
        input.advance(listOf(first), ContactChange.Press, first.id)

        assertEquals(
            listOf(TouchDelivery(TouchAction.Down, listOf(3), 3)),
            input.advance(listOf(first, pen), ContactChange.Press, pen.id)
        )
        assertEquals(
            listOf(TouchDelivery(TouchAction.Cancel, listOf(3))),
            input.advance(listOf(first, pen), ContactChange.Cancel)
        )
        assertTrue(input.advance(listOf(first), ContactChange.Move).isEmpty())
    }
}
