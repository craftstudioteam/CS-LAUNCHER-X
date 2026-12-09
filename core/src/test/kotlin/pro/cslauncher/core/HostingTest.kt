package pro.cslauncher.core

import kotlin.test.*
import pro.cslauncher.core.friends.HostSettings
import pro.cslauncher.core.friends.CsRelayAddress
import pro.cslauncher.core.friends.RelaySubdomain
import pro.cslauncher.core.friends.ManualHosting

class HostingTest {
    @Test fun lanAloneNeverAuthorizesHosting() {
        assertFalse(ManualHosting.canConfirm(40000, false, "player"))
        assertFalse(ManualHosting.canConfirm(0, true, "player"))
        assertFalse(ManualHosting.canConfirm(65536, true, "player"))
        assertFalse(ManualHosting.canConfirm(40000, true, "bad.name"))
        assertTrue(ManualHosting.canConfirm(40000, true, "my-world"))
    }
    @Test fun customRelayNamesAreValidDnsLabels() {
        for (s in listOf("alex", "a", "my-world2", "a".repeat(24))) assertTrue(RelaySubdomain.valid(s), s)
        for (s in listOf("", "admin", "relay", "-bad", "bad-", "x.y", "UPPER", "a".repeat(25), "ü")) assertFalse(RelaySubdomain.valid(s), s)
        assertEquals("rohit-45", RelaySubdomain.fromUsername("Rohit_45"))
        assertEquals("player", RelaySubdomain.fromUsername("ADMIN"))
        assertEquals("player", RelaySubdomain.fromUsername(null))
    }
    @Test fun relayJoinAddressIncludesNonDefaultPortWithoutDuplicatingExistingPort() {
        assertEquals("alex.cscloud.cyou:19100", CsRelayAddress.withPort("alex.cscloud.cyou", 19100))
        assertEquals("alex.cscloud.cyou:20000", CsRelayAddress.withPort("alex.cscloud.cyou:20000", 19100))
        assertEquals("alex.cscloud.cyou", CsRelayAddress.withPort("alex.cscloud.cyou", 25565))
    }
    @Test fun csRelayIsTheDefaultPrimaryRelay() {
        val hs = HostSettings()
        assertEquals(HostSettings.PRIORITY_CS_RELAY, hs.relayPriority)
        assertEquals("relay.cscloud.cyou:19100", hs.effectiveRelay())
        assertEquals("CS Relay", HostSettings.relayPriorityLabel(hs.relayPriority))
    }

    @Test fun e4mcIsTheFallbackAndUsesItsOwnRelay() {
        val hs = HostSettings(relayPriority = HostSettings.PRIORITY_E4MC, relay = "relay.example.com:9999")
        assertEquals("relay.example.com:9999", hs.effectiveRelay())
        assertEquals("e4mc", HostSettings.relayPriorityLabel(hs.relayPriority))
        // Empty relay = e4mc's automatic broker relay.
        assertNull(HostSettings(relayPriority = HostSettings.PRIORITY_E4MC).effectiveRelay())
    }

    @Test fun priorityIsClampedBySanitized() {
        assertEquals(HostSettings.PRIORITY_CS_RELAY, HostSettings().copy(relayPriority = 9).sanitized().relayPriority)
        assertEquals(HostSettings.PRIORITY_E4MC, HostSettings().copy(relayPriority = 1).sanitized().relayPriority)
    }

    @Test fun playerLimitStepsCoverCustomValues() {
        for (v in listOf(2, 3, 4, 5, 6, 8, 10, 12, 16, 20, 24, 32, 40, 48, 64, 80, 100, 128, 160, 192, 200)) {
            assertTrue(v in HostSettings.STEPS, "$v missing from STEPS")
        }
        assertTrue(HostSettings.STEPS.contains(HostSettings.NO_LIMIT))
    }

    @Test fun xHostingLimitIncludesHostAndDoesNotEraseLegacyPreferences() {
        for (stored in listOf(0, 12, 16, 200, 512)) {
            val settings = HostSettings(maxPlayers = stored, motd = "keep me", icon = HostSettings.ICON_CUSTOM)
            assertEquals(12, settings.xMaxPlayers); assertEquals(11, settings.xGuestLimit)
            assertEquals(12, settings.xStepMaxPlayers(1)); assertEquals(10, settings.xStepMaxPlayers(-1))
            assertEquals("keep me", settings.sanitized().motd)
            assertEquals(HostSettings.ICON_CUSTOM, settings.sanitized().icon)
        }
        assertEquals(2, HostSettings(maxPlayers = 2).xStepMaxPlayers(-1))
        assertEquals(10, HostSettings(maxPlayers = 8).xStepMaxPlayers(1))
    }

    @Test fun guestLimitIsHostExcluded() {
        assertEquals(7, HostSettings(maxPlayers = 8).guestLimit)
        assertEquals(0, HostSettings(maxPlayers = HostSettings.NO_LIMIT).guestLimit)
    }
}
