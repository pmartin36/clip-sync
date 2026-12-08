package dev.clipsync

import dev.clipsync.core.Clock
import dev.clipsync.status.SyncStateSource
import dev.clipsync.status.UploadScheduler
import dev.clipsync.tagging.MediaSource
import dev.clipsync.testing.SourceScan
import dev.clipsync.upload.NetworkState
import dev.clipsync.upload.SourceReader
import dev.clipsync.upload.UploadLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Returns one message per banned system-time use found in [source] (comments ignored), each with its line number. */
fun timeViolations(source: String, path: String): List<String> {
    val banned = listOf(
        Regex("""\bInstant\.now\s*\("""),
        Regex("""\bSystem\.currentTimeMillis\s*\("""),
        Regex("""\bSystem\.nanoTime\s*\("""),
        Regex("""\bLocalDate\.now\s*\("""),
        Regex("""\bLocalDateTime\.now\s*\("""),
        Regex("""\bZonedDateTime\.now\s*\("""),
        Regex("""(?<![\w.])(?:java\.util\.)?Date\s*\(\s*\)"""),
        Regex("""\bCalendar\.getInstance\s*\("""),
        Regex("""\bSystemClock\.\w+\s*\("""),
    )
    return SourceScan.stripComments(source).lines().flatMapIndexed { i, line ->
        banned.filter { it.containsMatchIn(line) }.map { "$path:${i + 1}: banned time source ${it.pattern}" }
    }
}

class InterfaceShapeTest {
    private fun shape(c: Class<*>): Set<String> {
        assertTrue("${c.name} is not an interface", c.isInterface)
        return c.declaredMethods.filter { !it.isSynthetic }.map { m ->
            "${m.name}(${m.parameterTypes.joinToString(",") { it.simpleName }}):${m.returnType.simpleName}"
        }.toSet()
    }

    @Test fun clock() = assertEquals(setOf("now():long"), shape(Clock::class.java))
    @Test fun uploadScheduler() = assertEquals(
        setOf("requestUpload():void", "syncNow():void", "requiredNetworkChanged():void", "stopSync():void"),
        shape(UploadScheduler::class.java),
    )
    @Test fun syncStateSource() = assertEquals(setOf("getState():Flow"), shape(SyncStateSource::class.java))
    @Test fun networkState() = assertEquals(setOf("isMetered():boolean", "isConnected():boolean"), shape(NetworkState::class.java))
    @Test fun uploadLogger() = assertEquals(
        setOf("start(long,long,long):void", "done(long,long,long):void"), shape(UploadLogger::class.java),
    )
    @Test fun sourceReader() = assertEquals(
        setOf("size(String):long", "isPending(String):boolean", "details(String):SourceDetails", "open(String,long):InputStream"), shape(SourceReader::class.java),
    )
    @Test fun mediaSource() = assertEquals(
        setOf("query(long,long,boolean):List", "all(boolean,boolean):List"), shape(MediaSource::class.java),
    )

    private fun fails(code: String) = assertTrue(code, timeViolations(code, "X.kt").isNotEmpty())
    private fun passes(code: String) = assertEquals(code, emptyList<String>(), timeViolations(code, "X.kt"))

    @Test fun instantNowFails() = fails("val t = Instant.now()")
    @Test fun clockNowPasses() = passes("val t = clock.now()")
    @Test fun currentTimeMillisFails() = fails("val t = System.currentTimeMillis()")
    @Test fun nanoTimeFails() = fails("val t = System.nanoTime()")
    @Test fun localDateNowFails() = fails("val t = LocalDate.now()")
    @Test fun localDateTimeNowFails() = fails("val t = LocalDateTime.now()")
    @Test fun zonedDateTimeNowFails() = fails("val t = ZonedDateTime.now()")
    @Test fun dateCtorFails() = fails("val t = java.util.Date()")
    @Test fun calendarFails() = fails("val c = Calendar.getInstance()")
    @Test fun systemClockFails() = fails("val t = SystemClock.elapsedRealtime()")
    @Test fun nearMissesPass() {
        passes("val a = LocalDate.of(2026, 1, 1)")
        passes("val b = Date(millis)")
        passes("fun f() { updateDate() }")
        passes("val c = LocalDateTime.of(2026, 1, 1, 0, 0)")
    }
    @Test fun commentedUsesPass() {
        passes("// val t = System.currentTimeMillis()")
        passes("/* val t = Instant.now()\n val u = Date() */\nval x = 1")
    }
    @Test fun violationReportsLineNumber() {
        val v = timeViolations("val a = 1\nval t = Instant.now()", "X.kt")
        assertEquals(1, v.size)
        assertTrue(v[0], v[0].contains("2"))
    }

    @Test fun mainSourceReadsTimeOnlyInClock() {
        val files = SourceScan.mainKotlinFiles()
        val clockPath = "src/main/java/dev/clipsync/core/Clock.kt"
        assertTrue("scan did not visit Clock.kt", files.any { SourceScan.relPath(it) == clockPath })
        val violations = files.filter { SourceScan.relPath(it) != clockPath }
            .flatMap { timeViolations(it.readText(), SourceScan.relPath(it)).map { v -> "${SourceScan.relPath(it)}: $v" } }
        assertEquals(emptyList<String>(), violations)
    }

    @Test fun sourceScanCoversMainAndDebugButNotTest() {
        val paths = SourceScan.mainKotlinFiles().map { SourceScan.relPath(it) }
        assertTrue(paths.contains("src/main/java/dev/clipsync/data/ProjectName.kt"))
        assertTrue(paths.any { it.startsWith("src/debug/") })
        assertTrue(paths.none { it.startsWith("src/test/") })
    }

    @Test fun stripCommentsKeepsNewlines() {
        val out = SourceScan.stripComments("a /* x\ny */ b // c\nd")
        assertEquals(2, out.count { it == '\n' })
        assertTrue(!out.contains("x") && !out.contains("c"))
    }
}
