package dev.clipsync.ssh

import java.io.File
import java.nio.file.Files
import java.security.Provider
import java.security.Security
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class SshIdentityTest {
    private fun tmp(): File = Files.createTempDirectory("clipsync-id").toFile()

    @Test fun publicKeyLineHasOpenSshShape() {
        val line = SshIdentity(tmp()).publicKeyLine()
        assertTrue(line, Regex("^ssh-ed25519 [A-Za-z0-9+/]+=* clip-sync$").matches(line))
    }

    @Test fun ensureKeyPairTwiceKeepsSameKey() {
        val id = SshIdentity(tmp())
        assertEquals(id.ensureKeyPair().public, id.ensureKeyPair().public)
    }

    @Test fun newInstanceOnSameDirReturnsSameKeyAndLine() {
        val dir = tmp()
        val a = SshIdentity(dir)
        val b = SshIdentity(dir)
        assertEquals(a.publicKeyLine(), b.publicKeyLine())
        assertEquals(a.ensureKeyPair().public, b.ensureKeyPair().public)
    }

    @Test fun keyFileIsWrittenUnderDir() {
        val dir = tmp()
        SshIdentity(dir).ensureKeyPair()
        assertTrue(File(dir, SshIdentity.KEY_FILE).isFile)
    }

    @Test fun differentDirYieldsDifferentKey() {
        assertNotEquals(SshIdentity(tmp()).publicKeyLine(), SshIdentity(tmp()).publicKeyLine())
    }

    @Test fun fingerprintMatchesIndependentOracleAndIsUnpadded() {
        TestSshServer("alice", SshIdentity(tmp()).publicKeyLine()).use { server ->
            val fp = HostKeyFingerprint.sha256(server.hostKey.public)
            assertEquals(server.fingerprint, fp)
            assertTrue(fp.startsWith("SHA256:"))
            assertFalse(fp.contains("="))
        }
    }

    @Test fun installRestoresFullBouncyCastleUnderBc() {
        val original = Security.getProvider("BC")
        try {
            Security.removeProvider("BC")
            Security.addProvider(object : Provider("BC", 1.0, "stripped") {})
            val installed = SshSecurity.install()
            assertTrue(installed is BouncyCastleProvider)
            assertSame(installed, Security.getProvider("BC"))
            assertTrue(java.security.Signature.getInstance("Ed25519", "BC") != null)
            assertSame(installed, SshSecurity.install())
        } finally {
            Security.removeProvider("BC")
            if (original != null) Security.addProvider(original)
        }
    }
}
