package dev.clipsync.testing

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.data.DataGraph
import dev.clipsync.data.SettingsRepository
import dev.clipsync.data.db.ClipSyncDatabase
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import org.junit.rules.ExternalResource

/** In-memory Room database plus temp-file DataStores, closed after each test. */
class TestStores : ExternalResource() {
    val context: Context get() = ApplicationProvider.getApplicationContext()
    lateinit var db: ClipSyncDatabase; private set
    lateinit var settingsStore: DataStore<Preferences>; private set
    lateinit var statusStore: DataStore<Preferences>; private set

    private lateinit var dir: File
    private var settingsScope = newScope()
    private var statusScope = newScope()

    val sessionDao get() = db.sessionDao()
    val taggedItemDao get() = db.taggedItemDao()
    val exclusionDao get() = db.exclusionDao()
    val projectCacheDao get() = db.projectCacheDao()
    val settingsRepository: SettingsRepository get() = SettingsRepository(settingsStore)

    override fun before() {
        dir = Files.createTempDirectory("clipsync-test").toFile()
        db = Room.inMemoryDatabaseBuilder(context, ClipSyncDatabase::class.java)
            .allowMainThreadQueries().build()
        settingsStore = open(DataGraph.SETTINGS_STORE, settingsScope)
        statusStore = open(DataGraph.STATUS_STORE, statusScope)
    }

    override fun after() {
        db.close()
        settingsScope.coroutineContext[Job]?.cancel()
        statusScope.coroutineContext[Job]?.cancel()
        dir.deleteRecursively()
    }

    suspend fun reopenSettingsStore(): DataStore<Preferences> {
        settingsScope.coroutineContext[Job]?.cancelAndJoin()
        settingsScope = newScope()
        settingsStore = open(DataGraph.SETTINGS_STORE, settingsScope)
        return settingsStore
    }

    suspend fun reopenStatusStore(): DataStore<Preferences> {
        statusScope.coroutineContext[Job]?.cancelAndJoin()
        statusScope = newScope()
        statusStore = open(DataGraph.STATUS_STORE, statusScope)
        return statusStore
    }

    private fun open(name: String, scope: CoroutineScope): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { File(dir, "$name.preferences_pb") }

    private fun newScope() = CoroutineScope(Dispatchers.IO + SupervisorJob())
}
