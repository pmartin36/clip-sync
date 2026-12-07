package dev.clipsync.ui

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
    const val DELETE = "Delete"
    const val CANCEL = "Cancel"
    const val MEDIA_PARTIAL = "Full media access is needed to tag clips automatically."
    const val MEDIA_DENIED = "Media access is needed to tag clips."
    const val ALLOW_ALL = "Allow all"
    const val MEDIA_WARNING = "Warning"
    fun deleteQuestion(name: String): String = "Delete $name from the editing machine?"
    fun moreActions(name: String): String = "More actions for $name"
    fun label(action: RowAction): String = when (action) {
        RowAction.UNTAG -> UNTAG
        RowAction.RETRY -> RETRY
        RowAction.DELETE_REMOTE -> DELETE_REMOTE
    }
}
