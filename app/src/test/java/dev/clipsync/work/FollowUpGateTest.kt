package dev.clipsync.work

import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class FollowUpGateTest {
    @Before fun reset() { FollowUpGate.closeAndConsume(FollowUpGate.open()) }

    @Test fun requestWhileOpenIsConsumedOnClose() {
        val t = FollowUpGate.open()
        assertTrue(FollowUpGate.requestWhileRunning())
        assertTrue(FollowUpGate.closeAndConsume(t))
    }

    @Test fun closeWithoutRequestReturnsFalse() {
        val t = FollowUpGate.open()
        assertFalse(FollowUpGate.closeAndConsume(t))
    }

    @Test fun requestWhileClosedReturnsFalse() {
        assertFalse(FollowUpGate.requestWhileRunning())
    }

    @Test fun requestWhileClosedSetsNothing() {
        FollowUpGate.requestWhileRunning()
        val t = FollowUpGate.open()
        assertFalse(FollowUpGate.closeAndConsume(t))
    }

    @Test fun requestAfterCloseReturnsFalse() {
        val t = FollowUpGate.open()
        FollowUpGate.closeAndConsume(t)
        assertFalse(FollowUpGate.requestWhileRunning())
    }

    @Test fun openClearsStaleFlag() {
        FollowUpGate.open()
        FollowUpGate.requestWhileRunning()
        val t = FollowUpGate.open()
        assertFalse(FollowUpGate.closeAndConsume(t))
    }

    @Test fun closeConsumesFlagOnce() {
        val t = FollowUpGate.open()
        FollowUpGate.requestWhileRunning()
        assertTrue(FollowUpGate.closeAndConsume(t))
        assertFalse(FollowUpGate.closeAndConsume(t))
    }

    @Test fun staleTokenCloseLeavesSuccessorGateOpen() {
        val stale = FollowUpGate.open()
        FollowUpGate.open()
        FollowUpGate.closeAndConsume(stale)
        assertTrue(FollowUpGate.requestWhileRunning())
    }

    @Test fun staleTokenCloseDoesNotConsumeSuccessorFlag() {
        val stale = FollowUpGate.open()
        val current = FollowUpGate.open()
        FollowUpGate.requestWhileRunning()
        assertFalse(FollowUpGate.closeAndConsume(stale))
        assertTrue(FollowUpGate.closeAndConsume(current))
    }

    @Test fun alreadyClosedTokenIsNoOpOnLaterOpening() {
        val a = FollowUpGate.open()
        FollowUpGate.closeAndConsume(a)
        FollowUpGate.open()
        assertFalse(FollowUpGate.closeAndConsume(a))
        assertTrue(FollowUpGate.requestWhileRunning())
    }

    @Test fun currentTokenCloseConsumesFlag() {
        val token = FollowUpGate.open()
        FollowUpGate.requestWhileRunning()
        assertTrue(FollowUpGate.closeAndConsume(token))
        assertFalse(FollowUpGate.requestWhileRunning())
    }

    @Test fun closeTakesNoZeroArgumentForm() {
        assertTrue(FollowUpGate::class.java.methods.none { it.name == "closeAndConsume" && it.parameterCount == 0 })
    }

    @Test fun concurrentRequestsAreNeverLost() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            repeat(300) {
                val token = FollowUpGate.open()
                val start = CountDownLatch(1)
                val accepted = AtomicInteger()
                val requesters = (1..6).map {
                    pool.submit {
                        start.await()
                        repeat(20) { if (FollowUpGate.requestWhileRunning()) accepted.incrementAndGet() }
                    }
                }
                val closer = pool.submit<Boolean> { start.await(); FollowUpGate.closeAndConsume(token) }
                start.countDown()
                requesters.forEach { it.get() }
                val consumed = closer.get()
                // Any request answered true must have been seen by the close, or the close came
                // first and every later request was answered false.
                if (accepted.get() > 0) assertTrue("accepted requests were lost", consumed)
                assertFalse("flag leaked past close", FollowUpGate.requestWhileRunning())
            }
        } finally { pool.shutdownNow() }
    }
}
