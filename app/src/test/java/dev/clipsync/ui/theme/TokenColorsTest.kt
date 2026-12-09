package dev.clipsync.ui.theme

import dev.clipsync.status.ColorToken
import org.junit.Assert.assertEquals
import org.junit.Test

class TokenColorsTest {
    private val expected = mapOf(
        ColorToken.WARNING to Palette.Warning,
        ColorToken.DANGER to Palette.Danger,
        ColorToken.SUCCESS to Palette.Success,
        ColorToken.ACCENT to Palette.Accent,
        ColorToken.MUTED to Palette.Muted,
        ColorToken.TEXT to Palette.Text,
    )

    @Test fun warningMapsToWarning() = assertEquals(Palette.Warning, TokenColors.color(ColorToken.WARNING))
    @Test fun dangerMapsToDanger() = assertEquals(Palette.Danger, TokenColors.color(ColorToken.DANGER))
    @Test fun successMapsToSuccess() = assertEquals(Palette.Success, TokenColors.color(ColorToken.SUCCESS))
    @Test fun accentMapsToAccent() = assertEquals(Palette.Accent, TokenColors.color(ColorToken.ACCENT))
    @Test fun textMapsToText() = assertEquals(Palette.Text, TokenColors.color(ColorToken.TEXT))
    @Test fun mutedMapsToMuted() = assertEquals(Palette.Muted, TokenColors.color(ColorToken.MUTED))

    @Test fun everyTokenIsListedHere() = assertEquals(ColorToken.entries.toSet(), expected.keys)
}
