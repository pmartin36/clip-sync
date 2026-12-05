package dev.clipsync.tagging

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val UNTAG_PATH = "src/main/java/dev/clipsync/tagging/Untag.kt"
private const val DB_PREFIX = "src/main/java/dev/clipsync/data/db/"

private val ROW_DELETE = Regex("""[Tt]aggedItem\w*\.delete\(""")
private val EXCLUSION_INSERT = Regex("""[Ee]xclusion\w*\.insert\(""")

/** One message per TaggedItem row delete or Exclusion insert in [source] at [relPath] outside Untag and the db package. */
fun untagViolations(source: String, relPath: String): List<String> {
    if (relPath == UNTAG_PATH || relPath.startsWith(DB_PREFIX)) return emptyList()
    val code = SourceScan.codeOnly(source)
    return listOf(ROW_DELETE, EXCLUSION_INSERT).filter { it.containsMatchIn(code) }.map { "$relPath: ${it.pattern}" }
}

class UntagOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, untagViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), untagViolations(code, path))

    @Test fun taggedItemDelete() = fails("suspend fun f() { taggedItemDao.delete(id) }")
    @Test fun exclusionInsert() = fails("suspend fun f() { exclusionDao.insert(x) }")

    @Test fun exclusionDeletePasses() = passes("suspend fun f() { exclusionDao.delete(x) }")
    @Test fun insertIgnorePasses() = passes("suspend fun f() { taggedItemDao.insertIgnore(row) }")
    @Test fun commentPasses() = passes("// taggedItemDao.delete(id)")
    @Test fun stringPasses() = passes("val s = \"taggedItemDao.delete(id)\"")

    @Test fun untagFileExempt() = passes("suspend fun f() { taggedItemDao.delete(id); exclusionDao.insert(x) }", UNTAG_PATH)
    @Test fun dbPackageExempt() = passes("suspend fun f() { taggedItemDao.delete(id) }", DB_PREFIX + "Daos.kt")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == UNTAG_PATH })
        assertEquals(emptyList<String>(), files.flatMap { untagViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
