package dev.clipsync.ssh

import dev.clipsync.data.SettingsRepository
import java.io.Closeable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.sftp.SFTPClient

const val CONNECT_TIMEOUT_MS = 2_000

sealed interface AddressAttempt {
    class Opened(val client: SSHClient, val fingerprint: String) : AddressAttempt
    data class Mismatch(val fingerprint: String) : AddressAttempt
    data class AuthFailed(val fingerprint: String, val reason: String) : AddressAttempt
    data class Unreachable(val reason: String) : AddressAttempt
}

internal fun SSHClient.closeQuietly() {
    try {
        disconnect()
    } catch (_: Exception) {
    }
}

class AddressConnector(private val identity: SshIdentity) {
    init {
        SshSecurity.install()
    }

    /** Blocking: connects, verifies the host key against [trusted], and authenticates. */
    fun attempt(host: String, port: Int, username: String, trusted: String?): AddressAttempt {
        val client = SSHClient()
        val verifier = TofuVerifier(trusted)
        client.connectTimeout = CONNECT_TIMEOUT_MS
        client.timeout = CONNECT_TIMEOUT_MS
        client.addHostKeyVerifier(verifier)
        try {
            client.connect(host, port)
        } catch (e: Exception) {
            client.closeQuietly()
            val fp = verifier.presented
            return if (verifier.mismatched && fp != null) {
                AddressAttempt.Mismatch(fp)
            } else {
                AddressAttempt.Unreachable("connect failed: ${e.message ?: e.javaClass.simpleName}")
            }
        }
        val fingerprint = verifier.presented
        if (fingerprint == null) {
            client.closeQuietly()
            return AddressAttempt.Unreachable("connect failed: no host key")
        }
        return try {
            client.authPublickey(username, identity.keyProvider())
            AddressAttempt.Opened(client, fingerprint)
        } catch (e: Exception) {
            client.closeQuietly()
            AddressAttempt.AuthFailed(fingerprint, "auth failed: ${e.message ?: e.javaClass.simpleName}")
        }
    }
}

class RemoteSession(
    val route: String,
    val sftp: SFTPClient,
    val home: String,
    private val client: SSHClient,
) : Closeable {
    override fun close() {
        try {
            sftp.close()
        } catch (_: Exception) {
        }
        client.closeQuietly()
    }

    companion object {
        /** Opens SFTP on an authenticated client; home is the server's canonical ".". Closes the client and rethrows on failure. */
        internal fun open(route: String, client: SSHClient): RemoteSession = try {
            val sftp = client.newSFTPClient()
            RemoteSession(route, sftp, sftp.canonicalize("."), client)
        } catch (e: Exception) {
            client.closeQuietly()
            throw e
        }
    }
}

sealed interface ConnectOutcome {
    data class Connected(val session: RemoteSession) : ConnectOutcome
    data object NoRoute : ConnectOutcome
    data object HostKeyChanged : ConnectOutcome
}

class Router(
    private val settings: SettingsRepository,
    private val connector: AddressConnector,
    private val log: (String) -> Unit = {},
) {
    suspend fun connect(): ConnectOutcome = withContext(Dispatchers.IO) {
        val s = settings.current()
        var answered = 0
        var mismatched = 0
        for (address in s.addresses) {
            val result = connector.attempt(address.host, s.port, s.username, s.trustedHostKeyFingerprint)
            when (result) {
                is AddressAttempt.Opened -> {
                    val session = openSession(address.label, result.client)
                    if (session == null) {
                        answered++
                        continue
                    }
                    if (s.trustedHostKeyFingerprint == null) {
                        settings.setTrustedHostKeyFingerprint(result.fingerprint)
                    }
                    return@withContext ConnectOutcome.Connected(session)
                }
                is AddressAttempt.Mismatch -> {
                    log("host key mismatch ${address.label} ${result.fingerprint}")
                    answered++
                    mismatched++
                }
                is AddressAttempt.AuthFailed -> {
                    log("${address.label} ${result.reason}")
                    answered++
                }
                is AddressAttempt.Unreachable -> log("${address.label} ${result.reason}")
            }
        }
        if (answered > 0 && answered == mismatched) {
            ConnectOutcome.HostKeyChanged
        } else {
            log("no reachable address")
            ConnectOutcome.NoRoute
        }
    }

    private fun openSession(label: String, client: SSHClient): RemoteSession? = try {
        RemoteSession.open(label, client)
    } catch (e: Exception) {
        log("$label connect failed: sftp ${e.message ?: e.javaClass.simpleName}")
        null
    }
}
