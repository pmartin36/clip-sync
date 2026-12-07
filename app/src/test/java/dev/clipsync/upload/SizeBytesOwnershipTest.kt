package dev.clipsync.upload

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val ENGINE = "src/main/java/dev/clipsync/upload/UploadEngine.kt"
private const val DAOS = "src/main/java/dev/clipsync/data/db/Daos.kt"
private val CALL = Regex("""(\.|::)\s*updateSize\b""")
private val SQL_WRITE = Regex("""\bsizeBytes\s*=""")

private fun sqlWrites(source: String) = SourceScan.stringLiterals(source).count { SQL_WRITE.containsMatchIn(it.text) }
private fun calls(source: String) = CALL.findAll(SourceScan.codeOnly(source)).count()

/** One message per call of the size update outside the engine and per SQL literal assigning sizeBytes outside one in the DAO file. */
fun sizeBytesViolations(source: String, relPath: String): List<String> {
    val out = mutableListOf<String>()
    if (relPath != ENGINE) CALL.findAll(SourceScan.codeOnly(source)).forEach { out += "$relPath: CALL ${it.value}" }
    val writes = sqlWrites(source)
    if (relPath != DAOS && writes > 0) out += "$relPath: SQL_WRITE x$writes"
    if (relPath == DAOS && writes > 1) out += "$relPath: SQL_WRITE x$writes"
    return out
}

class SizeBytesOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private val sql = "@Query(\"UPDATE TaggedItem SET sizeBytes = :s WHERE id = :id\")"
    private fun fails(code: String, path: String = other) = assertTrue(code, sizeBytesViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), sizeBytesViolations(code, path))

    @Test fun directCall() = fails("items.updateSize(id, n)")
    @Test fun callableReference() = fails("val f = dao::updateSize")
    @Test fun debugSourceSetCall() = fails("items.updateSize(1, 2)", "src/debug/java/dev/clipsync/debug/X.kt")
    @Test fun sqlOutsideDaos() = fails(sql)
    @Test fun twoSqlLiteralsInDaos() = fails("$sql\n$sql", DAOS)

    @Test fun commentIgnored() = passes("// items.updateSize(1, 2)")
    @Test fun stringIgnored() = passes("val s = \"updateSize\"")
    @Test fun engineMayCall() = passes("items.updateSize(id, total)", ENGINE)
    @Test fun daosOneLiteral() = passes(sql, DAOS)
    @Test fun declarationPasses() = passes("suspend fun updateSize(id: Long, sizeBytes: Long)", DAOS)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertEquals(emptyList<String>(), files.flatMap { sizeBytesViolations(it.readText(), SourceScan.relPath(it)) })
        val engine = files.single { SourceScan.relPath(it) == ENGINE }
        val daos = files.single { SourceScan.relPath(it) == DAOS }
        assertTrue("engine calls updateSize", calls(engine.readText()) >= 1)
        assertEquals(1, sqlWrites(daos.readText()))
    }
}
