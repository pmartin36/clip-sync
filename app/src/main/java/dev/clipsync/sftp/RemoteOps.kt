package dev.clipsync.sftp

import dev.clipsync.core.Clock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.ssh.ConnectOutcome
import dev.clipsync.ssh.Router
import dev.clipsync.status.ConnectionResult
import dev.clipsync.status.StatusRepository
import kotlinx.coroutines.CancellationException

sealed interface RemoteResult<out T> {
    data class Ok<out T>(val value: T, val route: String) : RemoteResult<T>
    data object NoRoute : RemoteResult<Nothing>
    data object HostKeyChanged : RemoteResult<Nothing>
    data class Failed(val message: String) : RemoteResult<Nothing>
}

class RemoteOps(
    private val router: Router,
    private val settings: SettingsRepository,
    private val projectCache: ProjectCacheDao,
    private val status: StatusRepository,
    private val clock: Clock,
) {
    suspend fun listProjects(): RemoteResult<List<RemoteProject>> = withRemote { it.listProjects() }
    suspend fun createProject(name: ProjectName): RemoteResult<Unit> = withRemote { it.createProject(name) }
    suspend fun listFiles(project: String): RemoteResult<List<RemoteFile>> = withRemote { it.listFiles(project) }
    suspend fun deleteFile(project: String, name: String): RemoteResult<Unit> = withRemote { it.deleteFile(project, name) }

    internal suspend fun <T> withRemote(block: suspend (RemoteFs) -> T): RemoteResult<T> = try {
        when (val outcome = router.connect()) {
            is ConnectOutcome.NoRoute -> {
                status.setConnection(ConnectionResult.Failed)
                RemoteResult.NoRoute
            }
            is ConnectOutcome.HostKeyChanged -> RemoteResult.HostKeyChanged
            is ConnectOutcome.Connected -> {
                val value = outcome.session.use { block(RemoteFs(it, settings.current(), projectCache, clock)) }
                status.setConnection(ConnectionResult.Connected(outcome.session.route))
                RemoteResult.Ok(value, outcome.session.route)
            }
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        RemoteResult.Failed(e.message ?: e.javaClass.simpleName)
    }
}
