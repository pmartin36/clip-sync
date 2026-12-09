package dev.clipsync.ui.theme

import androidx.compose.ui.graphics.Color
import dev.clipsync.status.ColorToken

object TokenColors {
    fun color(token: ColorToken): Color = when (token) {
        ColorToken.WARNING -> Palette.Warning
        ColorToken.DANGER -> Palette.Danger
        ColorToken.SUCCESS -> Palette.Success
        ColorToken.ACCENT -> Palette.Accent
        ColorToken.MUTED -> Palette.Muted
        ColorToken.TEXT -> Palette.Text
    }
}
