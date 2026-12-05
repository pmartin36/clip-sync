package dev.clipsync.sftp

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.ConnectOutcome
import dev.clipsync.ssh.RemoteSession
import dev.clipsync.ssh.Router
import dev.clipsync.ssh.SshIdentity
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.nio.file.attribute.PosixFilePermissions
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RemoteFsTest {
    @get:Rule val stores = TestStores()
    private val identity = SshIdentity(Files.createTempDirectory("clipsync-id").toFile())
    private val closeables = mutableListOf<Closeable>()
    private val clock = FakeClock(5_000)
    private val server = TestSshServer("alice", identity.publicKeyLine()).also { closeables.add(it) }

    @After fun tearDown() { closeables.forEach { runCatching { it.close() } } }

    private val root: Path get() = server.homePath().resolve("Videos/YouTube")

    private suspend fun fs(): RemoteFs {
        val s = stores.settingsRepository
        s.setUsername("alice"); s.setPort(server.port)
        s.setAddresses(listOf(Address("lan", server.host)))
        val session = (Router(s, AddressConnector(identity)).connect() as ConnectOutcome.Connected).session
        closeables.add(session)
        return RemoteFs(session, s.current(), stores.projectCacheDao, clock)
    }

    private fun name(v: String) = ProjectName.parse(v)!!
    private fun mtime(p: Path, seconds: Long) { Files.setLastModifiedTime(p, FileTime.fromMillis(seconds * 1000)) }
    private fun write(p: Path, text: String = "x") { Files.createDirectories(p.parent); p.toFile().writeText(text) }

    private fun <T> readOnly(dir: Path, block: () -> T): T {
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"))
        try { return block() } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    @Test fun createProjectMakesNestedMissingDirectories() = runTest {
        val fs = fs()
        assertFalse(Files.exists(root))
        fs.createProject(name("ep1"))
        assertTrue(Files.isDirectory(root.resolve("ep1")))
    }

    @Test fun ensureProjectDirTwiceKeepsFiles() = runTest {
        val fs = fs()
        fs.ensureProjectDir(name("ep1"))
        write(root.resolve("ep1/a.mp4"))
        fs.ensureProjectDir(name("ep1"))
        assertTrue(Files.exists(root.resolve("ep1/a.mp4")))
    }

    @Test fun listProjectsDirectoriesOnlyNewestFirstWithCounts() = runTest {
        val fs = fs()
        write(root.resolve("old/a.mp4")); write(root.resolve("old/b.mp4.part")); Files.createDirectories(root.resolve("old/sub"))
        write(root.resolve("mid/a.mp4")); write(root.resolve("mid/b.mp4"))
        Files.createDirectories(root.resolve("new"))
        write(root.resolve("loose.txt"))
        mtime(root.resolve("old"), 1_700_000_100)
        mtime(root.resolve("mid"), 1_700_000_200)
        mtime(root.resolve("new"), 1_700_000_300)
        val list = fs.listProjects()
        assertEquals(
            listOf(
                RemoteProject("new", 0, 1_700_000_300_000),
                RemoteProject("mid", 2, 1_700_000_200_000),
                RemoteProject("old", 1, 1_700_000_100_000),
            ),
            list,
        )
    }

    @Test fun listProjectsReplacesCacheWithClockTime() = runTest {
        val fs = fs()
        write(root.resolve("ep1/a.mp4")); mtime(root.resolve("ep1"), 1_700_000_100)
        val list = fs.listProjects()
        assertEquals(
            listOf(ProjectCacheEntry("ep1", 1, 1_700_000_100_000, 5_000, false)),
            stores.projectCacheDao.all().first(),
        )
        assertEquals(1, list.size)
    }

    @Test fun listProjectsKeepsPendingAndDropsStale() = runTest {
        val fs = fs()
        stores.projectCacheDao.upsert(ProjectCacheEntry("pending", 0, 1, 1, true))
        stores.projectCacheDao.upsert(ProjectCacheEntry("stale", 0, 1, 1, false))
        Files.createDirectories(root.resolve("real"))
        fs.listProjects()
        assertEquals(setOf("pending", "real"), stores.projectCacheDao.all().first().map { it.name }.toSet())
    }

    @Test fun listProjectsMissingFolderIsEmpty() = runTest {
        assertEquals(emptyList<RemoteProject>(), fs().listProjects())
    }

    @Test fun listFilesExcludesPartsAndDirectories() = runTest {
        val fs = fs()
        write(root.resolve("ep1/a.mp4"), "hello")
        write(root.resolve("ep1/b.mp4.part"))
        Files.createDirectories(root.resolve("ep1/sub"))
        mtime(root.resolve("ep1/a.mp4"), 1_700_000_123)
        assertEquals(listOf(RemoteFile("a.mp4", 5, 1_700_000_123_000)), fs.listFiles("ep1"))
    }

    @Test fun listFilesMissingProjectIsEmpty() = runTest {
        assertEquals(emptyList<RemoteFile>(), fs().listFiles("nope"))
    }

    @Test fun statReturnsSizeAndMtime() = runTest {
        val fs = fs()
        write(root.resolve("ep1/a.mp4"), "abc"); mtime(root.resolve("ep1/a.mp4"), 1_700_000_123)
        assertEquals(RemoteFile("a.mp4", 3, 1_700_000_123_000), fs.stat("ep1", "a.mp4"))
    }

    @Test fun statMissingIsNull() = runTest {
        val fs = fs()
        Files.createDirectories(root.resolve("ep1"))
        assertNull(fs.stat("ep1", "a.mp4"))
    }

    @Test fun deleteFileRemovesIt() = runTest {
        val fs = fs()
        write(root.resolve("ep1/a.mp4"))
        fs.deleteFile("ep1", "a.mp4")
        assertFalse(Files.exists(root.resolve("ep1/a.mp4")))
    }

    @Test fun deletePartLeavesFinalFile() = runTest {
        val fs = fs()
        write(root.resolve("ep1/a.mp4")); write(root.resolve("ep1/a.mp4.part"))
        fs.deletePart("ep1", "a.mp4")
        assertFalse(Files.exists(root.resolve("ep1/a.mp4.part")))
        assertTrue(Files.exists(root.resolve("ep1/a.mp4")))
    }

    @Test fun deletesOfAbsentFilesAreNoOps() = runTest {
        val fs = fs()
        Files.createDirectories(root.resolve("ep1"))
        fs.deleteFile("ep1", "a.mp4")
        fs.deletePart("ep1", "a.mp4")
    }

    @Test fun deleteFileInReadOnlyDirectoryThrows() = runTest {
        val fs = fs()
        write(root.resolve("ep1/a.mp4"))
        readOnly(root.resolve("ep1")) {
            assertThrows(Exception::class.java) { kotlinx.coroutines.runBlocking { fs.deleteFile("ep1", "a.mp4") } }
        }
        assertTrue(Files.exists(root.resolve("ep1/a.mp4")))
    }

    @Test fun folderWritableTrueLeavesNoProbeFile() = runTest {
        val fs = fs()
        assertTrue(fs.projectsFolderWritable())
        assertFalse(Files.exists(root.resolve(RemotePaths.PROBE_NAME)))
    }

    @Test fun folderWritableFalseWhenReadOnly() = runTest {
        val fs = fs()
        Files.createDirectories(root)
        readOnly(root) { assertFalse(kotlinx.coroutines.runBlocking { fs.projectsFolderWritable() }) }
    }

    @Test fun oneSessionServesAllCalls() = runTest {
        val fs = fs()
        fs.createProject(name("ep1")); fs.listProjects(); fs.listFiles("ep1"); fs.stat("ep1", "a"); fs.projectsFolderWritable()
        assertEquals(1, server.sessionsOpened)
    }
}
