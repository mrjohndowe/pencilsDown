package com.pencilsdown.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException

class DraftSaveQueueTest {
    private val jobs = ArrayDeque<Runnable>()
    private val queue = DraftSaveQueue { jobs.addLast(it) }
    private val file = File("draft.json")
    private val written = mutableListOf<Draft>()
    private val first = Draft(strokes = listOf(Stroke(1, 0.01f, listOf(Dot(0f, 0f)))))
    private val second = first.copy(strokes = first.strokes + Stroke(2, 0.01f, listOf(Dot(1f, 1f))))

    @Test fun combinesPendingStrokeSavesAndLoadsTheLatestInk() {
        queue.enqueue(file, first, { written += it }, ::unexpectedError)
        queue.enqueue(file, second, { written += it }, ::unexpectedError)

        assertTrue(written.isEmpty())
        assertSame(second, queue.load(file) { error("Expected the queued draft") })
        assertEquals(1, jobs.size)
        jobs.removeFirst().run()

        assertEquals(listOf(second), written)
    }

    @Test fun newerStrokeCanQueueDuringAnExistingWrite() {
        queue.enqueue(file, first, {
            written += it
            queue.enqueue(file, second, { written += it }, ::unexpectedError)
        }, ::unexpectedError)

        jobs.removeFirst().run()

        assertEquals(listOf(first, second), written)
        assertTrue(jobs.isEmpty())
    }

    @Test fun synchronousEditReplacesOlderQueuedInk() {
        queue.enqueue(file, first, { written += it }, ::unexpectedError)
        val updated = first.copy(layers = listOf(InkLayer(BASE_LAYER_ID, "Renamed")))
        queue.save(file, updated) { written += it }

        jobs.removeFirst().run()

        assertEquals(listOf(updated), written)
        assertSame(updated, queue.load(file) { written.last() })
    }

    @Test fun failedAutosaveKeepsTheInkAvailableForTheNextSave() {
        val errors = mutableListOf<Exception>()
        val diskError = IOException("Storage unavailable")
        queue.enqueue(file, first, { throw diskError }, { errors += it })

        jobs.removeFirst().run()

        assertEquals(listOf(diskError), errors)
        assertSame(first, queue.load(file) { error("Expected the unsaved ink") })
        queue.enqueue(file, second, { written += it }, ::unexpectedError)
        jobs.removeFirst().run()
        assertEquals(listOf(second), written)
    }

    private fun unexpectedError(error: Exception) {
        throw AssertionError(error)
    }
}
