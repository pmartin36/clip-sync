package dev.clipsync.notify

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.R
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.CommandActions
import dev.clipsync.commands.CommandReceiver
import dev.clipsync.core.FakeClock
import dev.clipsync.data.db.Session
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.CurrentUpload
import dev.clipsync.status.NotificationAction
import dev.clipsync.status.Progress
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusSnapshot
import dev.clipsync.status.StatusView
import dev.clipsync.status.SyncRunState
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import dev.clipsync.ui.MainActivity
import dev.clipsync.ui.format.Formatters
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class NotificationRefresherTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock(1_000_000)
    private val copy = StatusCopy(Formatters(clock, ZoneOffset.UTC))
    private val nm get() = context.getSystemService(NotificationManager::class.java)
    private val up = CurrentUpload(1, "VID_1.mp4", "LAN")

    @After fun tearDown() {
        NotifyGraph.reset()
        AppGraphs.reset()
    }

    private fun refresher() = NotificationRefresher(context, TestAppGraph(stores).status, copy, clock)

    private fun view(
        on: Boolean = true, blocked: BlockedReason = BlockedReason.NONE, upload: CurrentUpload? = null,
        progress: Progress? = null, run: SyncRunState = SyncRunState.WAITING, start: Long? = 5000, n: Int = 3,
    ) = StatusView(
        StatusSnapshot(on, blocked, n, 2, 0, upload, "p", start, ConnectionResult.NotYet, run, false),
        progress,
    )

    private fun posted(): Notification? = shadowOf(nm).getNotification(StatusNotification.NOTIFICATION_ID)

    private fun built(v: StatusView): Notification =
        StatusNotification.build(context, NotificationModel.from(v, copy)!!)

    @Test fun visibleViewPostsId1() {
        refresher().render(view())
        assertNotNull(posted())
    }

    @Test fun invisibleViewCancelsId1() {
        val r = refresher()
        r.render(view())
        r.render(view(on = false, run = SyncRunState.WAITING))
        assertNull(posted())
    }

    @Test fun progressOnlyTicksWithinSecondPostOnce() {
        val r = refresher()
        r.render(view(upload = up, progress = Progress(10, 100)))
        val first = posted()
        clock.advanceBy(300)
        r.render(view(upload = up, progress = Progress(20, 100)))
        assertSame(first, posted())
    }

    @Test fun stateChangeAfterTickPostsAtOnce() {
        val r = refresher()
        r.render(view(upload = up, progress = Progress(10, 100)))
        val first = posted()
        clock.advanceBy(300)
        r.render(view(upload = up, progress = Progress(20, 100), n = 4))
        assertNotSame(first, posted())
    }

    @Test fun builtNotificationBasics() {
        val n = built(view(start = 5000))
        assertTrue(n.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertEquals(R.drawable.ic_stat_clip, n.smallIcon.resId)
        assertEquals(0xFF8AB0FF.toInt(), n.color)
        assertTrue(n.extras.getBoolean(Notification.EXTRA_SHOW_WHEN))
        assertEquals(5000L, n.`when`)
    }

    @Test fun modeOffRunStartIsTimeOfTransition() {
        val r = refresher()
        r.render(view(on = false, run = SyncRunState.NONE, start = null))
        clock.advanceBy(2000)
        val t = clock.now()
        r.render(view(on = false, run = SyncRunState.RUNNING, start = null, upload = up, progress = Progress(1, 100)))
        assertEquals(t, posted()!!.`when`)
    }

    @Test fun modeOffRunStartKeptWhileRunning() {
        val r = refresher()
        val t = clock.now()
        r.render(view(on = false, run = SyncRunState.RUNNING, start = null, upload = up, progress = Progress(1, 100)))
        clock.advanceBy(5000)
        r.render(view(on = false, run = SyncRunState.RUNNING, start = null, upload = up, progress = Progress(50, 100)))
        assertEquals(t, posted()!!.`when`)
    }

    @Test fun modeOffRunStartResetsAfterLeavingRunning() {
        val r = refresher()
        r.render(view(on = false, run = SyncRunState.RUNNING, start = null))
        r.render(view(on = false, run = SyncRunState.WAITING, start = null))
        clock.advanceBy(7000)
        val t2 = clock.now()
        r.render(view(on = false, run = SyncRunState.RUNNING, start = null))
        assertEquals(t2, posted()!!.`when`)
    }

    @Test fun contentIntentOpensMainActivity() {
        val n = built(view())
        assertEquals(MainActivity::class.java.name, shadowOf(n.contentIntent).savedIntent.component!!.className)
    }

    @Test fun changeProjectOpensPicker() = assertEquals(PickerActivity::class.java.name, actionIntent(view(), "Change project").component!!.className)

    @Test fun openSettingsOpensSettings() =
        assertEquals(SettingsActivity::class.java.name, actionIntent(view(blocked = BlockedReason.HOST_KEY_CHANGED), "Open settings").component!!.className)

    private fun actionIntent(v: StatusView, title: String) =
        shadowOf(built(v).actions.first { it.title.toString() == title }.actionIntent).savedIntent

    private fun assertBroadcast(v: StatusView, title: String, action: String) {
        val intent = actionIntent(v, title)
        assertEquals(action, intent.action)
        assertEquals(CommandReceiver::class.java.name, intent.component!!.className)
    }

    @Test fun stopBroadcastsStopMode() = assertBroadcast(view(), "Stop", CommandActions.STOP_MODE)
    @Test fun untagBroadcastsUntagLast() = assertBroadcast(view(), "Untag last", CommandActions.UNTAG_LAST)
    @Test fun uploadNowBroadcastsUploadNow() =
        assertBroadcast(view(blocked = BlockedReason.PAUSED_MOBILE_DATA), "Upload now", CommandActions.UPLOAD_NOW)
    @Test fun stopSyncBroadcastsStopSync() =
        assertBroadcast(view(on = false, run = SyncRunState.RUNNING, start = null), "Stop sync", CommandActions.STOP_SYNC)

    @Test fun progressSetsDeterminateBar() {
        val n = built(view(upload = up, progress = Progress(61, 100)))
        assertEquals(61, n.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(100, n.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertFalse(n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
    }

    @Test fun noProgressSetsNoBar() =
        assertEquals(0, built(view(blocked = BlockedReason.NO_ROUTE)).extras.getInt(Notification.EXTRA_PROGRESS_MAX))

    @Test fun channelIsLowImportance() {
        StatusNotification.createChannel(context)
        assertEquals(NotificationManager.IMPORTANCE_LOW, nm.getNotificationChannel(StatusNotification.CHANNEL_ID).importance)
    }

    @Test fun pendingIntentIsBroadcastToReceiverWithDistinctRequestCodes() {
        val codes = CommandActions.ALL.map { shadowOf(CommandActions.pendingIntent(context, it)).requestCode }
        assertEquals(CommandActions.ALL.size, codes.toSet().size)
        val pi = CommandActions.pendingIntent(context, CommandActions.SYNC)
        assertTrue(shadowOf(pi).isBroadcastIntent)
        assertEquals(CommandReceiver::class.java.name, shadowOf(pi).savedIntent.component!!.className)
    }

    @Test fun unknownActionThrows() {
        assertThrows(IllegalArgumentException::class.java) { CommandActions.pendingIntent(context, "x.unknown") }
    }

    @Test fun startPostsOnSessionOpenAndCancelsOnClose() = runBlocking {
        val sync = FakeSyncStateSource()
        val graph = TestAppGraph(stores, clock = clock, syncState = sync)
        val scope = CoroutineScope(Dispatchers.Default + Job())
        try {
            NotificationRefresher(context, graph.status, copy, clock).start(scope)
            val id = stores.sessionDao.insert(Session(project = "p", startedAt = 1, endedAt = null))
            awaitPosted(true)
            stores.sessionDao.close(id, 2)
            awaitPosted(false)
        } finally {
            scope.cancel()
        }
    }

    @Test fun startTwiceReturnsSameJob() {
        val scope = CoroutineScope(Dispatchers.Default + Job())
        try {
            val r = refresher()
            val a = r.start(scope)
            assertSame(a, r.start(scope))
        } finally {
            scope.cancel()
        }
    }

    @Test fun graphCachesAndInstalls() {
        AppGraphs.install(TestAppGraph(stores))
        val a = NotifyGraph.refresher(context)
        assertSame(a, NotifyGraph.refresher(context))
        val custom = refresher()
        NotifyGraph.install(custom)
        assertSame(custom, NotifyGraph.refresher(context))
        NotifyGraph.reset()
        assertNotSame(custom, NotifyGraph.refresher(context))
    }

    private suspend fun awaitPosted(expected: Boolean) {
        val deadline = System.currentTimeMillis() + 5000
        while (System.currentTimeMillis() < deadline) {
            if ((posted() != null) == expected) return
            delay(20)
        }
        assertEquals(expected, posted() != null)
    }
}
