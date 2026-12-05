package dev.clipsync.testing

import org.junit.Assert.assertEquals
import org.junit.Test

class SourceScanTest {
    private fun texts(s: String) = SourceScan.stringLiterals(s).map { it.text }

    @Test fun templateLiteralWithLine() =
        assertEquals(listOf(Literal(2, "\$n clips")), SourceScan.stringLiterals("val a = 1\nval b = \"\$n clips\""))
    @Test fun commentLiteralNotEmitted() =
        assertEquals(listOf("content://media"), texts("\"content://media\" + x // comment \"fake\""))
    @Test fun nestedBlockComment() =
        assertEquals(listOf("shown"), texts("/* outer /* inner */ \"hidden\" */ val a = \"shown\""))
    @Test fun rawString() = assertEquals(listOf("a \"quoted\" b"), texts("\"\"\"a \"quoted\" b\"\"\""))
    @Test fun charLiteralQuote() = assertEquals(listOf("x"), texts("val q = '\"'; val s = \"x\""))
    @Test fun templateExpressionNestedStrings() {
        val t = texts("\"\${if (c) \"a\" else \"b\"} clips\"")
        assertEquals(3, t.size)
        assertEquals(true, t.any { it.contains("clips") })
        assertEquals(true, "a" in t && "b" in t)
    }
    @Test fun escapedQuote() = assertEquals(listOf("say \\\"hi\\\""), texts("\"say \\\"hi\\\"\""))
    @Test fun codeOnlyKeepsTemplateExpressionCode() {
        val out = SourceScan.codeOnly("val s = \"a \${f(\"inner\")} b\"")
        assertEquals(true, out.contains("f("))
        assertEquals(false, out.contains("inner"))
        assertEquals(false, out.contains("a "))
    }
    @Test fun codeOnlyStripsAndKeepsLines() {
        val src = "val a = \"secret\" // c\n/* x\ny */ val b = 1"
        val out = SourceScan.codeOnly(src)
        assertEquals(src.count { it == '\n' }, out.count { it == '\n' })
        assertEquals(false, out.contains("secret") || out.contains("// c") || out.contains("x\n"))
        assertEquals(true, out.contains("val a") && out.contains("val b = 1"))
    }
}
