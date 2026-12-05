package dev.clipsync.ui.theme

import androidx.compose.ui.graphics.toArgb
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PaletteTest {
    private val spec = linkedMapOf(
        "background" to ("121417" to Palette.Background),
        "surface" to ("1C1F23" to Palette.Surface),
        "text" to ("ECEEF0" to Palette.Text),
        "muted" to ("A3AAB2" to Palette.Muted),
        "border" to ("3A3F46" to Palette.Border),
        "accent" to ("8AB0FF" to Palette.Accent),
        "on_accent" to ("0E1420" to Palette.OnAccent),
        "record" to ("E5484D" to Palette.Record),
        "success" to ("5FD38D" to Palette.Success),
        "warning" to ("F5B971" to Palette.Warning),
        "danger" to ("FF8A80" to Palette.Danger),
    )

    @Test
    fun paletteTokensMatchSpecHex() {
        for ((name, v) in spec) {
            assertEquals("Palette token $name", ("FF" + v.first).toLong(16).toInt(), v.second.toArgb())
        }
    }

    @Test
    fun colorsXmlMatchesSpecHex() {
        val xml = File("src/main/res/values/colors.xml").readText()
        for ((name, v) in spec) {
            val m = Regex("""<color\s+name="$name"\s*>\s*#([0-9A-Fa-f]{6,8})\s*</color>""").find(xml)
            assertEquals("colors.xml token $name", v.first, m?.groupValues?.get(1)?.takeLast(6)?.uppercase())
        }
    }

    private val androidNs = "http://schemas.android.com/apk/res/android"

    private fun parse(path: String) = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(File(path))

    @Test
    fun statusIconIsMonochromeVector() {
        val doc = parse("src/main/res/drawable/ic_stat_clip.xml")
        assertEquals("vector", doc.documentElement.tagName)
        val paths = doc.getElementsByTagName("path")
        assertTrue("vector has at least one path", paths.length > 0)
        val colors = mutableSetOf<String>()
        for (i in 0 until paths.length) {
            val el = paths.item(i) as org.w3c.dom.Element
            for (attr in listOf("fillColor", "strokeColor")) {
                val v = el.getAttributeNS(androidNs, attr)
                if (v.isNotEmpty()) colors += v.uppercase()
            }
        }
        assertEquals("all paths share one color: $colors", 1, colors.size)
        val c = colors.single()
        assertTrue("color is opaque: $c", c.length == 7 || (c.length == 9 && c.startsWith("#FF")))
    }

    @Test
    fun appThemeHasDarkParentAndIsUsedByApplication() {
        val styles = parse("src/main/res/values/themes.xml").getElementsByTagName("style")
        var parent: String? = null
        for (i in 0 until styles.length) {
            val el = styles.item(i) as org.w3c.dom.Element
            if (el.getAttribute("name") == "Theme.ClipSync") parent = el.getAttribute("parent")
        }
        assertTrue("Theme.ClipSync parent is Material3 Dark family: $parent", parent?.startsWith("Theme.Material3.Dark") == true)
        val app = parse("src/main/AndroidManifest.xml").getElementsByTagName("application").item(0) as org.w3c.dom.Element
        assertEquals("@style/Theme.ClipSync", app.getAttributeNS(androidNs, "theme"))
    }
}
