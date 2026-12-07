package dev.clipsync.gallery

import dev.clipsync.testing.SourceScan
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GALLERY_DIR = "src/main/java/dev/clipsync/gallery/"
private const val COPY_PATH = "src/main/java/dev/clipsync/gallery/GalleryCopy.kt"

private val VALUES: Set<String> = GalleryCopy::class.java.declaredFields
    .filter { Modifier.isStatic(it.modifiers) && it.type == String::class.java }
    .map { it.get(null) as String }.toSet()

/** One message per string literal under gallery/ (other than GalleryCopy.kt) whose text equals a GalleryCopy value. */
fun galleryCopyViolations(source: String, relPath: String): List<String> {
    if (!relPath.startsWith(GALLERY_DIR) || relPath == COPY_PATH) return emptyList()
    return SourceScan.stringLiterals(source).mapNotNull { literal ->
        if (literal.text in VALUES) "$relPath:${literal.line}: gallery literal ${literal.text}" else null
    }
}

class GalleryCopyOwnershipTest {
    private val inGallery = "src/main/java/dev/clipsync/gallery/X.kt"
    private fun fails(code: String, path: String = inGallery) = assertTrue(code, galleryCopyViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = inGallery) = assertEquals(code, emptyList<String>(), galleryCopyViolations(code, path))

    @Test fun valuesAreDiscovered() {
        assertTrue(VALUES.contains("Select all"))
        assertTrue(VALUES.contains("in this project"))
    }

    @Test fun templates() {
        assertEquals("in ep1", GalleryCopy.inProject("ep1"))
        assertEquals("Add 2 to ep2", GalleryCopy.add(2, "ep2"))
        assertEquals("Select all", GalleryCopy.dayAction(DayAction.SELECT_ALL))
        assertEquals("Clear", GalleryCopy.dayAction(DayAction.CLEAR))
        assertEquals(
            "Creates ~/Videos/YouTube/desk-tour without changing the current project.",
            GalleryCopy.createHelper("~/Videos/YouTube", "desk-tour"),
        )
    }

    @Test fun hideSyncedLiteralFails() = fails("val s = \"Hide synced\"")
    @Test fun otherPackageMayUseLiteral() = passes("val s = \"Hide synced\"", "src/main/java/dev/clipsync/picker/X.kt")
    @Test fun copyFileExempt() = passes("val s = \"Hide synced\"", COPY_PATH)
    @Test fun commentIgnored() = passes("// \"Hide synced\"")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == COPY_PATH })
        assertEquals(emptyList<String>(), files.flatMap { galleryCopyViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
