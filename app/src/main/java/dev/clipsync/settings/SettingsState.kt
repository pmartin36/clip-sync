package dev.clipsync.settings

import dev.clipsync.data.Address
import dev.clipsync.data.AutoOffDelay
import dev.clipsync.data.Settings
import dev.clipsync.data.SettingsRepository
import dev.clipsync.sftp.KeyMatch
import dev.clipsync.sftp.ProbeResult
import dev.clipsync.status.ColorToken
import dev.clipsync.status.StatusCopy
import dev.clipsync.ui.format.Formatters

enum class SettingsField { USERNAME, PROJECTS_FOLDER, PRIMARY, BACKUP, PORT }

data class ProbeRow(val label: String, val detail: String?, val mark: ColorToken, val detailColor: ColorToken)

data class SettingsState(
    val username: String,
    val projectsFolder: String,
    val primary: String,
    val backup: String,
    val port: String,
    val trustedFingerprint: String?,
    val autoOffDelay: AutoOffDelay,
    val probe: ProbeResult? = null,
    val testedAtMillis: Long? = null,
) {
    val portError: String? get() = if (parsePort(port) == null) SettingsCopy.PORT_ERROR else null
    val primaryError: String? get() = if (primary.isBlank()) SettingsCopy.PRIMARY_REQUIRED else null
    val trustedKeyText: String get() = trustedFingerprint ?: SettingsCopy.NONE_YET
    val canForget: Boolean get() = trustedFingerprint != null
    val autoOffLabel: String get() = autoOffLabel(autoOffDelay)

    suspend fun save(field: SettingsField, settings: SettingsRepository): Boolean = when (field) {
        SettingsField.USERNAME -> { settings.setUsername(username); true }
        SettingsField.PROJECTS_FOLDER -> { settings.setProjectsFolder(projectsFolder); true }
        SettingsField.PRIMARY, SettingsField.BACKUP -> {
            val list = addresses(primary, backup)
            if (list == null) false else { settings.setAddresses(list); true }
        }
        SettingsField.PORT -> {
            val p = parsePort(port)
            if (p == null) false else { settings.setPort(p); true }
        }
    }

    suspend fun saveAll(settings: SettingsRepository): Boolean {
        var allValid = true
        for (field in SettingsField.entries) {
            if (!save(field, settings)) allValid = false
        }
        return allValid
    }

    companion object {
        fun from(s: Settings): SettingsState = SettingsState(
            username = s.username,
            projectsFolder = s.projectsFolder,
            primary = s.addresses.getOrNull(0)?.host ?: "",
            backup = s.addresses.getOrNull(1)?.host ?: "",
            port = s.port.toString(),
            trustedFingerprint = s.trustedHostKeyFingerprint,
            autoOffDelay = s.autoOffDelay,
        )

        fun parsePort(text: String): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..65535 }

        fun addresses(primary: String, backup: String): List<Address>? {
            if (primary.isBlank()) return null
            val list = mutableListOf(Address(SettingsCopy.ADDRESS_PRIMARY, primary.trim()))
            if (backup.isNotBlank()) list += Address(SettingsCopy.ADDRESS_BACKUP, backup.trim())
            return list
        }

        val AUTO_OFF_OPTIONS: List<AutoOffDelay> = listOf(
            AutoOffDelay.MIN_30, AutoOffDelay.HOUR_1, AutoOffDelay.HOUR_2, AutoOffDelay.HOUR_4, AutoOffDelay.NEVER,
        )

        fun autoOffLabel(d: AutoOffDelay): String = when (d) {
            AutoOffDelay.MIN_30 -> SettingsCopy.AUTO_OFF_30_MIN
            AutoOffDelay.HOUR_1 -> SettingsCopy.AUTO_OFF_1_HOUR
            AutoOffDelay.HOUR_2 -> SettingsCopy.AUTO_OFF_2_HOURS
            AutoOffDelay.HOUR_4 -> SettingsCopy.AUTO_OFF_4_HOURS
            AutoOffDelay.NEVER -> SettingsCopy.AUTO_OFF_NEVER
        }

        fun autoOffDelay(label: String): AutoOffDelay? = AUTO_OFF_OPTIONS.firstOrNull { autoOffLabel(it) == label }

        fun probeRows(result: ProbeResult, copy: StatusCopy, formatters: Formatters): List<ProbeRow> {
            val rows = result.addresses.map { a ->
                when {
                    !a.reachable -> ProbeRow(a.label, SettingsCopy.NOT_REACHABLE, ColorToken.DANGER, ColorToken.DANGER)
                    a.keyMatch == KeyMatch.MISMATCH ->
                        copy.hostKeyChanged().let { ProbeRow(a.label, it.text, ColorToken.DANGER, it.color) }
                    !a.authenticated -> ProbeRow(a.label, SettingsCopy.KEY_NOT_ACCEPTED, ColorToken.DANGER, ColorToken.DANGER)
                    else -> ProbeRow(a.label, a.latencyMs?.let(formatters::latency), ColorToken.SUCCESS, ColorToken.MUTED)
                }
            }
            val folder = if (result.folderWritable) {
                ProbeRow(
                    SettingsCopy.FOLDER_WRITABLE, result.projectCount?.let(formatters::projectCount),
                    ColorToken.SUCCESS, ColorToken.MUTED,
                )
            } else {
                ProbeRow(SettingsCopy.FOLDER_NOT_WRITABLE, null, ColorToken.DANGER, ColorToken.DANGER)
            }
            return rows + folder
        }

        fun lastTestHeader(testedAtMillis: Long, formatters: Formatters): String =
            "${SettingsCopy.LAST_TEST} \u00B7 ${formatters.relative(testedAtMillis)}"
    }
}
