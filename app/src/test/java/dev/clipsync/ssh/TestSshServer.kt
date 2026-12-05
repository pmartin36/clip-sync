package dev.clipsync.ssh

import java.io.Closeable
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.security.KeyPair
import java.util.concurrent.atomic.AtomicInteger
import org.apache.sshd.common.config.keys.AuthorizedKeyEntry
import org.apache.sshd.common.config.keys.KeyUtils
import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory
import org.apache.sshd.common.keyprovider.KeyPairProvider
import org.apache.sshd.common.session.Session
import org.apache.sshd.common.session.SessionListener
import org.apache.sshd.common.util.security.SecurityUtils
import org.apache.sshd.server.SshServer
import org.apache.sshd.server.channel.ChannelSession
import org.apache.sshd.server.command.Command
import org.apache.sshd.sftp.server.SftpSubsystem
import org.apache.sshd.sftp.server.SftpSubsystemFactory

/** In-process SFTP server rooted at a temp dir with public-key auth for one username. */
class TestSshServer(
    val username: String,
    authorizedKeyLine: String,
    val host: String = "127.0.0.1",
    port: Int = 0,
    hostKey: KeyPair = newHostKey(),
    val root: Path = Files.createTempDirectory("clipsync-sftp"),
    val homeDir: String = "/home/$username",
) : Closeable {
    private val authorized = AuthorizedKeyEntry.parseAuthorizedKeyEntry(authorizedKeyLine)
        .resolvePublicKey(null, null, null)
    private val opened = AtomicInteger()
    private val server: SshServer = SshServer.setUpDefaultServer()

    val port: Int
    val sessionsOpened: Int get() = opened.get()
    val fingerprint: String get() = KeyUtils.getFingerPrint(hostKey.public)

    var hostKey: KeyPair = hostKey
        set(value) {
            field = value
            server.keyPairProvider = KeyPairProvider.wrap(value)
        }

    init {
        Files.createDirectories(homePath())
        server.host = host
        server.port = port
        server.keyPairProvider = KeyPairProvider.wrap(hostKey)
        server.publickeyAuthenticator = org.apache.sshd.server.auth.pubkey.PublickeyAuthenticator { user, key, _ ->
            user == username && KeyUtils.compareKeys(authorized, key)
        }
        server.fileSystemFactory = VirtualFileSystemFactory(root)
        val home = homeDir
        server.subsystemFactories = listOf(object : SftpSubsystemFactory() {
            override fun createSubsystem(channel: ChannelSession): Command =
                object : SftpSubsystem(channel, this) {
                    override fun getDefaultDirectory(): Path = super.getDefaultDirectory().fileSystem.getPath(home)
                }
        })
        server.addSessionListener(object : SessionListener {
            override fun sessionCreated(session: Session) { opened.incrementAndGet() }
        })
        server.start()
        this.port = server.port
    }

    fun homePath(): Path = root.resolve(homeDir.trimStart('/'))

    override fun close() {
        server.stop(true)
    }

    companion object {
        fun newHostKey(): KeyPair =
            SecurityUtils.getKeyPairGenerator(SecurityUtils.EDDSA).apply { initialize(256) }.generateKeyPair()

        /** Listens but never accepts, with the accept queue filled so further connects hang. */
        fun blackhole(host: String, port: Int): Closeable {
            val ss = ServerSocket(port, 1, InetAddress.getByName(host))
            val fillers = mutableListOf<Socket>()
            repeat(8) {
                val s = Socket()
                try {
                    s.connect(InetSocketAddress(host, ss.localPort), 200)
                    fillers.add(s)
                } catch (_: Exception) {
                    s.close()
                    return@repeat
                }
            }
            return Closeable { fillers.forEach { runCatching { it.close() } }; ss.close() }
        }

        /** Accepts TCP connections and never writes a byte. */
        fun stalled(host: String, port: Int): Closeable {
            val ss = ServerSocket(port, 50, InetAddress.getByName(host))
            val accepted = java.util.concurrent.CopyOnWriteArrayList<Socket>()
            val t = Thread {
                try { while (true) accepted.add(ss.accept()) } catch (_: Exception) {}
            }.apply { isDaemon = true; start() }
            return Closeable { ss.close(); accepted.forEach { runCatching { it.close() } }; t.interrupt() }
        }
    }
}
