package dev.clipsync.debug

import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.status.BlockedReason

sealed interface DebugAction {
    data class SetUser(val value: String) : DebugAction
    data class SetPort(val value: Int) : DebugAction
    data class SetFolder(val value: String) : DebugAction
    data class SetAddresses(val value: List<Address>) : DebugAction
    data class SetProject(val name: ProjectName) : DebugAction
    data object DumpKey : DebugAction
    data class Mode(val on: Boolean) : DebugAction
    data object Sync : DebugAction
    data class Block(val reason: BlockedReason) : DebugAction
    data object FailNewest : DebugAction
    data object ForceGiveUp : DebugAction
    data object DumpStatus : DebugAction
    data object PinWidget : DebugAction
}

object DebugConfig {
    /** Actions for [extras] in the fixed order above; unknown keys and invalid values are ignored. */
    fun parse(extras: Map<String, String>): List<DebugAction> {
        val out = mutableListOf<DebugAction>()
        extras[USER]?.let { out += DebugAction.SetUser(it) }
        extras[PORT]?.trim()?.toIntOrNull()?.let { out += DebugAction.SetPort(it) }
        extras[FOLDER]?.let { out += DebugAction.SetFolder(it) }
        val labels = extras[ADDR_LABEL]?.split(',')?.map { it.trim() }
        val hosts = extras[ADDR_HOST]?.split(',')?.map { it.trim() }
        if (labels != null && hosts != null && labels.size == hosts.size) {
            out += DebugAction.SetAddresses(labels.zip(hosts).map { Address(it.first, it.second) })
        }
        extras[PROJECT]?.let { ProjectName.parse(it) }?.let { out += DebugAction.SetProject(it) }
        if (flag(extras, DUMP_KEY)) out += DebugAction.DumpKey
        when (extras[MODE]?.trim()?.lowercase()) {
            "on" -> out += DebugAction.Mode(true)
            "off" -> out += DebugAction.Mode(false)
        }
        if (flag(extras, SYNC)) out += DebugAction.Sync
        extras[REASON]?.trim()?.let { name -> BlockedReason.entries.firstOrNull { it.name == name } }
            ?.let { out += DebugAction.Block(it) }
        if (flag(extras, FAIL_NEWEST)) out += DebugAction.FailNewest
        if (flag(extras, FORCE_GIVE_UP)) out += DebugAction.ForceGiveUp
        if (flag(extras, DUMP_STATUS)) out += DebugAction.DumpStatus
        if (flag(extras, PIN_WIDGET)) out += DebugAction.PinWidget
        return out
    }

    private fun flag(extras: Map<String, String>, key: String): Boolean =
        extras[key]?.trim().equals("true", ignoreCase = true)

    private const val USER = "cfgUser"
    private const val PORT = "cfgPort"
    private const val FOLDER = "cfgFolder"
    private const val ADDR_LABEL = "cfgAddrLabel"
    private const val ADDR_HOST = "cfgAddrHost"
    private const val PROJECT = "cfgProject"
    private const val DUMP_KEY = "dumpKey"
    private const val MODE = "mode"
    private const val SYNC = "sync"
    private const val REASON = "reason"
    private const val FAIL_NEWEST = "failNewest"
    private const val FORCE_GIVE_UP = "forceGiveUp"
    private const val DUMP_STATUS = "dumpStatus"
    private const val PIN_WIDGET = "pinWidget"
}
