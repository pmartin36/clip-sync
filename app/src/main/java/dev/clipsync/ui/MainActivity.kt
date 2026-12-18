package dev.clipsync.ui

import dev.clipsync.data.db.TaggedItem
import dev.clipsync.status.WidgetAction
import dev.clipsync.camera.CameraLaunch
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import dev.clipsync.platform.PhoneMedia
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.clipsync.app.AppGraphs
import dev.clipsync.commands.CommandsGraph
import dev.clipsync.platform.Thumbnails
import dev.clipsync.ui.theme.ClipSyncTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.clipsync.ui.theme.SystemBars

class MainActivity : ComponentActivity() {
    private lateinit var controller: MainController
    private lateinit var firstRun: FirstRun
    private var banner by mutableStateOf<MediaBanner?>(null)
    private var requesting = false

    private val mediaRequest = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        lifecycleScope.launch {
            requesting = false
            firstRun.mediaAnswered()
            refreshBanner()
            advanceFirstRun()
        }
    }

    private val notificationRequest = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        lifecycleScope.launch {
            requesting = false
            firstRun.notificationsAnswered()
            advanceFirstRun()
        }
    }

    /** Items in the delete request Android is showing; marked deleted only when it reports success. */
    private var phoneDeleting: LongArray = LongArray(0)

    private val phoneDeleteRequest = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val ids = phoneDeleting.toList()
        phoneDeleting = LongArray(0)
        if (result.resultCode == RESULT_OK) lifecycleScope.launch { controller.phoneDeleted(ids) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        SystemBars.install(this)
        super.onCreate(savedInstanceState)
        controller = MainController.from(AppGraphs.get(this), CommandsGraph.commands(this), ::goneFromPhone)
        firstRun = FirstRunGraph.firstRun(this)
        requesting = savedInstanceState?.getBoolean(KEY_REQUESTING) ?: false
        phoneDeleting = savedInstanceState?.getLongArray(KEY_PHONE_DELETING) ?: LongArray(0)
        if (!requesting) lifecycleScope.launch { advanceFirstRun() }
        val thumbnails = Thumbnails.forResolver(contentResolver)
        lifecycleScope.launch { repeatOnLifecycle(Lifecycle.State.STARTED) { controller.watchDone() } }
        setContent {
            ClipSyncTheme {
                val state by controller.state.collectAsState(initial = null)
                val request = state?.phoneDelete
                LaunchedEffect(request) {
                    if (request != null) {
                        controller.phoneDeleteLaunched()
                        // Clearing the request recomposes and cancels this effect, so the delete runs outside it.
                        lifecycleScope.launch { deleteFromPhone(request) }
                    }
                }
                state?.let {
                    MainScreen(
                        state = it,
                        thumbnails = thumbnails,
                        onSettings = ::openSettings,
                        onPlay = ::play,
                        onStop = { lifecycleScope.launch { controller.stop() } },
                        onProject = ::openPicker,
                        onStatus = { action ->
                            when (action) {
                                WidgetAction.SYNC -> lifecycleScope.launch { controller.sync() }
                                WidgetAction.UPLOAD_NOW -> lifecycleScope.launch { controller.uploadNow() }
                                WidgetAction.OPEN_SETTINGS -> openSettings()
                                WidgetAction.NONE -> Unit
                            }
                        },
                        onRefresh = { lifecycleScope.launch { controller.pullRefresh() } },
                        onRowTap = { row -> lifecycleScope.launch { controller.tapRow(row) } },
                        onAction = { row, action -> lifecycleScope.launch { controller.onAction(row, action) } },
                        onConfirmDelete = { lifecycleScope.launch { controller.confirmDelete() } },
                        onCancelDelete = controller::cancelDelete,
                        onFreeUpSpace = { lifecycleScope.launch { controller.freeUpSpace() } },
                        onConfirmPhone = controller::confirmPhonePrompt,
                        onCancelPhone = controller::cancelPhonePrompt,
                        onDismissNotice = controller::dismissNotice,
                        onAddClips = ::openGallery,
                        banner = banner,
                        onBannerAction = ::onBannerAction,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        refreshBanner()
        lifecycleScope.launch { controller.refresh() }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_REQUESTING, requesting)
        outState.putLongArray(KEY_PHONE_DELETING, phoneDeleting)
    }

    internal val mediaBanner: MediaBanner? get() = banner

    internal fun onBannerAction(action: BannerAction) {
        when (action) {
            BannerAction.ALLOW_ALL -> when (FirstRun.allowAll({ shouldShowRequestPermissionRationale(it) })) {
                AllowAllStep.REQUEST_MEDIA -> requestMedia()
                AllowAllStep.OPEN_APP_DETAILS -> open(ScreenIntents.appDetails(this))
            }
            BannerAction.OPEN_SETTINGS -> open(ScreenIntents.appDetails(this))
        }
    }

    private fun requestMedia() {
        requesting = true
        mediaRequest.launch(FirstRun.mediaRequest())
    }

    private fun refreshBanner() {
        banner = firstRun.banner(Grants.read(this))
    }

    private suspend fun advanceFirstRun() {
        when (firstRun.next(Grants.read(this))) {
            FirstRunStep.REQUEST_MEDIA -> requestMedia()
            FirstRunStep.REQUEST_NOTIFICATIONS -> {
                requesting = true
                notificationRequest.launch(FirstRun.NOTIFICATIONS)
            }
            FirstRunStep.OPEN_SETTINGS -> openSettings()
            FirstRunStep.NONE -> Unit
        }
    }

    /** Clips already missing from MediaStore count as deleted; Android is asked to delete the rest. */
    private suspend fun goneFromPhone(items: List<TaggedItem>): List<Long> = withContext(Dispatchers.IO) {
        val grants = Grants.read(this@MainActivity)
        PhoneMedia.gone(contentResolver, items) { mime -> if (mime.startsWith("image/")) grants.images else grants.video }
    }

    private suspend fun deleteFromPhone(request: PhoneDeleteRequest) {
        val present = withContext(Dispatchers.IO) {
            request.itemIds.zip(request.contentUris).partition { (_, uri) -> PhoneMedia.exists(contentResolver, uri) }
        }
        controller.phoneDeleted(present.second.map { it.first })
        if (present.first.isEmpty()) return
        phoneDeleting = present.first.map { it.first }.toLongArray()
        val sender = PhoneMedia.deleteRequest(contentResolver, present.first.map { it.second })
        phoneDeleteRequest.launch(IntentSenderRequest.Builder(sender).build())
    }

    internal fun openSettings() = open(ScreenIntents.settings(this))

    internal fun openPicker() = open(ScreenIntents.picker(this))

    internal fun openGallery() = open(ScreenIntents.gallery(this))

    internal fun play() {
        lifecycleScope.launch {
            when (controller.play()) {
                MainNav.PICKER -> openPicker()
                MainNav.CAMERA -> CameraLaunch.open(this@MainActivity)
                MainNav.NONE -> Unit
            }
        }
    }

    private fun open(intent: Intent) = startActivity(intent.apply { removeFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })

    private companion object {
        const val KEY_REQUESTING = "firstRun.requesting"
        const val KEY_PHONE_DELETING = "phoneDelete.ids"
    }
}
