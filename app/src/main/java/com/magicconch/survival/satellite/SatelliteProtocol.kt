package com.magicconch.survival.satellite

import com.magicconch.survival.mesh.ByteReader
import com.magicconch.survival.mesh.ByteWriter
import com.magicconch.survival.mesh.WireException

/**
 * 주인 ↔ 위성 메시지([com.magicconch.survival.mesh.MessageKind.SATELLITE] 본문).
 *
 * 1:1 방 키로 암호화되고 보낸 사람 서명이 붙어 오므로, 받는 쪽은 "이 방 상대가 내 주인(위성)인가"만 확인하면 된다.
 * 첫 바이트가 종류, 나머지가 내용이다. 모르는 종류는 무시해 다음 버전과 섞여도 깨지지 않는다.
 */
sealed class SatMsg {
    /** 주인 → 위성: 켤 역할 전체. */
    data class Config(val roles: Int) : SatMsg()

    /** 주인 → 위성: 대신 광고할 비콘 바이트. 비어 있으면 멈춘다. */
    data class BeaconMirror(val payload: ByteArray, val sos: Boolean) : SatMsg() {
        override fun equals(other: Any?) = other is BeaconMirror && other.sos == sos && other.payload.contentEquals(payload)
        override fun hashCode() = payload.contentHashCode() * 31 + sos.hashCode()
    }

    /** 주인 → 위성: 한 번 하는 일. */
    data class Command(val cmd: Int, val arg: Int = 0) : SatMsg()

    /** 주인 → 위성: 위성이 놓인 자리(GPS 가 없을 때 주인이 정해 준다). 위치 추정의 기준점이 된다. */
    data class Anchor(val lat: Double, val lon: Double) : SatMsg()

    /** 위성 → 주인: 상태. */
    data class Status(
        val battery: Int,
        val charging: Boolean,
        val roles: Int,
        val active: Int,
        val links: Int,
        val relayed: Int,
        val edgeDecoded: Int,
        val lat: Double?,
        val lon: Double?,
        val aiReady: Boolean,
        val backupBytes: Int,
        val backupAt: Long,
    ) : SatMsg()

    /** 위성 → 주인: 알릴 일. */
    data class Event(val type: Int, val value: Int, val text: String) : SatMsg()

    /** 위성 → 주인: 위성이 들은 비콘 세기. 주인이 여러 기준점으로 위치를 추정한다. */
    data class Obs(val lat: Double, val lon: Double, val sightings: List<ObsItem>) : SatMsg()
    data class ObsItem(val beaconId: Int, val rssi: Int, val ageSec: Int)

    /** 주인 → 위성: AI 질문. */
    data class Query(val id: Int, val text: String) : SatMsg()

    /** 위성 → 주인: AI 답의 한 토막. [last] 면 끝. */
    data class Answer(val id: Int, val index: Int, val last: Boolean, val text: String) : SatMsg()

    /** 백업 조각. 주인 → 위성(보관), 위성 → 주인(돌려주기) 모두 같은 꼴. 위성은 내용을 읽지 못한다. */
    data class BackupPart(val id: Int, val index: Int, val total: Int, val at: Long, val data: ByteArray) : SatMsg() {
        override fun equals(other: Any?) = other is BackupPart && other.id == id && other.index == index &&
            other.total == total && other.at == at && other.data.contentEquals(data)
        override fun hashCode() = (id * 31 + index) * 31 + data.contentHashCode()
    }

    /** 주인 → 위성: 보관한 백업을 돌려 달라. */
    data object BackupRequest : SatMsg()

    /** 위성 → 주인: 이 위성이 됐다고 알린다(위성 쪽에서 주인을 정했을 때). */
    data class Hello(val version: Int) : SatMsg()

    /**
     * 주인 → 보조: 실시간 보기를 연다. [key] 는 이번 한 번만 쓰는 영상 암호 키다.
     * 이 메시지는 메시의 1:1 암호로 오가므로, 영상 채널에서 이 키를 아는 쪽만 주인으로 받는다.
     */
    class LiveStart(val key: ByteArray) : SatMsg()

    /** 보조 → 주인: 영상 채널(L2CAP)을 열었다. 주인이 [psm] 으로 붙는다. */
    data class LiveReady(val psm: Int) : SatMsg()

    /** 보조 → 주인: 실시간 보기를 열 수 없다. [reason] 은 [LiveFail] 상수. */
    data class LiveFail(val reason: Int) : SatMsg()

    /** 어느 쪽이든: 실시간 보기를 끝낸다. */
    data object LiveStop : SatMsg()
}

object SatRole {
    const val RELAY = 1 shl 0
    const val BEACON_PROXY = 1 shl 1
    const val BEACON_WATCH = 1 shl 2
    const val EDGE = 1 shl 3
    const val VIBRATION = 1 shl 4
    const val SOUND = 1 shl 5
    const val CAMERA = 1 shl 6
    const val STORM = 1 shl 7
    const val MORSE_WATCH = 1 shl 8
    const val AI_HOST = 1 shl 9
    const val BACKUP_HOST = 1 shl 10
    const val ANCHOR = 1 shl 11

    val ALL = listOf(RELAY, BEACON_PROXY, BEACON_WATCH, EDGE, ANCHOR, VIBRATION, SOUND, CAMERA, STORM, MORSE_WATCH, AI_HOST, BACKUP_HOST)
    const val DEFAULT = RELAY or BEACON_PROXY or BEACON_WATCH or EDGE or ANCHOR or STORM or BACKUP_HOST

    /** 배터리로만 돌 때도 켜 두는 역할. 나머지는 충전 중에만 돈다. */
    const val ON_BATTERY = RELAY or BEACON_PROXY or BEACON_WATCH or ANCHOR or BACKUP_HOST

    /** 화면을 켜 둬야 돌아가는 역할(카메라·마이크는 배경에서 막힌다). */
    const val NEEDS_SCREEN = CAMERA or SOUND or MORSE_WATCH

    /** 지금 실제로 돌릴 역할. */
    fun effective(roles: Int, charging: Boolean, battery: Int, screenOn: Boolean): Int {
        var r = roles
        if (!charging) r = r and ON_BATTERY
        if (!charging && battery in 0..15) r = r and (BEACON_PROXY or BACKUP_HOST)
        if (!screenOn) r = r and NEEDS_SCREEN.inv()
        return r
    }
}

/** 실시간 보기를 열 수 없는 까닭. */
object LiveFail {
    /** 보조 디바이스 화면이 열려 있지 않다(안드로이드는 뒤에서 카메라를 쓰지 못하게 한다). */
    const val SCREEN = 1
    /** 모스 감시 등이 카메라를 쓰고 있거나 카메라를 열 수 없다. */
    const val CAMERA = 2
    /** 블루투스 영상 채널을 열 수 없다. */
    const val BLUETOOTH = 3
    /** 이미 다른 실시간 보기가 돌고 있다. */
    const val BUSY = 4
}

object SatCmd {
    const val PING = 1
    const val SNAPSHOT = 2
    const val TORCH_SOS = 3
    const val SCREEN_SOS = 4
    const val STOP_SIGNAL = 5
    const val RING = 6
}

object SatEvent {
    const val VIBRATION = 1
    const val SOUND = 2
    const val CAMERA_MOTION = 3
    const val STORM = 4
    const val MORSE_TEXT = 5
    const val BEACON_SOS = 6
    const val BEACON_NEW = 7
    const val LOW_BATTERY = 8
    const val BACKUP_STORED = 9
    const val INFO = 10
}

object SatelliteProtocol {
    const val VERSION = 1
    private const val CONFIG = 1
    private const val BEACON = 2
    private const val COMMAND = 3
    private const val ANCHOR = 4
    private const val STATUS = 5
    private const val EVENT = 6
    private const val OBS = 7
    private const val QUERY = 8
    private const val ANSWER = 9
    private const val BACKUP_PART = 10
    private const val BACKUP_REQ = 11
    private const val HELLO = 12
    private const val LIVE_START = 13
    private const val LIVE_READY = 14
    private const val LIVE_FAIL = 15
    private const val LIVE_STOP = 16

    const val MAX_TEXT = 900
    const val MAX_OBS = 24
    const val BACKUP_CHUNK = 3000

    fun encode(m: SatMsg): ByteArray {
        val w = ByteWriter()
        when (m) {
            is SatMsg.Config -> w.u8(CONFIG).u32(m.roles)
            is SatMsg.BeaconMirror -> w.u8(BEACON).u8(if (m.sos) 1 else 0).lp8(m.payload)
            is SatMsg.Command -> w.u8(COMMAND).u8(m.cmd).u32(m.arg)
            is SatMsg.Anchor -> w.u8(ANCHOR).u32(e7(m.lat)).u32(e7(m.lon))
            is SatMsg.Status -> {
                w.u8(STATUS).u8(m.battery.coerceIn(-1, 100) and 0xFF).u8(if (m.charging) 1 else 0)
                    .u32(m.roles).u32(m.active).u8(m.links.coerceIn(0, 255)).u32(m.relayed).u32(m.edgeDecoded)
                    .u32(m.lat?.let(::e7) ?: Int.MIN_VALUE).u32(m.lon?.let(::e7) ?: Int.MIN_VALUE)
                    .u8(if (m.aiReady) 1 else 0).u32(m.backupBytes).u64(m.backupAt)
            }
            is SatMsg.Event -> w.u8(EVENT).u8(m.type).u32(m.value).lp16(text(m.text))
            is SatMsg.Obs -> {
                w.u8(OBS).u32(e7(m.lat)).u32(e7(m.lon))
                val items = m.sightings.take(MAX_OBS)
                w.u8(items.size)
                items.forEach { w.u32(it.beaconId).u8(it.rssi and 0xFF).u16(it.ageSec.coerceIn(0, 0xFFFF)) }
            }
            is SatMsg.Query -> w.u8(QUERY).u32(m.id).lp16(text(m.text))
            is SatMsg.Answer -> w.u8(ANSWER).u32(m.id).u16(m.index).u8(if (m.last) 1 else 0).lp16(text(m.text))
            is SatMsg.BackupPart -> w.u8(BACKUP_PART).u32(m.id).u16(m.index).u16(m.total).u64(m.at).lp16(m.data)
            SatMsg.BackupRequest -> w.u8(BACKUP_REQ)
            is SatMsg.Hello -> w.u8(HELLO).u8(m.version)
            is SatMsg.LiveStart -> w.u8(LIVE_START).lp8(m.key)
            is SatMsg.LiveReady -> w.u8(LIVE_READY).u16(m.psm)
            is SatMsg.LiveFail -> w.u8(LIVE_FAIL).u8(m.reason)
            SatMsg.LiveStop -> w.u8(LIVE_STOP)
        }
        return w.toByteArray()
    }

    fun decode(data: ByteArray): SatMsg? = try {
        val r = ByteReader(data)
        when (r.u8()) {
            CONFIG -> SatMsg.Config(r.u32())
            BEACON -> {
                val sos = r.u8() == 1
                SatMsg.BeaconMirror(r.lp8(), sos)
            }
            COMMAND -> SatMsg.Command(r.u8(), r.u32())
            ANCHOR -> SatMsg.Anchor(de7(r.u32())!!, de7(r.u32())!!)
            STATUS -> {
                val battery = r.u8().let { if (it == 0xFF) -1 else it }
                SatMsg.Status(
                    battery = battery, charging = r.u8() == 1, roles = r.u32(), active = r.u32(), links = r.u8(),
                    relayed = r.u32(), edgeDecoded = r.u32(), lat = de7(r.u32()), lon = de7(r.u32()),
                    aiReady = r.u8() == 1, backupBytes = r.u32(), backupAt = r.u64(),
                )
            }
            EVENT -> SatMsg.Event(r.u8(), r.u32(), r.lp16().toString(Charsets.UTF_8))
            OBS -> {
                val lat = de7(r.u32())!!
                val lon = de7(r.u32())!!
                val n = r.u8()
                if (n > MAX_OBS) null
                else SatMsg.Obs(lat, lon, List(n) { SatMsg.ObsItem(r.u32(), r.u8().toByte().toInt(), r.u16()) })
            }
            QUERY -> SatMsg.Query(r.u32(), r.lp16().toString(Charsets.UTF_8))
            ANSWER -> SatMsg.Answer(r.u32(), r.u16(), r.u8() == 1, r.lp16().toString(Charsets.UTF_8))
            BACKUP_PART -> {
                val id = r.u32()
                val index = r.u16()
                val total = r.u16()
                val at = r.u64()
                val chunk = r.lp16()
                if (total == 0 || index >= total || chunk.size > BACKUP_CHUNK) null else SatMsg.BackupPart(id, index, total, at, chunk)
            }
            BACKUP_REQ -> SatMsg.BackupRequest
            HELLO -> SatMsg.Hello(r.u8())
            LIVE_START -> r.lp8().takeIf { it.size == LiveWire.KEY_BYTES }?.let { SatMsg.LiveStart(it) }
            LIVE_READY -> SatMsg.LiveReady(r.u16())
            LIVE_FAIL -> SatMsg.LiveFail(r.u8())
            LIVE_STOP -> SatMsg.LiveStop
            else -> null
        }
    } catch (_: WireException) {
        null
    } catch (_: NullPointerException) {
        null
    }

    /** 긴 글을 UTF-8 기준 [max] 바이트 이하 토막으로 자른다. 글자 중간에서 자르지 않는다. */
    fun splitText(text: String, max: Int = MAX_TEXT): List<String> {
        if (text.isEmpty()) return listOf("")
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        var bytes = 0
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val s = String(Character.toChars(cp))
            val n = s.toByteArray(Charsets.UTF_8).size
            if (bytes + n > max && sb.isNotEmpty()) {
                out += sb.toString(); sb.clear(); bytes = 0
            }
            sb.append(s); bytes += n
            i += Character.charCount(cp)
        }
        if (sb.isNotEmpty()) out += sb.toString()
        return out
    }

    private fun text(s: String): ByteArray {
        val b = s.toByteArray(Charsets.UTF_8)
        if (b.size <= MAX_TEXT) return b
        return splitText(s, MAX_TEXT).first().toByteArray(Charsets.UTF_8)
    }

    private fun e7(v: Double): Int = Math.round(v * 1e7).toInt()
    private fun de7(v: Int): Double? = if (v == Int.MIN_VALUE) null else v / 1e7
}
