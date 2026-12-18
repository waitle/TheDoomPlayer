package com.magicconch.survival.journey

import com.magicconch.survival.map.LatLong
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Only journey inputs, computed paths and stops are serialized. No app preferences, keys or supply records. */
internal object JourneyStore {
    const val EXT = "mcjourney"
    private const val MAGIC = 0x4D434A01 // MCJ, format 1
    private const val MAX_DISTANCE = 40_000_000
    private const val MAX_POINTS = 250_000
    private const val MAX_STOPS = 25_000
    private const val MAX_DAYS = 730

    /** A corridor may cross unrelated private pins. Saved water pins are classified as unverified. */
    fun forSharing(plans: List<Journey>, personal: Set<LatLong>): List<Journey> = plans.map { plan ->
        plan.copy(stops = plan.stops.filterNot {
            it.kind == StopKind.SAVED || it.kind == StopKind.UNVERIFIED_WATER && it.at in personal
        })
    }

    private fun DataOutputStream.point(value: LatLong) {
        require(value.latitude in -90.0..90.0 && value.longitude in -180.0..180.0)
        writeDouble(value.latitude)
        writeDouble(value.longitude)
    }

    private fun DataInputStream.point() = LatLong(number(-90.0, 90.0), number(-180.0, 180.0))
    private fun DataInputStream.number(min: Double = 0.0, max: Double = 1e9) =
        readDouble().also { require(it in min..max) }
    private fun DataInputStream.count(max: Int, min: Int = 0) = readInt().also { require(it in min..max) }
    private fun DataInputStream.title() = readUTF().also { require(it.length <= 512 && it.none(Char::isISOControl)) }
    private fun DataInputStream.instant() = readLong().also { require(it in 0..253402300799999L) }
    private fun DataOutputStream.optional(value: Double?) {
        writeBoolean(value != null)
        if (value != null) writeDouble(value)
    }

    private fun DataOutputStream.inputs(input: JourneyInput) = with(input) {
        writeLong(startMillis)
        writeDouble(dailyKm)
        writeDouble(speedKmh)
        writeDouble(maxHours)
        writeInt(restMinPerHour)
        writeInt(sunsetBufferMin)
        writeDouble(packKg)
        writeInt(people)
        optional(waterL)
        writeDouble(capacityL)
        writeDouble(waterLPerDay)
        optional(foodDays)
        optional(batteryHours)
        writeBoolean(tent)
        writeUTF(priority.name)
    }

    private fun DataInputStream.inputs() = JourneyInput(
        startMillis = instant(), dailyKm = number(0.01, 1_000.0), speedKmh = number(0.01, 100.0),
        maxHours = number(0.01, 24.0), restMinPerHour = count(60), sunsetBufferMin = count(1440),
        packKg = number(), people = count(4000, 1), waterL = if (readBoolean()) number() else null,
        capacityL = number(), waterLPerDay = number(), foodDays = if (readBoolean()) number() else null,
        batteryHours = if (readBoolean()) number() else null, tent = readBoolean(), priority = Priority.valueOf(title()),
    )

    private fun DataOutputStream.stop(value: Stop) = with(value) {
        writeUTF(name.take(512).filterNot(Char::isISOControl))
        writeUTF(kind.name)
        point(at)
        writeInt(meters)
        writeInt(offset)
        writeInt(detour ?: -1)
    }

    private fun DataInputStream.stop() = Stop(
        title(), StopKind.valueOf(title()), point(), count(MAX_DISTANCE), count(MAX_DISTANCE),
        count(MAX_DISTANCE, -1).takeIf { it >= 0 },
    )

    /** Refer to each candidate once, including alternatives that do not appear in the main list. */
    private fun DataOutputStream.journey(j: Journey) = with(j) {
        writeUTF(origin.take(512).filterNot(Char::isISOControl))
        writeUTF(destination.take(512).filterNot(Char::isISOControl))
        writeInt(distanceM)
        writeInt(ascentM)
        inputs(input)
        require(path.size in 2..MAX_POINTS && profile.samples.size <= MAX_POINTS)
        writeInt(path.size)
        path.forEach { point(it) }
        writeInt(profile.samples.size)
        profile.samples.forEach {
            writeInt(it.meters)
            optional(it.elevation)
        }
        val index = LinkedHashMap<Stop, Int>()
        fun add(s: Stop?) {
            if (s != null) index.getOrPut(s) { index.size }
        }
        stops.forEach(::add)
        profile.flats.forEach(::add)
        plan.days.forEach {
            add(it.camp)
            add(it.exit)
            it.alternates.forEach(::add)
            it.water.forEach(::add)
        }
        require(index.size <= MAX_STOPS && plan.days.size <= MAX_DAYS)
        writeInt(index.size)
        index.keys.forEach { stop(it) }
        fun refs(list: List<Stop>) {
            writeInt(list.size)
            list.forEach { writeInt(index.getValue(it)) }
        }
        refs(stops)
        refs(profile.flats)
        writeInt(plan.days.size)
        plan.days.forEach {
            writeInt(it.startM)
            writeInt(it.endM)
            writeLong(it.departure)
            writeLong(it.arrival)
            writeLong(it.sunset ?: -1L)
            writeInt(it.ascentM)
            writeDouble(it.waterL)
            writeInt(index[it.camp] ?: -1)
            refs(it.alternates)
            refs(it.water)
            writeInt(index[it.exit] ?: -1)
            writeBoolean(it.waterShort)
            writeBoolean(it.daylightShort)
        }
        writeInt(plan.longestGapM)
        writeInt(plan.gapStartM)
        writeDouble(plan.requiredWaterL)
        writeInt(plan.roundTripM)
        writeDouble(plan.score)
    }

    private fun DataInputStream.journey(): Journey {
        val from = title()
        val to = title()
        val distance = count(MAX_DISTANCE, 1)
        val climb = count(MAX_DISTANCE)
        val options = inputs()
        val path = List(count(MAX_POINTS, 2)) { point() }
        var previous = 0
        val samples = List(count(MAX_POINTS)) {
            previous = count(MAX_DISTANCE, previous)
            Sample(previous, if (readBoolean()) number(-12000.0, 12000.0) else null)
        }
        val dictionary = List(count(MAX_STOPS)) { stop() }
        var remaining = MAX_STOPS * 4
        fun refs(): List<Stop> {
            val size = count(minOf(MAX_STOPS, remaining))
            remaining -= size
            return List(size) { dictionary[count(dictionary.lastIndex)] }
        }
        fun ref() = count(dictionary.lastIndex, -1).takeIf { it >= 0 }?.let(dictionary::get)
        val stops = refs()
        val terrain = TerrainProfile(samples, refs())
        var lastEnd = 0
        val days = List(count(MAX_DAYS)) {
            val start = count(distance, lastEnd).also { require(it == lastEnd) }
            lastEnd = count(distance, start + 1)
            val departure = instant()
            val arrival = instant().also { require(it >= departure) }
            val sunset = readLong().also { require(it in -1L..253402300799999L) }.takeIf { it >= 0 }
            Leg(start, lastEnd, departure, arrival, sunset, count(MAX_DISTANCE), number(),
                ref(), refs(), refs(), ref(), readBoolean(), readBoolean())
        }
        val plan = Itinerary(days, count(MAX_DISTANCE), count(MAX_DISTANCE), number(), count(MAX_DISTANCE),
            readDouble().also { require(it.isFinite()) })
        require(plan.gapStartM + plan.longestGapM <= distance && plan.roundTripM <= distance)
        return Journey(from, to, options, path, terrain, stops, plan, distance, climb)
    }

    fun write(output: OutputStream, plans: List<Journey>) {
        require(plans.size in 1..3)
        DataOutputStream(BufferedOutputStream(GZIPOutputStream(output))).use { data ->
            data.writeInt(MAGIC)
            data.writeInt(plans.size)
            plans.forEach { data.journey(it) }
        }
    }

    fun read(input: InputStream): List<Journey> =
        stream(input).use { data ->
            require(data.readInt() == MAGIC)
            val plans = List(data.count(3, 1)) { data.journey() }
            require(data.read() == -1) // force CRC check
            plans
        }

    private fun stream(input: InputStream) = DataInputStream(BufferedInputStream(GZIPInputStream(input)))

    /** Read only the first route header for the library list. */
    fun label(file: File): String = file.inputStream().use { source ->
        stream(source).use { data ->
            require(data.readInt() == MAGIC)
            data.count(3, 1)
            "${data.title()} → ${data.title()}"
        }
    }

    fun save(directory: File, plans: List<Journey>): File {
        check(directory.isDirectory || directory.mkdirs())
        val staged = File.createTempFile("journey-", ".part", directory)
        try {
            write(FileOutputStream(staged), plans)
            val target = File(directory, "${staged.nameWithoutExtension}.$EXT")
            Files.move(staged.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            return target
        } finally {
            staged.delete()
        }
    }
}
