package dev.clipsync.sftp

import dev.clipsync.core.Clock
import dev.clipsync.data.ProjectName
import dev.clipsync.data.Settings
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ssh.RemoteSession
import java.io.IOException
import java.util.EnumSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.sftp.SFTPException

data class RemoteProject(val name: String, val fileCount: Int, val lastModified: Long)
data class RemoteFile(val name: String, val size: Long, val mtime: Long)

class RemoteFs(
    private val session: RemoteSession,
    private val settings: Settings,
    private val projectCache: ProjectCacheDao,
    private val clock: Clock,
) {
    private val home get() = session.home
    private val folder get() = settings.projectsFolder

    suspend fun listProjects(): List<RemoteProject> {
        val list = withContext(Dispatchers.IO) {
            val entries = lsOrEmpty(RemotePaths.projectsRoot(home, folder))
            entries.filter { it.isDirectory }.map { dir ->
                val files = lsOrEmpty(RemotePaths.projectDir(home, folder, dir.name))
                RemoteProject(dir.name, files.count { it.isRegularFile && !RemotePaths.isPart(it.name) }, dir.attributes.mtime * 1000)
            }.sortedWith(compareByDescending<RemoteProject> { it.lastModified }.thenBy { it.name })
        }
        val now = clock.now()
        projectCache.replaceAll(list.map { ProjectCacheEntry(it.name, it.fileCount, it.lastModified, now, false) })
        return list
    }

    suspend fun createProject(name: ProjectName) = mkdirProject(name.value)

    suspend fun ensureProjectDir(project: ProjectName) = mkdirProject(project.value)

    suspend fun listFiles(project: String): List<RemoteFile> = withContext(Dispatchers.IO) {
        lsOrEmpty(RemotePaths.projectDir(home, folder, project))
            .filter { it.isRegularFile && !RemotePaths.isPart(it.name) }
            .map { RemoteFile(it.name, it.attributes.size, it.attributes.mtime * 1000) }
    }

    suspend fun stat(project: String, name: String): RemoteFile? = withContext(Dispatchers.IO) {
        session.sftp.statExistence(RemotePaths.file(home, folder, project, name))?.let {
            RemoteFile(name, it.size, it.mtime * 1000)
        }
    }

    suspend fun deleteFile(project: String, name: String) =
        remove(RemotePaths.file(home, folder, project, name))

    suspend fun deletePart(project: String, name: String) =
        remove(RemotePaths.part(home, folder, project, name))

    suspend fun projectsFolderWritable(): Boolean = withContext(Dispatchers.IO) {
        try {
            session.sftp.mkdirs(RemotePaths.projectsRoot(home, folder))
            val probe = RemotePaths.probeFile(home, folder)
            session.sftp.open(probe, EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)).close()
            session.sftp.rm(probe)
            true
        } catch (_: IOException) {
            false
        }
    }

    private suspend fun mkdirProject(project: String) = withContext(Dispatchers.IO) {
        session.sftp.mkdirs(RemotePaths.projectDir(home, folder, project))
    }

    private suspend fun remove(path: String) = withContext(Dispatchers.IO) {
        try {
            session.sftp.rm(path)
        } catch (e: IOException) {
            if (!isNoSuchFile(e)) throw e
        }
    }

    private fun lsOrEmpty(path: String): List<RemoteResourceInfo> = try {
        session.sftp.ls(path)
    } catch (e: IOException) {
        if (isNoSuchFile(e)) emptyList() else throw e
    }

    private fun isNoSuchFile(e: IOException): Boolean =
        e is SFTPException && e.statusCode == Response.StatusCode.NO_SUCH_FILE
}
