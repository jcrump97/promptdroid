package io.github.jcrump97.promptdroid.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.Executor

class LatestSaverTest {
    /** Runs queued work only when told to, so the test controls the timing. */
    private class ManualExecutor : Executor {
        val queue = ArrayDeque<Runnable>()
        override fun execute(command: Runnable) { queue.addLast(command) }
        fun runAll() { while (queue.isNotEmpty()) queue.removeFirst().run() }
    }

    @Test fun writesTheNewestValueEvenWhenAnOlderRequestIsStillQueued() {
        var value = 1
        val written = ArrayList<Int>()
        val executor = ManualExecutor()
        val saver = LatestSaver({ value }, { written += it }, executor)

        // Thread A changes the value and asks for a save; before that save runs, thread B changes it again.
        value = 2
        saver.request()
        value = 3
        saver.request()
        executor.runAll()

        assertEquals(3, written.last())
    }

    @Test fun requestsWhileAWriteIsQueuedCollapseIntoOne() {
        var value = 0
        val written = ArrayList<Int>()
        val executor = ManualExecutor()
        val saver = LatestSaver({ value }, { written += it }, executor)
        repeat(5) { value = it; saver.request() }
        executor.runAll()
        assertEquals(listOf(4), written)
    }

    @Test fun aChangeDuringAWriteIsWrittenAfterIt() {
        var value = 1
        val written = ArrayList<Int>()
        val executor = ManualExecutor()
        lateinit var saver: LatestSaver<Int>
        saver = LatestSaver({ value }, {
            written += it
            if (it == 1) { value = 2; saver.request() } // another thread changes the value mid-write
        }, executor)
        saver.request()
        executor.runAll()
        assertEquals(listOf(1, 2), written)
    }

    @Test fun aFailedWriteDoesNotStopLaterOnes() {
        var value = 1
        val written = ArrayList<Int>()
        val executor = ManualExecutor()
        val saver = LatestSaver({ value }, { if (it == 1) error("disk full") else written += it }, executor)
        saver.request()
        executor.runAll()
        value = 2
        saver.request()
        executor.runAll()
        assertEquals(listOf(2), written)
    }
}
