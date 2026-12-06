package dev.clipsync.debug

import dev.clipsync.data.Address
import dev.clipsync.data.ProjectName
import dev.clipsync.status.BlockedReason
import org.junit.Assert.assertEquals
import org.junit.Test

class DebugConfigTest {
    private fun parse(vararg pairs: Pair<String, String>) = DebugConfig.parse(mapOf(*pairs))

    @Test fun emptyAndUnknownKeysYieldNothing() {
        assertEquals(emptyList<DebugAction>(), parse())
        assertEquals(emptyList<DebugAction>(), parse("bogus" to "x"))
    }

    @Test fun userPortFolderMap() {
        assertEquals(listOf(DebugAction.SetUser("bob")), parse("cfgUser" to "bob"))
        assertEquals(listOf(DebugAction.SetPort(2222)), parse("cfgPort" to "2222"))
        assertEquals(listOf(DebugAction.SetFolder("/srv/v")), parse("cfgFolder" to "/srv/v"))
    }

    @Test fun nonNumericPortIgnored() {
        assertEquals(emptyList<DebugAction>(), parse("cfgPort" to "abc"))
    }

    @Test fun addressesPairedByPositionAndTrimmed() {
        assertEquals(
            listOf(DebugAction.SetAddresses(listOf(Address("home", "127.0.0.1"), Address("work", "10.0.0.2")))),
            parse("cfgAddrLabel" to "home,work", "cfgAddrHost" to "127.0.0.1, 10.0.0.2"),
        )
    }

    @Test fun mismatchedAddressSizesIgnored() {
        assertEquals(emptyList<DebugAction>(), parse("cfgAddrLabel" to "a,b", "cfgAddrHost" to "h"))
    }

    @Test fun labelListAloneIgnored() {
        assertEquals(emptyList<DebugAction>(), parse("cfgAddrLabel" to "a"))
    }

    @Test fun hostListAloneIgnored() {
        assertEquals(emptyList<DebugAction>(), parse("cfgAddrHost" to "h"))
    }

    @Test fun projectTrimmedAndValidated() {
        assertEquals(listOf(DebugAction.SetProject(ProjectName.parse("demo")!!)), parse("cfgProject" to "  demo "))
        assertEquals(emptyList<DebugAction>(), parse("cfgProject" to "a/b"))
        assertEquals(emptyList<DebugAction>(), parse("cfgProject" to ""))
    }

    @Test fun dumpKeyOnlyWhenTrue() {
        assertEquals(listOf(DebugAction.DumpKey), parse("dumpKey" to "true"))
        assertEquals(emptyList<DebugAction>(), parse("dumpKey" to "false"))
    }

    @Test fun modeOnOffAndUnknown() {
        assertEquals(listOf(DebugAction.Mode(true)), parse("mode" to "on"))
        assertEquals(listOf(DebugAction.Mode(false)), parse("mode" to "off"))
        assertEquals(emptyList<DebugAction>(), parse("mode" to "maybe"))
    }

    @Test fun syncWhenTrue() {
        assertEquals(listOf(DebugAction.Sync), parse("sync" to "true"))
    }

    @Test fun everyBlockedReasonMaps() {
        BlockedReason.entries.forEach {
            assertEquals(listOf(DebugAction.Block(it)), parse("reason" to it.name))
        }
    }

    @Test fun unknownReasonIgnored() {
        assertEquals(emptyList<DebugAction>(), parse("reason" to "BOGUS"))
    }

    @Test fun failGiveUpDumpStatusWhenTrue() {
        assertEquals(listOf(DebugAction.FailNewest), parse("failNewest" to "true"))
        assertEquals(listOf(DebugAction.ForceGiveUp), parse("forceGiveUp" to "true"))
        assertEquals(listOf(DebugAction.DumpStatus), parse("dumpStatus" to "true"))
    }

    @Test fun allExtrasYieldFixedOrderRegardlessOfInsertion() {
        val pairs = listOf(
            "cfgUser" to "u", "cfgPort" to "2", "cfgFolder" to "f",
            "cfgAddrLabel" to "a", "cfgAddrHost" to "h", "cfgProject" to "p",
            "dumpKey" to "true", "mode" to "on", "sync" to "true", "reason" to "NO_ROUTE",
            "failNewest" to "true", "forceGiveUp" to "true", "dumpStatus" to "true",
        )
        val map = LinkedHashMap<String, String>().also { m -> pairs.reversed().forEach { m[it.first] = it.second } }
        assertEquals(
            listOf(
                DebugAction.SetUser("u"), DebugAction.SetPort(2), DebugAction.SetFolder("f"),
                DebugAction.SetAddresses(listOf(Address("a", "h"))),
                DebugAction.SetProject(ProjectName.parse("p")!!),
                DebugAction.DumpKey, DebugAction.Mode(true), DebugAction.Sync,
                DebugAction.Block(BlockedReason.NO_ROUTE), DebugAction.FailNewest,
                DebugAction.ForceGiveUp, DebugAction.DumpStatus,
            ),
            DebugConfig.parse(map),
        )
    }

    @Test fun pinWidgetTrueMapsToPin() {
        assertEquals(listOf(DebugAction.PinWidget), parse("pinWidget" to "true"))
        assertEquals(listOf(DebugAction.PinWidget), parse("pinWidget" to " TRUE "))
    }

    @Test fun pinWidgetOtherValuesIgnored() {
        assertEquals(emptyList<DebugAction>(), parse("pinWidget" to "false"))
        assertEquals(emptyList<DebugAction>(), parse("pinWidget" to "yes"))
        assertEquals(emptyList<DebugAction>(), parse("pinWidget" to ""))
    }

    @Test fun pinWidgetComesLast() {
        assertEquals(
            listOf(DebugAction.Block(BlockedReason.PAUSED_MOBILE_DATA), DebugAction.PinWidget),
            parse("pinWidget" to "true", "reason" to "PAUSED_MOBILE_DATA"),
        )
    }
}
