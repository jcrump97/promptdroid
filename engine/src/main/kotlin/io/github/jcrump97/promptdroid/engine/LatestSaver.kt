package io.github.jcrump97.promptdroid.engine

import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Saves the newest value of [current] on [executor] whenever [request] is called, from any thread.
 * Requests made before a queued save runs collapse into that save, and the value is read when the
 * save runs, not when it was requested, so an older value can never be written after a newer one.
 * Use a single-threaded [executor] so saves never overlap.
 */
class LatestSaver<T>(
    private val current: () -> T,
    private val write: (T) -> Unit,
    private val executor: Executor,
    private val onError: (Exception) -> Unit = {},
) {
    private val queued = AtomicBoolean(false)

    fun request() {
        if (!queued.compareAndSet(false, true)) return
        executor.execute {
            // Cleared before reading, so a change made after the read queues another save.
            queued.set(false)
            try {
                write(current())
            } catch (e: Exception) {
                onError(e)
            }
        }
    }
}
