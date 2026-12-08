package dev.clipsync.testing

import dev.clipsync.status.SyncRunState
import dev.clipsync.status.SyncStateSource
import dev.clipsync.status.UploadScheduler
import dev.clipsync.tagging.MediaItem
import dev.clipsync.tagging.MediaSource
import dev.clipsync.upload.NetworkState
import dev.clipsync.upload.SourceDetails
import dev.clipsync.upload.SourceReader
import dev.clipsync.upload.UploadLogFormat
import dev.clipsync.upload.UploadLogger
import java.io.ByteArrayInputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeUploadScheduler : UploadScheduler {
    enum class Call { REQUEST_UPLOAD, SYNC_NOW, REQUIRED_NETWORK_CHANGED, STOP_SYNC }
    private val recorded = CopyOnWriteArrayList<Call>()
    val calls: List<Call> get() = recorded.toList()
    fun count(call: Call): Int = recorded.count { it == call }
    override fun requestUpload() { recorded.add(Call.REQUEST_UPLOAD) }
    override fun syncNow() { recorded.add(Call.SYNC_NOW) }
    override fun requiredNetworkChanged() { recorded.add(Call.REQUIRED_NETWORK_CHANGED) }
    override fun stopSync() { recorded.add(Call.STOP_SYNC) }
}

class FakeSyncStateSource(initial: SyncRunState = SyncRunState.NONE) : SyncStateSource {
    private val backing = MutableStateFlow(initial)
    val flow: MutableStateFlow<SyncRunState> get() = backing
    override val state: Flow<SyncRunState> get() = backing
    fun set(s: SyncRunState) { backing.value = s }
}

class FakeNetworkState(@Volatile var connected: Boolean = true, @Volatile var metered: Boolean = false) : NetworkState {
    override fun isMetered(): Boolean = metered
    override fun isConnected(): Boolean = connected
}

class FakeMediaSource : MediaSource {
    private val items = CopyOnWriteArrayList<MediaItem>()
    private val recordedQueries = CopyOnWriteArrayList<Triple<Long, Long, Boolean>>()
    val queries: List<Triple<Long, Long, Boolean>> get() = recordedQueries.toList()
    private val recordedAll = CopyOnWriteArrayList<Pair<Boolean, Boolean>>()
    val allCalls: List<Pair<Boolean, Boolean>> get() = recordedAll.toList()
    override fun all(includeVideos: Boolean, includePhotos: Boolean): List<MediaItem> {
        recordedAll.add(includeVideos to includePhotos)
        return items.filter {
            (includeVideos && it.mimeType.startsWith("video/")) || (includePhotos && it.mimeType.startsWith("image/"))
        }.sortedWith(compareByDescending<MediaItem> { it.dateAddedMillis }.thenByDescending { it.mediaStoreId })
    }
    fun add(vararg items: MediaItem) { this.items.addAll(items) }
    fun remove(mediaStoreId: Long) { items.removeAll { it.mediaStoreId == mediaStoreId } }
    override fun query(fromMillis: Long, toMillis: Long, includePhotos: Boolean): List<MediaItem> {
        recordedQueries.add(Triple(fromMillis, toMillis, includePhotos))
        return items.filter {
            it.dateAddedMillis in fromMillis..toMillis &&
                (it.mimeType.startsWith("video/") || (includePhotos && it.mimeType.startsWith("image/")))
        }.sortedBy { it.dateAddedMillis }
    }
}

class FakeSourceReader : SourceReader {
    private class Entry(val bytes: ByteArray, @Volatile var pending: Boolean, @Volatile var details: SourceDetails)
    private val entries = java.util.concurrent.ConcurrentHashMap<String, Entry>()
    private val recordedOpens = CopyOnWriteArrayList<Pair<String, Long>>()
    private val read = AtomicLong()
    val opens: List<Pair<String, Long>> get() = recordedOpens.toList()
    val bytesRead: Long get() = read.get()
    fun put(uri: String, bytes: ByteArray, pending: Boolean = false, details: SourceDetails = SourceDetails(null, null)) {
        entries[uri] = Entry(bytes, pending, details)
    }
    fun setPending(uri: String, pending: Boolean) { entry(uri).pending = pending }
    fun finish(uri: String, displayName: String, durationMs: Long?) {
        entry(uri).apply { details = SourceDetails(displayName, durationMs); pending = false }
    }
    private fun entry(uri: String): Entry = entries[uri] ?: throw FileNotFoundException(uri)
    override fun size(uri: String): Long = entry(uri).bytes.size.toLong()
    override fun isPending(uri: String): Boolean = entry(uri).pending
    override fun details(uri: String): SourceDetails = entry(uri).details
    override fun open(uri: String, offset: Long): InputStream {
        val e = entry(uri)
        recordedOpens.add(uri to offset)
        val inner = ByteArrayInputStream(e.bytes, offset.toInt(), e.bytes.size - offset.toInt())
        return object : InputStream() {
            override fun read(): Int = inner.read().also { if (it >= 0) read.incrementAndGet() }
            override fun read(b: ByteArray, off: Int, len: Int): Int =
                inner.read(b, off, len).also { if (it > 0) read.addAndGet(it.toLong()) }
        }
    }
}

class RecordingUploadLogger : UploadLogger {
    sealed interface Event {
        data class Start(val id: Long, val bytes: Long, val offset: Long) : Event
        data class Done(val id: Long, val bytes: Long, val ms: Long) : Event
    }
    private val recorded = CopyOnWriteArrayList<Event>()
    val events: List<Event> get() = recorded.toList()
    val lines: List<String> get() = recorded.map {
        when (it) {
            is Event.Start -> UploadLogFormat.start(it.id, it.bytes, it.offset)
            is Event.Done -> UploadLogFormat.done(it.id, it.bytes, it.ms)
        }
    }
    override fun start(id: Long, bytes: Long, offset: Long) { recorded.add(Event.Start(id, bytes, offset)) }
    override fun done(id: Long, bytes: Long, ms: Long) { recorded.add(Event.Done(id, bytes, ms)) }
}
