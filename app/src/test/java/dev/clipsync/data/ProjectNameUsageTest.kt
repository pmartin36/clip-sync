package dev.clipsync.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectNameUsageTest {
    private val names = listOf("createProject", "ensureProjectDir", "changeProject", "setCurrentProject", "selectProject")
    private val declRegex = Regex("""\bfun\b[^(){};=]*?\b(${names.joinToString("|")})\s*\(""")
    private val accepted = setOf("ProjectName", "ProjectName?", "dev.clipsync.data.ProjectName", "dev.clipsync.data.ProjectName?")

    private fun stripComments(s: String): String {
        val noBlock = Regex("(?s)/\\*.*?\\*/").replace(s) { m -> "\n".repeat(m.value.count { it == '\n' }) }
        return Regex("//[^\n]*").replace(noBlock, "")
    }

    fun violations(source: String, fileName: String): List<String> {
        val text = stripComments(source)
        val out = mutableListOf<String>()
        for (m in declRegex.findAll(text)) {
            val name = m.groupValues[1]
            val open = m.range.last
            val line = text.substring(0, open).count { it == '\n' } + 1
            var depth = 0
            var i = open
            var end = -1
            var firstEnd = -1
            while (i < text.length) {
                val c = text[i]
                when {
                    c == '-' && i + 1 < text.length && text[i + 1] == '>' -> i++
                    c == '(' || c == '[' || c == '{' || c == '<' -> depth++
                    c == ')' || c == ']' || c == '}' || c == '>' -> {
                        depth--
                        if (depth == 0) { end = i; break }
                    }
                    c == ',' && depth == 1 && firstEnd < 0 -> firstEnd = i
                }
                i++
            }
            if (end < 0) { out += "$fileName:$line unterminated parameter list for $name"; continue }
            val first = text.substring(open + 1, if (firstEnd >= 0) firstEnd else end)
            var type = ""
            if (first.isNotBlank()) {
                var d = 0
                var colon = -1
                for ((idx, c) in first.withIndex()) {
                    if (c == '(' || c == '[' || c == '{' || c == '<') d++
                    else if (c == ')' || c == ']' || c == '}' || c == '>') d--
                    else if (c == ':' && d == 0) { colon = idx; break }
                }
                if (colon >= 0) {
                    var rest = first.substring(colon + 1)
                    d = 0
                    for ((idx, c) in rest.withIndex()) {
                        if (c == '(' || c == '[' || c == '{' || c == '<') d++
                        else if (c == ')' || c == ']' || c == '}' || (c == '>' && !(idx > 0 && rest[idx - 1] == '-'))) d--
                        else if (c == '=' && d == 0) { rest = rest.substring(0, idx); break }
                    }
                    type = rest.filter { !it.isWhitespace() }
                }
            }
            if (type !in accepted) {
                out += "$fileName:$line fun $name first parameter type '$type' (must be ProjectName or ProjectName?)"
            }
        }
        return out
    }

    private fun passes(src: String) = assertEquals(emptyList<String>(), violations(src, "F.kt"))
    private fun fails(src: String) = assertEquals(1, violations(src, "F.kt").size)

    @Test fun fixtureCreateChannelPasses() = passes("fun createChannel(context: Context) {}")
    @Test fun fixtureSelectAllPasses() = passes("fun selectAll(day: String) {}")
    @Test fun fixtureListFilesPasses() = passes("suspend fun listFiles(project: String): List<String> = emptyList()")
    @Test fun fixtureChangeProjectStringFails() = fails("fun changeProject(project: String) {}")

    @Test fun createProjectTypedPasses() = passes("fun createProject(name: ProjectName) {}")
    @Test fun setCurrentProjectNullablePasses() = passes("suspend fun setCurrentProject(name: ProjectName?) {}")
    @Test fun multilineEnsureProjectDirPasses() =
        passes("override suspend fun ensureProjectDir(\n    project: ProjectName,\n    other: String,\n) {}")
    @Test fun qualifiedWithDefaultPasses() =
        passes("fun selectProject(name: dev.clipsync.data.ProjectName = DEFAULT) {}")
    @Test fun similarNameIgnored() = passes("fun changeProjectName(x: String) {}")
    @Test fun lineCommentIgnored() = passes("// fun changeProject(project: String)\n")
    @Test fun blockCommentIgnored() = passes("/* fun changeProject(project: String) */")

    @Test fun selectProjectNullableStringFails() = fails("fun selectProject(name: String?) {}")
    @Test fun setCurrentProjectNullableStringFails() = fails("suspend fun setCurrentProject(name: String?) {}")
    @Test fun createProjectNoParamFails() = fails("fun createProject() {}")
    @Test fun multilineEnsureProjectDirStringFails() = fails("fun ensureProjectDir(\n    project: String\n) {}")
    @Test fun genericSelectProjectFails() = fails("private fun <T> selectProject(name: String, t: T) {}")
    @Test fun extensionCreateProjectFails() = fails("fun Foo.createProject(name: String) {}")
    @Test fun functionTypeChangeProjectFails() = fails("fun changeProject(cb: (ProjectName) -> Unit) {}")
    @Test fun ensureProjectDirStringFails() = fails("fun ensureProjectDir(p: String) {}")
    @Test fun createProjectStringFails() = fails("fun createProject(p: String) {}")

    @Test fun mainSourcesHaveNoViolations() {
        val roots = File("src").listFiles { f -> f.isDirectory && !f.name.startsWith("test") && !f.name.startsWith("androidTest") }
            ?: emptyArray()
        val files = roots.flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.toList() }
        assertTrue("scan visited no files", files.isNotEmpty())
        assertTrue(
            "scan did not visit ProjectName.kt",
            files.any { it.invariantSeparatorsPath.endsWith("src/main/java/dev/clipsync/data/ProjectName.kt") },
        )
        val all = files.flatMap { violations(it.readText(), it.path) }
        assertEquals(all.joinToString("\n"), 0, all.size)
    }
}
