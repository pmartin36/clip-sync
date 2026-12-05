package dev.clipsync.tagging

import dev.clipsync.core.Clock
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ExclusionDao
import dev.clipsync.data.db.ItemLock
import dev.clipsync.data.db.Session
import dev.clipsync.data.db.SessionDao
import dev.clipsync.data.db.TaggedItemDao
import dev.clipsync.mode.AutoOff
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class Reconciler(
    private val sessionDao: SessionDao,
    private val taggedItemDao: TaggedItemDao,
    private val exclusionDao: ExclusionDao,
    private val settings: SettingsRepository,
    private val media: MediaSource,
    private val clock: Clock,
) {
    /** Inserts missing rows for every session window; idempotent; returns the inserted count. */
    suspend fun reconcile(): Int {
        val now = clock.now()
        val tagPhotos = settings.current().tagPhotos
        var inserted = 0
        for (session in sessionDao.all()) {
            val deadline = if (session.endedAt == null) autoOffDeadline(session) else null
            val w = TagRule.window(session, now, deadline)
            if (w.isEmpty) continue
            val items = query(w.fromMillis, w.toMillis, tagPhotos)
            ItemLock.withLock {
                val excluded = exclusionDao.all().toSet()
                for (m in items) {
                    if (!TagRule.accepts(m, tagPhotos, excluded)) continue
                    if (m.dateAddedMillis !in w) continue
                    if (taggedItemDao.insertIgnore(queuedItem(m, session.project, session.id)) != -1L) inserted++
                }
            }
        }
        return inserted
    }

    /** Auto-off deadline of [session] counting taggable, not-yet-tagged media in its window; null for NEVER. No writes. */
    suspend fun autoOffDeadline(session: Session): Long? {
        val s = settings.current()
        val excluded = exclusionDao.all().toSet()
        var last = taggedItemDao.lastTagMillisInSession(session.id)
        while (true) {
            val deadline = AutoOff.deadline(session.startedAt, last, s.autoOffDelay) ?: return null
            val floor = last
            val w = TagRule.window(session, Long.MAX_VALUE, deadline)
            val candidates = if (w.isEmpty) emptyList() else query(w.fromMillis, w.toMillis, s.tagPhotos)
                .filter {
                    TagRule.accepts(it, s.tagPhotos, excluded) && it.dateAddedMillis in w &&
                        it.dateAddedMillis > (floor ?: Long.MIN_VALUE)
                }
            val existing = if (candidates.isEmpty()) emptySet() else
                taggedItemDao.byMediaStoreIds(candidates.map { it.mediaStoreId }).map { it.mediaStoreId }.toSet()
            val newest = candidates.filter { it.mediaStoreId !in existing }
                .maxOfOrNull { it.dateAddedMillis } ?: return deadline
            last = newest
        }
    }

    private suspend fun query(from: Long, to: Long, includePhotos: Boolean): List<MediaItem> =
        withContext(Dispatchers.IO) { media.query(from, to, includePhotos) }
}
