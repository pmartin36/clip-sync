package dev.clipsync.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PerGraphTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class Built(val graph: AppGraph, val context: Context)

    private var builds = 0
    private val holder = PerGraph { g, c -> builds++; Built(g, c) }

    @Before fun clean() = AppGraphs.reset()
    @After fun cleanUp() = AppGraphs.reset()

    @Test fun sameValueTwiceForOneGraph() {
        AppGraphs.install(TestAppGraph(stores))
        assertSame(holder.get(context), holder.get(context))
        assertEquals(1, builds)
    }

    @Test fun rebuildsAfterInstallOfDifferentGraph() {
        AppGraphs.install(TestAppGraph(stores))
        val first = holder.get(context)
        val b = TestAppGraph(stores)
        AppGraphs.install(b)
        val second = holder.get(context)
        assertNotSame(first, second)
        assertSame(b, second.graph)
        assertEquals(2, builds)
    }

    @Test fun installedValueReturnedUntilReset() {
        val installed = Built(TestAppGraph(stores), context)
        holder.install(installed)
        assertSame(installed, holder.get(context))
        AppGraphs.install(TestAppGraph(stores))
        assertSame(installed, holder.get(context))
        assertEquals(0, builds)
    }

    @Test fun rebuildsAfterReset() {
        AppGraphs.install(TestAppGraph(stores))
        val installed = Built(TestAppGraph(stores), context)
        holder.install(installed)
        holder.reset()
        val value = holder.get(context)
        assertNotSame(installed, value)
        assertEquals(1, builds)
    }

    @Test fun buildGetsApplicationContext() {
        AppGraphs.install(TestAppGraph(stores))
        assertSame(context.applicationContext, holder.get(context).context)
    }
}
