package com.magicconch.survival.satellite

internal object DeviceRoles {
    private const val STATUS_MAX_AGE = 6 * 60_000L

    fun isRecent(device: SatelliteInfo, now: Long): Boolean =
        device.status != null && now - device.statusAt in 0..STATUS_MAX_AGE

    /** Only elected roles can move. A standby keeps its backup, location and sensor settings. */
    fun assignments(devices: List<SatelliteInfo>, now: Long): Map<String, Int> {
        val result = devices.associate { it.roomId to (it.assigned and it.roles) }.toMutableMap()
        val load = mutableMapOf<String, Int>()
        for (bit in listOf(SatRole.AI_HOST, SatRole.RELAY, SatRole.BEACON_WATCH)) {
            val candidates = devices.filter { device ->
                val status = device.status ?: return@filter false
                device.roles and bit != 0 && isRecent(device, now) &&
                    (status.charging || status.battery > 15) &&
                    (bit != SatRole.AI_HOST || status.charging && status.aiReady) &&
                    (bit != SatRole.RELAY || status.charging) &&
                    (status.roles and bit == 0 || status.active and bit != 0)
            }
            val winner = candidates.minWithOrNull(
                compareBy<SatelliteInfo> { load.getOrDefault(it.roomId, 0) }
                    .thenByDescending { it.status?.charging == true }
                    .thenByDescending { it.assigned and bit != 0 }
                    .thenByDescending { it.status?.battery }
                    .thenBy { it.roomId }
            ) ?: continue
            load[winner.roomId] = load.getOrDefault(winner.roomId, 0) + 1
            result[winner.roomId] = result.getValue(winner.roomId) or bit
            // Keep the previous host running until a fresh status confirms takeover.
            if (winner.status!!.active and bit != 0) {
                for (other in devices) {
                    if (other != winner && isRecent(other, now)) {
                        result[other.roomId] = result.getValue(other.roomId) and bit.inv()
                    }
                }
            }
        }
        return result
    }

    /** Propose additional assignments. Existing permissions and stored backups stay in place. */
    fun suggest(devices: List<SatelliteInfo>, now: Long): Map<String, Int> {
        val available = devices.filter { isRecent(it, now) && it.status?.let { st -> st.charging || st.battery > 15 } == true }
        val preference = compareByDescending<SatelliteInfo> { it.status?.charging == true }
            .thenByDescending { it.status?.battery ?: -1 }
            .thenBy { it.roomId }
        val relay = available.sortedWith(preference).firstOrNull()
        val ai = available.filter { it.status?.let { s -> s.charging && s.aiReady } == true }
            .sortedWith(preference).firstOrNull { it != relay }
            ?: relay?.takeIf { it.status?.let { s -> s.charging && s.aiReady } == true }
        val backup = available.sortedWith(preference).firstOrNull { it != relay && it != ai }
            ?: available.sortedWith(preference).firstOrNull { it != relay }
            ?: relay

        val additions = mutableMapOf<String, Int>()
        fun add(bit: Int, to: SatelliteInfo?) {
            if (to == null || available.any { it.roles and bit != 0 && it.status?.active?.and(bit) == bit }) return
            if (to.roles and bit == 0) additions[to.roomId] = additions.getOrDefault(to.roomId, 0) or bit
        }
        add(SatRole.RELAY, relay)
        add(SatRole.BEACON_WATCH, relay)
        add(SatRole.AI_HOST, ai)
        add(SatRole.BACKUP_HOST, backup)
        return additions
    }
}
