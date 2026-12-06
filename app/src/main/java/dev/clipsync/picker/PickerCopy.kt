package dev.clipsync.picker

import dev.clipsync.sftp.RemotePaths

object PickerCopy {
    const val HEADER = "Project"
    const val FIELD_LABEL = "New project"
    const val FIELD_PLACEHOLDER = "e.g. desk-tour"
    const val CREATE = "Create"
    const val SETTINGS = "Settings"
    const val CURRENT_PROJECT = "Current project"
    const val FOOTER = "Most recent first. Offline, this shows the list from the last connection, and a new folder is created with the first upload."
    const val EXAMPLE_NAME = "desk-tour"
    fun subtitle(projectsFolder: String): String = "Folders in $projectsFolder"
    fun helper(projectsFolder: String, name: String): String =
        "Creates ${RemotePaths.display(projectsFolder, name)} and switches to it."
    fun rowDetail(clipCount: String, date: String): String = "$clipCount · $date"
}
