package dev.clipsync.upload

import dev.clipsync.testing.SourceScan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val POLICY_OWNER = "src/main/java/dev/clipsync/upload/UploadPolicy.kt"
private const val METERED_OWNER = "src/main/java/dev/clipsync/work/AndroidNetworkState.kt"
private const val CONSTRAINT_OWNER = "src/main/java/dev/clipsync/work/NetworkConstraint.kt"
private val SETTINGS_READ = Regex("""\.(allowMobileData|uploadNowActive)\b""")
private val METERED = Regex("""\b(isActiveNetworkMetered|NET_CAPABILITY_NOT_METERED)\b""")
private val NETWORK_TYPE = Regex("""\bNetworkType\s*\.\s*(UNMETERED|CONNECTED)\b""")

/** One message per match of an eligibility-bypass pattern in [source] at [relPath]; owners are exempt per rule. */
fun uploadPolicyViolations(source: String, relPath: String): List<String> {
    val code = SourceScan.codeOnly(source)
    val out = mutableListOf<String>()
    val settingsExempt = relPath == POLICY_OWNER ||
        relPath.startsWith("src/main/java/dev/clipsync/data/") ||
        relPath.startsWith("src/main/java/dev/clipsync/settings/")
    if (!settingsExempt) SETTINGS_READ.findAll(code).forEach { out += "$relPath: SETTINGS_READ ${it.value}" }
    if (relPath != METERED_OWNER) METERED.findAll(code).forEach { out += "$relPath: METERED ${it.value}" }
    if (relPath != CONSTRAINT_OWNER) NETWORK_TYPE.findAll(code).forEach { out += "$relPath: NETWORK_TYPE ${it.value}" }
    return out
}

class UploadPolicyOwnershipTest {
    private val other = "src/main/java/dev/clipsync/x/F.kt"
    private fun fails(code: String, path: String = other) = assertTrue(code, uploadPolicyViolations(code, path).isNotEmpty())
    private fun passes(code: String, path: String = other) = assertEquals(code, emptyList<String>(), uploadPolicyViolations(code, path))

    @Test fun ifAllowMobileData() = fails("fun f() { if (settings.allowMobileData) x() }")
    @Test fun uploadNowRead() = fails("val u = s.uploadNowActive")
    @Test fun templateCodeChecked() = fails("val t = \"\${settings.allowMobileData}\"")
    @Test fun meteredCall() = fails("val m = cm.isActiveNetworkMetered")
    @Test fun notMeteredCapability() = fails("caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)")
    @Test fun networkTypeUnmetered() = fails("setRequiredNetworkType(NetworkType.UNMETERED)")
    @Test fun networkTypeConnected() = fails("NetworkType.CONNECTED")

    @Test fun setterPasses() = passes("fun f() { settingsRepository.setUploadNowActive(false) }")
    @Test fun allowSetterPasses() = passes("fun f() { repo.setAllowMobileData(true) }")
    @Test fun commentIgnored() = passes("// settings.allowMobileData")
    @Test fun dotlessStringPasses() = passes("val s = \"allowMobileData\"")
    @Test fun ownEnumPasses() = passes("val r = RequiredNetwork.UNMETERED")

    @Test fun policyOwnerExempt() = passes("val a = s.allowMobileData", POLICY_OWNER)
    @Test fun dataExempt() = passes("val a = s.allowMobileData", "src/main/java/dev/clipsync/data/Settings.kt")
    @Test fun settingsExempt() = passes("val a = s.uploadNowActive", "src/main/java/dev/clipsync/settings/SettingsScreen.kt")
    @Test fun dataPrefixNotExempt() = fails("val a = s.allowMobileData", "src/main/java/dev/clipsync/dataX/F.kt")
    @Test fun debugNotExempt() = fails("val a = s.allowMobileData", "src/debug/java/dev/clipsync/debug/X.kt")
    @Test fun meteredOwnerExempt() = passes("val m = cm.isActiveNetworkMetered", METERED_OWNER)
    @Test fun policyNotMeteredExempt() = fails("val m = cm.isActiveNetworkMetered", POLICY_OWNER)
    @Test fun constraintOwnerExempt() = passes("NetworkType.UNMETERED", CONSTRAINT_OWNER)
    @Test fun meteredOwnerNotTypeExempt() = fails("NetworkType.UNMETERED", METERED_OWNER)

    @Test fun realTreeHasNoViolations() {
        val files = SourceScan.mainKotlinFiles()
        assertTrue(files.any { SourceScan.relPath(it) == POLICY_OWNER })
        assertEquals(emptyList<String>(), files.flatMap { uploadPolicyViolations(it.readText(), SourceScan.relPath(it)) })
    }
}
