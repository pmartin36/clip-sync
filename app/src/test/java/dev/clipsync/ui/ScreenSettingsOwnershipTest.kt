package dev.clipsync.ui

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val SCREEN_PATH = Regex("""^src/[^/]+/java/dev/clipsync/(widget|picker|settings|ui|gallery)/""")
private val SETTER = Regex("""\b(setAllowMobileData|setTagPhotos|setAutoOffDelay|setCurrentProject)\b""")
private val DECLARATION = Regex("""\bfun\s+$""")

private fun receiverBefore(code: String, end: Int): String {
    var i = end
    while (i > 0) {
        val c = code[i - 1]
        when {
            c.isLetterOrDigit() || c == '_' || c == '.' || c == '?' || c == '!' -> i--
            c == ')' || c == ']' -> {
                val open = if (c == ')') '(' else '['
                var depth = 0
                while (i > 0) {
                    val d = code[i - 1]
                    if (d == c) depth++ else if (d == open) depth--
                    i--
                    if (depth == 0) break
                }
            }
            else -> break
        }
    }
    return code.substring(i, end)
}

/** One message per setter call or reference in a screen-package file that bypasses Commands. */
fun screenSettingsViolations(source: String, relPath: String): List<String> {
    if (!SCREEN_PATH.containsMatchIn(relPath)) return emptyList()
    val code = SourceScan.codeOnly(source)
    val out = mutableListOf<String>()
    for (m in SETTER.findAll(code)) {
        val before = code.substring(0, m.range.first)
        if (DECLARATION.containsMatchIn(before)) continue
        val trimmed = before.trimEnd()
        val isCall = code.substring(m.range.last + 1).trimStart().startsWith("(")
        val viaReference = trimmed.endsWith("::")
        if (!isCall && !viaReference) continue
        val line = code.substring(0, m.range.first).count { it == '\n' } + 1
        if (m.value == "setCurrentProject") { out += "$relPath:$line: ${m.value}"; continue }
        val receiver = when {
            trimmed.endsWith("?.") -> receiverBefore(trimmed, trimmed.length - 2)
            trimmed.endsWith(".") || trimmed.endsWith("::") ->
                receiverBefore(trimmed, trimmed.length - if (viaReference) 2 else 1)
            else -> ""
        }
        if (!receiver.lowercase().contains("commands")) out += "$relPath:$line: ${m.value} on '$receiver'"
    }
    return out
}

class ScreenSettingsOwnershipTest {
    private fun path(pkg: String) = "src/main/java/dev/clipsync/$pkg/X.kt"
    private fun fails(code: String, pkg: String = "settings") = assertTrue(code, screenSettingsViolations(code, path(pkg)).isNotEmpty())
    private fun passes(code: String, pkg: String = "settings") = assertEquals(code, emptyList<String>(), screenSettingsViolations(code, path(pkg)))

    @Test fun mobileDataOnSettingsFails() = fails("settings.setAllowMobileData(true)")
    @Test fun tagPhotosOnRepoFails() = fails("repo.setTagPhotos(on)")
    @Test fun autoOffOnGraphSettingsFails() = fails("g.settings.setAutoOffDelay(d)")
    @Test fun setCurrentProjectFails() = fails("x.setCurrentProject(p)")
    @Test fun setCurrentProjectOnCommandsFails() = fails("commands.setCurrentProject(p)")
    @Test fun bareCallFails() = fails("setTagPhotos(on)")
    @Test fun functionReferenceFails() = fails("val f = settings::setTagPhotos")

    @Test fun commandsReceiverPasses() = passes("commands.setAllowMobileData(true)")
    @Test fun commandsGraphChainPasses() = passes("CommandsGraph.commands(c).setTagPhotos(on)")
    @Test fun commandsReferencePasses() = passes("val f = Commands::setTagPhotos")
    @Test fun otherSettingPasses() = passes("settings.setUsername(u)")
    @Test fun delegatingFunctionPasses() = passes("fun onTagPhotosChanged(on: Boolean) = commands.setTagPhotos(on)")
    @Test fun commentPasses() = passes("// settings.setTagPhotos(on)")
    @Test fun commandsPackageIsNotScanned() = passes("settings.setTagPhotos(on)", "commands")

    @Test fun widgetFails() = fails("settings.setTagPhotos(on)", "widget")
    @Test fun pickerFails() = fails("settings.setTagPhotos(on)", "picker")
    @Test fun uiFails() = fails("settings.setTagPhotos(on)", "ui")
    @Test fun galleryFails() = fails("settings.setTagPhotos(on)", "gallery")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertEquals(emptyList<String>(), files.flatMap { screenSettingsViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
