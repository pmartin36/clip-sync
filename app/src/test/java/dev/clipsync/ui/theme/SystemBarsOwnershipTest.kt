package dev.clipsync.ui.theme

import dev.clipsync.testing.SourceScan
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

const val SYSTEM_BARS_PATH = "src/main/java/dev/clipsync/ui/theme/SystemBars.kt"

private val BAR_API = listOf(
    Regex("""\benableEdgeToEdge\b"""),
    Regex("""\bEdgeToEdge\b"""),
    Regex("""\bSystemBarStyle\b"""),
    Regex("""\bisAppearanceLight(Status|Navigation)Bars\b"""),
)
private val ACTIVITY_SUPER = Regex("""[:,]\s*(?:\w+\.)*\w*Activity\s*\(""")
private val CLASS_DECL = Regex("""\bclass\s+(\w+)""")
private val INSTALL_CALL = Regex("""\bSystemBars\s*\.\s*install\s*\(\s*this\s*\)""")

private class ActivityDecl(val name: String, val body: String)

private fun activityDecls(code: String): List<ActivityDecl> = CLASS_DECL.findAll(code).mapNotNull { m ->
    val rest = code.substring(m.range.last + 1)
    val open = rest.indexOf('{')
    val header = (if (open < 0) rest else rest.substring(0, open)).lineSequence().takeWhile { it.isNotBlank() }.joinToString("\n")
    if (!ACTIVITY_SUPER.containsMatchIn(header)) return@mapNotNull null
    val hasBody = open >= 0 && rest.substring(0, open).none { it == '\n' && false } && header.length >= rest.substring(0, open).trimEnd().length
    if (!hasBody) return@mapNotNull ActivityDecl(m.groupValues[1], "")
    var depth = 0
    var end = rest.length
    for (k in open until rest.length) {
        if (rest[k] == '{') depth++
        if (rest[k] == '}') { depth--; if (depth == 0) { end = k; break } }
    }
    ActivityDecl(m.groupValues[1], rest.substring(open, end))
}.toList()

/** Simple names of classes in [source] whose supertype call is an Activity. */
fun activityClasses(source: String): List<String> = activityDecls(SourceScan.codeOnly(source)).map { it.name }

/** One message per bar-API use outside the owner file and per activity class not calling SystemBars.install(this). */
fun systemBarViolations(source: String, relPath: String): List<String> {
    val code = SourceScan.codeOnly(source)
    val out = mutableListOf<String>()
    if (relPath != SYSTEM_BARS_PATH) {
        code.lines().forEachIndexed { i, line ->
            if (BAR_API.any { it.containsMatchIn(line) }) out += "$relPath:${i + 1}: bar styling outside SystemBars"
        }
    }
    activityDecls(code).forEach { if (!INSTALL_CALL.containsMatchIn(it.body)) out += "$relPath: ${it.name} does not call SystemBars.install(this)" }
    return out
}

class SystemBarsOwnershipTest {
    private val other = "src/main/java/dev/clipsync/ui/X.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, systemBarViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), systemBarViolations(code, path))
    private fun act(body: String, sup: String = "ComponentActivity()") = "class X : $sup {\n override fun onCreate(b: Bundle?) { $body }\n}"

    @Test fun directEnableEdgeToEdgeFails() = fails(act("enableEdgeToEdge(); super.onCreate(b)"))
    @Test fun installPlusDirectCallFails() = fails(act("SystemBars.install(this); enableEdgeToEdge(); super.onCreate(b)"))
    @Test fun neitherCallFails() = fails(act("super.onCreate(b)"))
    @Test fun noBodyFails() = fails("class X : ComponentActivity()")
    @Test fun appCompatActivityFails() = fails(act("super.onCreate(b)", "AppCompatActivity()"))
    @Test fun qualifiedSupertypeFails() = fails(act("super.onCreate(b)", "androidx.activity.ComponentActivity()"))
    @Test fun projectActivitySubclassFails() = fails(act("super.onCreate(b)", "MainActivity()"))
    @Test fun edgeToEdgeEnableFails() = fails("fun f(a: Activity) { EdgeToEdge.enable(a) }")
    @Test fun systemBarStyleOutsideOwnerFails() = fails("val s = SystemBarStyle.dark(0)")
    @Test fun appearanceLightOutsideOwnerFails() = fails("fun f(c: C) { c.isAppearanceLightStatusBars = true }")
    @Test fun enableEdgeToEdgeImportFails() = fails("import androidx.activity.enableEdgeToEdge")
    @Test fun installOnlyInCommentFails() = fails(act("// SystemBars.install(this)\n super.onCreate(b)"))
    @Test fun installOnlyInStringFails() = fails(act("val s = \"SystemBars.install(this)\"; super.onCreate(b)"))
    @Test fun secondActivityWithoutInstallFails() =
        fails(act("SystemBars.install(this); super.onCreate(b)") + "\n" + act("super.onCreate(b)").replace("class X", "class Y"))

    @Test fun installPasses() = passes(act("SystemBars.install(this); super.onCreate(b)"))
    @Test fun commentedBarApiPasses() = passes("// enableEdgeToEdge()\nval x = 1")
    @Test fun stringBarApiPasses() = passes("val s = \"enableEdgeToEdge\"")
    @Test fun ownerFilePasses() =
        passes("fun install(a: A) { a.enableEdgeToEdge(SystemBarStyle.dark(0), SystemBarStyle.dark(0)) }", SYSTEM_BARS_PATH)
    @Test fun nonActivityClassPasses() = passes("class Foo : Bar() {\n fun f() {}\n}")
    @Test fun activityNamedInCommentPasses() = passes("// class Picker : ComponentActivity()\nval x = 1")

    @Test fun activityClassesSingle() = assertEquals(listOf("X"), activityClasses(act("SystemBars.install(this)")))
    @Test fun activityClassesTwoInOneFile() =
        assertEquals(listOf("X", "Y"), activityClasses(act("a()") + "\n" + act("a()").replace("class X", "class Y")))
    @Test fun activityClassesIgnoresCommentsAndStrings() =
        assertEquals(emptyList<String>(), activityClasses("// class A : ComponentActivity()\nval s = \"class B : ComponentActivity()\""))

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == SYSTEM_BARS_PATH })
        assertEquals(emptyList<String>(), files.flatMap { systemBarViolations(it.readText(), SourceScan.relPath(it)) })
    }

    @Test fun manifestActivitiesAreDetected() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        val names = Regex("""<activity[^>]*?android:name="([^"]+)"""").findAll(manifest).map { it.groupValues[1].substringAfterLast('.') }.toList()
        assertTrue(names.isNotEmpty())
        val detected = SourceScan.mainKotlinFiles().flatMap { activityClasses(it.readText()) }.toSet()
        assertEquals(emptyList<String>(), names.filter { it !in detected })
    }

    @Test fun openDefectsDropsStatusBarEntry() {
        val doc = File("../docs/open-defects.md").readText()
        assertFalse(doc.contains("Status bar icons black"))
    }
}
