package com.magicconch.survival.satellite

import org.junit.Assert.assertEquals
import org.junit.Test

class DeviceRolesTest {
    @Test fun failoverRespectsEligibilityAndPreservesBackupUntilTakeover() {
        val roles = SatRole.RELAY or SatRole.BEACON_WATCH or SatRole.AI_HOST or SatRole.BACKUP_HOST
        val main = device("main", 90, true, true, roles = roles)
        val second = device("second", 65, true, true, roles = roles)
        val first = DeviceRoles.assignments(listOf(main, second), now)
        assertEquals(roles and SatRole.RELAY.inv(), first["main"])
        assertEquals(SatRole.RELAY or SatRole.BACKUP_HOST, first["second"])
        val standby = second.copy(assigned = first.getValue("second"),
            status = second.status!!.copy(roles = first.getValue("second"), active = first.getValue("second")))
        val failover = DeviceRoles.assignments(listOf(main.copy(statusAt = now - 400_000), standby), now)
        assertEquals(roles, failover["second"])
        val noConsent = device("third", 99, true, true, roles = SatRole.BACKUP_HOST)
        assertEquals(SatRole.BACKUP_HOST, DeviceRoles.assignments(listOf(noConsent), now)["third"])
        val inactive = standby.copy(status = standby.status!!.copy(charging = false))
        assertEquals(0, DeviceRoles.assignments(listOf(inactive), now).getValue("second") and SatRole.AI_HOST)
    }

    private val now = 1_000_000L

    @Test fun assignsAcrossPairedDevicesUsingConfirmedCapabilities() {
        val devices = listOf(
            device("relay", 99, charging = true),
            device("tablet", 85, charging = true, ai = true),
            device("spare", 50),
            device("old", 100, age = 500_000, ai = true, charging = true),
            device("low", 10),
        )
        assertEquals(mapOf(
            "relay" to (SatRole.RELAY or SatRole.BEACON_WATCH),
            "tablet" to SatRole.AI_HOST,
            "spare" to SatRole.BACKUP_HOST,
        ), DeviceRoles.suggest(devices, now))
    }

    @Test fun keepsAssignedRolesAndUsesOneDeviceWhenNeeded() {
        val assigned = SatRole.RELAY or SatRole.BACKUP_HOST or SatRole.CAMERA
        val spare = device("only", 70, roles = assigned, charging = true, ai = true)
        assertEquals(mapOf("only" to (SatRole.BEACON_WATCH or SatRole.AI_HOST)), DeviceRoles.suggest(listOf(spare), now))
        assertEquals(emptyMap<String, Int>(), DeviceRoles.suggest(listOf(spare.copy(status = null)), now))
    }

    private fun device(id: String, battery: Int, charging: Boolean = false, ai: Boolean = false, age: Long = 0, roles: Int = 0) =
        SatelliteInfo(id, id, id, roles,
            SatMsg.Status(battery, charging, roles, roles, 0, 0, 0, null, null, ai, 0, 0),
            now - age,
        )
}
