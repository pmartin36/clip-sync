package dev.clipsync.sftp

import dev.clipsync.core.Clock
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ProjectCacheDao
import dev.clipsync.ssh.AddressAttempt
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.RemoteSession
import dev.clipsync.ssh.closeQuietly
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient

enum class KeyMatch { MATCH, MISMATCH, FIRST_USE, NOT_CHECKED }

data class AddressProbe(
    val label: String, val host: String,
    val reachable: Boolean,
    val latencyMs: Long?,
    val keyMatch: KeyMatch,
    val fingerprint: String?,
    val authenticated: Boolean,
    val error: String?,
)

data class ProbeResult(
    val addresses: List<AddressProbe>,
    val folderWritable: Boolean,
    val projectCount: Int?,
)

class ConnectionProbe(
    private val settings: SettingsRepository,
    private val connector: AddressConnector,
    private val projectCache: ProjectCacheDao,
    private val clock: Clock,
) {
    suspend fun run(): ProbeResult = withContext(Dispatchers.IO) {
        val s = settings.current()
        val trustedMatch = if (s.trustedHostKeyFingerprint == null) KeyMatch.FIRST_USE else KeyMatch.MATCH
        val probes = mutableListOf<AddressProbe>()
        var opened: SSHClient? = null
        var openedLabel = ""
        for (address in s.addresses) {
            val t0 = clock.now()
            val attempt = connector.attempt(address.host, s.port, s.username, s.trustedHostKeyFingerprint)
            val t1 = clock.now()
            probes += when (attempt) {
                is AddressAttempt.Opened -> {
                    if (opened == null) {
                        opened = attempt.client
                        openedLabel = address.label
                    } else {
                        attempt.client.closeQuietly()
                    }
                    AddressProbe(address.label, address.host, true, t1 - t0, trustedMatch, attempt.fingerprint, true, null)
                }
                is AddressAttempt.Mismatch ->
                    AddressProbe(address.label, address.host, true, t1 - t0, KeyMatch.MISMATCH, attempt.fingerprint, false, null)
                is AddressAttempt.AuthFailed ->
                    AddressProbe(address.label, address.host, true, t1 - t0, trustedMatch, attempt.fingerprint, false, attempt.reason)
                is AddressAttempt.Unreachable ->
                    AddressProbe(address.label, address.host, false, null, KeyMatch.NOT_CHECKED, null, false, attempt.reason)
            }
        }
        var writable = false
        var count: Int? = null
        val client = opened
        if (client != null) {
            try {
                RemoteSession.open(openedLabel, client).use { session ->
                    val fs = RemoteFs(session, s, projectCache, clock)
                    writable = fs.projectsFolderWritable()
                    count = fs.listProjects().size
                }
            } catch (_: Exception) {
                writable = false
                count = null
            }
        }
        ProbeResult(probes, writable, count)
    }
}
