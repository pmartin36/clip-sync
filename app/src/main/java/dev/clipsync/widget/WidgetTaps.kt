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

data class WidgetButton(@DrawableRes val icon: Int, val target: WidgetTarget)

object WidgetTaps {
    fun left(model: WidgetModel): WidgetButton = when {
        model.modeOn -> WidgetButton(R.drawable.ic_widget_stop, WidgetTarget.Broadcast(CommandActions.STOP_MODE))
        !model.hasProject -> WidgetButton(R.drawable.ic_widget_play, WidgetTarget.OpenPicker)
        else -> WidgetButton(R.drawable.ic_widget_play, WidgetTarget.StartMode)
    }

    fun project(model: WidgetModel): WidgetTarget = WidgetTarget.OpenPicker

    /** Tapping the widget anywhere outside its buttons and project name. */
    fun body(model: WidgetModel): WidgetTarget = WidgetTarget.OpenMain

    fun right(model: WidgetModel): WidgetButton? = when (model.action) {
        WidgetAction.NONE -> null
        WidgetAction.UNTAG_LAST ->
            WidgetButton(R.drawable.ic_widget_undo, WidgetTarget.Broadcast(CommandActions.UNTAG_LAST))
        WidgetAction.UPLOAD_NOW ->
            WidgetButton(R.drawable.ic_widget_upload, WidgetTarget.Broadcast(CommandActions.UPLOAD_NOW))
        WidgetAction.SYNC ->
            WidgetButton(R.drawable.ic_widget_upload, WidgetTarget.Broadcast(CommandActions.SYNC))
        WidgetAction.OPEN_SETTINGS -> WidgetButton(R.drawable.ic_widget_warning, WidgetTarget.OpenSettings)
    }

    fun intent(context: Context, target: WidgetTarget): Intent = when (target) {
        is WidgetTarget.Broadcast -> CommandActions.intent(context, target.action)
        WidgetTarget.StartMode -> ScreenIntents.startMode(context)
        WidgetTarget.OpenPicker -> ScreenIntents.picker(context)
        WidgetTarget.OpenSettings -> ScreenIntents.settings(context)
        WidgetTarget.OpenMain -> ScreenIntents.main(context)
    }
}
