package dev.clipsync.widget

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val OWNER_PATH = "src/main/java/dev/clipsync/widget/WidgetRefresher.kt"

/** One message per Glance widget update call or import outside the refresher at [relPath]. */
fun widgetUpdateViolations(source: String, relPath: String): List<String> {
    if (relPath == OWNER_PATH) return emptyList()
    val code = SourceScan.codeOnly(source)
    val patterns = listOf(
        Regex("""\bupdateAll\s*\("""),
        Regex("""\bupdateIf\s*[<(]"""),
        Regex("""\bupdate\s*\(\s*[^,(){}]+(?:\([^()]*\))?\s*,"""),
        Regex("""\bimport\s+androidx\.glance\.appwidget\.update(All|If)\b"""),
    )
    return patterns.flatMap { p -> p.findAll(code).map { "$relPath: widget update ${it.value}" }.toList() }
}

class WidgetUpdateOwnershipTest {
    private val other = "src/main/java/dev/clipsync/widget/ClipWidget.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, widgetUpdateViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), widgetUpdateViolations(code, path))

    @Test fun updateAll() = fails("ClipWidget().updateAll(context)")
    @Test fun qualifiedUpdate() = fails("ClipWidget().update(context, id)")
    @Test fun unqualifiedUpdate() = fails("update(context, glanceId)")
    @Test fun updateIf() = fails("w.updateIf<Prefs>(c) { true }")
    @Test fun aliasedImport() = fails("import androidx.glance.appwidget.updateAll as refresh")

    @Test fun stateFlowUpdate() = passes("state.update { it + 1 }")
    @Test fun daoUpdate() = passes("dao.update(item)")
    @Test fun commentIgnored() = passes("// ClipWidget().updateAll(c)")
    @Test fun ownerExempt() = passes("ClipWidget().updateAll(context)", OWNER_PATH)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == OWNER_PATH })
        assertEquals(emptyList<String>(), files.flatMap { widgetUpdateViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
