package dev.clipsync.app

import dev.clipsync.testing.SourceScan
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private val EXEMPT = Regex("""^src/[^/]+/java/dev/clipsync/app/""")
private val HOLDER_OBJECT = Regex("""\bobject\s+(\w+Graph)\b""")
private val GRAPH_REFERENCE = Regex("""\bAppGraphs?\b""")
private val PER_GRAPH = Regex("""\bPerGraph\s*(<[^>]*>)?\s*[({]""")

private fun bodyAfter(code: String, from: Int): String? {
    val open = code.indexOf('{', from)
    if (open < 0) return null
    var depth = 0
    for (i in open until code.length) {
        when (code[i]) {
            '{' -> depth++
            '}' -> if (--depth == 0) return code.substring(open, i + 1)
        }
    }
    return code.substring(open)
}

/** One message per `object *Graph` outside app/ that reads AppGraphs or AppGraph without delegating to PerGraph. */
fun holderViolations(source: String, relPath: String): List<String> {
    if (EXEMPT.containsMatchIn(relPath)) return emptyList()
    val code = SourceScan.codeOnly(source)
    return HOLDER_OBJECT.findAll(code).mapNotNull { m ->
        val body = bodyAfter(code, m.range.last + 1) ?: return@mapNotNull null
        if (GRAPH_REFERENCE.containsMatchIn(body) && !PER_GRAPH.containsMatchIn(body)) "$relPath: HOLDER ${m.groupValues[1]}" else null
    }.toList()
}

class HolderContractTest {
    private val work = "src/main/java/dev/clipsync/work/FooGraph.kt"
    private fun fails(code: String, path: String = work) = assertTrue(code, holderViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = work) = assertEquals(code, emptyList<String>(), holderViolations(code, path))

    @Test fun cachedFieldReadingAppGraphsFails() =
        fails("object FooGraph { private var cached: X? = null; fun x(c: Context) = cached ?: X(AppGraphs.get(c)) }")

    @Test fun perGraphTrailingLambdaPasses() = passes("object FooGraph { private val holder = PerGraph { g, c -> X(g) } }")

    @Test fun perGraphWithTypeArgumentPasses() =
        passes("object FooGraph { private val h = PerGraph<X>(::build); fun g(c: Context) = AppGraphs.get(c) }")

    @Test fun typeReferenceOnlyFails() = fails("object FooGraph { fun x(g: AppGraph) = X(g) }")
    @Test fun referenceInCommentPasses() = passes("object FooGraph { /* AppGraphs.get(c) */ }")
    @Test fun appPackageIsExempt() =
        passes("object FooGraph { fun x(c: Context) = AppGraphs.get(c) }", "src/main/java/dev/clipsync/app/FooGraph.kt")
    @Test fun debugSourceSetFails() =
        fails("object FooGraph { fun x(c: Context) = AppGraphs.get(c) }", "src/debug/java/dev/clipsync/debug/FooGraph.kt")

    @Test fun realDataGraphPasses() =
        passes(File("src/main/java/dev/clipsync/data/DataGraph.kt").readText(), "src/main/java/dev/clipsync/data/DataGraph.kt")

    @Test fun realTreeHasNoViolations() =
        assertEquals(emptyList<String>(), SourceScan.mainKotlinFiles().flatMap { holderViolations(it.readText(), SourceScan.relPath(it)) })
}
