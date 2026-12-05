package dev.clipsync.sftp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemotePathsTest {
    private val home = "/home/alice"

    @Test fun tildeFolderExpands() = assertEquals("/home/alice/Videos/YouTube", RemotePaths.projectsRoot(home, "~/Videos/YouTube"))
    @Test fun trailingSlashIgnored() = assertEquals("/home/alice/Videos/YouTube", RemotePaths.projectsRoot(home, "~/Videos/YouTube/"))
    @Test fun bareTildeIsHome() = assertEquals("/home/alice", RemotePaths.projectsRoot(home, "~"))
    @Test fun absoluteUnchanged() = assertEquals("/srv/videos", RemotePaths.projectsRoot(home, "/srv/videos"))
    @Test fun relativeJoinsHome() = assertEquals("/home/alice/Videos", RemotePaths.projectsRoot(home, "Videos"))
    @Test fun rootHomeHasNoDoubleSlash() = assertEquals("/Videos/YouTube", RemotePaths.projectsRoot("/", "~/Videos/YouTube"))

    @Test fun projectDirJoins() = assertEquals("/home/alice/Videos/YouTube/ep3", RemotePaths.projectDir(home, "~/Videos/YouTube", "ep3"))
    @Test fun fileJoins() = assertEquals("/home/alice/Videos/YouTube/ep3/a.mp4", RemotePaths.file(home, "~/Videos/YouTube", "ep3", "a.mp4"))
    @Test fun partAppendsSuffix() = assertEquals("/home/alice/Videos/YouTube/ep3/a.mp4.part", RemotePaths.part(home, "~/Videos/YouTube", "ep3", "a.mp4"))
    @Test fun probeFileSitsUnderRoot() =
        assertEquals(RemotePaths.projectsRoot(home, "~/Videos/YouTube") + "/.clip-sync-probe", RemotePaths.probeFile(home, "~/Videos/YouTube"))

    @Test fun displayIsUnexpanded() = assertEquals("~/Videos/YouTube/ep3", RemotePaths.display("~/Videos/YouTube", "ep3"))
    @Test fun displayTrailingSlash() = assertEquals("~/Videos/YouTube/ep3", RemotePaths.display("~/Videos/YouTube/", "ep3"))

    @Test fun isPartTrue() = assertTrue(RemotePaths.isPart("a.mp4.part"))
    @Test fun isPartFalse() = assertFalse(RemotePaths.isPart("a.mp4"))
}
