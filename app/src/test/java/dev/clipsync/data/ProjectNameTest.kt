package dev.clipsync.data

import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectNameTest {
    @Test fun emptyIsRejected() = assertNull(ProjectName.parse(""))
    @Test fun blankIsRejected() = assertNull(ProjectName.parse("  "))
    @Test fun slashInsideIsRejected() = assertNull(ProjectName.parse("a/b"))
    @Test fun loneSlashIsRejected() = assertNull(ProjectName.parse("/"))
    @Test fun dotIsRejected() = assertNull(ProjectName.parse("."))
    @Test fun dotDotIsRejected() = assertNull(ProjectName.parse(".."))
    @Test fun paddedDotDotIsRejectedAfterTrim() = assertNull(ProjectName.parse(" .. "))

    @Test fun trimsSurroundingWhitespace() = assertEquals("ep3", ProjectName.parse("  ep3 ")?.value)
    @Test fun plainNameKept() = assertEquals("ep3", ProjectName.parse("ep3")?.value)

    @Test fun acceptsDotsInsideAndInternalSpaces() {
        for (n in listOf("a..b", ".hidden", "v1.2", "Episode 3 - draft")) {
            assertEquals(n, ProjectName.parse(n)?.value)
        }
    }

    @Test fun equalInputsGiveEqualValues() {
        assertNotNull(ProjectName.parse("x"))
        assertEquals(ProjectName.parse("x"), ProjectName.parse(" x "))
    }

    @Test fun hasNoPublicConstructor() {
        val cls = ProjectName::class.java
        assertTrue(cls.declaredConstructors.none { Modifier.isPublic(it.modifiers) })
        val impls = cls.declaredMethods.filter { it.name.startsWith("constructor-impl") }
        assertTrue("constructor-impl must exist for this check to be meaningful", impls.isNotEmpty())
        assertTrue(impls.none { Modifier.isPublic(it.modifiers) })
    }
}
