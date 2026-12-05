package dev.clipsync.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.room.Room
import dev.clipsync.data.db.ClipSyncDatabase

private val Context.settingsDataStore by preferencesDataStore(name = DataGraph.SETTINGS_STORE)
private val Context.statusDataStore by preferencesDataStore(name = DataGraph.STATUS_STORE)

object DataGraph {
    const val SETTINGS_STORE = "clip_sync_settings"
    const val STATUS_STORE = "clip_sync_status"
    const val DATABASE = "clip_sync.db"

    @Volatile private var database: ClipSyncDatabase? = null

    fun database(context: Context): ClipSyncDatabase =
        database ?: synchronized(this) {
            database ?: Room.databaseBuilder(context.applicationContext, ClipSyncDatabase::class.java, DATABASE)
                .build()
                .also { database = it }
        }

    fun settingsStore(context: Context): DataStore<Preferences> = context.applicationContext.settingsDataStore

    fun statusStore(context: Context): DataStore<Preferences> = context.applicationContext.statusDataStore
}
