package dev.clipsync.ui

import dev.clipsync.ui.format.Formatters

object MainCopy {
    const val TITLE = "Clip Sync"
    const val SETTINGS = "Settings"
    const val START_MODE = "Start YouTube mode"
    const val STOP_MODE = "Stop YouTube mode"
    const val IN_THIS_PROJECT = "In this project"
    const val SYNC = "Sync"
    const val ADD_CLIPS = "Add clips"
    const val UNTAG = "Untag"
    const val RETRY = "Retry"
    const val DELETE_REMOTE = "Delete from editing machine"
    const val DELETE_PHONE = "Delete from phone"
    const val FREE_UP_SPACE = "Free up space"
    const val OK = "OK"
    const val NOT_REACHABLE = "Couldn't reach the editing machine to check the uploads, so nothing was deleted."
    const val NOTHING_TO_FREE = "Nothing to free up. Clips are deleted from the phone only once they're on the editing machine."
    const val DELETE = "Delete"
    const val CANCEL = "Cancel"
    const val MEDIA_PARTIAL = "Full media access is needed to tag clips automatically."
    const val MEDIA_DENIED = "Media access is needed to tag clips."
    const val ALLOW_ALL = "Allow all"
    const val MEDIA_WARNING = "Warning"
    fun deleteQuestion(name: String): String = "Delete $name from the editing machine?"
    fun deleteLastCopyQuestion(name: String): String =
        "Delete $name from the editing machine? It's no longer on this phone, so this deletes the last copy."
    fun onPhone(bytes: Long, formatters: Formatters): String =
        if (bytes == 0L) "none on phone" else "${formatters.size(bytes)} on phone"

    fun notOnMachine(name: String): String = "$name isn't on the editing machine at full size, so it wasn't deleted."
    fun freeQuestion(count: Int, clips: String, size: String): String =
        "Delete $clips ($size) from this phone? ${if (count == 1) "It stays" else "They stay"} on the editing machine."
    fun moreActions(name: String): String = "More actions for $name"
    fun label(action: RowAction): String = when (action) {
        RowAction.UNTAG -> UNTAG
        RowAction.RETRY -> RETRY
        RowAction.DELETE_PHONE -> DELETE_PHONE
        RowAction.DELETE_REMOTE -> DELETE_REMOTE
    }
}
