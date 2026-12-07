package dev.clipsync.ui

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val SCREEN_INTENTS_PATH = "src/main/java/dev/clipsync/ui/ScreenIntents.kt"
private val ACTIVITY_CLASS = Regex("""\b(SettingsActivity|PickerActivity|GalleryActivity)\s*::\s*class\b""")

private val APP_DETAILS = Regex("""\bACTION_APPLICATION_DETAILS_SETTINGS\b""")
private const val APP_DETAILS_ACTION = "android.settings.APPLICATION_DETAILS_SETTINGS"

/** One message per SettingsActivity, PickerActivity or GalleryActivity class reference outside ScreenIntents. */
fun screenIntentViolations(source: String, relPath: String): List<String> {
    if (relPath == SCREEN_INTENTS_PATH) return emptyList()
    val classRefs = SourceScan.codeOnly(source).lines().mapIndexedNotNull { i, line ->
        (ACTIVITY_CLASS.find(line) ?: APP_DETAILS.find(line))?.let { "$relPath:${i + 1}: ${it.value}" }
    }
    val rawAction = if (SourceScan.stringLiterals(source).any { it.text == APP_DETAILS_ACTION }) listOf("$relPath: $APP_DETAILS_ACTION") else emptyList()
    return classRefs + rawAction
}

class ScreenIntentsOwnershipTest {
    private fun path(pkg: String) = "src/main/java/dev/clipsync/$pkg/X.kt"
    private fun fails(code: String, pkg: String) = assertTrue(code, screenIntentViolations(code, path(pkg)).isNotEmpty())
    private fun passes(code: String, relPath: String) = assertEquals(code, emptyList<String>(), screenIntentViolations(code, relPath))

    @Test fun settingsActivityInWidgetFails() = fails("Intent(c, SettingsActivity::class.java)", "widget")
    @Test fun galleryActivityInUiFails() = fails("Intent(c, GalleryActivity::class.java)", "ui")
    @Test fun galleryActivityInNotifyFails() = fails("GalleryActivity::class.java", "notify")
    @Test fun pickerActivityInNotifyFails() = fails("PickerActivity::class.java", "notify")

    @Test fun appDetailsConstantInUiFails() = fails("Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)", "ui")
    @Test fun qualifiedAppDetailsInSettingsFails() = fails("android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS", "settings")
    @Test fun appDetailsRawActionLiteralInUiFails() = fails("Intent(\"android.settings.APPLICATION_DETAILS_SETTINGS\")", "ui")
    @Test fun appDetailsOwnerExempt() = passes("Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)\nIntent(\"android.settings.APPLICATION_DETAILS_SETTINGS\")", SCREEN_INTENTS_PATH)
    @Test fun appDetailsCommentPasses() = passes("// Settings.ACTION_APPLICATION_DETAILS_SETTINGS", path("ui"))
    @Test fun batteryOptimizationActionPasses() = passes("Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)", path("settings"))

    @Test fun ownerExempt() = passes("Intent(c, SettingsActivity::class.java)\nIntent(c, PickerActivity::class.java)\nIntent(c, GalleryActivity::class.java)", SCREEN_INTENTS_PATH)
    @Test fun activityDeclarationPasses() = passes("class PickerActivity : ComponentActivity()", path("picker"))
    @Test fun galleryDeclarationPasses() = passes("class GalleryActivity : ComponentActivity()", path("gallery"))
    @Test fun commentPasses() = passes("// SettingsActivity::class.java", path("notify"))

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == SCREEN_INTENTS_PATH })
        assertEquals(emptyList<String>(), files.flatMap { screenIntentViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
