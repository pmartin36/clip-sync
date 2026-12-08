package dev.clipsync.upload

import dev.clipsync.core.FakeClock
import dev.clipsync.data.Address
import dev.clipsync.data.db.ItemState
import dev.clipsync.data.db.TaggedItem
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.ssh.AddressConnector
import dev.clipsync.ssh.Router
import dev.clipsync.ssh.SshIdentity
import dev.clipsync.ssh.TestSshServer
import dev.clipsync.status.StatusRepository
import dev.clipsync.testing.FakeNetworkState
import dev.clipsync.testing.FakeSourceReader
import dev.clipsync.testing.FakeSyncStateSource
import dev.clipsync.testing.RecordingUploadLogger
import dev.clipsync.testing.TestStores
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** Wraps the real DAO and records the calls the engine tests observe; `onById` runs before each re-read. */
class CountingTaggedItemDao(private val real: TaggedItemDao) : TaggedItemDao by real {
    val byIdCalls = AtomicInteger()
    val progress = CopyOnWriteArrayList<Long>()
    val events = CopyOnWriteArrayList<String>()
    @Volatile var onById: suspend (Int) -> Unit = {}
    @Volatile var afterById: suspend (Int, TaggedItem?) -> Unit = { _, _ -> }
    @Volatile var onProgress: suspend (Long) -> Unit = {}

    override suspend fun byId(id: Long): TaggedItem? {
        val n = byIdCalls.incrementAndGet()
        events.add("byId")
        onById(n)
        val row = real.byId(id)
        afterById(n, row)
        return row
    }

    override suspend fun updateProgress(id: Long, bytesUploaded: Long) {
        onProgress(bytesUploaded)
        progress.add(bytesUploaded)
        events.add("progress:$bytesUploaded")
        real.updateProgress(id, bytesUploaded)
    }

    override suspend fun updateSize(id: Long, sizeBytes: Long) {
        events.add("size:$sizeBytes")
        real.updateSize(id, sizeBytes)
    }

    override suspend fun markDone(id: Long, uploadedAt: Long, routeUsed: String) {
        events.add("done:$id")
        real.markDone(id, uploadedAt, routeUsed)
    }
}

/** Counts isPending calls per uri and delegates everything else. */
class CountingSourceReader(private val inner: SourceReader) : SourceReader by inner {
    val pendingChecks = ConcurrentHashMap<String, AtomicInteger>()
    override fun isPending(uri: String): Boolean {
        pendingChecks.getOrPut(uri) { AtomicInteger() }.incrementAndGet()
        return inner.isPending(uri)
    }
    fun checks(uri: String): Int = pendingChecks[uri]?.get() ?: 0
}

/** Streams fail with IOException once `failAfter` bytes have been served. */
class FailingSourceReader(
    private val inner: SourceReader,
    private val failAfter: Long,
    private val uris: Set<String>? = null,
) : SourceReader by inner {
    override fun open(uri: String, offset: Long): InputStream {
        val s = inner.open(uri, offset)
        if (uris != null && uri !in uris) return s
        var served = 0L
        return object : InputStream() {
            override fun read(): Int {
                if (served >= failAfter) throw IOException("boom")
                return s.read().also { if (it >= 0) served++ }
            }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (served >= failAfter) throw IOException("boom")
                val want = minOf(len.toLong(), failAfter - served).toInt()
                return s.read(b, off, want).also { if (it > 0) served += it }
            }
        }
    }
}

/** The row is present but the file is gone: `open` throws FileNotFoundException for `uris`. */
class FileGoneSourceReader(private val inner: SourceReader, private val uris: Set<String>) : SourceReader by inner {
    override fun open(uri: String, offset: Long): InputStream {
        if (uri in uris) throw java.io.FileNotFoundException(uri)
        return inner.open(uri, offset)
    }
}

class EngineFixture(val stores: TestStores) : Closeable {
    val identity = SshIdentity(Files.createTempDirectory("clipsync-id").toFile())
    val server = TestSshServer("alice", identity.publicKeyLine())
    val clock = FakeClock(10_000)
    val fake = FakeSourceReader()
    val source = CountingSourceReader(fake)
    val logger = RecordingUploadLogger()
    val network = FakeNetworkState()
    val dao = CountingTaggedItemDao(stores.taggedItemDao)
    val status = StatusRepository(
        stores.statusStore, stores.sessionDao, stores.taggedItemDao, stores.settingsRepository, FakeSyncStateSource(),
    )
    val delays = CopyOnWriteArrayList<Long>()
    @Volatile var onDelay: (Int) -> Unit = {}
    @Volatile var stopped = false

    suspend fun configure(username: String = "alice") {
        val s = stores.settingsRepository
        s.setUsername(username); s.setPort(server.port)
        s.setAddresses(listOf(Address("lan", server.host)))
    }

    fun engine(
        chunk: Int = 4096,
        reader: SourceReader = source,
        itemDao: TaggedItemDao = dao,
    ) = UploadEngine(
        itemDao, stores.projectCacheDao, stores.settingsRepository, status,
        Router(stores.settingsRepository, AddressConnector(identity)),
        reader, logger, clock,
        { ms -> delays.add(ms); clock.advanceBy(ms); onDelay(delays.size) },
        chunk,
    )

    suspend fun enqueue(
        name: String,
        bytes: ByteArray,
        project: String = "ep1",
        mediaId: Long = nextMedia++,
        dateAdded: Long = mediaId,
        state: ItemState = ItemState.QUEUED,
        pending: Boolean = false,
        attempts: Int = 0,
        present: Boolean = true,
        sizeBytes: Long = bytes.size.toLong(),
        sourcePending: Boolean = false,
    ): Long {
        val uri = uri(mediaId)
        if (present) fake.put(uri, bytes, pending)
        return stores.taggedItemDao.insertIgnore(
            TaggedItem(
                mediaStoreId = mediaId, contentUri = uri, displayName = name, sizeBytes = sizeBytes,
                dateAddedMillis = dateAdded, mimeType = "video/mp4", durationMs = null, project = project,
                sessionId = null, state = state, bytesUploaded = 0, attempts = attempts, lastError = null,
                uploadedAt = null, routeUsed = null, sourcePending = sourcePending,
            ),
        )
    }

    fun uri(mediaId: Long) = "content://x/$mediaId"
    fun remote(project: String, name: String): Path = server.homePath().resolve("Videos/YouTube/$project/$name")
    fun bytes(n: Int, seed: Int = 1): ByteArray = Random(seed).nextBytes(n)

    private var nextMedia = 1L

    override fun close() { runCatching { server.close() } }
}
