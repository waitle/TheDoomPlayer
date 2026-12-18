package com.magicconch.survival.mesh

import kotlin.math.roundToInt

/** One authenticated room packet. Keep the same route thinning and coordinate precision as ordinary routes. */
internal data class FamilyPoint(val name: String, val lat: Double, val lon: Double)

internal data class FamilyAssignment(val person: String, val duty: String, val supply: String)

internal data class FamilyBundle(
    val near: FamilyPoint,
    val alternate: FamilyPoint,
    val notes: String,
    val assignments: List<FamilyAssignment>,
    val route: List<Pair<Double, Double>>,
) {
    val label: String get() = "${near.name} → ${alternate.name}"

    fun encode(): ByteArray {
        val writer = ByteWriter().u8(1)
        for (place in listOf(near, alternate)) {
            writer.lp16(place.name.toByteArray()).u32((place.lat * 1e6).roundToInt()).u32((place.lon * 1e6).roundToInt())
        }
        writer.lp16(notes.toByteArray()).u8(assignments.size)
        for (entry in assignments) {
            writer.lp8(entry.person.toByteArray()).lp8(entry.duty.toByteArray()).lp8(entry.supply.toByteArray())
        }
        if (route.isNotEmpty()) writer.bytes(requireNotNull(MeshEngine.encodeRouteBody("plan", route)))
        return writer.toByteArray()
    }

    companion object {
        const val MAX_ASSIGNMENTS = 6
        const val FIELD_CHARS = 16
        const val NOTE_CHARS = 100
        const val PLACE_CHARS = 64

        fun decode(bytes: ByteArray): FamilyBundle? = runCatching {
            require(bytes.size <= 3800)
            val reader = ByteReader(bytes)
            require(reader.u8() == 1)
            fun string(data: ByteArray, limit: Int) = data.decodeToString(throwOnInvalidSequence = true)
                .also { require(it.length <= limit) }
            fun point(): FamilyPoint {
                val name = string(reader.lp16(), PLACE_CHARS)
                val lat = reader.u32() / 1e6
                val lon = reader.u32() / 1e6
                require(name.isNotBlank() && lat in -90.0..90.0 && lon in -180.0..180.0)
                return FamilyPoint(name, lat, lon)
            }
            val near = point()
            val alternate = point()
            require(near.lat != alternate.lat || near.lon != alternate.lon)
            val notes = string(reader.lp16(), NOTE_CHARS)
            val assignments = List(reader.u8().also { require(it <= MAX_ASSIGNMENTS) }) {
                FamilyAssignment(string(reader.lp8(), FIELD_CHARS), string(reader.lp8(), FIELD_CHARS),
                    string(reader.lp8(), FIELD_CHARS)).also {
                    require(it.person.isNotBlank() && (it.duty.isNotBlank() || it.supply.isNotBlank()))
                }
            }
            val points = if (reader.remaining == 0) emptyList() else requireNotNull(MeshEngine.decodeRouteBody(reader.rest())).second
            FamilyBundle(near, alternate, notes, assignments, points)
        }.getOrNull()
    }
}
