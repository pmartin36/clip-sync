package dev.clipsync.sftp

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val SCREEN_PATH = Regex("""^src/[^/]+/java/dev/clipsync/(widget|picker|settings|ui|gallery)/""")
private val BANNED = Regex("""\b(Router|AddressConnector|RemoteSession|RemoteFs|ConnectOutcome|withRemote)\b|\bnet\s*\.\s*schmizz\b""")

/** One message per direct router, connector, session, RemoteFs or sshj use in a screen-package file. */
fun remoteAccessViolations(source: String, relPath: String): List<String> {
    if (!SCREEN_PATH.containsMatchIn(relPath)) return emptyList()
    return SourceScan.codeOnly(source).lines().mapIndexedNotNull { i, line ->
        BANNED.find(line)?.let { "$relPath:${i + 1}: ${it.value}" }
    }
}

class RemoteAccessOwnershipTest {
    private fun path(pkg: String) = "src/main/java/dev/clipsync/$pkg/X.kt"
    private fun fails(code: String, pkg: String) = assertTrue(code, remoteAccessViolations(code, path(pkg)).isNotEmpty())
    private fun passes(code: String, pkg: String) = assertEquals(code, emptyList<String>(), remoteAccessViolations(code, path(pkg)))

    @Test fun routerImportInPickerFails() = fails("import dev.clipsync.ssh.Router", "picker")
    @Test fun remoteFsConstructionInPickerFails() = fails("val fs = RemoteFs(session, s, cache, clock)", "picker")
    @Test fun connectorInSettingsFails() = fails("val c = AddressConnector(identity)", "settings")
    @Test fun remoteSessionInWidgetFails() = fails("fun f(s: RemoteSession) {}", "widget")
    @Test fun withRemoteInGalleryFails() = fails("remoteOps.withRemote { it.listFiles(\"p\") }", "gallery")
    @Test fun connectOutcomeInUiFails() = fails("when (o) { is ConnectOutcome.NoRoute -> 1 }", "ui")
    @Test fun sshjInUiFails() = fails("val c = net.schmizz.sshj.SSHClient()", "ui")

    @Test fun ownerMayUseRouterAndRemoteFs() = passes("val r: Router; val f = RemoteFs(s, a, b, c)", "sftp")
    @Test fun settingsMayUseProbeAndForget() =
        passes("val r = graph.connectionProbe.run()\nval f = graph.forgetHostKey()\nval t: ForgetHostKey\nval p: ConnectionProbe", "settings")
    @Test fun pickerMayUseRemoteOps() = passes("val l = remoteOps.listProjects()\nval p: RemoteProject", "picker")
    @Test fun taggingMayConstructRemoteFs() = passes("val fs = RemoteFs(a, b, c, d)", "tagging")
    @Test fun commentPasses() = passes("// Router and RemoteFs", "settings")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertEquals(emptyList<String>(), files.flatMap { remoteAccessViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
