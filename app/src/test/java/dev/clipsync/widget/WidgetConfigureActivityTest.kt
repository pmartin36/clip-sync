package dev.clipsync.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import dev.clipsync.settings.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class WidgetConfigureActivityTest {
    private fun launch(id: Int?): Activity {
        val i = Intent()
        if (id != null) i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
        return Robolectric.buildActivity(WidgetConfigureActivity::class.java, i).create().get()
    }

    @Test fun finishesWithOkAndWidgetId() {
        val a = launch(42)
        assertTrue(a.isFinishing)
        assertEquals(Activity.RESULT_OK, shadowOf(a).resultCode)
        assertEquals(42, shadowOf(a).resultIntent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -1))
    }

    @Test fun opensSettings() {
        val a = launch(42)
        assertEquals(SettingsActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
    }

    @Test fun missingIdReturnsInvalidIdAndStillOpensSettings() {
        val a = launch(null)
        assertEquals(Activity.RESULT_OK, shadowOf(a).resultCode)
        assertEquals(
            AppWidgetManager.INVALID_APPWIDGET_ID,
            shadowOf(a).resultIntent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, -99),
        )
        assertEquals(SettingsActivity::class.java.name, shadowOf(a).nextStartedActivity.component!!.className)
    }
}
