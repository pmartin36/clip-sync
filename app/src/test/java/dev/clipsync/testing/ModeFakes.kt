package dev.clipsync.testing

import dev.clipsync.work.ModeEnforcer
import dev.clipsync.work.ModeScheduler
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

sealed interface ModeCall {
    data class Started(val tagPhotos: Boolean, val deadline: Long?) : ModeCall
    data object Stopped : ModeCall
    data class DeadlineChanged(val deadline: Long?) : ModeCall
    data class TriggerUrisChanged(val tagPhotos: Boolean) : ModeCall
    data class EnsureModeJobs(val modeOn: Boolean, val tagPhotos: Boolean, val deadline: Long?) : ModeCall
}

class FakeModeScheduler : ModeScheduler {
    private val recorded = CopyOnWriteArrayList<ModeCall>()
    val calls: List<ModeCall> get() = recorded.toList()
    override suspend fun onModeStarted(tagPhotos: Boolean, deadline: Long?) { recorded.add(ModeCall.Started(tagPhotos, deadline)) }
    override suspend fun onModeStopped() { recorded.add(ModeCall.Stopped) }
    override suspend fun onDeadlineChanged(deadline: Long?) { recorded.add(ModeCall.DeadlineChanged(deadline)) }
    override suspend fun onTriggerUrisChanged(tagPhotos: Boolean) { recorded.add(ModeCall.TriggerUrisChanged(tagPhotos)) }
    override suspend fun ensureModeJobs(modeOn: Boolean, tagPhotos: Boolean, deadline: Long?) {
        recorded.add(ModeCall.EnsureModeJobs(modeOn, tagPhotos, deadline))
    }
}

class FakeModeEnforcer : ModeEnforcer {
    private val counter = AtomicInteger(0)
    val count: Int get() = counter.get()
    override suspend fun enforce() { counter.incrementAndGet() }
}
