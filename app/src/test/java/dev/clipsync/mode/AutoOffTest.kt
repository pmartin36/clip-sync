package dev.clipsync.mode

import dev.clipsync.data.AutoOffDelay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoOffTest {
    private val delays = listOf(
        AutoOffDelay.MIN_30 to 1_800_000L, AutoOffDelay.HOUR_1 to 3_600_000L,
        AutoOffDelay.HOUR_2 to 7_200_000L, AutoOffDelay.HOUR_4 to 14_400_000L,
    )

    @Test fun lastTagAfterStartExtendsDeadline() {
        for ((d, ms) in delays) assertEquals(d.name, 5_000L + ms, AutoOff.deadline(1_000L, 5_000L, d))
    }

    @Test fun lastTagBeforeStartUsesStart() {
        for ((d, ms) in delays) assertEquals(d.name, 5_000L + ms, AutoOff.deadline(5_000L, 1_000L, d))
    }

    @Test fun nullLastTagUsesStart() {
        for ((d, ms) in delays) assertEquals(d.name, 1_000L + ms, AutoOff.deadline(1_000L, null, d))
    }

    @Test fun neverIsNullWithoutLastTag() { assertNull(AutoOff.deadline(1_000L, null, AutoOffDelay.NEVER)) }

    @Test fun neverIsNullWithLastTag() { assertNull(AutoOff.deadline(1_000L, 9_000L, AutoOffDelay.NEVER)) }
}
