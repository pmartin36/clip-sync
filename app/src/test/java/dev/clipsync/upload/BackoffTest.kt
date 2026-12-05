package dev.clipsync.upload

import org.junit.Assert.assertEquals
import org.junit.Test

class BackoffTest {
    @Test fun n0() = assertEquals(30L, Backoff.delaySeconds(0))
    @Test fun n1() = assertEquals(60L, Backoff.delaySeconds(1))
    @Test fun n2() = assertEquals(120L, Backoff.delaySeconds(2))
    @Test fun n3() = assertEquals(240L, Backoff.delaySeconds(3))
    @Test fun n4() = assertEquals(300L, Backoff.delaySeconds(4))
    @Test fun n9() = assertEquals(300L, Backoff.delaySeconds(9))
    @Test fun n31() = assertEquals(300L, Backoff.delaySeconds(31))
    @Test fun n63() = assertEquals(300L, Backoff.delaySeconds(63))
    @Test fun maxInt() = assertEquals(300L, Backoff.delaySeconds(Int.MAX_VALUE))
    @Test fun negative() = assertEquals(30L, Backoff.delaySeconds(-1))
}
