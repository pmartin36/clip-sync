package dev.clipsync.app

import android.content.Context
import dev.clipsync.ClipSyncApp
import dev.clipsync.core.RealClock
import dev.clipsync.data.DataGraph
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.Router
import dev.clipsync.tagging.Reconciler
import dev.clipsync.upload.LogcatUploadLogger
import dev.clipsync.upload.UploadEngine
import dev.clipsync.work.AndroidNetworkState
import dev.clipsync.work.AndroidSyncStateSource
import dev.clipsync.work.AndroidUploadScheduler
import java.io.File
import java.time.ZoneId
import dev.clipsync.core.Clock
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ExclusionDao
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.SessionDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.mode.ModeController
import dev.clipsync.platform.MediaStoreSource
import dev.clipsync.sftp.ConnectionProbe
import dev.clipsync.sftp.RemoteOps
import dev.clipsync.ssh.ForgetHostKey
import dev.clipsync.ssh.SshIdentity
import dev.clipsync.status.StatusCopy
import dev.clipsync.status.StatusRepository
import dev.clipsync.status.SyncStateSource
import dev.clipsync.status.UploadScheduler
import dev.clipsync.tagging.ManualAdd
import dev.clipsync.tagging.MediaSource
import dev.clipsync.tagging.Untag
import dev.clipsync.ui.format.Formatters
import dev.clipsync.upload.NetworkState
import dev.clipsync.work.EngineRunner

interface AppGraph {
    val settings: SettingsRepository
    val status: StatusRepository
    val statusCopy: StatusCopy
    val formatters: Formatters
    val clock: Clock
    val sessionDao: SessionDao
    val taggedItemDao: TaggedItemDao
    val exclusionDao: ExclusionDao
    val projectCacheDao: ProjectCacheDao
    val media: MediaStoreSource
    val mediaSource: MediaSource
    val identity: SshIdentity
    val network: NetworkState
    val syncState: SyncStateSource
    val uploadScheduler: UploadScheduler
    val engineRunner: EngineRunner
    val reconcile: suspend () -> Int
    val autoOffDeadline: suspend () -> Long?
    val modeController: ModeController
    val untag: Untag
    val manualAdd: ManualAdd
    val forgetHostKey: ForgetHostKey
    val remoteOps: RemoteOps
    val connectionProbe: ConnectionProbe
    val evaluateEligibility: suspend (NetworkState) -> Unit
}

class ProductionAppGraph(context: Context) : AppGraph {
    private val app = context.applicationContext
    private val database by lazy { DataGraph.database(app) }
    override val settings by lazy { SettingsRepository(DataGraph.settingsStore(app)) }
    override val sessionDao by lazy { database.sessionDao() }
    override val taggedItemDao by lazy { database.taggedItemDao() }
    override val exclusionDao by lazy { database.exclusionDao() }
    override val projectCacheDao by lazy { database.projectCacheDao() }
    override val clock: Clock = RealClock
    override val media by lazy { MediaStoreSource(app.contentResolver) }
    override val mediaSource: MediaSource get() = media
    override val identity by lazy { SshIdentity(File(app.filesDir, "ssh")) }
    private val connector by lazy { AddressConnector(identity) }
    private val router by lazy { Router(settings, connector) }
    override val network: NetworkState by lazy { AndroidNetworkState(app) }
    override val syncState: SyncStateSource by lazy { AndroidSyncStateSource(app) }
    override val status by lazy { StatusRepository(DataGraph.statusStore(app), sessionDao, taggedItemDao, settings, syncState) }
    override val formatters by lazy { Formatters(clock, ZoneId.systemDefault()) }
    override val statusCopy by lazy { StatusCopy(formatters) }
    private val engine by lazy {
        UploadEngine(taggedItemDao, projectCacheDao, settings, status, router, media, LogcatUploadLogger(), clock)
    }
    override val engineRunner by lazy { EngineRunner { n, stopped -> engine.run(n, stopped) } }
    private val reconciler by lazy { Reconciler(sessionDao, taggedItemDao, exclusionDao, settings, media, clock) }
    override val reconcile: suspend () -> Int = { reconciler.reconcile() }
    override val autoOffDeadline: suspend () -> Long? = { sessionDao.active()?.let { reconciler.autoOffDeadline(it) } }
    override val evaluateEligibility: suspend (NetworkState) -> Unit = { engine.evaluateEligibility(it) }
    override val uploadScheduler: UploadScheduler by lazy {
        AndroidUploadScheduler.create(app, evaluateEligibility, settings, status, network, sessionDao, ClipSyncApp.appScope)
    }
    override val modeController by lazy { ModeController(sessionDao, settings, reconciler, clock) }
    override val untag by lazy { Untag(sessionDao, taggedItemDao, exclusionDao, settings, router, projectCacheDao, clock) }
    override val manualAdd by lazy { ManualAdd(taggedItemDao, exclusionDao, uploadScheduler) }
    override val forgetHostKey by lazy { ForgetHostKey(settings, status, taggedItemDao, uploadScheduler) }
    override val remoteOps by lazy { RemoteOps(router, settings, projectCacheDao, status, clock) }
    override val connectionProbe by lazy { ConnectionProbe(settings, connector, projectCacheDao, clock) }
}

object AppGraphs {
    @Volatile private var installed: AppGraph? = null
    @Volatile private var production: AppGraph? = null

    fun get(context: Context): AppGraph =
        installed ?: production ?: synchronized(this) {
            installed ?: production ?: ProductionAppGraph(context.applicationContext).also { production = it }
        }

    internal val productionBuilt: Boolean get() = production != null

    fun install(graph: AppGraph) {
        installed = graph
    }

    fun reset() {
        synchronized(this) {
            installed = null
            production = null
        }
    }
}
