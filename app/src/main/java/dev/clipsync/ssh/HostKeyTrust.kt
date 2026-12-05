package dev.clipsync.ssh

import java.security.MessageDigest
import java.security.PublicKey
import java.util.Base64
import net.schmizz.sshj.common.Buffer
import net.schmizz.sshj.transport.verification.HostKeyVerifier

object HostKeyFingerprint {
    fun sha256(key: PublicKey): String {
        val blob = Buffer.PlainBuffer().putPublicKey(key).compactData
        val digest = MessageDigest.getInstance("SHA-256").digest(blob)
        return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest)
    }
}

class TofuVerifier(private val trusted: String?) : HostKeyVerifier {
    @Volatile var presented: String? = null
        private set
    val mismatched: Boolean get() = trusted != null && presented != null && presented != trusted

    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
        val fingerprint = HostKeyFingerprint.sha256(key)
        presented = fingerprint
        return trusted == null || trusted == fingerprint
    }

    override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()
}
