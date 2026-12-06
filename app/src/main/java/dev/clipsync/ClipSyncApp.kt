package dev.clipsync

import android.app.Application
import android.os.Build
import dev.clipsync.app.StartupSequence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class ClipSyncApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (isUnitTest()) return
        StartupSequence.forApp(this, appScope).run(appScope)
    }

    companion object {
        val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        internal fun isUnitTest(): Boolean = Build.FINGERPRINT == "robolectric"
    }
}
