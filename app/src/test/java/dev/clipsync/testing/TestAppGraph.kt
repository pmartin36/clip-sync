package dev.clipsync.testing

import dev.clipsync.app.AppGraph
import dev.clipsync.core.Clock
import dev.clipsync.core.FakeClock
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ExclusionDao
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.SessionDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.mode.ModeController
import dev.clipsync.platform.MediaStoreSource
import dev.clipsync.sftp.ConnectionProbe
import dev.clipsync.sftp.RemoteOps
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.ForgetHostKey
import dev.clipsync.ssh.Router
import dev.clipsync.ssh.SshIdentity
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.SyncStateSource
import dev.clipsync.status.UploadScheduler
import dev.clipsync.tagging.ManualAdd
import dev.clipsync.tagging.MediaSource
import dev.clipsync.tagging.Reconciler
import dev.clipsync.tagging.Untag
import dev.clipsync.ui.format.Formatters
import dev.clipsync.upload.NetworkState
import dev.clipsync.upload.RunResult
import dev.clipsync.work.EngineRun
import dev.clipsync.work.EngineRunner
import java.io.File
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/** An [AppGraph] over [TestStores] where every member is overridable; reconcile and engine calls are recorded in order. */
class TestAppGraph(
    stores: TestStores,
    override val clock: Clock = FakeClock(0L),
    override val settings: SettingsRepository = stores.settingsRepository,
    override val sessionDao: SessionDao = stores.sessionDao,
    override val taggedItemDao: TaggedItemDao = stores.taggedItemDao,
    override val exclusionDao: ExclusionDao = stores.exclusionDao,
    override val projectCacheDao: ProjectCacheDao = stores.projectCacheDao,
    override val network: NetworkState = FakeNetworkState(),
    override val syncState: SyncStateSource = FakeSyncStateSource(),
    override val uploadScheduler: UploadScheduler = FakeUploadScheduler(),
    override val status: StatusRepository = StatusRepository(stores.statusStore, sessionDao, taggedItemDao, settings, syncState),
    override val formatters: Formatters = Formatters(clock, ZoneOffset.UTC),
    override val statusCopy: StatusCopy = StatusCopy(formatters),
    override val media: MediaStoreSource = MediaStoreSource(stores.context.contentResolver),
    override val identity: SshIdentity = SshIdentity(File(stores.context.filesDir, "ssh")),
    override val mediaSource: MediaSource = FakeMediaSource(),
    val reconciler: Reconciler = Reconciler(sessionDao, taggedItemDao, exclusionDao, settings, mediaSource, clock),
    override val modeController: ModeController = ModeController(sessionDao, settings, reconciler, clock),
    val connector: AddressConnector = AddressConnector(identity),
    val router: Router = Router(settings, connector),
    override val remoteOps: RemoteOps = RemoteOps(router, settings, projectCacheDao, status, clock),
    override val connectionProbe: ConnectionProbe = ConnectionProbe(settings, connector, projectCacheDao, clock),
    override val untag: Untag = Untag(sessionDao, taggedItemDao, exclusionDao, settings, router, projectCacheDao, clock),
    override val manualAdd: ManualAdd = ManualAdd(taggedItemDao, exclusionDao, uploadScheduler),
    override val forgetHostKey: ForgetHostKey = ForgetHostKey(settings, status, taggedItemDao, uploadScheduler),
    val engineRun: EngineRun = EngineRun { _, _ -> RunResult.DONE_ALL },
    val reconcileBody: suspend () -> Int = { reconciler.reconcile() },
    override val autoOffDeadline: suspend () -> Long? = { null },
    override val evaluateEligibility: suspend (NetworkState) -> Unit = {},
) : AppGraph {
    private val recorded = CopyOnWriteArrayList<String>()

    /** "reconcile" and "engine" entries in call order. */
    val calls: List<String> get() = recorded.toList()

    override val reconcile: suspend () -> Int = { recorded.add("reconcile"); reconcileBody() }
    override val engineRunner: EngineRunner = EngineRunner { n, s -> recorded.add("engine"); engineRun.run(n, s) }

    companion object {
        /** Returns [results] in order; after the last one it keeps returning the last. */
        fun scripted(vararg results: RunResult): EngineRun {
            require(results.isNotEmpty())
            val next = AtomicInteger(0)
            return EngineRun { _, _ -> results[minOf(next.getAndIncrement(), results.size - 1)] }
        }
    }
}
