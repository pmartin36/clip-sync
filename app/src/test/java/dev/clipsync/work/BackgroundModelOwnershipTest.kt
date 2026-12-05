package dev.clipsync.work

import dev.clipsync.testing.SourceScan
import java.io.File
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.xml.sax.InputSource

private const val WORK_DIR = "src/main/java/dev/clipsync/work/"
private val UNDER_WORK = Regex("""^src/[^/]+/java/dev/clipsync/work/""")
private val WORK_NAMES_OWNER = WORK_DIR + "WorkNames.kt"
private val UPLOAD_NAME_USERS = setOf("UploadWork.kt", "AndroidUploadScheduler.kt", "UploadWorker.kt", "AndroidSyncStateSource.kt").map { WORK_DIR + it }
private val REQUIRED_NETWORK_USERS = setOf(WORK_DIR + "UploadWork.kt", WORK_DIR + "NetworkConstraint.kt")
private const val ENGINE_OWNER = "src/main/java/dev/clipsync/app/AppGraph.kt"

private val SERVICE_SUBCLASS = Regex("""(?:class|object)\s+\w+[^{]*?:\s*(?:[\w.]+\.)?\w*Service\s*\(""")
private val FOREGROUND = Regex("""\b(?:startForeground(?:Service)?|setForeground(?:Async)?)\s*\(""")
private val ANDROIDX_WORK = Regex("""\bandroidx\s*\.\s*work\b""")
private val WORK_NAMES_UPLOAD = Regex("""\bWorkNames\s*\.\s*UPLOAD\b""")
private val ENGINE_CONSTRUCTION = Regex("""(?<!\bclass\s{1,20})\bUploadEngine\s*\(|::UploadEngine\b""")
private val REQUIRED_NETWORK = Regex("""\bRequiredNetwork\b""")
private val NETWORK_CONSTRAINT = Regex("""\bNetworkConstraint\b""")

/** One message per background-model rule matched in [source] at [relPath]; each rule's owners are exempt. */
fun backgroundModelViolations(source: String, relPath: String): List<String> {
    val code = SourceScan.codeOnly(source)
    val out = mutableListOf<String>()
    SERVICE_SUBCLASS.findAll(code).forEach { out += "$relPath: SERVICE ${it.value}" }
    FOREGROUND.findAll(code).forEach { out += "$relPath: FOREGROUND ${it.value}" }
    if (!UNDER_WORK.containsMatchIn(relPath)) ANDROIDX_WORK.findAll(code).forEach { out += "$relPath: ANDROIDX_WORK ${it.value}" }
    if (relPath != WORK_NAMES_OWNER && SourceScan.stringLiterals(source).any { it.text.contains("clip-sync-upload") }) {
        out += "$relPath: UPLOAD_LITERAL"
    }
    if (relPath !in UPLOAD_NAME_USERS) WORK_NAMES_UPLOAD.findAll(code).forEach { out += "$relPath: WORKNAMES_UPLOAD ${it.value}" }
    if (relPath != ENGINE_OWNER) ENGINE_CONSTRUCTION.findAll(code).forEach { out += "$relPath: ENGINE_CONSTRUCTION ${it.value}" }
    if (UNDER_WORK.containsMatchIn(relPath) && relPath !in REQUIRED_NETWORK_USERS) {
        REQUIRED_NETWORK.findAll(code).forEach { out += "$relPath: REQUIRED_NETWORK ${it.value}" }
    }
    if (relPath !in REQUIRED_NETWORK_USERS) NETWORK_CONSTRAINT.findAll(code).forEach { out += "$relPath: NETWORK_CONSTRAINT ${it.value}" }
    return out
}

private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"

/** One message per forbidden element in the manifest XML: a service, the boot permission, a boot action. */
fun manifestViolations(xml: String): List<String> {
    val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(InputSource(StringReader(xml)))
    fun all(tag: String) = (0 until doc.getElementsByTagName(tag).length).map { doc.getElementsByTagName(tag).item(it) as Element }
    val out = mutableListOf<String>()
    all("service").forEach { out += "SERVICE ${it.getAttributeNS(ANDROID_NS, "name")}" }
    all("uses-permission").filter { it.getAttributeNS(ANDROID_NS, "name") == "android.permission.RECEIVE_BOOT_COMPLETED" }
        .forEach { out += "BOOT_PERMISSION" }
    all("intent-filter").flatMap { f -> (0 until f.getElementsByTagName("action").length).map { f.getElementsByTagName("action").item(it) as Element } }
        .filter { it.getAttributeNS(ANDROID_NS, "name").endsWith("BOOT_COMPLETED") }
        .forEach { out += "BOOT_ACTION" }
    return out
}

class BackgroundModelOwnershipTest {
    private val other = "src/main/java/dev/clipsync/ui/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, backgroundModelViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), backgroundModelViolations(code, path))
    private fun manifestFails(xml: String) = assertTrue(xml, manifestViolations(xml).isNotEmpty())

    private fun manifest(body: String) =
        """<manifest xmlns:android="http://schemas.android.com/apk/res/android">$body</manifest>"""

    @Test fun serviceSubclass() = fails("class S : Service() {}")
    @Test fun qualifiedServiceSubclass() = fails("class S : android.app.Service() {}")
    @Test fun jobServiceSubclass() = fails("class J : JobService() {}")
    @Test fun serviceNamedParameterPasses() = passes("class Foo(val s: SessionService)")

    @Test fun startForegroundService() = fails("ctx.startForegroundService(i)")
    @Test fun setForeground() = fails("setForeground(info)")
    @Test fun setForegroundAsync() = fails("setForegroundAsync(info)")
    @Test fun foregroundInCommentPasses() = passes("// startForegroundService(")

    @Test fun workImportOutsideWorkFails() = fails("import androidx.work.WorkManager")
    @Test fun workImportUnderWorkPasses() = passes("import androidx.work.WorkManager", WORK_DIR + "F.kt")
    @Test fun workQualifiedNameOutsideWorkFails() =
        fails("val w = androidx.work.WorkManager.getInstance(c)", "src/main/java/dev/clipsync/commands/F.kt")
    @Test fun workNameInStringPasses() = passes("val s = \"androidx.work\"")

    @Test fun uploadLiteralInWorkerFails() = fails("val n = \"clip-sync-upload\"", WORK_DIR + "UploadWorker.kt")
    @Test fun uploadLiteralInWorkNamesPasses() = passes("val n = \"clip-sync-upload\"", WORK_DIR + "WorkNames.kt")

    @Test fun workNamesUploadOutsideFails() = fails("val n = WorkNames.UPLOAD", "src/main/java/dev/clipsync/commands/Commands.kt")
    @Test fun workNamesUploadInAllowedFilesPasses() =
        UPLOAD_NAME_USERS.forEach { passes("val n = WorkNames.UPLOAD", it) }
    @Test fun workNamesMediaOutsidePasses() = passes("val n = WorkNames.MEDIA", "src/main/java/dev/clipsync/commands/Commands.kt")

    @Test fun engineConstructedUnderWorkFails() = fails("val e = UploadEngine(a, b)", WORK_DIR + "X.kt")
    @Test fun engineConstructedInAppGraphPasses() = passes("val e = UploadEngine(a, b)", ENGINE_OWNER)
    @Test fun engineDeclarationPasses() = passes("class UploadEngine(\n val a: A)", "src/main/java/dev/clipsync/upload/UploadEngine.kt")
    @Test fun engineReferenceUnderWorkFails() = fails("val f = ::UploadEngine", WORK_DIR + "X.kt")

    @Test fun requiredNetworkInSchedulerFails() = fails("val r = RequiredNetwork.ANY", WORK_DIR + "AndroidUploadScheduler.kt")
    @Test fun requiredNetworkInUploadWorkPasses() = passes("val r = RequiredNetwork.ANY", WORK_DIR + "UploadWork.kt")
    @Test fun requiredNetworkInConstraintPasses() = passes("val r = RequiredNetwork.ANY", WORK_DIR + "NetworkConstraint.kt")
    @Test fun requiredNetworkOutsideWorkPasses() = passes("val r = RequiredNetwork.ANY", "src/main/java/dev/clipsync/upload/UploadPolicy.kt")

    @Test fun constraintComputedInSchedulerFails() =
        fails("val c = NetworkConstraint.of(UploadPolicy.requiredNetwork(s))", WORK_DIR + "AndroidUploadScheduler.kt")
    @Test fun constraintComputedInUploadWorkPasses() =
        passes("val c = NetworkConstraint.of(UploadPolicy.requiredNetwork(s))", WORK_DIR + "UploadWork.kt")

    @Test fun manifestServiceFails() = manifestFails(manifest("""<application><service android:name=".X"/></application>"""))
    @Test fun manifestBootPermissionFails() =
        manifestFails(manifest("""<uses-permission android:name="android.permission.RECEIVE_BOOT_COMPLETED"/>"""))
    @Test fun manifestBootActionFails() = manifestFails(
        manifest("""<application><receiver android:name=".R"><intent-filter><action android:name="android.intent.action.BOOT_COMPLETED"/></intent-filter></receiver></application>"""),
    )
    @Test fun manifestActivityOnlyPasses() = assertEquals(
        emptyList<String>(),
        manifestViolations(manifest("""<application><activity android:name=".A"/></application>""")),
    )

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == WORK_NAMES_OWNER })
        assertEquals(emptyList<String>(), files.flatMap { backgroundModelViolations(it.readText(), SourceScan.relPath(it)) })
    }

    @Test fun realManifestHasNoViolations() =
        assertEquals(emptyList<String>(), manifestViolations(File("src/main/AndroidManifest.xml").readText()))
}
