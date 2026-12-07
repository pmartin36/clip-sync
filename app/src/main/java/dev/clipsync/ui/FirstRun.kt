package dev.clipsync.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.clipsync.app.PerGraph
import dev.clipsync.data.SettingsRepository
import dev.clipsync.status.ColorToken
import dev.clipsync.status.NotificationAction
import dev.clipsync.status.StatusCopy
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

data class Grants(val video: Boolean, val images: Boolean, val userSelected: Boolean, val notifications: Boolean) {
    val fullMedia: Boolean get() = video && images

    companion object {
        fun read(context: Context, sdk: Int = Build.VERSION.SDK_INT): Grants {
            fun granted(permission: String) =
                ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
            return Grants(
                video = granted(FirstRun.videoPermission(sdk)),
                images = granted(FirstRun.imagesPermission(sdk)),
                userSelected = granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED),
                notifications = sdk < Build.VERSION_CODES.TIRAMISU ||
                    granted(Manifest.permission.POST_NOTIFICATIONS),
            )
        }
    }
}

enum class FirstRunStep { REQUEST_MEDIA, REQUEST_NOTIFICATIONS, OPEN_SETTINGS, NONE }

enum class AllowAllStep { REQUEST_MEDIA, OPEN_APP_DETAILS }

enum class BannerAction { ALLOW_ALL, OPEN_SETTINGS }

data class MediaBanner(val text: String, val actionLabel: String, val action: BannerAction, val color: ColorToken)

class FirstRun(private val settings: SettingsRepository, private val statusCopy: StatusCopy) {
    private val settingsOpened = AtomicBoolean(false)

    suspend fun next(grants: Grants): FirstRunStep {
        val answers = settings.firstRunAnswers.first()
        return when {
            !grants.fullMedia && !answers.media -> FirstRunStep.REQUEST_MEDIA
            !grants.notifications && !answers.notifications -> FirstRunStep.REQUEST_NOTIFICATIONS
            settings.current().addresses.isEmpty() && settingsOpened.compareAndSet(false, true) -> FirstRunStep.OPEN_SETTINGS
            else -> FirstRunStep.NONE
        }
    }

    suspend fun mediaAnswered() = withContext(NonCancellable) { settings.setMediaAnswered() }

    suspend fun notificationsAnswered() = withContext(NonCancellable) { settings.setNotificationsAnswered() }

    fun banner(grants: Grants): MediaBanner? = when {
        grants.fullMedia -> null
        grants.userSelected -> MediaBanner(MainCopy.MEDIA_PARTIAL, MainCopy.ALLOW_ALL, BannerAction.ALLOW_ALL, ColorToken.WARNING)
        else -> MediaBanner(
            MainCopy.MEDIA_DENIED,
            statusCopy.actionLabel(NotificationAction.OPEN_SETTINGS),
            BannerAction.OPEN_SETTINGS,
            ColorToken.WARNING,
        )
    }

    companion object {
        internal fun videoPermission(sdk: Int): String =
            if (sdk <= Build.VERSION_CODES.S_V2) Manifest.permission.READ_EXTERNAL_STORAGE else Manifest.permission.READ_MEDIA_VIDEO

        internal fun imagesPermission(sdk: Int): String =
            if (sdk <= Build.VERSION_CODES.S_V2) Manifest.permission.READ_EXTERNAL_STORAGE else Manifest.permission.READ_MEDIA_IMAGES

        fun mediaRequest(sdk: Int = Build.VERSION.SDK_INT): Array<String> =
            arrayOf(videoPermission(sdk), imagesPermission(sdk)).distinct().toTypedArray()

        fun allowAll(rationale: (String) -> Boolean, sdk: Int = Build.VERSION.SDK_INT): AllowAllStep =
            if (mediaRequest(sdk).any(rationale)) AllowAllStep.REQUEST_MEDIA else AllowAllStep.OPEN_APP_DETAILS

        const val NOTIFICATIONS: String = Manifest.permission.POST_NOTIFICATIONS
    }
}

object FirstRunGraph {
    private val holder = PerGraph<FirstRun> { g, _ -> FirstRun(g.settings, g.statusCopy) }
    fun firstRun(context: Context): FirstRun = holder.get(context)
    fun install(firstRun: FirstRun) = holder.install(firstRun)
    fun reset() = holder.reset()
}
