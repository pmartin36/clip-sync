package dev.clipsync

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class ManifestTest {
    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String): Document =
        DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            .newDocumentBuilder().parse(File(path))

    private val main get() = parse("src/main/AndroidManifest.xml")

    private fun Element.attr(n: String) = getAttributeNS(android, n)
    private fun Document.all(tag: String) =
        (0 until getElementsByTagName(tag).length).map { getElementsByTagName(tag).item(it) as Element }
    private fun Element.all(tag: String) =
        (0 until getElementsByTagName(tag).length).map { getElementsByTagName(tag).item(it) as Element }

    private fun component(doc: Document, tag: String, suffix: String): Element {
        val e = doc.all(tag).firstOrNull { it.attr("name").endsWith(suffix) }
        assertNotNull("$tag $suffix declared", e)
        return e!!
    }

    private fun actions(e: Element) = e.all("action").map { it.attr("name") }

    @Test
    fun permissionsAreExactlyTheSpecSet() {
        val expected = listOf(
            "INTERNET", "ACCESS_NETWORK_STATE", "READ_MEDIA_VIDEO", "READ_MEDIA_IMAGES",
            "READ_MEDIA_VISUAL_USER_SELECTED", "READ_EXTERNAL_STORAGE", "POST_NOTIFICATIONS",
            "REQUEST_IGNORE_BATTERY_OPTIMIZATIONS", "MANAGE_MEDIA",
        ).map { "android.permission.$it" }.toSet()
        assertEquals(expected, main.all("uses-permission").map { it.attr("name") }.toSet())
    }

    @Test
    fun legacyStoragePermissionIsCappedAtSdk32() {
        val p = main.all("uses-permission").single { it.attr("name") == "android.permission.READ_EXTERNAL_STORAGE" }
        assertEquals("32", p.attr("maxSdkVersion"))
    }

    @Test
    fun applicationClassIsClipSyncApp() {
        assertEquals(".ClipSyncApp", main.all("application").single().attr("name"))
    }

    @Test
    fun mainActivityIsLauncher() {
        val f = component(main, "activity", ".MainActivity").all("intent-filter")
        assertTrue(f.any { "android.intent.action.MAIN" in actions(it) &&
            it.all("category").any { c -> c.attr("name") == "android.intent.category.LAUNCHER" } })
    }

    @Test
    fun settingsAndGalleryDeclared() {
        component(main, "activity", ".SettingsActivity")
        component(main, "activity", ".GalleryActivity")
    }

    @Test
    fun noServiceElement() {
        assertTrue(main.all("service").isEmpty())
    }

    @Test
    fun commandReceiverNotExported() {
        assertEquals("false", component(main, "receiver", ".CommandReceiver").attr("exported"))
    }

    @Test
    fun pickerAttributes() {
        val p = component(main, "activity", ".PickerActivity")
        assertEquals("true", p.attr("excludeFromRecents"))
        assertTrue(p.attr("taskAffinity").isNotEmpty())
        assertTrue(p.attr("taskAffinity") != "dev.clipsync")
        val style = p.attr("theme").removePrefix("@style/")
        val themes = parse("src/main/res/values/themes.xml")
        val s = themes.all("style").firstOrNull { it.getAttribute("name") == style }
        assertNotNull("picker theme $style defined", s)
        val translucent = s!!.all("item").firstOrNull { it.getAttribute("name") == "android:windowIsTranslucent" }
        assertEquals("true", translucent?.textContent?.trim())
    }

    @Test
    fun configureActivityExportedWithConfigureFilter() {
        val c = component(main, "activity", ".WidgetConfigureActivity")
        assertEquals("true", c.attr("exported"))
        assertTrue(c.all("intent-filter").any { "android.appwidget.action.APPWIDGET_CONFIGURE" in actions(it) })
    }

    @Test
    fun widgetReceiverDeclaresUpdateAndProvider() {
        val r = component(main, "receiver", ".ClipWidgetReceiver")
        assertTrue(r.all("intent-filter").any { "android.appwidget.action.APPWIDGET_UPDATE" in actions(it) })
        val meta = r.all("meta-data").single { it.attr("name") == "android.appwidget.provider" }
        assertEquals("@xml/clip_widget_info", meta.attr("resource"))
    }

    @Test
    fun widgetInfoIsThreeByOneReconfigurable() {
        val info = parse("src/main/res/xml/clip_widget_info.xml").documentElement
        assertEquals("3", info.attr("targetCellWidth"))
        assertEquals("180dp", info.attr("minWidth"))
        assertEquals("1", info.attr("targetCellHeight"))
        val features = info.attr("widgetFeatures").split("|")
        assertTrue("reconfigurable" in features)
        assertTrue("configuration_optional" in features)
        assertEquals("dev.clipsync.widget.WidgetConfigureActivity", info.attr("configure"))
    }

    @Test
    fun debugManifestDeclaresExportedSetStateReceiver() {
        val debug = parse("src/debug/AndroidManifest.xml")
        val r = debug.all("receiver").first { "dev.clipsync.debug.SET_STATE" in it.all("action").map { a -> a.attr("name") } }
        assertEquals("true", r.attr("exported"))
    }

    @Test
    fun debugManifestDeclaresExportedDumpMediaReceiver() {
        val debug = parse("src/debug/AndroidManifest.xml")
        val r = debug.all("receiver").first { "dev.clipsync.debug.DUMP_MEDIA" in it.all("action").map { a -> a.attr("name") } }
        assertEquals(".debug.DebugMediaDumpReceiver", r.attr("name"))
        assertEquals("true", r.attr("exported"))
    }

    @Test
    fun mainManifestHasNoDebugReceiver() {
        val text = File("src/main/AndroidManifest.xml").readText()
        assertFalse(text.contains("SET_STATE"))
        assertFalse(text.contains("DebugStateReceiver"))
        assertFalse(text.contains("DUMP_MEDIA"))
        assertFalse(text.contains("DebugMediaDumpReceiver"))
    }

    @Test
    fun appScopeSurvivesChildFailure() = runBlocking {
        val scope = ClipSyncApp.appScope
        scope.launch(CoroutineExceptionHandler { _, _ -> }) { error("x") }.join()
        assertTrue(scope.isActive)
    }

    @Test
    fun robolectricConscryptDisabled() {
        val props = File("src/test/resources/robolectric.properties").readText()
        assertTrue(props.lines().any { it.trim() == "conscryptMode=OFF" })
    }
}
