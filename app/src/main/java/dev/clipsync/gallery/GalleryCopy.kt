package dev.clipsync.gallery

import dev.clipsync.sftp.RemotePaths

object GalleryCopy {
    const val BACK = "Back"
    const val NO_TARGET = "Select project"
    const val SHEET_TITLE = "Add to project"
    const val SELECTED = "Selected"
    const val VIDEOS = "Videos"
    const val PHOTOS = "Photos"
    const val HIDE_SYNCED = "Hide synced"
    const val SELECT_ALL = "Select all"
    const val CLEAR = "Clear"
    const val IN_THIS_PROJECT = "in this project"
    fun inProject(project: String): String = "in $project"
    fun createHelper(projectsFolder: String, name: String): String =
        "Creates ${RemotePaths.display(projectsFolder, name)} without changing the current project."
    fun add(count: Int, target: String): String = "Add $count to $target"
    fun dayAction(action: DayAction): String = when (action) {
        DayAction.SELECT_ALL -> SELECT_ALL
        DayAction.CLEAR -> CLEAR
    }
}
