package com.pencilsdown.app

import android.os.Process
import java.io.File
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService

internal fun drawingExecutor(name: String): ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { work ->
    Thread({
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
        work.run()
    }, name)
}

internal class DraftSaveQueue(private val executor: Executor) {
    private class Save(
        val draft: Draft,
        val write: (Draft) -> Unit,
        val onError: (Exception) -> Unit
    )

    private val disk = Any()
    private val pending = linkedMapOf<File, Save>()
    private val latest = mutableMapOf<File, Draft>()
    private var running = false

    fun enqueue(file: File, draft: Draft, write: (Draft) -> Unit, onError: (Exception) -> Unit) {
        val start = synchronized(pending) {
            latest[file] = draft
            pending[file] = Save(draft, write, onError)
            if (running) false else {
                running = true
                true
            }
        }
        if (start) executor.execute(::drain)
    }

    fun load(file: File, read: () -> Draft): Draft {
        synchronized(pending) { latest[file] }?.let { return it }
        return synchronized(disk) {
            synchronized(pending) { latest[file] } ?: read()
        }
    }

    fun save(file: File, draft: Draft, write: (Draft) -> Unit) {
        synchronized(disk) {
            val superseded = synchronized(pending) { latest[file] }
            write(draft)
            synchronized(pending) {
                if (latest[file] === superseded) {
                    latest.remove(file)
                    pending.remove(file)
                }
            }
        }
    }

    private fun drain() {
        while (true) {
            synchronized(disk) {
                val (file, save) = synchronized(pending) {
                    val file = pending.keys.firstOrNull()
                    if (file == null) {
                        running = false
                        return
                    }
                    file to pending.remove(file)!!
                }
                try {
                    save.write(save.draft)
                    synchronized(pending) {
                        if (latest[file] === save.draft) latest.remove(file)
                    }
                } catch (error: Exception) {
                    // Keep unsaved ink available until the next successful write.
                    if (synchronized(pending) { latest[file] === save.draft }) save.onError(error)
                }
            }
        }
    }
}
