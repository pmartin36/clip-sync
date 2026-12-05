package dev.clipsync.ssh

import dev.clipsync.data.Address
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.status.BlockedReason
import dev.clipsync.status.StatusRepository
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.FakeUploadScheduler
import dev.clipsync.testing.FakeUploadScheduler.Call
import dev.clipsync.testing.TestStores
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ForgetHostKeyTest {
    @get:Rule val stores = TestStores()
    private val scheduler = FakeUploadScheduler()

    private fun status() = StatusRepository(
        stores.statusStore, stores.sessionDao, stores.taggedItemDao, stores.settingsRepository, FakeSyncStateSource(),
    )

    private fun forget(status: StatusRepository) =
        ForgetHostKey(stores.settingsRepository, status, stores.taggedItemDao, scheduler)

    private fun item(state: ItemState) = TaggedItem(
        mediaStoreId = 1, contentUri = "content://m/1", displayName = "a.mp4", sizeBytes = 1,
        dateAddedMillis = 1, mimeType = "video/mp4", durationMs = null, project = "p", sessionId = null,
        state = state, bytesUploaded = 0, attempts = 0, lastError = null, uploadedAt = null, routeUsed = null,
    )

    @Test fun clearsFingerprintAndBlockedReason() = runTest {
        val settings = stores.settingsRepository
        val status = status()
        settings.setTrustedHostKeyFingerprint("SHA256:abc")
        status.setBlocked(BlockedReason.HOST_KEY_CHANGED)
        forget(status).invoke()
        assertNull(settings.current().trustedHostKeyFingerprint)
        assertEquals(BlockedReason.NONE, status.status.first().blockedReason)
    }

    @Test fun requestsUploadOnceWhenItemsPending() = runTest {
        stores.taggedItemDao.insertIgnore(item(ItemState.QUEUED))
        forget(status()).invoke()
        assertEquals(1, scheduler.count(Call.REQUEST_UPLOAD))
    }

    @Test fun doesNotRequestUploadWhenNothingPending() = runTest {
        forget(status()).invoke()
        assertEquals(0, scheduler.count(Call.REQUEST_UPLOAD))
    }

    @Test fun doesNotRequestUploadWhenOnlyDoneItems() = runTest {
        stores.taggedItemDao.insertIgnore(item(ItemState.DONE))
        forget(status()).invoke()
        assertEquals(0, scheduler.count(Call.REQUEST_UPLOAD))
    }

    @Test fun nextConnectionTrustsTheNewKey() = runTest {
        val identity = SshIdentity(Files.createTempDirectory("clipsync-id").toFile())
        val settings = stores.settingsRepository
        TestSshServer("alice", identity.publicKeyLine()).use { server ->
            settings.setUsername("alice")
            settings.setPort(server.port)
            settings.setAddresses(listOf(Address("lan", server.host)))
            val router = Router(settings, AddressConnector(identity))
            (router.connect() as ConnectOutcome.Connected).session.close()
            server.hostKey = TestSshServer.newHostKey()
            assertEquals(ConnectOutcome.HostKeyChanged, router.connect())
            forget(status()).invoke()
            val after = router.connect()
            assertTrue(after is ConnectOutcome.Connected)
            (after as ConnectOutcome.Connected).session.close()
            assertEquals(server.fingerprint, settings.current().trustedHostKeyFingerprint)
        }
    }
}
