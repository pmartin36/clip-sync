package dev.clipsync.widget

import androidx.test.core.app.ApplicationProvider
import dev.clipsync.app.AppGraphs
import dev.clipsync.core.FakeClock
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusSnapshot
import dev.clipsync.status.StatusView
import dev.clipsync.status.SyncRunState
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.format.Formatters
import java.time.ZoneOffset
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WidgetRefresherTest {
    @get:Rule val stores = TestStores()
    private val copy = StatusCopy(Formatters(FakeClock(0L), ZoneOffset.UTC))
    private val up = CurrentUpload(1, "VID_1.mp4", "LAN")

    @After fun tearDown() {
        WidgetGraph.reset(); AppGraphs.reset()
    }

    private fun view(
        on: Boolean = true, pct: Int? = 61, project: String? = "ep3", blocked: BlockedReason = BlockedReason.NONE,
        upload: CurrentUpload? = up,
    ) = StatusView(
        StatusSnapshot(on, blocked, 3, 1, 0, upload, project, null, ConnectionResult.NotYet, SyncRunState.WAITING, false),
        pct?.let { Progress(it.toLong(), 100L) },
    )

    private class Rig(initial: StatusView, copy: StatusCopy) {
        val source = MutableStateFlow(initial)
        var updates = 0
        var failFirst = false
        val refresher = WidgetRefresher(source, copy) {
            updates++
            if (failFirst && updates == 1) throw IllegalStateException("boom")
        }
    }

    private fun TestScope.rig(initial: StatusView = view()) = Rig(initial, copy)

    @Test fun firstViewUpdatesOnce() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig()
        r.refresher.start(scope.backgroundScope)
        runCurrent()
        assertEquals(1, r.updates)
    }

    @Test fun progressInSameStepDoesNotUpdateAgain() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig(view(pct = 61))
        r.refresher.start(scope.backgroundScope)
        runCurrent()
        r.source.value = view(pct = 65)
        runCurrent()
        assertEquals(1, r.updates)
    }

    @Test fun progressInNextStepUpdates() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig(view(pct = 61))
        r.refresher.start(scope.backgroundScope)
        runCurrent()
        r.source.value = view(pct = 72)
        runCurrent()
        assertEquals(2, r.updates)
    }

    @Test fun modeChangeUpdates() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig(view(on = true, upload = null, pct = null))
        r.refresher.start(scope.backgroundScope)
        runCurrent()
        r.source.value = view(on = false, upload = null, pct = null)
        runCurrent()
        assertEquals(2, r.updates)
    }

    @Test fun projectLabelChangeUpdates() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig(view(project = "ep3"))
        r.refresher.start(scope.backgroundScope)
        runCurrent()
        r.source.value = view(project = "ep4")
        runCurrent()
        assertEquals(2, r.updates)
    }

    @Test fun actionChangeUpdates() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig(view(on = true, upload = null, pct = null))
        r.refresher.start(scope.backgroundScope)
        runCurrent()
        r.source.value = view(on = true, upload = null, pct = null, blocked = BlockedReason.HOST_KEY_CHANGED)
        runCurrent()
        assertEquals(2, r.updates)
    }

    @Test fun startTwiceReturnsSameJobAndOneUpdate() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig()
        val a = r.refresher.start(scope.backgroundScope)
        val b = r.refresher.start(scope.backgroundScope)
        runCurrent()
        assertSame(a, b)
        assertEquals(1, r.updates)
    }

    @Test fun updateFailureDoesNotStopFollowing() = kotlinx.coroutines.test.runTest {
        val scope = TestScope(StandardTestDispatcher(testScheduler))
        val r = rig(view(pct = 61))
        r.failFirst = true
        val job = r.refresher.start(scope.backgroundScope)
        runCurrent()
        assertTrue(job.isActive)
        r.source.value = view(pct = 72)
        runCurrent()
        assertEquals(2, r.updates)
        assertTrue(job.isActive)
    }

    @Test fun graphCachesAndInstalls() {
        AppGraphs.install(TestAppGraph(stores))
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val first = WidgetGraph.refresher(ctx)
        assertSame(first, WidgetGraph.refresher(ctx))
        val custom = WidgetRefresher(MutableStateFlow(view()), copy) { }
        WidgetGraph.install(custom)
        assertSame(custom, WidgetGraph.refresher(ctx))
        WidgetGraph.reset()
        assertNotSame(custom, WidgetGraph.refresher(ctx))
    }
}
