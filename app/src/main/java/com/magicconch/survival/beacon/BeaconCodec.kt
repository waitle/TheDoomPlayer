package com.magicconch.survival.beacon

import androidx.annotation.StringRes
import com.magicconch.survival.R

enum class BeaconType(val code: Int, @StringRes val labelRes: Int, val emoji: String) {
    SAFE(1, R.string.wk_beacon_type_safe, "✅"),
    SOS(2, R.string.wk_beacon_type_sos, "🆘"),

    /** 상태 없이 위치만 알린다. 이 값을 모르는 이전 버전은 광고를 무시한다. */
    LOCATION(3, R.string.wk_beacon_type_location, "📡");

    companion object {
        fun of(code: Int): BeaconType? = entries.firstOrNull { it.code == code }
    }
}

/** 광고 한 번에 실리는 내용. 위치는 없을 수 있다. */
data class BeaconPayload(
    val type: BeaconType,
    val id: Int,
    val lat: Double?,
    val lon: Double?,
    val batteryPercent: Int?,
    /** 배터리가 앞으로 버틸 시간(분). 15분 단위로 전달된다. */
    val batteryMinutes: Int?,
    /** 위치를 잡은 지 몇 분 지났는지. */
    val fixAgeMin: Int?,
    val accuracyM: Int?,
    val seq: Int,
    val uwb: BeaconUwb? = null,
    /**
     * 본인이 아니라 그 사람의 위성(남는 휴대폰)이 대신 광고한 것. 좌표·배터리는 본인 것이지만 신호 세기는 위성 쪽을 가리키므로,
     * 찾는 쪽은 세기·UWB로 다가가지 말고 좌표를 따라가야 한다. 이 값을 모르는 이전 버전은 앞 20바이트만 읽어 보통 비콘으로 본다.
     */
    val relayed: Boolean = false,
)

/**
 * SOS 기기의 UWB 응답. 지원 여부만 알리다가, 찾는 사람의 요청을 받으면 단축 주소와 그 세션의 표식을 함께 싣는다.
 * [addr]가 null이면 아직 응답한 세션이 없다.
 */
data class BeaconUwb(val addr: Int? = null, val sessionTag: Int = 0)

/**
 * 비콘 광고 데이터(제조사 데이터 20바이트). 연결 없이 광고만으로 전달되어 앱이 없는 기기는 무시하고,
 * 이 앱끼리는 스캔만으로 읽는다. 광고는 31바이트 제한이라 좌표는 1e-7도 정수로 줄여 싣는다.
 */
object BeaconCodec {
    /** Bluetooth SIG가 시험용으로 비워 둔 회사 ID. */
    const val COMPANY_ID = 0xFFFF
    const val MAGIC = 0xC5
    const val VERSION = 1
    const val SIZE = 20

    /** UWB 응답을 덧붙인 크기. 광고 31바이트(플래그 3, 제조사 머리 4) 안에 들어간다. 이전 버전은 앞 20바이트만 읽는다. */
    const val SIZE_WITH_UWB = 24

    /** 위성이 대신 보낸 비콘. UWB 칸은 싣지 않는다(본인의 UWB 칩이 아니므로). */
    const val SIZE_RELAYED = 21
    private const val RELAY_MARK = 0xA5
    private const val UWB_HAS_ADDR = 1

    private const val NONE = 255
    private const val BATTERY_STEP_MIN = 15

    fun encode(p: BeaconPayload): ByteArray {
        val b = ByteArray(if (p.relayed) SIZE_RELAYED else if (p.uwb != null) SIZE_WITH_UWB else SIZE)
        b[0] = MAGIC.toByte()
        b[1] = ((VERSION shl 4) or p.type.code).toByte()
        putInt(b, 2, p.id)
        val hasPos = p.lat != null && p.lon != null
        putInt(b, 6, if (hasPos) Math.round(p.lat * 1e7).toInt() else Int.MIN_VALUE)
        putInt(b, 10, if (hasPos) Math.round(p.lon * 1e7).toInt() else Int.MIN_VALUE)
        b[14] = (p.batteryPercent?.coerceIn(0, 100) ?: NONE).toByte()
        b[15] = (p.batteryMinutes?.let { (it / BATTERY_STEP_MIN).coerceIn(0, 254) } ?: NONE).toByte()
        b[16] = (p.fixAgeMin?.coerceIn(0, 254) ?: NONE).toByte()
        b[17] = (p.accuracyM?.coerceIn(0, 254) ?: NONE).toByte()
        b[18] = (p.seq shr 8).toByte()
        b[19] = p.seq.toByte()
        if (p.relayed) {
            b[20] = RELAY_MARK.toByte()
            return b
        }
        p.uwb?.let { u ->
            b[20] = (if (u.addr != null) UWB_HAS_ADDR else 0).toByte()
            b[21] = ((u.addr ?: 0) shr 8).toByte()
            b[22] = (u.addr ?: 0).toByte()
            b[23] = u.sessionTag.toByte()
        }
        return b
    }

    fun decode(data: ByteArray?): BeaconPayload? {
        if (data == null || data.size < SIZE) return null
        if ((data[0].toInt() and 0xFF) != MAGIC) return null
        val head = data[1].toInt() and 0xFF
        if ((head shr 4) != VERSION) return null
        val type = BeaconType.of(head and 0x0F) ?: return null
        val latRaw = getInt(data, 6)
        val lonRaw = getInt(data, 10)
        val hasPos = latRaw != Int.MIN_VALUE && lonRaw != Int.MIN_VALUE
        val lat = latRaw / 1e7
        val lon = lonRaw / 1e7
        if (hasPos && (lat !in -90.0..90.0 || lon !in -180.0..180.0)) return null
        fun u(i: Int) = data[i].toInt() and 0xFF
        fun opt(i: Int) = u(i).takeIf { it != NONE }
        return BeaconPayload(
            type = type,
            id = getInt(data, 2),
            lat = if (hasPos) lat else null,
            lon = if (hasPos) lon else null,
            batteryPercent = opt(14)?.takeIf { it <= 100 },
            batteryMinutes = opt(15)?.let { it * BATTERY_STEP_MIN },
            fixAgeMin = opt(16),
            accuracyM = opt(17),
            seq = (u(18) shl 8) or u(19),
            uwb = if (data.size < SIZE_WITH_UWB) null else BeaconUwb(
                addr = if (u(20) and UWB_HAS_ADDR != 0) (u(21) shl 8) or u(22) else null,
                sessionTag = u(23),
            ),
            relayed = data.size in SIZE_RELAYED until SIZE_WITH_UWB && u(20) == RELAY_MARK,
        )
    }

    /** 위성이 대신 내보낼 바이트. 본인 비콘을 표시만 바꿔 다시 싣는다. 읽지 못하면 null. */
    fun asRelayed(data: ByteArray): ByteArray? = decode(data)?.let { encode(it.copy(uwb = null, relayed = true)) }

    fun idHex(id: Int): String = "%08X".format(id)

    /** 사람이 알아볼 짧은 번호. 앞뒤 번호가 겹쳐도 구분되도록 뒤 4자리를 쓴다. 화면에서 "기기 번호" 문장에 끼워 쓴다. */
    fun shortId(id: Int): String = idHex(id).takeLast(4)

    private fun putInt(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 24).toByte(); b[at + 1] = (v ushr 16).toByte(); b[at + 2] = (v ushr 8).toByte(); b[at + 3] = v.toByte()
    }

    private fun getInt(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)
}
