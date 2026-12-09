package dev.clipsync.widget

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import dev.clipsync.commands.CommandActions
import dev.clipsync.commands.CommandReceiver
import dev.clipsync.picker.PickerActivity
import dev.clipsync.settings.SettingsActivity
import dev.clipsync.status.ColorToken
import dev.clipsync.status.StatusColumn
import dev.clipsync.status.StatusText
import dev.clipsync.status.WidgetAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WidgetTapsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private fun model(on: Boolean = false, project: Boolean = true, action: WidgetAction = WidgetAction.NONE) = WidgetModel(
        modeOn = on, projectHeading = "PROJECT", projectLabel = if (project) "ep3" else "Choose project", hasProject = project,
        column = StatusColumn(StatusText("x", ColorToken.MUTED), null, null, false, false), action = action,
    )

    private fun icon(b: WidgetButton) = context.resources.getResourceEntryName(b.icon)
    private fun background(b: WidgetButton) = context.resources.getResourceEntryName(b.background)

    @Test fun playWithProjectOpensStartModeActivity() {
        val b = WidgetTaps.left(model(on = false, project = true))
        assertEquals(WidgetTarget.StartMode, b.target)
        assertEquals("ic_widget_play", icon(b))
        assertEquals("bg_widget_play", background(b))
    }

    @Test fun playWithoutProjectOpensPicker() {
        val b = WidgetTaps.left(model(on = false, project = false))
        assertEquals(WidgetTarget.OpenPicker, b.target)
        assertEquals("ic_widget_play", icon(b))
    }

    @Test fun stopBroadcastsStopModeWithAndWithoutProject() {
        for (project in listOf(true, false)) {
            val b = WidgetTaps.left(model(on = true, project = project))
            assertEquals(WidgetTarget.Broadcast(CommandActions.STOP_MODE), b.target)
            assertEquals("ic_widget_stop", icon(b))
            assertEquals("bg_widget_stop", background(b))
        }
    }

    @Test fun projectNameOpensPickerInBothModes() {
        assertEquals(WidgetTarget.OpenPicker, WidgetTaps.project(model(on = true)))
        assertEquals(WidgetTarget.OpenPicker, WidgetTaps.project(model(on = false)))
    }

    @Test fun statusWithoutActionOpensMainScreen() = assertEquals(WidgetTarget.OpenMain, WidgetTaps.status(model(action = WidgetAction.NONE)))
    @Test fun statusUploadNow() =
        assertEquals(WidgetTarget.Broadcast(CommandActions.UPLOAD_NOW), WidgetTaps.status(model(action = WidgetAction.UPLOAD_NOW)))
    @Test fun statusSync() = assertEquals(WidgetTarget.Broadcast(CommandActions.SYNC), WidgetTaps.status(model(action = WidgetAction.SYNC)))
    @Test fun statusOpenSettings() = assertEquals(WidgetTarget.OpenSettings, WidgetTaps.status(model(action = WidgetAction.OPEN_SETTINGS)))
    @Test fun recordingNeverOffersUntag() {
        for (a in WidgetAction.entries) assertTrue(WidgetTaps.status(model(on = true, action = a)) != WidgetTarget.Broadcast(CommandActions.UNTAG_LAST))
    }

    @Test fun bodyOpensMainScreenInAllStates() {
        for (on in listOf(true, false)) for (project in listOf(true, false)) for (a in WidgetAction.entries)
            assertEquals(WidgetTarget.OpenMain, WidgetTaps.body(model(on, project, a)))
    }

    @Test fun mainIntentTargetsMainActivityInNewTask() {
        val i = WidgetTaps.intent(context, WidgetTarget.OpenMain)
        assertEquals(dev.clipsync.ui.MainActivity::class.java.name, i.component!!.className)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun onlyStartModePickerSettingsAndMainOpenActivities() {
        val targets = mutableListOf<WidgetTarget>()
        for (on in listOf(true, false)) for (project in listOf(true, false)) {
            targets += WidgetTaps.left(model(on, project)).target
            targets += WidgetTaps.project(model(on, project))
            targets += WidgetTaps.body(model(on, project))
            for (a in WidgetAction.entries) targets += WidgetTaps.status(model(on, project, a))
        }
        assertTrue(targets.isNotEmpty())
        for (t in targets) {
            val opens = t == WidgetTarget.StartMode || t == WidgetTarget.OpenPicker || t == WidgetTarget.OpenSettings ||
                t == WidgetTarget.OpenMain
            assertEquals(t.toString(), opens, t.opensActivity)
        }
    }

    @Test fun broadcastIntentTargetsCommandReceiver() {
        val actions = listOf(
            CommandActions.START_MODE, CommandActions.STOP_MODE, CommandActions.UNTAG_LAST,
            CommandActions.UPLOAD_NOW, CommandActions.SYNC,
        )
        for (a in actions) {
            val i = WidgetTaps.intent(context, WidgetTarget.Broadcast(a))
            assertEquals(CommandReceiver::class.java.name, i.component!!.className)
            assertEquals(a, i.action)
        }
    }

    @Test fun startModeIntentTargetsStartModeActivityInNewTask() {
        val i = WidgetTaps.intent(context, WidgetTarget.StartMode)
        assertEquals(dev.clipsync.camera.StartModeActivity::class.java.name, i.component!!.className)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun pickerIntentTargetsPickerInNewTask() {
        val i = WidgetTaps.intent(context, WidgetTarget.OpenPicker)
        assertEquals(PickerActivity::class.java.name, i.component!!.className)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun settingsIntentTargetsSettingsInNewTask() {
        val i = WidgetTaps.intent(context, WidgetTarget.OpenSettings)
        assertEquals(SettingsActivity::class.java.name, i.component!!.className)
        assertTrue(i.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
    }

    @Test fun commandActionsIntentSetsComponentAndAction() {
        val i = CommandActions.intent(context, CommandActions.STOP_MODE)
        assertEquals(CommandReceiver::class.java.name, i.component!!.className)
        assertEquals(CommandActions.STOP_MODE, i.action)
    }

    @Test fun commandActionsIntentRejectsUnknownAction() {
        assertThrows(IllegalArgumentException::class.java) { CommandActions.intent(context, "x.unknown") }
    }
}
