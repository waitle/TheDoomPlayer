package com.magicconch.survival.walkie

import com.magicconch.survival.beacon.ScanStartLimiter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WalkiePresenceTest {
    private val t0 = 1_800_000_000_000L // 시간대 한가운데가 아니어도 되는 임의의 시각
    private val hour = PresenceCodec.SLOT_MS

    // ---------- 신호 ----------

    @Test
    fun sameChannelReadsTheNameBack() {
        val sealed = PresenceCodec.seal("Camp", WalkiePeer(0x1234ABCD, "river"), t0)
        assertEquals(WalkiePeer(0x1234ABCD, "river"), PresenceCodec.open(" camp ", sealed, t0)?.peer)
    }

    @Test
    fun alwaysFillsExactlyOneAdvertisingPacket() {
        // 광고 31바이트에서 제조사 데이터 머리 4바이트를 뺀 27바이트. 길이가 같아야 이름 길이가 새지 않는다.
        assertEquals(27, PresenceCodec.seal("1", WalkiePeer(7, "가".repeat(WalkiePeer.MAX_NICK)), t0).size)
        assertEquals(27, PresenceCodec.seal("1", WalkiePeer(7, "a"), t0).size)
        assertEquals("a", PresenceCodec.open("1", PresenceCodec.seal("1", WalkiePeer(7, "a"), t0), t0)?.peer?.nick)
    }

    @Test
    fun statusCodesSitInFixedBitsOfTheFirstByte() {
        fun first(mode: WalkieEngine.Mode, hub: Boolean) =
            PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0, PresenceStatus(mode, hub))[0].toInt() and 0xFF
        // 앞 5비트는 늘 표식(11001), 아래 3비트는 연결 방식 코드 · 자리 코드 · 예약(0).
        assertEquals(0b11001_000, first(WalkieEngine.Mode.BLE, hub = false))
        assertEquals(0b11001_010, first(WalkieEngine.Mode.BLE, hub = true))
        assertEquals(0b11001_100, first(WalkieEngine.Mode.NEARBY, hub = false))
        assertEquals(0b11001_110, first(WalkieEngine.Mode.NEARBY, hub = true))
        assertEquals(PresenceCodec.MAGIC, 0b11001_000)
    }

    @Test
    fun statusRoundTripsAndStaysOnePacket() {
        for (mode in WalkieEngine.Mode.entries) for (hub in listOf(false, true)) {
            val status = PresenceStatus(mode, hub)
            val sealed = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0, status)
            assertEquals(PresenceCodec.SIZE, sealed.size)
            assertEquals(Presence(WalkiePeer(7, "river"), status), PresenceCodec.open("camp", sealed, t0))
        }
    }

    @Test
    fun statusBitsAreAuthenticated() {
        val sealed = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0, PresenceStatus(WalkieEngine.Mode.BLE, hub = false))
        // 자리 코드를 중심으로 바꿔 쓰면 인증값이 맞지 않아 버려진다.
        assertNull(PresenceCodec.open("camp", sealed.copyOf().also { it[0] = (it[0].toInt() or 0b010).toByte() }, t0))
        // 상태가 달라도 채널 꼬리표는 같아서 스캔 필터는 둘 다 받는다.
        assertEquals(PresenceCodec.channelTag(sealed), PresenceCodec.channelTag(sealed.copyOf().also { it[0] = (it[0].toInt() or 0b110).toByte() }))
    }

    @Test
    fun magicDiffersFromOtherSignalsSharingTheCompanyId() {
        val others = listOf(
            com.magicconch.survival.beacon.BeaconCodec.MAGIC,
            com.magicconch.survival.ranging.FindInviteCodec.MAGIC,
            com.magicconch.survival.ranging.RadarPresenceCodec.MAGIC,
        )
        assertTrue(PresenceCodec.MAGIC !in others)
    }

    @Test
    fun longNameIsCutAtWholeCharacters() {
        fun roundTrip(nick: String) = PresenceCodec.open("1", PresenceCodec.seal("1", WalkiePeer(7, nick), t0), t0)?.peer?.nick
        // 한글은 글자당 3바이트라 16바이트에 5글자가 들어간다.
        assertEquals("가나다라마", roundTrip("가나다라마바사아"))
        // 4바이트 이모지가 중간에서 잘려 깨진 글자가 되지 않는다.
        assertEquals("abcdefghijklmn", roundTrip("abcdefghijklmn😀"))
        assertEquals("abcdefghijklmnop", roundTrip("abcdefghijklmnopq"))
    }

    @Test
    fun otherChannelCannotReadIt() {
        val sealed = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0)
        assertNull(PresenceCodec.open("camp2", sealed, t0))
        // 꼬리표만 같게 고쳐 써도 인증값이 달라 읽히지 않는다.
        val forged = sealed.copyOf().also { PresenceCodec.prefix("camp2").copyInto(it) }
        assertNull(PresenceCodec.open("camp2", forged, t0))
    }

    @Test
    fun nameIsNotSentInTheClear() {
        val sealed = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0)
        assertTrue(!String(sealed, Charsets.ISO_8859_1).contains("river"))
    }

    @Test
    fun tamperedOrForeignSignalIsDropped() {
        val sealed = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0)
        assertNull(PresenceCodec.open("camp", sealed.copyOf().also { it[sealed.size - 1] = (it[sealed.size - 1] + 1).toByte() }, t0))
        assertNull(PresenceCodec.open("camp", sealed.copyOf(sealed.size - 1), t0))
        assertNull(PresenceCodec.open("camp", sealed.copyOf().also { it[0] = 0xC5.toByte() }, t0))
        assertNull(PresenceCodec.open("camp", ByteArray(4), t0))
        assertNull(PresenceCodec.open("camp", sealed + 0, t0))
        assertNull(PresenceCodec.open("camp", PresenceCodec.seal("camp", WalkiePeer(0, "river"), t0), t0))
    }

    @Test
    fun recordedSignalStopsWorkingAfterTheNextHour() {
        val sealed = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0)
        // 시각이 막 넘어갔거나 시계가 조금 어긋난 기기는 읽힌다.
        assertEquals("river", PresenceCodec.open("camp", sealed, t0 + hour)?.peer?.nick)
        assertEquals("river", PresenceCodec.open("camp", sealed, t0 - hour)?.peer?.nick)
        // 엿들은 신호를 두 시간 뒤에 다시 틀면 버려진다.
        assertNull(PresenceCodec.open("camp", sealed, t0 + 2 * hour))
        assertNull(PresenceCodec.open("camp", sealed, t0 - 2 * hour))
    }

    @Test
    fun sameNameLooksDifferentEachHour() {
        val now = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0)
        val later = PresenceCodec.seal("camp", WalkiePeer(7, "river"), t0 + hour)
        assertFalse(now.contentEquals(later))
        assertTrue(now.contentEquals(PresenceCodec.seal("camp", WalkiePeer(7, "river"), PresenceCodec.slotOf(t0) * hour)))
    }

    @Test
    fun scanFilterPrefixMatchesTheSignalAndNormalizesTheCode() {
        val sealed = PresenceCodec.seal("Camp ", WalkiePeer(7, "river"), t0)
        assertTrue(PresenceCodec.prefix("camp").contentEquals(sealed.copyOf(3)))
        assertEquals(WalkieChannel.presenceTag("camp"), PresenceCodec.channelTag(sealed))
        assertEquals(PresenceCodec.MAGIC.toByte(), sealed[0])
        assertTrue(WalkieChannel.presenceTag("camp") in 0..0xFFFF)
        assertNotEquals(WalkieChannel.presenceTag("1"), WalkieChannel.presenceTag("2"))
        assertNull(PresenceCodec.channelTag(ByteArray(3)))
    }

    // ---------- 목록 ----------

    @Test
    fun rosterGroupsByChannelAndForgetsSilentPeers() {
        var now = 0L
        val roster = PresenceRoster({ now }, ttlMs = 20_000L)
        roster.heard("camp", WalkiePeer(2, "river"))
        roster.heard("camp", WalkiePeer(1, "hill"))
        roster.heard("1", WalkiePeer(3, "lake"))
        assertEquals(mapOf("camp" to listOf("hill", "river"), "1" to listOf("lake")), roster.snapshot())

        now = 15_000L
        roster.heard("camp", WalkiePeer(2, "river")) // 다시 들리면 수명이 늘어난다.
        now = 20_000L
        roster.prune()
        assertEquals(mapOf("camp" to listOf("river")), roster.snapshot())
    }

    @Test
    fun rosterKeepsTwoPeopleWithTheSameNameAndDropsRemovedChannels() {
        var now = 0L
        val roster = PresenceRoster({ now }, ttlMs = 30_000L, rejoinMs = 8_000L)
        roster.heard("camp", WalkiePeer(1, "kim"))
        roster.heard("camp", WalkiePeer(2, "kim"))
        roster.heard("old", WalkiePeer(3, "lee"))
        // 둘 다 계속 들리면 둘 다 남는다.
        now = 5_000L
        roster.heard("camp", WalkiePeer(1, "kim"))
        roster.heard("camp", WalkiePeer(2, "kim"))
        now = 12_000L
        roster.prune()
        roster.retain(setOf("camp"))
        assertEquals(mapOf("camp" to listOf("kim", "kim")), roster.snapshot())
    }

    @Test
    fun rejoiningUnderANewIdDoesNotLeaveAGhost() {
        var now = 0L
        val roster = PresenceRoster({ now }, ttlMs = 30_000L, rejoinMs = 8_000L)
        roster.heard("camp", WalkiePeer(1, "kim"))
        roster.heard("camp", WalkiePeer(9, "lee"))
        roster.heard("1", WalkiePeer(5, "kim")) // 다른 채널의 같은 이름은 상관없다.
        now = 4_000L
        roster.heard("camp", WalkiePeer(2, "kim")) // 나갔다 들어와 ID가 바뀌었다.
        now = 11_999L
        roster.prune()
        assertEquals(listOf("kim", "kim", "lee"), roster.snapshot()["camp"])
        now = 12_000L
        roster.prune()
        assertEquals(mapOf("camp" to listOf("kim", "lee"), "1" to listOf("kim")), roster.snapshot())
    }

    // ---------- 듣기 관리 ----------

    private class Rig(limiter: ScanStartLimiter = ScanStartLimiter()) {
        var now = 0L
        var wall = 1_800_000_000_000L
        var ready = true
        var startWorks = true
        var bluetoothListening = false
        var changes = 0
        val started = ArrayList<List<String>>()
        val stopped = ArrayList<Any>()
        private val tasks = ArrayList<Pair<Runnable, Long>>()

        val watcher = PresenceWatcher(
            clock = { now },
            wallClock = { wall },
            timer = object : PresenceWatcher.Timer {
                override fun schedule(task: Runnable, delayMs: Long) { tasks += task to now + delayMs }
                override fun cancel(task: Runnable) { tasks.removeAll { it.first === task } }
            },
            radio = object : PresenceWatcher.Radio {
                override fun ready() = ready
                override fun start(codes: List<String>): Any? {
                    started += codes
                    return if (startWorks) Any().also { scans += it } else null
                }
                override fun stop(scan: Any) { stopped += scan }
                override fun listenForBluetooth(on: Boolean) { bluetoothListening = on }
            },
            limiter = limiter,
            onChange = { changes++ },
        )
        val scans = ArrayList<Any>()

        /** 시간을 흘려보내며 그 사이에 걸린 일을 제때 순서대로 돌린다. */
        fun advance(ms: Long) {
            val until = now + ms
            while (true) {
                val next = tasks.filter { it.second <= until }.minByOrNull { it.second } ?: break
                tasks.remove(next)
                now = maxOf(now, next.second)
                next.first.run()
            }
            now = until
        }

        fun signal(code: String, id: Int, nick: String) = PresenceCodec.seal(code, WalkiePeer(id, nick), wall)
    }

    @Test
    fun watchingStartsOneScanForAllChannels() {
        val rig = Rig()
        rig.watcher.watch(listOf("Camp", " camp", "1", ""))
        assertFalse(rig.watcher.watching)
        rig.advance(0)
        assertTrue(rig.watcher.watching)
        assertTrue(rig.bluetoothListening)
        assertEquals(listOf(listOf("1", "camp")), rig.started)

        rig.watcher.heard(rig.scans[0], rig.signal("camp", 7, "river"))
        rig.watcher.heard(rig.scans[0], rig.signal("other", 8, "stranger")) // 저장하지 않은 채널
        assertEquals(mapOf("camp" to listOf("river")), rig.watcher.snapshot())
    }

    @Test
    fun sameListDoesNotRestartButAChangedListWaitsItsTurn() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.watcher.watch(listOf("1"))
        rig.advance(60_000)
        assertEquals(1, rig.started.size)

        rig.watcher.heard(rig.scans[0], rig.signal("1", 7, "river"))
        rig.watcher.watch(listOf("1", "2"))
        rig.watcher.watch(listOf("2"))
        rig.advance(0) // 방금 시작한 지 10초가 지나지 않았어도 한 번은 바로 다시 건다(60초 전 시작).
        assertEquals(listOf(listOf("1"), listOf("2")), rig.started)
        assertEquals(emptyMap<String, List<String>>(), rig.watcher.snapshot()) // 뺀 채널의 이름은 지운다.

        rig.watcher.watch(listOf("2", "3"))
        rig.advance(PresenceWatcher.MIN_RESTART_MS - 1)
        assertEquals(2, rig.started.size)
        assertTrue(rig.watcher.watching) // 기다리는 동안에는 듣던 스캔을 그대로 둔다.
        rig.advance(1)
        assertEquals(listOf("2", "3"), rig.started[2])
        assertEquals(listOf(rig.scans[0], rig.scans[1]), rig.stopped)
    }

    @Test
    fun staleScanEventsAreIgnored() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.advance(20_000)
        rig.watcher.watch(listOf("1", "2"))
        rig.advance(0)
        val old = rig.scans[0]
        rig.watcher.heard(old, rig.signal("1", 7, "river"))
        rig.watcher.scanFailed(old)
        assertTrue(rig.watcher.watching)
        assertEquals(emptyMap<String, List<String>>(), rig.watcher.snapshot())
    }

    @Test
    fun failedScanIsRetriedAfterTheSystemWindow() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.watcher.scanFailed(rig.scans[0])
        assertFalse(rig.watcher.watching)
        rig.advance(PresenceWatcher.FAILED_RETRY_MS - 1)
        assertEquals(1, rig.started.size)
        rig.advance(1)
        assertEquals(2, rig.started.size)
        assertTrue(rig.watcher.watching)
    }

    @Test
    fun bluetoothOffAndOnResumesListening() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.ready = false
        rig.watcher.bluetoothOff()
        assertFalse(rig.watcher.watching)
        assertTrue(rig.stopped.isEmpty()) // 시스템이 이미 버린 스캔을 다시 멈추려 하지 않는다.

        rig.advance(15_000)
        rig.ready = true
        rig.watcher.bluetoothOn()
        rig.advance(0)
        assertTrue(rig.watcher.watching)
        assertEquals(2, rig.started.size)
    }

    @Test
    fun withoutPermissionItStaysIdleUntilAskedAgain() {
        val rig = Rig()
        rig.ready = false
        rig.watcher.watch(listOf("1"))
        rig.advance(60_000)
        assertFalse(rig.watcher.watching)
        assertTrue(rig.started.isEmpty())

        rig.ready = true
        rig.watcher.watch(listOf("1")) // 권한을 받은 뒤 같은 목록으로 다시 부른다.
        rig.advance(0)
        assertTrue(rig.watcher.watching)
    }

    @Test
    fun leavingBrieflyKeepsTheScanButLeavingForGoodStopsIt() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.watcher.heard(rig.scans[0], rig.signal("1", 7, "river"))

        rig.watcher.unwatch() // 화면 회전
        rig.advance(PresenceWatcher.LINGER_MS - 1)
        rig.watcher.watch(listOf("1"))
        rig.advance(PresenceWatcher.LINGER_MS)
        assertTrue(rig.watcher.watching)
        assertEquals(1, rig.started.size)
        assertEquals(mapOf("1" to listOf("river")), rig.watcher.snapshot())

        rig.watcher.unwatch()
        rig.advance(PresenceWatcher.LINGER_MS)
        assertFalse(rig.watcher.watching)
        assertFalse(rig.bluetoothListening)
        assertEquals(listOf(rig.scans[0]), rig.stopped)
        assertEquals(emptyMap<String, List<String>>(), rig.watcher.snapshot())
        rig.advance(120_000)
        assertEquals(1, rig.started.size) // 멈춘 뒤에는 아무것도 다시 걸지 않는다.
    }

    @Test
    fun silentPeersFadeEvenWhileTheScanIsDown() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.watcher.heard(rig.scans[0], rig.signal("1", 7, "river"))
        rig.ready = false
        rig.watcher.bluetoothOff()
        rig.advance(35_000)
        assertEquals(emptyMap<String, List<String>>(), rig.watcher.snapshot())
    }

    @Test
    fun ownSignalAndOldRecordingsAreNotListed() {
        val rig = Rig()
        rig.watcher.ignoreId = 7
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.watcher.heard(rig.scans[0], rig.signal("1", 7, "me"))
        val recorded = rig.signal("1", 8, "river")
        rig.wall += 2 * PresenceCodec.SLOT_MS
        rig.watcher.heard(rig.scans[0], recorded)
        assertEquals(emptyMap<String, List<String>>(), rig.watcher.snapshot())
        rig.watcher.heard(rig.scans[0], rig.signal("1", 8, "river"))
        assertEquals(mapOf("1" to listOf("river")), rig.watcher.snapshot())
    }

    @Test
    fun yieldsScanStartsToMoreUrgentFeatures() {
        val limiter = ScanStartLimiter()
        val rig = Rig(limiter)
        // 무전 연결·메신저가 방금 스캔을 세 번 시작했다. 시스템 한도까지 남은 자리는 그쪽 몫으로 둔다.
        listOf(0L, 100L, 200L).forEach(limiter::record)
        rig.now = 1_000L
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        assertFalse(rig.watcher.watching)
        assertTrue(rig.started.isEmpty())
        assertEquals(0L, limiter.waitMs(rig.now)) // 급한 스캔은 지금도 시작할 수 있다.

        rig.advance(ScanStartLimiter.WINDOW_MS)
        assertTrue(rig.watcher.watching)
        assertEquals(1, rig.started.size)
    }

    @Test
    fun keepsListeningWhileWaitingForAScanStart() {
        val limiter = ScanStartLimiter()
        val rig = Rig(limiter)
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.advance(PresenceWatcher.MIN_RESTART_MS)
        // 다른 기능이 스캔을 연달아 시작한 직후에 채널을 추가했다.
        listOf(rig.now, rig.now, rig.now).forEach(limiter::record)
        rig.watcher.watch(listOf("1", "2"))
        rig.advance(0)
        assertTrue(rig.watcher.watching)
        assertTrue(rig.stopped.isEmpty())
        rig.watcher.heard(rig.scans[0], rig.signal("1", 7, "river")) // 듣던 채널은 그동안에도 들린다.
        assertEquals(mapOf("1" to listOf("river")), rig.watcher.snapshot())

        rig.advance(ScanStartLimiter.WINDOW_MS + ScanStartLimiter.MARGIN_MS)
        assertEquals(listOf(listOf("1"), listOf("1", "2")), rig.started)
        assertEquals(listOf(rig.scans[0]), rig.stopped)
    }

    @Test
    fun anEmptyListStopsTheScan() {
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.watcher.watch(emptyList())
        rig.advance(PresenceWatcher.MIN_RESTART_MS)
        assertFalse(rig.watcher.watching)
        assertEquals(listOf(rig.scans[0]), rig.stopped)
        assertEquals(1, rig.started.size)
    }

    @Test
    fun aScanThatHearsNothingForLongIsStartedAgain() {
        // 시스템이 스캔을 소리 없이 막으면 실패도 결과도 오지 않는다.
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.advance(PresenceWatcher.SILENT_RESTART_MS - 1)
        assertEquals(1, rig.started.size)
        rig.advance(1)
        assertEquals(2, rig.started.size)
        assertEquals(listOf(rig.scans[0]), rig.stopped)

        // 무언가 들리는 스캔은 살아 있는 것이니 건드리지 않는다.
        rig.advance(PresenceWatcher.SILENT_RESTART_MS - 1)
        rig.watcher.heard(rig.scans[1], rig.signal("1", 7, "river"))
        rig.advance(1)
        assertEquals(2, rig.started.size)
        // 그 뒤로 다시 조용해지면 다음 확인 때 다시 건다.
        rig.advance(PresenceWatcher.SILENT_RESTART_MS)
        assertEquals(3, rig.started.size)
    }

    @Test
    fun deviceIdOnAirChangesEveryHourSoADeviceCannotBeFollowed() {
        fun onAir(nowMs: Long) = PresenceCodec.seal("camp", WalkiePeer(0x1234ABCD, "river"), nowMs).copyOfRange(3, 7).toList()
        val raw = listOf(0x12, 0x34, 0xAB, 0xCD).map { it.toByte() }
        val seen = (0L until 24L).map { onAir(t0 + it * hour) }
        assertEquals(24, seen.toSet().size)
        assertTrue(raw !in seen)
        assertEquals(onAir(t0), onAir(t0)) // 같은 시간대 안에서는 그대로라 듣는 쪽이 같은 사람으로 센다.
        // 읽는 쪽은 어느 시간대의 신호든 원래 ID로 되돌린다.
        (0L until 24L).forEach {
            val at = t0 + it * hour
            assertEquals(0x1234ABCD, PresenceCodec.open("camp", PresenceCodec.seal("camp", WalkiePeer(0x1234ABCD, "river"), at), at)?.peer?.id)
        }
        listOf(1, -1, Int.MAX_VALUE, Int.MIN_VALUE, 0x0000FFFF, 0xFFFF0000.toInt()).forEach { id ->
            assertEquals(id, PresenceCodec.open("camp", PresenceCodec.seal("camp", WalkiePeer(id, "x"), t0), t0)?.peer?.id)
        }
    }

    @Test
    fun losingAndRegainingAScanConditionStopsAndResumes() {
        // 듣는 중에 위치 설정이 꺼지면 멈추고, 다시 켜지면 화면을 다시 열지 않아도 이어 듣는다.
        val rig = Rig()
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        rig.ready = false
        rig.watcher.retry()
        rig.advance(PresenceWatcher.MIN_RESTART_MS)
        assertFalse(rig.watcher.watching)
        assertEquals(listOf(rig.scans[0]), rig.stopped)

        rig.ready = true
        rig.watcher.retry()
        rig.advance(0)
        assertTrue(rig.watcher.watching)
        assertEquals(2, rig.started.size)
    }

    @Test
    fun aStartThatThrowsIsRetriedLater() {
        val rig = Rig()
        rig.startWorks = false
        rig.watcher.watch(listOf("1"))
        rig.advance(0)
        assertFalse(rig.watcher.watching)
        rig.startWorks = true
        rig.advance(PresenceWatcher.FAILED_RETRY_MS)
        assertTrue(rig.watcher.watching)
    }

    @Test
    fun rosterKeepsRecentStatusSeparatelyFromNames() {
        var now = 0L
        val roster = PresenceRoster({ now }, ttlMs = 30_000L)
        val hub = PresenceStatus(WalkieEngine.Mode.NEARBY, hub = true)
        roster.heard("camp", WalkiePeer(2, "river"), hub)
        assertEquals(mapOf("camp" to listOf(Presence(WalkiePeer(2, "river"), hub))), roster.recent(12_000L))
        now = 13_000L
        // 이름은 수명 동안 남지만, 상태는 방금 들린 것만 본다.
        assertEquals(mapOf("camp" to listOf("river")), roster.snapshot())
        assertEquals(emptyMap<String, List<Presence>>(), roster.recent(12_000L))
    }
}
