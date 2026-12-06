package dev.clipsync.picker

import org.junit.Assert.assertEquals
import org.junit.Test

class PickerCopyTest {
    @Test fun header() = assertEquals("Project", PickerCopy.HEADER)
    @Test fun fieldLabel() = assertEquals("New project", PickerCopy.FIELD_LABEL)
    @Test fun create() = assertEquals("Create", PickerCopy.CREATE)
    @Test fun placeholder() = assertEquals("e.g. desk-tour", PickerCopy.FIELD_PLACEHOLDER)
    @Test fun settings() = assertEquals("Settings", PickerCopy.SETTINGS)
    @Test fun currentProject() = assertEquals("Current project", PickerCopy.CURRENT_PROJECT)
    @Test fun footer() = assertEquals(
        "Most recent first. Offline, this shows the list from the last connection, and a new folder is created with the first upload.",
        PickerCopy.FOOTER,
    )
    @Test fun subtitle() = assertEquals("Folders in ~/Videos/YouTube", PickerCopy.subtitle("~/Videos/YouTube"))
    @Test fun helper() = assertEquals(
        "Creates ~/Videos/YouTube/desk-tour and switches to it.",
        PickerCopy.helper("~/Videos/YouTube", "desk-tour"),
    )
    @Test fun rowDetail() = assertEquals("12 clips · today", PickerCopy.rowDetail("12 clips", "today"))
}
