package dev.clipsync.gallery

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val GALLERY_PATH = Regex("""^src/[^/]+/java/dev/clipsync/gallery/""")
private val GALLERY_BANNED = Regex("""\bchangeProject\b|\bPickerController\b""")

/** One message per current-project change or picker-controller reach in a gallery file. */
fun galleryOwnershipViolations(source: String, relPath: String): List<String> {
    if (!GALLERY_PATH.containsMatchIn(relPath)) return emptyList()
    return SourceScan.codeOnly(source).lines().flatMapIndexed { i, line ->
        GALLERY_BANNED.findAll(line).map { "$relPath:${i + 1}: ${it.value}" }.toList()
    }
}

class GalleryOwnershipTest {
    private fun path(pkg: String) = "src/main/java/dev/clipsync/$pkg/X.kt"
    private fun fails(code: String, pkg: String = "gallery") = assertTrue(code, galleryOwnershipViolations(code, path(pkg)).isNotEmpty())
    private fun passes(code: String, pkg: String = "gallery") =
        assertEquals(code, emptyList<String>(), galleryOwnershipViolations(code, path(pkg)))

    @Test fun changeProjectCallFails() = fails("commands.changeProject(p)")
    @Test fun changeProjectReferenceFails() = fails("val f = Commands::changeProject")
    @Test fun changeProjectViaGraphFails() = fails("CommandsGraph.commands(c).changeProject(p)")
    @Test fun pickerControllerFails() = fails("PickerController.from(g, c)")
    @Test fun debugSourceSetIsScanned() =
        assertTrue(galleryOwnershipViolations("x.changeProject(p)", "src/debug/java/dev/clipsync/gallery/X.kt").isNotEmpty())
    @Test fun otherPackagesPass() = passes("commands.changeProject(p)", "picker")
    @Test fun commentsAndStringsPass() = passes("// commands.changeProject(p)\nval s = \"PickerController\"")

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertEquals(emptyList<String>(), files.flatMap { galleryOwnershipViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
