package dev.clipsync.picker

import dev.clipsync.app.AppGraph
import dev.clipsync.core.Clock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.sftp.RemoteOps
import dev.clipsync.sftp.RemoteResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class ProjectCreation(
    private val remoteOps: RemoteOps,
    private val projectCache: ProjectCacheDao,
    private val clock: Clock,
) {
    /** Creates [name] on the editing machine, or records a pending create. Never changes the current project. */
    suspend fun create(name: ProjectName): Unit = withContext(NonCancellable) {
        val result = remoteOps.createProject(name)
        val now = clock.now()
        projectCache.upsert(ProjectCacheEntry(name.value, 0, now, now, result !is RemoteResult.Ok))
    }

    companion object {
        fun from(graph: AppGraph) = ProjectCreation(graph.remoteOps, graph.projectCacheDao, graph.clock)
    }
}
