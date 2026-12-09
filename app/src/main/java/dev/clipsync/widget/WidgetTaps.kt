package dev.clipsync.widget

import android.content.Context
import android.content.Intent
import androidx.annotation.DrawableRes
import dev.clipsync.R
import dev.clipsync.commands.CommandActions
import dev.clipsync.status.WidgetAction
import dev.clipsync.ui.ScreenIntents

sealed interface WidgetTarget {
    val opensActivity: Boolean

    data class Broadcast(val action: String) : WidgetTarget {
        override val opensActivity get() = false
    }

    data object StartMode : WidgetTarget {
        override val opensActivity get() = true
    }

    data object OpenPicker : WidgetTarget {
        override val opensActivity get() = true
    }

    data object OpenSettings : WidgetTarget {
        override val opensActivity get() = true
    }

    data object OpenMain : WidgetTarget {
        override val opensActivity get() = true
    }
}

data class WidgetButton(@DrawableRes val icon: Int, @DrawableRes val background: Int, val target: WidgetTarget)

object WidgetTaps {
    fun left(model: WidgetModel): WidgetButton = when {
        model.modeOn -> WidgetButton(R.drawable.ic_widget_stop, R.drawable.bg_widget_stop, WidgetTarget.Broadcast(CommandActions.STOP_MODE))
        !model.hasProject -> WidgetButton(R.drawable.ic_widget_play, R.drawable.bg_widget_play, WidgetTarget.OpenPicker)
        else -> WidgetButton(R.drawable.ic_widget_play, R.drawable.bg_widget_play, WidgetTarget.StartMode)
    }

    fun project(model: WidgetModel): WidgetTarget = WidgetTarget.OpenPicker

    /** Tapping the widget anywhere outside its buttons and project name. */
    fun body(model: WidgetModel): WidgetTarget = WidgetTarget.OpenMain

    /** The status column: the action the state calls for, otherwise the main screen. */
    fun status(model: WidgetModel): WidgetTarget = when (model.action) {
        WidgetAction.NONE -> WidgetTarget.OpenMain
        WidgetAction.UPLOAD_NOW -> WidgetTarget.Broadcast(CommandActions.UPLOAD_NOW)
        WidgetAction.SYNC -> WidgetTarget.Broadcast(CommandActions.SYNC)
        WidgetAction.OPEN_SETTINGS -> WidgetTarget.OpenSettings
    }

    fun intent(context: Context, target: WidgetTarget): Intent = when (target) {
        is WidgetTarget.Broadcast -> CommandActions.intent(context, target.action)
        WidgetTarget.StartMode -> ScreenIntents.startMode(context)
        WidgetTarget.OpenPicker -> ScreenIntents.picker(context)
        WidgetTarget.OpenSettings -> ScreenIntents.settings(context)
        WidgetTarget.OpenMain -> ScreenIntents.main(context)
    }
}
