package dev.clipsync.app

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import dev.clipsync.core.RealClock
import dev.clipsync.sftp.ConnectionProbe
import dev.clipsync.ssh.Router
import dev.clipsync.status.StatusRepository
import dev.clipsync.testing.FakeNetworkState
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.upload.RunResult
import dev.clipsync.upload.UploadEngine
import dev.clipsync.work.AndroidNetworkState
import dev.clipsync.work.AndroidSyncStateSource
import dev.clipsync.work.AndroidUploadScheduler
import kotlin.reflect.KProperty1
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppGraphTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before fun clean() = AppGraphs.reset()
    @After fun cleanUp() = AppGraphs.reset()

    private val members: List<KProperty1<AppGraph, Any?>> = listOf(
        AppGraph::settings, AppGraph::status, AppGraph::statusCopy, AppGraph::formatters, AppGraph::clock,
        AppGraph::sessionDao, AppGraph::taggedItemDao, AppGraph::exclusionDao, AppGraph::projectCacheDao,
        AppGraph::media, AppGraph::identity, AppGraph::network, AppGraph::syncState, AppGraph::uploadScheduler,
        AppGraph::engineRunner, AppGraph::reconcile, AppGraph::autoOffDeadline, AppGraph::modeController,
        AppGraph::untag, AppGraph::manualAdd, AppGraph::forgetHostKey, AppGraph::evaluateEligibility,
        AppGraph::remoteOps, AppGraph::connectionProbe,
    )

    @Test fun everyAccessorNonNull() {
        val graph = ProductionAppGraph(context)
        members.forEach { assertNotNull(it.name, it.get(graph)) }
    }

    @Test fun sameInstanceTwice() {
        val graph = ProductionAppGraph(context)
        members.forEach { assertSame(it.name, it.get(graph), it.get(graph)) }
    }

    @Test fun statusUsesSyncStateInstance() {
        val graph = ProductionAppGraph(context)
        val field = StatusRepository::class.java.getDeclaredField("syncState").apply { isAccessible = true }
        assertSame(graph.syncState, field.get(graph.status))
    }

    @Test fun engineReadsThroughMedia() {
        val graph = ProductionAppGraph(context)
        graph.engineRunner
        val delegate = ProductionAppGraph::class.java.getDeclaredField("engine\$delegate").apply { isAccessible = true }
        val engine = (delegate.get(graph) as Lazy<*>).value
        val source = UploadEngine::class.java.getDeclaredField("source").apply { isAccessible = true }
        assertSame(graph.media, source.get(engine))
    }

    @Test fun productionTypes() {
        val graph = ProductionAppGraph(context)
        assertTrue(graph.uploadScheduler is AndroidUploadScheduler)
        assertTrue(graph.network is AndroidNetworkState)
        assertTrue(graph.syncState is AndroidSyncStateSource)
        assertSame(RealClock, graph.clock)
    }

    @Test fun getBuildsProductionOnceWhenNothingInstalled() {
        val first = AppGraphs.get(context)
        assertTrue(first is ProductionAppGraph)
        assertSame(first, AppGraphs.get(context))
    }

    @Test fun installMakesGetReturnIt() {
        val graph = TestAppGraph(stores)
        AppGraphs.install(graph)
        assertSame(graph, AppGraphs.get(context))
    }

    @Test fun resetClearsInstalled() {
        val graph = TestAppGraph(stores)
        AppGraphs.install(graph)
        AppGraphs.reset()
        val after = AppGraphs.get(context)
        assertNotSame(graph, after)
        assertTrue(after is ProductionAppGraph)
    }

    @Test fun testGraphScriptedEngine() = runBlocking {
        val graph = TestAppGraph(stores, engineRun = TestAppGraph.scripted(RunResult.NO_ROUTE, RunResult.DONE_ALL))
        val net = FakeNetworkState()
        val got = List(3) { graph.engineRunner.run(net) { false } }
        assertEquals(listOf(RunResult.NO_ROUTE, RunResult.DONE_ALL, RunResult.DONE_ALL), got)
    }

    @Test fun testGraphRecordsReconcile() = runBlocking {
        val graph = TestAppGraph(stores, reconcileBody = { 7 })
        assertEquals(7, graph.reconcile())
        graph.reconcile()
        assertEquals(listOf("reconcile", "reconcile"), graph.calls)
    }

    @Test fun testGraphRecordsOrder() = runBlocking {
        val graph = TestAppGraph(stores)
        graph.reconcile()
        graph.engineRunner.run(FakeNetworkState()) { false }
        assertEquals(listOf("reconcile", "engine"), graph.calls)
    }

    @Test fun testGraphHasRemoteOpsAndProbe() {
        val graph = TestAppGraph(stores)
        assertNotNull(graph.remoteOps)
        assertNotNull(graph.connectionProbe)
    }

    @Test fun routerAndProbeShareOneConnector() {
        val graph = ProductionAppGraph(context)
        graph.connectionProbe
        graph.untag
        fun field(type: Class<*>, name: String) = type.getDeclaredField(name).apply { isAccessible = true }
        val graphConnector = (field(ProductionAppGraph::class.java, "connector\$delegate").get(graph) as Lazy<*>).value
        val router = (field(ProductionAppGraph::class.java, "router\$delegate").get(graph) as Lazy<*>).value
        val routerConnector = field(Router::class.java, "connector").get(router)
        val probeConnector = field(ConnectionProbe::class.java, "connector").get(graph.connectionProbe)
        assertSame(graphConnector, routerConnector)
        assertSame(graphConnector, probeConnector)
    }
}
