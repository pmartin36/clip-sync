package dev.clipsync.ui

import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.gallery.GalleryActivity
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ScreenIntentsTest {
    private val context get() = ApplicationProvider.getApplicationContext<android.content.Context>()

    @Test fun settingsTargetsSettingsActivity() =
        assertEquals(SettingsActivity::class.java.name, ScreenIntents.settings(context).component!!.className)

    @Test fun pickerTargetsPickerActivity() =
        assertEquals(PickerActivity::class.java.name, ScreenIntents.picker(context).component!!.className)

    @Test fun settingsStartsNewTask() =
        assertTrue(ScreenIntents.settings(context).flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

    @Test fun pickerStartsNewTask() =
        assertTrue(ScreenIntents.picker(context).flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

    @Test fun galleryTargetsGalleryActivity() =
        assertEquals(GalleryActivity::class.java.name, ScreenIntents.gallery(context).component!!.className)

    @Test fun galleryStartsNewTask() =
        assertTrue(ScreenIntents.gallery(context).flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)

    @Test fun appDetailsActionAndData() {
        val i = ScreenIntents.appDetails(context)
        assertEquals(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, i.action)
        assertEquals("package:dev.clipsync", i.data.toString())
    }

    @Test fun appDetailsStartsNewTask() =
        assertTrue(ScreenIntents.appDetails(context).flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
}
