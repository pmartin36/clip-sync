package dev.clipsync.status

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GIVE_UP_OWNER = "src/main/java/dev/clipsync/status/StatusRepository.kt"
private val GIVE_UP_SETTERS = Regex("""\b(setGaveUp|setNoRouteSince)\b""")

/** One message per hit of the give-up keys or setter identifiers in [source] at [relPath]; the owner file is exempt. */
fun giveUpViolations(source: String, relPath: String): List<String> {
    if (relPath == GIVE_UP_OWNER) return emptyList()
    val literals = SourceScan.stringLiterals(source)
        .filter { it.text == "gaveUp" || it.text == "noRouteSince" }
        .map { "$relPath:${it.line}: give-up key literal ${it.text}" }
    val identifiers = GIVE_UP_SETTERS.findAll(SourceScan.codeOnly(source))
        .map { "$relPath: give-up setter ${it.value}" }.toList()
    return literals + identifiers
}

class GiveUpOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, giveUpViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), giveUpViolations(code, path))

    @Test fun booleanKeyDeclaration() = fails("val k = booleanPreferencesKey(\"gaveUp\")")
    @Test fun longKeyDeclaration() = fails("val k = longPreferencesKey(\"noRouteSince\")")
    @Test fun setGaveUpCall() = fails("fun f() { repo.setGaveUp(false) }")
    @Test fun setNoRouteSinceCall() = fails("fun f() { repo.setNoRouteSince(null) }")
    @Test fun bareLiteral() = fails("val k = \"gaveUp\"")
    @Test fun setterDeclaration() = fails("fun setGaveUp(v: Boolean) {}")

    @Test fun resetGiveUpCall() = passes("fun f() { repo.resetGiveUp() }")
    @Test fun markGaveUpCall() = passes("fun f() { repo.markGaveUp() }")
    @Test fun propertyRead() = passes("fun f() { if (s.gaveUp) x() }")
    @Test fun commentIgnored() = passes("// setGaveUp(false)")
    @Test fun inexactLiteral() = passes("val s = \"gaveUp=true\"")
    @Test fun ownerExempt() = passes("val k = booleanPreferencesKey(\"gaveUp\")", GIVE_UP_OWNER)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == GIVE_UP_OWNER })
        assertEquals(emptyList<String>(), files.flatMap { giveUpViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
