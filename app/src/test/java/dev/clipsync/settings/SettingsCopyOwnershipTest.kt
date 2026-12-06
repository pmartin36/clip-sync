package dev.clipsync.settings

import dev.clipsync.testing.SourceScan
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SETTINGS_DIR = "src/main/java/dev/clipsync/settings/"
private const val COPY_PATH = "src/main/java/dev/clipsync/settings/SettingsCopy.kt"
private val UNICODE_ESCAPE = Regex("""\\u([0-9a-fA-F]{4})""")
private val SIMPLE_ESCAPE = Regex("""\\(["'\\$])""")

private val VALUES: Set<String> = SettingsCopy::class.java.declaredFields
    .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
    .map { it.get(null) as String }.toSet()

private fun unescape(raw: String): String =
    SIMPLE_ESCAPE.replace(UNICODE_ESCAPE.replace(raw) { it.groupValues[1].toInt(16).toChar().toString() }) { it.groupValues[1] }

/** One message per string literal under settings/ (other than SettingsCopy.kt) whose text equals a SettingsCopy value. */
fun settingsCopyViolations(source: String, relPath: String): List<String> {
    if (!relPath.startsWith(SETTINGS_DIR) || relPath == COPY_PATH) return emptyList()
    return SourceScan.stringLiterals(source).mapNotNull { literal ->
        if (unescape(literal.text) in VALUES) "$relPath:${literal.line}: settings literal ${literal.text}" else null
    }
}

class SettingsCopyOwnershipTest {
    private val inSettings = "src/main/java/dev/clipsync/settings/X.kt"
    private fun fails(code: String, path: String = inSettings) = assertTrue(code, settingsCopyViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = inSettings) = assertEquals(code, emptyList<String>(), settingsCopyViolations(code, path))

    @Test fun valuesAreDiscovered() {
        assertTrue(VALUES.contains("On"))
        assertTrue(VALUES.contains("Forget host key"))
        assertTrue(VALUES.size >= 47)
    }

    @Test fun forgetHostKey() = fails("val s = \"Forget host key\"")
    @Test fun shortOn() = fails("val s = \"On\"")
    @Test fun escapedHelperCopy() =
        fails("val s = \"Off: clips wait for Wi-Fi. The widget offers a one-time \\\"Upload now\\\".\"")

    @Test fun otherPackageMayUseSettingsWord() =
        passes("val s = \"Settings\"", "src/main/java/dev/clipsync/picker/X.kt")
    @Test fun copyFileExempt() = passes("val s = \"Forget host key\"", COPY_PATH)
    @Test fun commentIgnored() = passes("// \"On\"")
    @Test fun unrelatedLiteral() = passes("val s = \"dev.clipsync.settings\"")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == COPY_PATH })
        assertEquals(emptyList<String>(), files.flatMap { settingsCopyViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
