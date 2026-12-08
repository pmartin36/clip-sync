package dev.clipsync.work

import android.content.Context
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import dev.clipsync.app.AppGraphs
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.MAX_ATTEMPTS
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.testing.FakeModeScheduler
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.ModeCall
import dev.clipsync.testing.TestAppGraph
import dev.clipsync.testing.TestStores
import java.util.UUID
import java.util.concurrent.Executors
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MediaTriggerWorkerTest {
    @get:Rule val stores = TestStores()
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var wm: WorkManager
    private val fakeMode = FakeModeScheduler()
    private val upload = FakeUploadScheduler()
    private val video = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
    private val image = MediaStore.Images.Media.EXTERNAL_CONTENT_URI

    @Before fun setUp() {
        WorkManagerTestInitHelper.initializeTestWorkManager(context, Configuration.Builder().setExecutor(Executors.newCachedThreadPool()).build())
        wm = WorkManager.getInstance(context)
        ModeGraph.install(fakeMode)
    }

    @After fun tearDown() {
        AppGraphs.reset()
        ModeGraph.reset()
    }

    private fun install(reconcile: suspend () -> Int, deadline: Long? = 777L) {
        AppGraphs.install(TestAppGraph(stores, uploadScheduler = upload, reconcileBody = reconcile, autoOffDeadline = { deadline }))
    }

    private suspend fun modeOn() { stores.sessionDao.insert(Session(project = "p", startedAt = 0, endedAt = null)) }

    private fun run(): ListenableWorker.Result =
        runBlocking { TestListenableWorkerBuilder<MediaTriggerWorker>(context).build().doWork() }

    private fun unfinished() = wm.getWorkInfosForUniqueWork(WorkNames.MEDIA).get().filter { !it.state.isFinished }
    private fun constraints(id: UUID) = WorkManagerImpl.getInstance(context).workDatabase.workSpecDao().getWorkSpec(id.toString())!!.constraints
    private fun uris(id: UUID) = constraints(id).contentUriTriggers.map { it.uri to it.isTriggeredForDescendants }.toSet()

    @Test fun insertedItemsRequestUploadAndReportDeadline() = runBlocking {
        install({ 2 })
        modeOn()
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(1, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertEquals(listOf<ModeCall>(ModeCall.DeadlineChanged(777L)), fakeMode.calls)
    }

    @Test fun activeSessionReArmsVideoTriggerWithDelays() = runBlocking {
        install({ 1 })
        modeOn()
        run()
        val c = constraints(unfinished().single().id)
        assertEquals(setOf(video to true), uris(unfinished().single().id))
        assertEquals(5_000L, c.contentTriggerUpdateDelayMillis)
        assertEquals(30_000L, c.contentTriggerMaxDelayMillis)
    }

    @Test fun reArmAfterTagPhotosOnCarriesBothUris() = runBlocking {
        install({ 1 })
        modeOn()
        stores.settingsRepository.setTagPhotos(true)
        run()
        assertEquals(setOf(video to true, image to true), uris(unfinished().single().id))
    }

    @Test fun modeOffDoesNotReArm() = runBlocking {
        install({ 1 })
        assertEquals(ListenableWorker.Result.success(), run())
        assertTrue(unfinished().isEmpty())
    }

    @Test fun nothingInsertedSkipsUploadAndDeadlineButReArms() = runBlocking {
        install({ 0 })
        modeOn()
        run()
        assertEquals(0, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertTrue(fakeMode.calls.isEmpty())
        assertEquals(1, unfinished().size)
    }

    @Test fun throwingReconcileStillSucceedsAndReArms() = runBlocking {
        install({ throw IllegalStateException("boom") })
        modeOn()
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(0, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertEquals(1, unfinished().size)
    }

    private fun item(state: ItemState, attempts: Int = 0, id: Long = 1) = TaggedItem(
        mediaStoreId = id, contentUri = "content://m/$id", displayName = "a.mp4", sizeBytes = 0,
        dateAddedMillis = 1, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = null,
        state = state, bytesUploaded = 0, attempts = attempts, lastError = null, uploadedAt = null, routeUsed = null,
    )

    @Test fun queuedItemWithNothingInsertedRequestsUpload() = runBlocking {
        install({ 0 })
        modeOn()
        stores.taggedItemDao.insertIgnore(item(ItemState.QUEUED))
        run()
        assertEquals(1, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertTrue(fakeMode.calls.isEmpty())
    }

    @Test fun onlyDoneItemsWithNothingInsertedRequestNoUpload() = runBlocking {
        install({ 0 })
        modeOn()
        stores.taggedItemDao.insertIgnore(item(ItemState.DONE))
        run()
        assertEquals(0, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
    }

    @Test fun failedItemBelowMaxAttemptsRequestsUpload() = runBlocking {
        install({ 0 })
        modeOn()
        stores.taggedItemDao.insertIgnore(item(ItemState.FAILED, attempts = MAX_ATTEMPTS - 1))
        run()
        assertEquals(1, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
    }

    @Test fun doneAndFinalFailedItemsRequestNothing() = runBlocking {
        install({ 0 })
        modeOn()
        stores.taggedItemDao.insertIgnore(item(ItemState.DONE, id = 1))
        stores.taggedItemDao.insertIgnore(item(ItemState.FAILED, attempts = MAX_ATTEMPTS, id = 2))
        run()
        assertEquals(0, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertTrue(fakeMode.calls.isEmpty())
    }

    @Test fun insertedAndQueuedRequestsOnce() = runBlocking {
        install({ 2 })
        modeOn()
        stores.taggedItemDao.insertIgnore(item(ItemState.QUEUED))
        run()
        assertEquals(1, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertEquals(1, fakeMode.calls.size)
    }

    @Test fun throwingReconcileWithQueuedItemRequestsNothing() = runBlocking {
        install({ error("boom") })
        modeOn()
        stores.taggedItemDao.insertIgnore(item(ItemState.QUEUED))
        assertEquals(ListenableWorker.Result.success(), run())
        assertEquals(0, upload.count(FakeUploadScheduler.Call.REQUEST_UPLOAD))
        assertEquals(1, unfinished().size)
    }
}
