package dev.clipsync.ui

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val FIRST_RUN_PATH = "src/main/java/dev/clipsync/ui/FirstRun.kt"

private val MEDIA_PERMISSION = Regex("""\bREAD_(MEDIA_VIDEO|MEDIA_IMAGES|EXTERNAL_STORAGE)\b""")

/** One message per media permission name in [source] at [relPath] outside the owning file. */
fun mediaPermissionViolations(source: String, relPath: String): List<String> {
    if (relPath == FIRST_RUN_PATH) return emptyList()
    return MEDIA_PERMISSION.findAll(SourceScan.stripComments(source)).map { "$relPath: ${it.value}" }.toList()
}

class MediaPermissionOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, mediaPermissionViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), mediaPermissionViolations(code, path))

    @Test fun bareVideo() = fails("val p = Manifest.permission.READ_MEDIA_VIDEO")
    @Test fun bareImages() = fails("val p = Manifest.permission.READ_MEDIA_IMAGES")
    @Test fun bareLegacy() = fails("val p = Manifest.permission.READ_EXTERNAL_STORAGE")
    @Test fun literalVideo() = fails("val p = \"android.permission.READ_MEDIA_VIDEO\"")
    @Test fun literalImages() = fails("val p = \"android.permission.READ_MEDIA_IMAGES\"")
    @Test fun literalLegacy() = fails("val p = \"android.permission.READ_EXTERNAL_STORAGE\"")

    @Test fun userSelectedPasses() = passes("val p = Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED")
    @Test fun commentPasses() = passes("// Manifest.permission.READ_EXTERNAL_STORAGE")
    @Test fun ownerExempt() = passes("val p = Manifest.permission.READ_MEDIA_VIDEO", FIRST_RUN_PATH)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == FIRST_RUN_PATH })
        assertEquals(emptyList<String>(), files.flatMap { mediaPermissionViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
