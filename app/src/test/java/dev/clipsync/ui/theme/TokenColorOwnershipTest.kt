package dev.clipsync.ui.theme

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val TOKEN_COLORS_PATH = "src/main/java/dev/clipsync/ui/theme/TokenColors.kt"

private val TOKEN_CALL = Regex("""TokenColors\s*\.\s*color\s*\([^()]*\)""")
private val PALETTE = Regex("""\bPalette\b""")
private val TOKEN_TYPE = Regex("""\bColorToken\b""")
private val TOKEN_ENTRY = Regex("""\b(WARNING|DANGER|SUCCESS|ACCENT|MUTED)\b""")
private val TOKEN_ARM = Regex("""\b(?:ColorToken\s*\.\s*)?(WARNING|DANGER|SUCCESS|ACCENT|MUTED)\s*(->|\bto\b)""")

/** One message per place in [source] at [relPath] that maps a ColorToken to a Palette color outside TokenColors. */
fun tokenColorViolations(source: String, relPath: String): List<String> {
    if (relPath == TOKEN_COLORS_PATH) return emptyList()
    val code = SourceScan.codeOnly(source).replace(TOKEN_CALL, "")
    val out = mutableListOf<String>()
    code.lines().forEachIndexed { i, line ->
        if (PALETTE.containsMatchIn(line) && (TOKEN_TYPE.containsMatchIn(line) || TOKEN_ENTRY.containsMatchIn(line))) {
            out += "$relPath:${i + 1}: token and Palette on one line"
        }
    }
    if (PALETTE.containsMatchIn(code) && TOKEN_ARM.containsMatchIn(code)) out += "$relPath: token mapping arm in a file naming Palette"
    return out
}

class TokenColorOwnershipTest {
    private val other = "src/main/java/dev/clipsync/ui/X.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, tokenColorViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), tokenColorViolations(code, path))

    @Test fun whenWithElseFails() = fails("fun f(t: ColorToken) = when (t) { ColorToken.WARNING -> Palette.Warning; else -> Palette.Muted }")
    @Test fun multiLineWhenFails() = fails("val c = when (t) {\n ColorToken.WARNING ->\n Palette.Warning\n}")
    @Test fun mapOfFails() = fails("val m = mapOf(ColorToken.DANGER to Palette.Danger)")
    @Test fun bareEntryArmFails() = fails("val c = when (t) {\n WARNING -> Palette.Warning\n}")
    @Test fun ifEqualsFails() = fails("val c = if (t == ColorToken.SUCCESS) Palette.Success else Palette.Muted")

    @Test fun ownerExempt() = passes("fun color(t: ColorToken) = when (t) { ColorToken.WARNING -> Palette.Warning }", TOKEN_COLORS_PATH)
    @Test fun tokenColorsCallPasses() = passes("Text(color = TokenColors.color(line.token))")
    @Test fun mixedPaletteAndTokenColorsPasses() =
        passes("val c = if (on) Palette.Record else TokenColors.color(ColorToken.ACCENT)")
    @Test fun tokenAloneInConstructorPasses() = passes("val t = StatusText(\"x\", ColorToken.WARNING)")
    @Test fun paletteAlonePasses() = passes("val c = Palette.Warning")
    @Test fun commentedMappingPasses() = passes("// ColorToken.WARNING -> Palette.Warning\nval x = 1")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == TOKEN_COLORS_PATH })
        assertEquals(emptyList<String>(), files.flatMap { tokenColorViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
