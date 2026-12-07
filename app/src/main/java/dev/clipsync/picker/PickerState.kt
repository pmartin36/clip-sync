package dev.clipsync.picker

import dev.clipsync.data.ProjectName
import dev.clipsync.data.db.ProjectCacheEntry
import dev.clipsync.ui.format.Formatters

data class PickerRow(val name: ProjectName, val detail: String, val selected: Boolean)

data class PickerState(
    val projectsFolder: String,
    val rows: List<PickerRow>,
    val offline: Boolean,
    val fieldText: String,
    /** Helper text template. Pass a callable reference so equal states compare equal. */
    val helperCopy: (projectsFolder: String, name: String) -> String,
) {
    val createName: ProjectName? get() = ProjectName.parse(fieldText)
    val canCreate: Boolean get() = createName != null
    val subtitle: String get() = PickerCopy.subtitle(projectsFolder)
    val helper: String? get() {
        val n = createName
        return when {
            n != null -> helperCopy(projectsFolder, n.value)
            fieldText.isBlank() -> helperCopy(projectsFolder, PickerCopy.EXAMPLE_NAME)
            else -> null
        }
    }

    companion object {
        fun rows(entries: List<ProjectCacheEntry>, selection: ProjectName?, formatters: Formatters): List<PickerRow> =
            entries.mapNotNull { e ->
                ProjectName.parse(e.name)?.let { n ->
                    PickerRow(n, PickerCopy.rowDetail(formatters.clipCount(e.fileCount), formatters.pickerDate(e.lastModified)), n == selection)
                }
            }
    }
}
