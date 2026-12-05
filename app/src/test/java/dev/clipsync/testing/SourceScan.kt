package dev.clipsync.testing

import java.io.File

data class Literal(val line: Int, val text: String)

object SourceScan {
    private val moduleDir: File = File("").absoluteFile

    /** Every .kt under app/src/<set>/ for source sets not starting with "test"/"androidTest". Fails if none found. */
    fun mainKotlinFiles(): List<File> {
        val sets = File(moduleDir, "src").listFiles { f -> f.isDirectory && !f.name.startsWith("test") && !f.name.startsWith("androidTest") }
            .orEmpty()
        val files = sets.flatMap { it.walkTopDown().filter { f -> f.isFile && f.extension == "kt" }.toList() }.sortedBy { it.path }
        check(files.isNotEmpty()) { "no Kotlin sources found under ${moduleDir.path}/src" }
        return files
    }

    /** Removes block comments (keeping newline count) and line comments. */
    fun stripComments(source: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < source.length) {
            if (source.startsWith("/*", i)) {
                val end = source.indexOf("*/", i + 2).let { if (it < 0) source.length else it + 2 }
                for (k in i until end) if (source[k] == '\n') out.append('\n')
                i = end
            } else if (source.startsWith("//", i)) {
                while (i < source.length && source[i] != '\n') i++
            } else {
                out.append(source[i]); i++
            }
        }
        return out.toString()
    }

    /** String literals outside comments; text is the raw source between the delimiters. */
    fun stringLiterals(source: String): List<Literal> = Lexer(source).also { it.run() }.literals

    /** Source with comments and string bodies removed (code inside `${}` kept), newline count preserved. */
    fun codeOnly(source: String): String = Lexer(source).also { it.run() }.code.toString()

    /** "src/main/java/..." style path relative to the module dir, '/' separators. */
    fun relPath(f: File): String = f.absoluteFile.relativeTo(moduleDir).path.replace(File.separatorChar, '/')

    /** Single-pass Kotlin scanner: collects string literals and the comment-free, string-free code text. */
    private class Lexer(private val src: String) {
        private val slots = ArrayList<Literal?>()
        val literals: List<Literal> get() = slots.filterNotNull()
        val code = StringBuilder()
        private var i = 0

        fun run() {
            code(untilBrace = false)
        }

        private fun lineAt(index: Int): Int {
            var line = 1
            for (k in 0 until index) if (src[k] == '\n') line++
            return line
        }

        private fun code(untilBrace: Boolean) {
            var depth = 0
            while (i < src.length) {
                val c = src[i]
                when {
                    src.startsWith("//", i) -> while (i < src.length && src[i] != '\n') i++
                    src.startsWith("/*", i) -> blockComment()
                    src.startsWith("\"\"\"", i) -> string(raw = true)
                    c == '"' -> string(raw = false)
                    c == '\'' -> charLiteral()
                    c == '{' -> { depth++; code.append(c); i++ }
                    c == '}' -> {
                        if (untilBrace && depth == 0) return
                        depth--; code.append(c); i++
                    }
                    else -> { code.append(c); i++ }
                }
            }
        }

        private fun blockComment() {
            var nesting = 0
            while (i < src.length) {
                when {
                    src.startsWith("/*", i) -> { nesting++; i += 2 }
                    src.startsWith("*/", i) -> { nesting--; i += 2; if (nesting == 0) return }
                    else -> { if (src[i] == '\n') code.append('\n'); i++ }
                }
            }
        }

        private fun charLiteral() {
            code.append('\''); i++
            if (i < src.length && src[i] == '\\') i += 2 else i++
            while (i < src.length && src[i] != '\'' && src[i] != '\n') i++
            if (i < src.length && src[i] == '\'') { code.append('\''); i++ }
        }

        private fun string(raw: Boolean) {
            val delimiter = if (raw) "\"\"\"" else "\""
            val openAt = i
            val slot = slots.size
            slots.add(null)
            code.append(delimiter)
            i += delimiter.length
            val start = i
            var end = src.length
            while (i < src.length) {
                if (raw && src.startsWith("\"\"\"", i)) {
                    var q = 0
                    while (i + q < src.length && src[i + q] == '"') q++
                    end = i + q - 3
                    i += q
                    break
                } else if (!raw && src[i] == '\\') {
                    if (i + 1 < src.length && src[i + 1] == '\n') code.append('\n')
                    i += 2
                } else if (!raw && src[i] == '"') {
                    end = i
                    i++
                    break
                } else if (src.startsWith("\${", i)) {
                    i += 2
                    code(untilBrace = true)
                    if (i < src.length) i++
                } else {
                    if (src[i] == '\n') code.append('\n')
                    i++
                }
            }
            end = minOf(end, src.length)
            code.append(delimiter)
            slots[slot] = Literal(lineAt(openAt), src.substring(start, end))
        }
    }
}
