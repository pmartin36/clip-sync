package dev.clipsync.sftp

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val REMOTE_PATHS_PATH = "src/main/java/dev/clipsync/sftp/RemotePaths.kt"

private val TEMPLATE_AFTER = Regex("""[$][{]?[A-Za-z_][\w.()]*[}]?/""")
private val TEMPLATE_BEFORE = Regex("""/[$]""")
private val PLUS_SLASH = Regex("""\+\s*"/"""")
private val SLASH_PLUS = Regex(""""/"\s*\+""")
private val JOIN_SLASH = Regex("""joinToString\(\s*(separator\s*=\s*)?"/"""")

/** One message per remote-path construction in [source] at [relPath] that bypasses RemotePaths. */
fun remotePathViolations(source: String, relPath: String): List<String> {
    if (relPath == REMOTE_PATHS_PATH) return emptyList()
    val out = mutableListOf<String>()
    for (lit in SourceScan.stringLiterals(source)) {
        val t = lit.text
        if (TEMPLATE_AFTER.containsMatchIn(t) || TEMPLATE_BEFORE.containsMatchIn(t) || t.contains(".part")) {
            out += "$relPath:${lit.line}: path literal $t"
        }
    }
    val stripped = SourceScan.stripComments(source)
    for (re in listOf(PLUS_SLASH, SLASH_PLUS, JOIN_SLASH)) {
        if (re.containsMatchIn(stripped)) out += "$relPath: path join ${re.pattern}"
    }
    return out
}

class RemotePathOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, remotePathViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), remotePathViolations(code, path))

    @Test fun templateBeforeSlash() = fails("val s = \"\$home/x\"")
    @Test fun bracedTemplateBeforeSlash() = fails("val s = \"\${dir}/x\"")
    @Test fun slashBeforeTemplate() = fails("val s = \"/\$name\"")
    @Test fun joinToStringSlash() = fails("val s = listOf(a, b).joinToString(\"/\")")
    @Test fun joinToStringNamedSeparator() = fails("val s = listOf(a, b).joinToString(separator = \"/\")")
    @Test fun plusSlashPlus() = fails("val s = a + \"/\" + b")
    @Test fun partTemplate() = fails("val s = \"\$name.part\"")
    @Test fun partConcat() = fails("val s = name + \".part\"")

    @Test fun urlPasses() = passes("val s = \"https://example\"")
    @Test fun logLinePasses() = passes("val s = \"host key mismatch \$label \$fp\"")
    @Test fun commentPasses() = passes("// \"\$a/\$b\"")
    @Test fun ownerExempt() = passes("val s = \"\$a/\$b\"", REMOTE_PATHS_PATH)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == REMOTE_PATHS_PATH })
        assertEquals(emptyList<String>(), files.flatMap { remotePathViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
