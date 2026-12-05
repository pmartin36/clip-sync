package dev.clipsync.work

import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import dev.clipsync.testing.FakeModeEnforcer
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AutoOffWorkerTest {
    private fun run() = runBlocking {
        TestListenableWorkerBuilder<AutoOffWorker>(ApplicationProvider.getApplicationContext()).build().doWork()
    }

    @After fun tearDown() = ModeEnforcerRegistry.reset()

    @Test fun registeredEnforcerRunsOnceAndSucceeds() {
        val e = FakeModeEnforcer()
        ModeEnforcerRegistry.set(e)
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(1, e.count)
    }

    @Test fun nothingRegisteredRetries() {
        ModeEnforcerRegistry.reset()
        assertEquals(ListenableWorker.Result.retry(), run())
    }
}
