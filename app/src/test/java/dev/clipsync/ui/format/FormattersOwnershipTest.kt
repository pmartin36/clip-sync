package dev.clipsync.ui.format

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Returns one "path:line: rule text" message per formatting rule broken by [source] at [relPath]. */
fun formattingViolations(source: String, relPath: String): List<String> {
    if (relPath.startsWith("src/main/java/dev/clipsync/ui/format/")) return emptyList()
    val found = ArrayList<String>()
    val apiRules = listOf(
        Regex("""\bSimpleDateFormat\b"""),
        Regex("""\bDateTimeFormatter\s*\.\s*ofPattern\b"""),
        Regex("""\bFormatter\s*\.\s*formatFileSize\b"""),
        Regex("""\bDateUtils\s*\.\s*formatDateTime\b"""),
    )
    SourceScan.codeOnly(source).lines().forEachIndexed { index, line ->
        for (rule in apiRules) rule.find(line)?.let { found += "$relPath:${index + 1}: formatting API ${it.value}" }
    }
    if (relPath != "src/main/java/dev/clipsync/status/StatusCopy.kt") {
        val fragments = listOf("%02d", "just now", "min ago", " KB", " MB", " GB")
        val countTemplate = Regex("""[$][{]?[A-Za-z_.]+[}]? (clips?|projects?|files?|ms)(?![\w-])""")
        for (literal in SourceScan.stringLiterals(source)) {
            val hit = fragments.firstOrNull { literal.text.contains(it) } ?: countTemplate.find(literal.text)?.value
            if (hit != null) found += "$relPath:${literal.line}: formatting literal ${literal.text}"
        }
    }
    return found
}

class FormattersOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private val copy = "src/main/java/dev/clipsync/status/StatusCopy.kt"
    private val owner = "src/main/java/dev/clipsync/ui/format/Formatters.kt"
    private val main = "src/main/java/dev/clipsync/ui/MainActivity.kt"

    private fun fails(code: String, path: String = other) = assertTrue(code, formattingViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), formattingViolations(code, path))

    @Test fun pad() = fails("val s = \"%02d:%02d\".format(h, m)")
    @Test fun templateClips() = fails("val s = \"\$n clips\"")
    @Test fun bracedClip() = fails("val s = \"\${count} clip\"")
    @Test fun templateProjectsInSettings() = fails("val s = \"\$n projects\"", "src/main/java/dev/clipsync/settings/SettingsState.kt")
    @Test fun templateFilesInUi() = fails("val s = \"\$n files\"", "src/main/java/dev/clipsync/ui/X.kt")
    @Test fun bracedFileInUi() = fails("val s = \"\${count} file\"", "src/main/java/dev/clipsync/ui/X.kt")
    @Test fun bracedProject() = fails("val s = \"\${count} project\"")
    @Test fun templateLatency() = fails("val s = \"\$ms ms\"")
    @Test fun bracedLatency() = fails("val s = \"\${p.latencyMs} ms\"")
    @Test fun minAgo() = fails("val s = \"5 min ago\"")
    @Test fun justNow() = fails("val s = \"just now\"")
    @Test fun kb() = fails("val s = \"48 KB\"")
    @Test fun mb() = fails("val s = \"8.2 MB\"")
    @Test fun gb() = fails("val s = \"1 GB\"")
    @Test fun apiInsideTemplate() = fails("val s = \"\${SimpleDateFormat(\"HH:mm\").format(d)}\"")
    @Test fun simpleDateFormat() = fails("val f = SimpleDateFormat(\"HH:mm\")")
    @Test fun ofPattern() = fails("val f = DateTimeFormatter.ofPattern(\"MMM d\")")
    @Test fun formatFileSize() = fails("val s = Formatter.formatFileSize(ctx, n)")
    @Test fun formatDateTime() = fails("val s = DateUtils.formatDateTime(ctx, t, 0)")

    @Test fun newProjectLabel() = passes("val s = \"New project\"")
    @Test fun currentProjectLabel() = passes("val s = \"Current project\"")
    @Test fun itemsWord() = passes("val s = \"items\"")
    @Test fun projectTemplateInOwner() = passes("val s = \"\$n projects\"", owner)
    @Test fun filesTemplateInOwner() = passes("val s = \"\$n files\"", owner)
    @Test fun plainFilesWord() = passes("val s = \"files\"")
    @Test fun appName() = passes("val s = \"Clip Sync\"")
    @Test fun keyComment() = passes("val s = \"\$type \$key clip-sync\"")
    @Test fun commentIgnored() = passes("// \"\$n clips\"")
    @Test fun contentUri() = passes("val s = \"content://media/external\"")
    @Test fun statusCopyPlainLiteral() = passes("val s = \"All clips uploaded\"", copy)
    @Test fun statusCopyTemplate() = passes("val s = \"\$m clips paused · on mobile data\"", copy)

    @Test fun templateFailsElsewhere() = fails("val s = \"\$n clips\"", main)
    @Test fun templatePassesInOwner() = passes("val s = \"\$n clips\"", owner)
    @Test fun apiNotExemptInStatusCopy() = fails("val f = SimpleDateFormat(\"HH:mm\")", copy)
    @Test fun apiPassesInOwner() = passes("val f = SimpleDateFormat(\"HH:mm\")", owner)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == owner })
        val v = files.flatMap { formattingViolations(it.readText(), SourceScan.relPath(it)) }
        assertEquals(emptyList<String>(), v)
    }
}
