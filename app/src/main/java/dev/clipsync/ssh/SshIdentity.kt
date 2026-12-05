package dev.clipsync.ssh

import java.io.File
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Provider
import java.security.Security
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.userauth.keyprovider.KeyPairWrapper
import net.schmizz.sshj.userauth.keyprovider.KeyProvider
import org.bouncycastle.jcajce.interfaces.EdDSAPrivateKey
import org.bouncycastle.jce.provider.BouncyCastleProvider

object SshSecurity {
    private const val PROVIDER_NAME = "BC"

    /** Ensures security provider "BC" is the full BouncyCastleProvider (replacing a stripped platform one). */
    @Synchronized
    fun install(): Provider {
        val current = Security.getProvider(PROVIDER_NAME)
        if (current is BouncyCastleProvider) return current
        Security.removeProvider(PROVIDER_NAME)
        return BouncyCastleProvider().also { Security.addProvider(it) }
    }
}

class SshIdentity(private val dir: File) {
    private var keyPair: KeyPair? = null

    init {
        SshSecurity.install()
    }

    @Synchronized
    fun ensureKeyPair(): KeyPair {
        keyPair?.let { return it }
        val bc = SshSecurity.install()
        val file = File(dir, KEY_FILE)
        val loaded = if (file.exists()) {
            val priv = KeyFactory.getInstance("Ed25519", bc).generatePrivate(PKCS8EncodedKeySpec(file.readBytes()))
            KeyPair((priv as EdDSAPrivateKey).publicKey, priv)
        } else {
            val generated = KeyPairGenerator.getInstance("Ed25519", bc).generateKeyPair()
            dir.mkdirs()
            val tmp = File(dir, "$KEY_FILE.tmp")
            tmp.writeBytes(generated.private.encoded)
            check(tmp.renameTo(file)) { "cannot store ssh key" }
            generated
        }
        keyPair = loaded
        return loaded
    }

    fun publicKeyLine(): String {
        val blob = Buffer.PlainBuffer().putPublicKey(ensureKeyPair().public).compactData
        return "ssh-ed25519 " + Base64.getEncoder().encodeToString(blob) + " " + COMMENT
    }

    fun keyProvider(): KeyProvider = KeyPairWrapper(ensureKeyPair())

    companion object {
        const val COMMENT = "clip-sync"
        const val KEY_FILE = "id_ed25519"
    }
}
