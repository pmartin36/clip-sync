package dev.clipsync.work

import dev.clipsync.testing.FakeNetworkState
import dev.clipsync.upload.RunResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineRunnerTest {
    private val net = FakeNetworkState()

    @Test fun overlappingCallReturnsNullAndRunsOnce() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        var runs = 0
        val runner = EngineRunner { _, _ -> runs++; entered.complete(Unit); gate.await(); RunResult.DONE_ALL }
        val first = async(Dispatchers.Default) { runner.run(net) { false } }
        entered.await()
        assertTrue(runner.busy)
        assertNull(runner.run(net) { false })
        gate.complete(Unit)
        assertEquals(RunResult.DONE_ALL, first.await())
        assertEquals(1, runs)
    }

    @Test fun newCallRunsAfterFirstFinishes() = runBlocking {
        val runner = EngineRunner { _, _ -> RunResult.PAUSED }
        assertEquals(RunResult.PAUSED, runner.run(net) { false })
        assertFalse(runner.busy)
        assertEquals(RunResult.PAUSED, runner.run(net) { false })
    }

    @Test fun lockIsSharedAcrossInstances() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val a = EngineRunner { _, _ -> entered.complete(Unit); gate.await(); RunResult.DONE_ALL }
        val b = EngineRunner { _, _ -> RunResult.DONE_ALL }
        val first = async(Dispatchers.Default) { a.run(net) { false } }
        entered.await()
        assertNull(b.run(net) { false })
        gate.complete(Unit)
        first.await()
        yield()
        assertEquals(RunResult.DONE_ALL, b.run(net) { false })
    }

    @Test fun passesArgumentsThrough() = runBlocking {
        var seenNet: dev.clipsync.upload.NetworkState? = null
        var stopped: Boolean? = null
        val runner = EngineRunner { n, s -> seenNet = n; stopped = s(); RunResult.FAILED_ATTEMPT }
        assertEquals(RunResult.FAILED_ATTEMPT, runner.run(net) { true })
        assertEquals(net, seenNet)
        assertEquals(true, stopped)
    }

    @Test fun lockReleasedAfterRunThrows() = runBlocking {
        val bad = EngineRunner { _, _ -> error("boom") }
        runCatching { bad.run(net) { false } }
        assertFalse(bad.busy)
    }
}
