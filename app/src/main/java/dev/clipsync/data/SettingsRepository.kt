package dev.clipsync.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val DEFAULTS = Settings()

private val USERNAME = stringPreferencesKey("username")
private val PROJECTS_FOLDER = stringPreferencesKey("projectsFolder")
private val PORT = intPreferencesKey("port")
private val ADDRESS_COUNT = intPreferencesKey("addresses.count")
private val ALLOW_MOBILE_DATA = booleanPreferencesKey("allowMobileData")
private val TAG_PHOTOS = booleanPreferencesKey("tagPhotos")
private val AUTO_OFF_DELAY = stringPreferencesKey("autoOffDelay")
private val CURRENT_PROJECT = stringPreferencesKey("currentProject")
private val TRUSTED_HOST_KEY_FINGERPRINT = stringPreferencesKey("trustedHostKeyFingerprint")
private val UPLOAD_NOW_ACTIVE = booleanPreferencesKey("uploadNowActive")

private val MEDIA_ANSWERED = booleanPreferencesKey("firstRun.mediaAnswered")
private val NOTIFICATIONS_ANSWERED = booleanPreferencesKey("firstRun.notificationsAnswered")

data class FirstRunAnswers(val media: Boolean = false, val notifications: Boolean = false)

private fun addressLabel(i: Int) = stringPreferencesKey("addresses.$i.label")
private fun addressHost(i: Int) = stringPreferencesKey("addresses.$i.host")

class SettingsRepository(private val store: DataStore<Preferences>) {
    val settings: Flow<Settings> get() = store.data.map(::toSettings)
    val currentProject: Flow<ProjectName?> get() = settings.map { it.currentProject }.distinctUntilChanged()

    val firstRunAnswers: Flow<FirstRunAnswers> get() = store.data.map { FirstRunAnswers(it[MEDIA_ANSWERED] ?: false, it[NOTIFICATIONS_ANSWERED] ?: false) }

    suspend fun current(): Settings = settings.first()

    suspend fun setMediaAnswered() = write { it[MEDIA_ANSWERED] = true }
    suspend fun setNotificationsAnswered() = write { it[NOTIFICATIONS_ANSWERED] = true }
    suspend fun setUsername(value: String) = write { it[USERNAME] = value }
    suspend fun setProjectsFolder(value: String) = write { it[PROJECTS_FOLDER] = value }
    suspend fun setPort(value: Int) = write { it[PORT] = value }
    suspend fun setAllowMobileData(value: Boolean) = write { it[ALLOW_MOBILE_DATA] = value }
    suspend fun setTagPhotos(value: Boolean) = write { it[TAG_PHOTOS] = value }
    suspend fun setAutoOffDelay(value: AutoOffDelay) = write { it[AUTO_OFF_DELAY] = value.name }
    suspend fun setUploadNowActive(value: Boolean) = write { it[UPLOAD_NOW_ACTIVE] = value }

    suspend fun setCurrentProject(name: ProjectName?) =
        write { prefs -> name?.let { prefs[CURRENT_PROJECT] = it.value } ?: prefs.remove(CURRENT_PROJECT) }

    suspend fun setTrustedHostKeyFingerprint(value: String?) =
        write { prefs -> value?.let { prefs[TRUSTED_HOST_KEY_FINGERPRINT] = it } ?: prefs.remove(TRUSTED_HOST_KEY_FINGERPRINT) }

    suspend fun setAddresses(value: List<Address>) = write { prefs ->
        for (i in 0 until (prefs[ADDRESS_COUNT] ?: 0)) {
            prefs.remove(addressLabel(i))
            prefs.remove(addressHost(i))
        }
        value.forEachIndexed { i, a ->
            prefs[addressLabel(i)] = a.label
            prefs[addressHost(i)] = a.host
        }
        prefs[ADDRESS_COUNT] = value.size
    }

    private suspend fun write(block: (MutablePreferences) -> Unit) {
        store.edit { block(it) }
    }

    private fun toSettings(prefs: Preferences) = Settings(
        username = prefs[USERNAME] ?: DEFAULTS.username,
        projectsFolder = prefs[PROJECTS_FOLDER] ?: DEFAULTS.projectsFolder,
        port = prefs[PORT] ?: DEFAULTS.port,
        addresses = (0 until (prefs[ADDRESS_COUNT] ?: 0)).map { i ->
            Address(prefs[addressLabel(i)].orEmpty(), prefs[addressHost(i)].orEmpty())
        },
        allowMobileData = prefs[ALLOW_MOBILE_DATA] ?: DEFAULTS.allowMobileData,
        tagPhotos = prefs[TAG_PHOTOS] ?: DEFAULTS.tagPhotos,
        autoOffDelay = AutoOffDelay.entries.firstOrNull { it.name == prefs[AUTO_OFF_DELAY] } ?: DEFAULTS.autoOffDelay,
        currentProject = prefs[CURRENT_PROJECT]?.let { ProjectName.parse(it) },
        trustedHostKeyFingerprint = prefs[TRUSTED_HOST_KEY_FINGERPRINT],
        uploadNowActive = prefs[UPLOAD_NOW_ACTIVE] ?: DEFAULTS.uploadNowActive,
    )
}
