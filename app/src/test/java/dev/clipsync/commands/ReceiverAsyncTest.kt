package dev.clipsync.commands

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

private const val ACTION = "dev.clipsync.test.ASYNC"

class AsyncProbe(val block: suspend () -> Unit) : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = ReceiverAsync.launch(this, block)
}

@RunWith(RobolectricTestRunner::class)
class ReceiverAsyncTest {
    private val app: android.app.Application get() = ApplicationProvider.getApplicationContext()

    private fun dispatch(receiver: BroadcastReceiver) {
        app.registerReceiver(receiver, IntentFilter(ACTION), Context.RECEIVER_NOT_EXPORTED)
        app.sendBroadcast(Intent(ACTION).setPackage(app.packageName))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun future(receiver: BroadcastReceiver) = shadowOf(shadowOf(receiver).originalPendingResult).future

    @Test fun finishesAfterBlockCompletes() {
        val release = CountDownLatch(1)
        val ran = CountDownLatch(1)
        val r = AsyncProbe { release.await(5, TimeUnit.SECONDS); ran.countDown() }
        dispatch(r)
        assertTrue(shadowOf(r).wentAsync())
        assertFalse(future(r).isDone)
        release.countDown()
        future(r).get(5, TimeUnit.SECONDS)
        assertEquals(0L, ran.count)
    }

    @Test fun finishesAfterBlockThrows() {
        val r = AsyncProbe { throw IllegalStateException("boom") }
        dispatch(r)
        try {
            future(r).get(5, TimeUnit.SECONDS)
        } catch (e: TimeoutException) {
            throw AssertionError("pending result never finished after block threw", e)
        }
    }
}
