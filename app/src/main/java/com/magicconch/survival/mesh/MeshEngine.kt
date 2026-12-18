package com.magicconch.survival.mesh

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

enum class RoomKind { DM, GROUP, PUBLIC, SOS }

data class Member(val pubHex: String, val nick: String)

/** 채팅방. 어느 방의 메시지인지는 [key]로 복호화가 되는지로 판별한다. */
data class Room(
    val id: String,
    val kind: RoomKind,
    val name: String,
    val key: ByteArray,
    val peerPub: String? = null,
    val ownerPub: String? = null,
    val keyVersion: Int = 0,
    val rosterVersion: Int = 0,
    val members: List<Member> = emptyList(),
    val closed: Boolean = false,
    /** 친구(DM)에만 쓰는, 이 기기에만 남는 정보. 상대에게 보내지 않는다. */
    val alias: String? = null,
    val memo: String = "",
    val favorite: Boolean = false,
    val addedAt: Long = 0L,
    /**
     * 보조 디바이스 연결로만 맺은 1:1 방. 친구·대화 목록에는 보이지 않고 보조 디바이스 기능만 이 방을 쓴다.
     * 이미 친구였던 상대를 보조 디바이스로 연결하면 친구 방 그대로 두고 이 값은 false 로 남는다.
     */
    val device: Boolean = false,
    val directChain: Boolean = false,
) {
    val canPost: Boolean get() = !closed

    /** 내가 붙인 별명이 있으면 그것, 없으면 상대가 정한 이름. */
    val displayName: String get() = alias?.takeIf { it.isNotBlank() } ?: name

    /** 키가 공개되어 모르는 사람도 쓸 수 있는 방. */
    val isOpenToStrangers: Boolean get() = kind == RoomKind.PUBLIC || kind == RoomKind.SOS

    /** 앱이 속으로 쓰는 공개 채널(이름이 `__`로 시작, 예: 게임 신호 채널). 대화방 목록에 보이지 않는다. */
    val isInternal: Boolean get() = kind == RoomKind.PUBLIC && name.startsWith(RoomIds.INTERNAL_PREFIX) && id != RoomIds.DEFAULT_ID

    /** 앱이 늘 만들어 두는 공개 채널(공개 비상채널·공개 기본채널). 지울 수 없다. */
    val isBuiltIn: Boolean get() = kind == RoomKind.SOS || id == RoomIds.DEFAULT_ID

    /** 방 종류를 사람에게 보여 줄 세 갈래로 묶는다. */
    val visibility: RoomVisibility get() = when (kind) {
        RoomKind.DM -> RoomVisibility.DIRECT
        RoomKind.GROUP -> RoomVisibility.PRIVATE_GROUP
        RoomKind.PUBLIC, RoomKind.SOS -> RoomVisibility.PUBLIC
    }

    /** 게임 신호를 주고받을 수 있는 방. 1:1, 그룹, 그리고 공개 게임 채널 하나뿐이다. */
    val carriesGames: Boolean get() = kind == RoomKind.DM || kind == RoomKind.GROUP || (kind == RoomKind.PUBLIC && id == RoomIds.GAMES_ID)
}

/** 대화방 목록·머리에 붙이는 표시. 공개(아무나 읽음), 비공개 그룹(초대받은 사람만), 1:1. */
enum class RoomVisibility { PUBLIC, PRIVATE_GROUP, DIRECT }

enum class MsgStatus { RECEIVED, WAITING, FORWARDED, DELIVERED, NO_LONGER_QUEUED }

data class ChatMessage(
    val id: String,
    val roomId: String,
    val senderPub: String,
    val senderNick: String,
    val timestamp: Long,
    val seq: Int,
    val kind: Int,
    val text: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val mine: Boolean = false,
    val status: MsgStatus = MsgStatus.RECEIVED,
    val trusted: Boolean = false,
    /** 동선(ROUTE)이면 압축된 점 목록, 사진(IMAGE)이면 압축된 이미지 바이트. */
    val data: ByteArray? = null,
)

/** 조각 본문의 포맷 바이트. 받는 쪽은 내용을 보고 디코딩하므로 표시·검증용이다. */
object PhotoFormat {
    /** 고효율 모드: HEIC 640px. */
    const val HEIC = 1

    /** 호환 모드: WebP 480px. */
    const val WEBP = 2
    val ALL = setOf(HEIC, WEBP)

    /** 음성 메모: AMR-NB 파일 그대로("#!AMR\n" 머리). 모은 뒤 [MessageKind.VOICE] 가 된다. */
    const val AMR = 3

    /** 조각으로 받을 수 있는 포맷 전부. */
    val PARTS = ALL + AMR

    private val AMR_MAGIC = "#!AMR\n".toByteArray(Charsets.US_ASCII)

    fun isAmr(data: ByteArray?): Boolean =
        data != null && data.size > AMR_MAGIC.size && AMR_MAGIC.indices.all { data[it] == AMR_MAGIC[it] }
}

/** 영구 저장 추상화. 실제 구현은 Android Keystore로 암호화한다. */
interface MeshStorage {
    fun loadState(): String?
    fun saveState(json: String)
    fun readRoomLog(roomId: String): List<String>
    fun appendRoomLog(roomId: String, line: String)
    fun rewriteRoomLog(roomId: String, lines: List<String>)
    fun deleteRoomLog(roomId: String)
}

interface MeshEngineListener {
    fun onRoomsChanged() {}
    fun onMessagesChanged(roomId: String) {}
    fun onRangingSignal(room: Room, timestamp: Long, body: ByteArray) {}
    fun onGameSignal(room: Room, senderPub: String, nick: String, body: ByteArray) {}
    fun onBoard(room: Room, peer: String, bytes: ByteArray) {}
    fun onIncoming(room: Room, message: ChatMessage) {}
    /** 1:1 상대가 보낸 위성 제어·보고. 누구를 위성(주인)으로 믿을지는 받는 쪽이 정한다. */
    fun onSatellite(room: Room, timestamp: Long, body: ByteArray) {}
}

fun sanitizeNick(nick: String): String {
    val cleaned = nick.filterNot { it.isISOControl() || it == '‮' || it == '‭' }.trim().ifEmpty { "이름 없음" }
    var end = cleaned.length
    while (cleaned.substring(0, end).toByteArray(Charsets.UTF_8).size > InnerMessage.MAX_NICK_BYTES) end--
    return cleaned.substring(0, end)
}

fun sortedPubs(a: ByteArray, b: ByteArray): Pair<ByteArray, ByteArray> =
    if (a.hex() <= b.hex()) a to b else b to a

private fun isLowerHex(c: Char) = c in '0'..'9' || c in 'a'..'f'

object RoomIds {
    fun dm(a: ByteArray, b: ByteArray): String {
        val (first, second) = sortedPubs(a, b)
        return MeshCrypto.sha256("mc-room-dm".toByteArray(), first, second).copyOf(InnerMessage.ROOM_ID_SIZE).hex()
    }

    fun group(): String = MeshCrypto.random(InnerMessage.ROOM_ID_SIZE).hex()

    fun public(name: String): String =
        MeshCrypto.sha256("mc-room-public".toByteArray(), normalize(name).toByteArray()).copyOf(InnerMessage.ROOM_ID_SIZE).hex()

    /** 공개 채널 키는 이름에서 나오므로 이름을 아는 누구나 읽을 수 있다. 비밀 대화용이 아니다. */
    fun publicKey(name: String): ByteArray = MeshCrypto.hkdf(normalize(name).toByteArray(), "mc-public-key-v1".toByteArray())

    fun normalize(name: String): String = name.trim().lowercase()

    const val SOS_NAME = "__sos__"
    const val INTERNAL_PREFIX = "__"
    /** 근처 누구와나 게임을 찾는 공개 채널. */
    const val GAMES_NAME = "__games__"
    val GAMES_ID: String by lazy { public(GAMES_NAME) }
    /** 누구나 늘 들어와 있는 공개 기본채널. 이름은 화면에서 번역해 보여 준다. */
    const val DEFAULT_NAME = "__public__"
    val DEFAULT_ID: String by lazy { public(DEFAULT_NAME) }
}

/** 신원·방·메시지를 다루는 메신저 코어. Android 의존성이 없고 한 스레드에서만 호출한다. */
class MeshEngine(
    val identity: Identity,
    private val storage: MeshStorage,
    private val nick: () -> String,
    private val clock: () -> Long,
    private val publish: (MeshPacket) -> Int,
    private val listener: MeshEngineListener,
) {
    private val rooms = LinkedHashMap<String, Room>()
    private val sessions = HashMap<String, DirectSession>()
    private var chainsChanged = false
    private val messages = HashMap<String, MutableList<ChatMessage>>()
    private val knownIds = object : LinkedHashSet<String>() {
        override fun add(element: String): Boolean {
            val added = super.add(element)
            if (size > MAX_KNOWN_IDS) remove(iterator().next())
            return added
        }
    }
    private val strangerBudget = HashMap<String, Pair<Double, Long>>()
    private var nextSeq = 1

    /**
     * 아직 이웃에게 넘어가지 않은 내 메시지의 ID. 라우터는 남의 것까지 중계하는 패킷마다 [onForwarded] 를 부르므로,
     * 그때마다 모든 대화를 훑지 않도록 여기에 있는 것만 찾아본다. 지운 메시지의 ID가 남아 있어도 찾지 못할 뿐이다.
     */
    private val myUnforwarded = HashMap<String, String>()

    /** 상대(공개키)별로 가장 최근에 본 표시 이름과 그 시각. 메모리에만 두며 기록에서 다시 만든다. */
    private val latestNicks = object : LinkedHashMap<String, Pair<String, Long>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, Long>>?) = size > MAX_KNOWN_NICKS
    }

    init {
        loadState()
        ensureRoom(sosRoom())
        ensureRoom(defaultRoom())
        rooms.keys.toList().forEach(::loadRoomMessages)
        seedLatestNicks()
    }

    fun roomList(): List<Room> = rooms.values.toList()
    fun room(id: String): Room? = rooms[id]
    fun messages(roomId: String): List<ChatMessage> = messages[roomId]?.toList().orEmpty()
    /** 방의 마지막 메시지. 방 목록을 만들 때마다 대화 전체를 복사하지 않게 한다. */
    fun lastMessage(roomId: String): ChatMessage? = messages[roomId]?.lastOrNull()
    fun contacts(): List<Room> = rooms.values.filter { it.kind == RoomKind.DM }
    fun sosRoomId(): String = RoomIds.public(RoomIds.SOS_NAME)
    fun isContact(pubHex: String): Boolean = rooms.values.any { it.kind == RoomKind.DM && it.peerPub == pubHex }

    // ---------- 방 만들기 ----------

    fun addContact(result: PairResult, device: Boolean = false): Room {
        val pubHex = result.peer.publicKey.hex()
        val id = RoomIds.dm(identity.publicKey, result.peer.publicKey)
        val old = rooms[id]
        val chain = result.peer.supportsDirectChain
        if (chain) sessions[id] = DirectSession.create(result.dmKey, identity.publicHex, pubHex)
        else sessions.remove(id)
        // 다시 친구 추가를 해도 내가 붙인 별명·메모·즐겨찾기는 남긴다.
        val room = Room(
            id, RoomKind.DM, sanitizeNick(result.peer.nick), if (chain) DirectSession.roomKey(result.dmKey) else result.dmKey,
            peerPub = pubHex, directChain = chain,
            alias = old?.alias, memo = old?.memo.orEmpty(), favorite = old?.favorite == true,
            addedAt = old?.addedAt?.takeIf { it > 0 } ?: clock(),
            // 친구로 다시 맺으면 친구 방이 된다. 보조 디바이스로 다시 맺어도 친구 방은 친구 방으로 남는다.
            device = if (old == null) device else old.device && device,
        )
        rooms[id] = room
        messages.getOrPut(id) { mutableListOf() }
        persist()
        listener.onRoomsChanged()
        return room
    }

    fun createGroup(name: String): Room {
        val self = Member(identity.publicHex, sanitizeNick(nick()))
        val room = Room(
            RoomIds.group(), RoomKind.GROUP, sanitizeNick(name), MeshCrypto.random(MeshCrypto.KEY_SIZE),
            ownerPub = identity.publicHex, keyVersion = 1, rosterVersion = 1, members = listOf(self),
        )
        rooms[room.id] = room
        messages[room.id] = mutableListOf()
        persist()
        listener.onRoomsChanged()
        return room
    }

    fun joinPublic(name: String): Room {
        val id = RoomIds.public(name)
        rooms[id]?.let { return it }
        val room = Room(id, RoomKind.PUBLIC, RoomIds.normalize(name), RoomIds.publicKey(name))
        rooms[id] = room
        messages[id] = mutableListOf()
        persist()
        listener.onRoomsChanged()
        return room
    }

    /**
     * 친구의 별명·메모·즐겨찾기를 바꾼다. 이 기기에만 저장하며 메시로 보내지 않는다.
     * 빈 별명은 별명을 지우고 상대가 정한 이름으로 되돌린다.
     */
    fun updateFriend(roomId: String, alias: String?, memo: String, favorite: Boolean): Boolean {
        val room = rooms[roomId]?.takeIf { it.kind == RoomKind.DM } ?: return false
        val cleanAlias = alias?.trim()?.takeIf { it.isNotEmpty() }?.let(::sanitizeNick)
        val cleanMemo = clipUtf8(memo.filterNot { it.isISOControl() && it != '\n' }.trim(), MAX_MEMO_BYTES)
        val updated = room.copy(alias = cleanAlias, memo = cleanMemo, favorite = favorite)
        if (updated == room) return false
        rooms[roomId] = updated
        persist()
        listener.onRoomsChanged()
        return true
    }

    fun deleteRoom(roomId: String) {
        val room = rooms[roomId] ?: return
        if (room.isBuiltIn) return
        if (room.kind == RoomKind.GROUP && !room.closed && room.ownerPub != identity.publicHex) {
            sendInternal(room, MessageKind.LEFT, ByteArray(0))
        }
        rooms.remove(roomId)
        sessions.remove(roomId)
        messages.remove(roomId)?.forEach { myUnforwarded.remove(it.id) }
        storage.deleteRoomLog(roomId)
        persist()
        listener.onRoomsChanged()
    }

    /**
     * 이 기기에서만 메시지 하나를 지운다. 같은 ID가 다시 중계돼 와도 되살아나지 않도록 지운 표시를 기록에 남긴다.
     * 상대 기기나 메시에는 아무것도 보내지 않는다.
     */
    fun deleteMessage(roomId: String, messageId: String): Boolean {
        val list = messages[roomId] ?: return false
        if (!list.removeAll { it.id == messageId }) return false
        knownIds += messageId
        myUnforwarded.remove(messageId)
        storage.appendRoomLog(roomId, JSONObject().put("del", messageId).toString())
        listener.onMessagesChanged(roomId)
        return true
    }

    // ---------- 보내기 ----------

    internal fun sendFamilyPlan(roomId: String, plan: FamilyBundle): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.supportsBoard } ?: return null
        val body = plan.encode()
        val checked = FamilyBundle.decode(body) ?: return null
        return sendAndRecord(room, MessageKind.FAMILY_PLAN, body, checked.label, null, null, body)
    }

    internal fun confirmFamilySave(roomId: String, planId: String): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.supportsBoard } ?: return null
        val plan = messages(roomId).firstOrNull { it.id == planId && !it.mine && it.kind == MessageKind.FAMILY_PLAN } ?: return null
        if (!room.boardMember(plan.senderPub, identity.publicHex)) return null
        val body = planId.unhex()
        return sendAndRecord(room, MessageKind.FAMILY_SAVED, body, planId.take(8), null, null, body)
    }

    fun sendText(roomId: String, text: String): ChatMessage? {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || trimmed.toByteArray(Charsets.UTF_8).size > MAX_TEXT_BYTES) return null
        val room = rooms[roomId]?.takeIf { it.canPost } ?: return null
        val kind = if (room.kind == RoomKind.SOS) MessageKind.SOS else MessageKind.TEXT
        val body = if (kind == MessageKind.SOS) encodeLocationBody(null, null, trimmed) else trimmed.toByteArray(Charsets.UTF_8)
        return sendAndRecord(room, kind, body, trimmed, null, null)
    }

    fun sendLocation(roomId: String, lat: Double, lon: Double, note: String = ""): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.canPost } ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        val kind = if (room.kind == RoomKind.SOS) MessageKind.SOS else MessageKind.LOCATION
        return sendAndRecord(room, kind, encodeLocationBody(lat, lon, note), note, lat, lon)
    }

    fun sendSos(text: String, lat: Double?, lon: Double?): ChatMessage? {
        val room = rooms[sosRoomId()] ?: return null
        return sendAndRecord(room, MessageKind.SOS, encodeLocationBody(lat, lon, text), text, lat, lon)
    }

    /** 저장해 둔 장소 하나를 보낸다. 이름·종류·좌표가 함께 간다. SOS 방에서는 보낼 수 없다. */
    fun sendPlace(roomId: String, name: String, type: String, lat: Double, lon: Double): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.canPost && it.kind != RoomKind.SOS } ?: return null
        if (lat.isNaN() || lon.isNaN()) return null
        val note = (type.replace('\n', ' ') + "\n" + name.replace('\n', ' ')).let { clipUtf8(it, MAX_TEXT_BYTES) }
        return sendAndRecord(room, MessageKind.PLACE, encodeLocationBody(lat, lon, note), note, lat, lon)
    }

    /** 저장해 둔 동선(점 목록)을 보낸다. 점이 많으면 모양이 유지되도록 솎아 낸다. */
    fun sendRoute(roomId: String, name: String, points: List<Pair<Double, Double>>): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.canPost && it.kind != RoomKind.SOS } ?: return null
        val body = encodeRouteBody(name, points) ?: return null
        val first = points.first()
        return sendAndRecord(room, MessageKind.ROUTE, body, decodeRouteBody(body)?.first ?: name, first.first, first.second, body)
    }

    /** 이미 크게 줄여 둔 사진 바이트를 보낸다. [MAX_IMAGE_BYTES] 를 넘으면 거절한다. */
    fun sendImage(roomId: String, caption: String, image: ByteArray): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.canPost && it.kind != RoomKind.SOS } ?: return null
        if (image.isEmpty() || image.size > MAX_IMAGE_BYTES) return null
        val cap = clipUtf8(caption.trim(), MAX_CAPTION_BYTES)
        return sendAndRecord(room, MessageKind.IMAGE, encodeImageBody(cap, image), cap, null, null, image)
    }

    /**
     * 사진을 [PHOTO_PART_BYTES] 단위 조각으로 나눠 보낸다. 조각은 [MeshPacket.TYPE_PHOTO] 패킷이라
     * 1M PHY 링크로만, [MeshPacket.MAX_PHOTO_TTL] 홉까지만 간다. 받는 쪽은 조각을 모아 메시지 하나로 만든다.
     * 돌려주는 메시지의 ID는 첫 조각의 패킷 ID다(1:1 방의 수신 확인도 이 ID를 쓴다).
     */
    fun sendPhoto(roomId: String, caption: String, image: ByteArray, format: Int): ChatMessage? {
        if (format !in PhotoFormat.ALL) return null
        return sendParts(roomId, caption, image, format, MessageKind.IMAGE)
    }

    /** 음성 메모를 사진과 같은 조각 경로로 보낸다. [audio] 는 AMR-NB 파일 바이트, [caption] 은 길이 표시 등에 쓴다. */
    fun sendVoice(roomId: String, caption: String, audio: ByteArray): ChatMessage? {
        if (!PhotoFormat.isAmr(audio)) return null
        return sendParts(roomId, caption, audio, PhotoFormat.AMR, MessageKind.VOICE)
    }

    private fun sendParts(roomId: String, caption: String, image: ByteArray, format: Int, kind: Int): ChatMessage? {
        val room = rooms[roomId]?.takeIf { it.canPost && it.kind != RoomKind.SOS } ?: return null
        if (image.isEmpty() || image.size > MAX_PHOTO_BYTES) return null
        val cap = clipUtf8(caption.trim(), MAX_CAPTION_BYTES)
        val stream = encodeImageBody(cap, image)
        val chunks = (stream.indices step PHOTO_PART_BYTES).map { stream.copyOfRange(it, minOf(it + PHOTO_PART_BYTES, stream.size)) }
        if (chunks.size > MAX_PHOTO_PARTS) return null
        val imageId = MeshCrypto.random(PHOTO_ID_SIZE)
        val built = chunks.mapIndexed { index, chunk ->
            val body = ByteWriter().bytes(imageId).u8(index).u8(chunks.size).u8(format).bytes(chunk).toByteArray()
            buildPacket(room, MessageKind.IMAGE_PART, body, MeshPacket.TYPE_PHOTO, MeshPacket.MAX_PHOTO_TTL)
        }
        val (firstPacket, firstInner) = built.first()
        val message = ChatMessage(
            firstPacket.idHex, room.id, identity.publicHex, firstInner.nick, firstInner.timestamp, firstInner.seq,
            kind, cap, null, null, mine = true, status = MsgStatus.WAITING, trusted = true, data = image,
        )
        built.forEach { knownIds += it.first.idHex }
        append(room.id, message)
        persist()
        listener.onMessagesChanged(room.id)
        built.forEach { publishReady(it.first) }
        return messages(room.id).first { it.id == message.id }
    }

    private fun sendAndRecord(
        room: Room, kind: Int, body: ByteArray, text: String, lat: Double?, lon: Double?, data: ByteArray? = null,
    ): ChatMessage {
        val (packet, inner) = buildPacket(room, kind, body)
        val message = ChatMessage(
            packet.idHex, room.id, identity.publicHex, inner.nick, inner.timestamp, inner.seq, kind, text, lat, lon,
            mine = true, status = MsgStatus.WAITING, trusted = true, data = data,
        )
        knownIds += message.id
        append(room.id, message)
        persist()
        listener.onMessagesChanged(room.id)
        publishReady(packet)
        return messages(room.id).first { it.id == message.id }
    }

    /** 일행 레이더 신호를 1:1 암호 채널로 보낸다. 자주 오가므로 기록하지도, 상태를 저장하지도 않는다. */
    fun sendRangingSignal(roomId: String, body: ByteArray): Boolean {
        val room = rooms[roomId]?.takeIf { it.kind == RoomKind.DM && it.canPost } ?: return false
        if (!fitsRangingEnvelope(body)) return false
        val (packet, _) = buildPacket(room, MessageKind.RANGING, body, MeshPacket.TYPE_SIGNAL, MeshPacket.MAX_SIGNAL_TTL)
        knownIds += packet.idHex
        publishReady(packet)
        return true
    }

    /** 게임 신호를 방(1:1, 그룹, 공개 게임 채널)에 보낸다. 기록하지 않고 보관하지 않으며, 놓친 수는 게임 층이 다시 요청한다. */
    fun sendGameSignal(roomId: String, body: ByteArray): Boolean {
        val room = rooms[roomId]?.takeIf { it.carriesGames && it.canPost } ?: return false
        if (body.size > MAX_SIGNAL_BYTES) return false
        val (packet, _) = buildPacket(room, MessageKind.GAME, body, MeshPacket.TYPE_SIGNAL, MeshPacket.MAX_SIGNAL_TTL)
        knownIds += packet.idHex
        publishReady(packet)
        return true
    }

    /**
     * 위성 제어·보고를 1:1 암호 채널로 보낸다. 대화 기록에 남기지 않는다. 보관 후 전달은 그대로 받아
     * 잠깐 떨어졌다 다시 만나도 늦게나마 닿는다. [ttl] 은 위성이 보통 가까이 있으므로 낮게 잡는다.
     */
    /** @param ephemeral 저장 후 전달 칸에 보관하지 않는다. 자주 오거나 큰 위성 메시지가 남의 대화 보관을 밀어내지 않게 한다. */
    fun sendSatellite(roomId: String, body: ByteArray, ttl: Int = SATELLITE_TTL, ephemeral: Boolean = false): Boolean {
        val room = rooms[roomId]?.takeIf { it.kind == RoomKind.DM && it.canPost } ?: return false
        if (body.isEmpty() || body.size > MAX_SATELLITE_BYTES) return false
        val type = if (ephemeral) MeshPacket.TYPE_SIGNAL else MeshPacket.TYPE_ROOM
        val cap = if (ephemeral) MeshPacket.MAX_SIGNAL_TTL else MeshPacket.MAX_TTL
        val (packet, _) = buildPacket(room, MessageKind.SATELLITE, body, type, ttl.coerceIn(1, cap))
        knownIds += packet.idHex
        val links = publishReady(packet)
        return !ephemeral || links > 0
    }

    fun sendBoard(roomId: String, body: ByteArray, ephemeral: Boolean): Boolean {
        val room = rooms[roomId]?.takeIf { it.supportsBoard } ?: return false
        if (body.size !in 1..1025) return false
        val type = if (ephemeral) MeshPacket.TYPE_SIGNAL else MeshPacket.TYPE_CARRIER
        val ttl = if (ephemeral) MeshPacket.MAX_SIGNAL_TTL else MeshPacket.MAX_COPIES
        val (packet, _) = buildPacket(room, MessageKind.BOARD, body, type, ttl)
        knownIds += packet.idHex
        publishReady(packet)
        return true
    }

    private fun sendInternal(room: Room, kind: Int, body: ByteArray) {
        val (packet, _) = buildPacket(room, kind, body)
        knownIds += packet.idHex
        // 수신 확인은 방 상태를 바꾸지 않고 대화 순서에도 쓰이지 않는다. 메시지를 받을 때마다 상태 전체를 다시 암호화해 내려쓰지 않는다.
        if (kind != MessageKind.RECEIPT && !room.directChain) persist()
        publishReady(packet)
    }

    // Commit all chain steps (including a batch of photo fragments) before transmission.
    private fun publishReady(packet: MeshPacket): Int {
        if (chainsChanged) persist()
        return publish(packet)
    }

    private fun buildPacket(
        room: Room, kind: Int, body: ByteArray, type: Int = MeshPacket.TYPE_ROOM, ttl: Int = MeshPacket.MAX_TTL,
    ): Pair<MeshPacket, InnerMessage> {
        val msgId = MeshCrypto.random(MeshPacket.ID_SIZE)
        val session = sessions[room.id]?.takeUnless { type == MeshPacket.TYPE_SIGNAL }
        val step = session?.send?.send()
        val nonce = if (session == null) MeshCrypto.random(MeshCrypto.NONCE_SIZE)
            else DirectSession.nonce(room.key, msgId, session.send.index)
        val seq = nextSeq++
        val draft = MeshPacket(ttl, msgId, nonce, ByteArray(MeshCrypto.TAG_SIZE), type = type)
        val unsigned = InnerMessage(identity.publicKey, sanitizeNick(nick()), clock(), seq, kind, room.id.unhex(), body)
        val inner = unsigned.withSignature(identity.sign(unsigned.signedBytes(draft.aad())))
        val sealed = MeshCrypto.seal(step?.key ?: room.key, nonce, draft.aad(), inner.encode())
        if (session != null && step != null) {
            session.send = step.next
            chainsChanged = true
        }
        return MeshPacket(ttl, msgId, nonce, sealed, type = type) to inner
    }

    /** 라우터가 패킷을 인접 기기로 넘겼을 때 호출한다. */
    fun onForwarded(msgIdHex: String) {
        val roomId = myUnforwarded[msgIdHex] ?: return
        updateMyStatus(roomId, msgIdHex, MsgStatus.FORWARDED)
    }

    internal fun onDiscarded(msgIdHex: String) {
        val roomId = myUnforwarded[msgIdHex] ?: return
        updateMyStatus(roomId, msgIdHex, MsgStatus.NO_LONGER_QUEUED)
    }

    internal fun reconcilePending(isQueued: (String) -> Boolean) {
        myUnforwarded.keys.filterNot(isQueued).forEach(::onDiscarded)
    }

    private fun isUnforwarded(m: ChatMessage) = m.mine && m.status == MsgStatus.WAITING

    private fun updateMyStatus(roomId: String, msgIdHex: String, status: MsgStatus) {
        val list = messages[roomId] ?: return
        val index = list.indexOfFirst { it.id == msgIdHex && it.mine }
        if (index < 0) return
        val current = list[index]
        if (current.status == status || current.status == MsgStatus.DELIVERED) return
        if (status != MsgStatus.DELIVERED && current.status != MsgStatus.WAITING) return
        storage.appendRoomLog(roomId, JSONObject().put("status", msgIdHex).put("value", status.name).toString())
        list[index] = current.copy(status = status)
        myUnforwarded -= msgIdHex
        listener.onMessagesChanged(roomId)
    }

    // ---------- 받기 ----------

    fun onPacket(packet: MeshPacket) {
        if (packet.idHex in knownIds) return
        val aad = packet.aad()
        for (room in rooms.values.toList()) {
            if (room.closed) continue // 닫힌 방의 키는 지워졌다.
            val session = sessions[room.id]?.takeUnless { packet.isEphemeral }
            val step = if (session == null) null else {
                val index = DirectSession.counter(room.key, packet) ?: continue
                session.receive.receive(index) ?: continue
            }
            val plain = MeshCrypto.open(step?.key ?: room.key, packet.nonce, aad, packet.ciphertext) ?: continue
            val inner = InnerMessage.decode(plain) ?: return
            if (inner.roomId.hex() != room.id) return
            if (!inner.verify(aad)) return
            if (inner.senderPub.contentEquals(identity.publicKey)) return
            if (room.kind == RoomKind.DM && inner.senderPub.hex() != room.peerPub) return
            if (session != null && step != null) {
                session.receive = step.next
                chainsChanged = true
            }
            knownIds += packet.idHex
            handle(room, packet, inner)
            if (chainsChanged) persist()
            return
        }
        // 어떤 키로도 안 열리면 내가 속하지 않은 방의 메시지다. 라우터가 그대로 중계한다.
    }

    private fun handle(room: Room, packet: MeshPacket, inner: InnerMessage) {
        val senderHex = inner.senderPub.hex()
        if (room.kind == RoomKind.DM && senderHex != room.peerPub) return
        if (room.kind == RoomKind.GROUP && room.members.none { it.pubHex == senderHex }) {
            // A signed ordinary message from outside the local roster is displayed as untrusted.
            // Control events and game/board mutations still require current membership.
            when (inner.kind) {
                MessageKind.TEXT, MessageKind.LOCATION, MessageKind.PLACE, MessageKind.ROUTE,
                MessageKind.IMAGE, MessageKind.IMAGE_PART -> Unit
                else -> return
            }
        }
        // 사진 조각만 사진 타입 패킷에 실린다. 그렇지 않으면 홉 제한과 1M 제한을 피해 갈 수 있다.
        if ((inner.kind == MessageKind.IMAGE_PART) != (packet.type == MeshPacket.TYPE_PHOTO)) return
        // 신호 패킷에는 레이더 신호만 싣는다. 대화 메시지가 보관 없는 패킷으로 사라지거나 그 반대가 되지 않게 한다.
        // 위성 메시지는 둘 다 될 수 있다(자주 오는 상태·백업 조각은 보관하지 않는 신호 패킷으로 보낸다).
        val signalOnly = inner.kind == MessageKind.RANGING || inner.kind == MessageKind.GAME
        if (packet.type == MeshPacket.TYPE_CARRIER && inner.kind != MessageKind.BOARD) return
        val signalOk = signalOnly || inner.kind == MessageKind.SATELLITE || inner.kind == MessageKind.BOARD
        if (signalOnly && packet.type != MeshPacket.TYPE_SIGNAL) return
        if (packet.type == MeshPacket.TYPE_SIGNAL && !signalOk) return
        when (inner.kind) {
            MessageKind.BOARD -> if (packet.type in setOf(MeshPacket.TYPE_CARRIER, MeshPacket.TYPE_SIGNAL) && inner.body.size in 1..1025 &&
                (inner.body[0] == SituationSync.RECORD) == (packet.type == MeshPacket.TYPE_CARRIER) &&
                room.boardMember(senderHex, identity.publicHex)) {
                listener.onBoard(room, senderHex, inner.body)
            }
            MessageKind.IMAGE_PART -> onPhotoPart(room, packet, inner, senderHex)
            MessageKind.RANGING -> if (room.kind == RoomKind.DM && fitsRangingEnvelope(inner.body)) {
                listener.onRangingSignal(room, inner.timestamp, inner.body)
            }
            MessageKind.GAME -> if (room.carriesGames && !room.closed && inner.body.size <= MAX_SIGNAL_BYTES) {
                listener.onGameSignal(room, senderHex, inner.nick, inner.body)
            }
            MessageKind.SATELLITE -> if (room.kind == RoomKind.DM && inner.body.size <= MAX_SATELLITE_BYTES) {
                listener.onSatellite(room, inner.timestamp, inner.body)
            }
            MessageKind.TEXT, MessageKind.LOCATION, MessageKind.SOS,
            MessageKind.PLACE, MessageKind.ROUTE, MessageKind.IMAGE -> onChat(room, packet, inner, senderHex)
            MessageKind.FAMILY_PLAN, MessageKind.FAMILY_SAVED -> if (room.boardMember(senderHex, identity.publicHex)) {
                onChat(room, packet, inner, senderHex)
            }
            MessageKind.RECEIPT -> if (room.kind == RoomKind.DM && inner.body.size == MeshPacket.ID_SIZE) {
                updateMyStatus(room.id, inner.body.hex(), MsgStatus.DELIVERED)
            }
            MessageKind.ROSTER -> if (room.kind == RoomKind.GROUP) onRoster(room, inner, senderHex)
            MessageKind.GROUP_KEY -> if (room.kind == RoomKind.DM) onGroupKey(inner, senderHex)
            MessageKind.GROUP_REMOVED -> if (room.kind == RoomKind.DM) onGroupRemoved(inner, senderHex)
            MessageKind.LEFT -> if (room.kind == RoomKind.GROUP && room.ownerPub == identity.publicHex) {
                removeMember(room.id, senderHex)
            }
        }
    }

    private fun onChat(room: Room, packet: MeshPacket, inner: InnerMessage, senderHex: String) {
        if (room.closed) return
        if ((inner.kind == MessageKind.SOS) != (room.kind == RoomKind.SOS)) return
        var data: ByteArray? = null
        val parsed = when (inner.kind) {
            MessageKind.FAMILY_PLAN -> {
                val plan = FamilyBundle.decode(inner.body) ?: return
                data = inner.body
                Triple(plan.label, null, null)
            }
            MessageKind.FAMILY_SAVED -> {
                if (inner.body.size != MeshPacket.ID_SIZE) return
                val id = inner.body.hex()
                if (messages(room.id).none { it.id == id && it.kind == MessageKind.FAMILY_PLAN && it.mine }) return
                data = inner.body
                Triple(id.take(8), null, null)
            }
            MessageKind.TEXT -> {
                if (inner.body.size > MAX_TEXT_BYTES) return
                Triple<String, Double?, Double?>(inner.body.toString(Charsets.UTF_8), null, null)
            }
            MessageKind.PLACE -> decodeLocationBody(inner.body)?.takeIf { it.second != null && it.third != null } ?: return
            MessageKind.ROUTE -> {
                val route = decodeRouteBody(inner.body) ?: return
                data = inner.body
                Triple<String, Double?, Double?>(route.first, route.second.first().first, route.second.first().second)
            }
            MessageKind.IMAGE -> {
                val image = decodeImageBody(inner.body) ?: return
                data = image.second
                Triple<String, Double?, Double?>(image.first, null, null)
            }
            else -> decodeLocationBody(inner.body) ?: return
        }
        val trusted = when (room.kind) {
            RoomKind.DM -> true
            RoomKind.GROUP -> room.members.any { it.pubHex == senderHex }
            RoomKind.PUBLIC, RoomKind.SOS -> isContact(senderHex)
        }
        if (room.isOpenToStrangers && !trusted && !takeStrangerToken(room.id)) return
        val message = ChatMessage(
            packet.idHex, room.id, senderHex, resolveNick(senderHex, inner.nick, inner.timestamp), inner.timestamp, inner.seq, inner.kind,
            parsed.first, parsed.second, parsed.third, trusted = trusted, data = data,
        )
        append(room.id, message)
        listener.onMessagesChanged(room.id)
        listener.onIncoming(room, message)
        if (room.kind == RoomKind.DM) sendInternal(room, MessageKind.RECEIPT, packet.msgId)
    }

    private class PhotoAssembly(val count: Int, val format: Int, var touched: Long) {
        val parts = arrayOfNulls<ByteArray>(count)
        var received = 0
        var firstId: ByteArray? = null
        var nick = ""
        var timestamp = 0L
        var seq = 0
    }

    private val photos = LinkedHashMap<String, PhotoAssembly>()

    private fun onPhotoPart(room: Room, packet: MeshPacket, inner: InnerMessage, senderHex: String) {
        if (room.closed || room.kind == RoomKind.SOS) return
        val imageId: String
        val index: Int
        val count: Int
        val format: Int
        val chunk: ByteArray
        try {
            val r = ByteReader(inner.body)
            imageId = r.bytes(PHOTO_ID_SIZE).hex()
            index = r.u8()
            count = r.u8()
            format = r.u8()
            chunk = r.rest()
        } catch (_: WireException) {
            return
        }
        if (count !in 1..MAX_PHOTO_PARTS || index >= count || format !in PhotoFormat.PARTS) return
        if (chunk.isEmpty() || chunk.size > PHOTO_PART_BYTES) return
        val now = clock()
        photos.entries.removeAll { now - it.value.touched > PHOTO_ASSEMBLY_TTL_MS }
        val key = senderHex + imageId
        val asm = photos.getOrPut(key) { PhotoAssembly(count, format, now) }
        while (photos.size > MAX_PHOTO_ASSEMBLIES) photos.remove(photos.keys.first())
        if (asm.count != count || asm.format != format || asm.parts[index] != null) return
        asm.parts[index] = chunk
        asm.received++
        asm.touched = now
        if (index == 0) {
            asm.firstId = packet.msgId
            asm.nick = inner.nick
            asm.timestamp = inner.timestamp
            asm.seq = inner.seq
        }
        val firstId = asm.firstId
        if (asm.received < asm.count || firstId == null) return
        photos.remove(key)
        val stream = ByteWriter().also { w -> asm.parts.forEach { w.bytes(it!!) } }.toByteArray()
        val (caption, image) = decodeImageBody(stream, MAX_PHOTO_BYTES) ?: return
        val voice = asm.format == PhotoFormat.AMR
        // 음성이라고 해 놓고 AMR 이 아니면 재생기에 넘기지 않는다.
        if (voice && !PhotoFormat.isAmr(image)) return
        val trusted = when (room.kind) {
            RoomKind.DM -> true
            RoomKind.GROUP -> room.members.any { it.pubHex == senderHex }
            RoomKind.PUBLIC, RoomKind.SOS -> isContact(senderHex)
        }
        if (room.isOpenToStrangers && !trusted && !takeStrangerToken(room.id)) return
        val message = ChatMessage(
            firstId.hex(), room.id, senderHex, resolveNick(senderHex, asm.nick, asm.timestamp), asm.timestamp, asm.seq,
            if (voice) MessageKind.VOICE else MessageKind.IMAGE,
            caption, null, null, trusted = trusted, data = image,
        )
        knownIds += message.id
        append(room.id, message)
        listener.onMessagesChanged(room.id)
        listener.onIncoming(room, message)
        if (room.kind == RoomKind.DM) sendInternal(room, MessageKind.RECEIPT, firstId)
    }

    private fun append(roomId: String, message: ChatMessage) {
        val list = messages.getOrPut(roomId) { mutableListOf() }
        MessageOrder.insert(list, message)
        if (isUnforwarded(message)) myUnforwarded[message.id] = roomId
        storage.appendRoomLog(roomId, messageToJson(message).toString())
        // 다시 쓰기는 줄마다 Keystore를 거쳐 느리므로 메시지마다 하지 않고 모아서 한다.
        val limit = if (rooms[roomId]?.isOpenToStrangers == true) MAX_MESSAGES_OPEN_ROOM else MAX_MESSAGES_PER_ROOM
        if (list.size > limit + TRIM_BATCH) {
            list.take(list.size - limit).forEach { myUnforwarded.remove(it.id) }
            val keep = list.takeLast(limit)
            list.clear()
            list.addAll(keep)
            storage.rewriteRoomLog(roomId, keep.map { messageToJson(it).toString() })
        }
    }

    // ---------- 이름 변경 반영(이 기기 안에서만) ----------

    /**
     * 서명으로 확인된 같은 공개키(식별자)가 새 이름으로 말을 걸어 오면, 이 기기에 남은 이전 표시 이름
     * (옛 메시지 · 1:1 방 이름 · 그룹 멤버 목록)을 새 이름으로 바꾼다. 모두 받은 메시지에서 알아낸 것을
     * 로컬에서 고치는 일이라 메시에 보내는 패킷은 없다. 늦게 도착한 옛 메시지는 현재 이름으로 표시한다.
     */
    private fun resolveNick(senderHex: String, rawNick: String, timestamp: Long): String {
        val nick = sanitizeNick(rawNick)
        val at = minOf(timestamp, clock()) // 시계가 앞선 기기가 이후의 이름 변경을 막지 못하게 한다.
        val known = latestNicks[senderHex]
        if (known != null && at < known.second) return known.first
        latestNicks[senderHex] = nick to at
        val renameMessages = known != null && known.first != nick
        if (applyRename(senderHex, nick, renameMessages)) listener.onRoomsChanged()
        return nick
    }

    /** 바뀐 것이 있으면 true. 방 이름·멤버는 상태에 저장하고, 메시지는 메모리에서만 고친다(다시 열 때 [seedLatestNicks]가 맞춘다). */
    private fun applyRename(pub: String, nick: String, renameMessages: Boolean): Boolean {
        var changed = false
        var roomsChanged = false
        for (room in rooms.values.toList()) {
            val updated = when {
                room.kind == RoomKind.DM && room.peerPub == pub && room.name != nick -> room.copy(name = nick)
                room.kind == RoomKind.GROUP && room.members.any { it.pubHex == pub && it.nick != nick } ->
                    room.copy(members = room.members.map { if (it.pubHex == pub) it.copy(nick = nick) else it })
                else -> null
            }
            if (updated != null) {
                rooms[room.id] = updated
                roomsChanged = true
            }
        }
        if (roomsChanged) {
            persist()
            changed = true
        }
        if (renameMessages) {
            for (list in messages.values) {
                for (i in list.indices) {
                    val m = list[i]
                    if (!m.mine && m.senderPub == pub && m.senderNick != nick) {
                        list[i] = m.copy(senderNick = nick)
                        changed = true
                    }
                }
            }
        }
        return changed
    }

    /** 방장이 보낸 명단의 이름은 방장이 마지막으로 안 이름일 수 있으므로, 내가 더 최근에 본 이름이 있으면 그것을 쓴다. */
    private fun withKnownNicks(members: List<Member>): List<Member> =
        members.map { m -> latestNicks[m.pubHex]?.let { m.copy(nick = it.first) } ?: m }

    /** 다시 열 때, 사람마다 가장 최근 메시지의 이름으로 옛 메시지의 이름을 맞춘다. */
    private fun seedLatestNicks() {
        val now = clock()
        for (list in messages.values) {
            for (m in list) {
                if (m.mine) continue
                val at = minOf(m.timestamp, now)
                val known = latestNicks[m.senderPub]
                if (known == null || at >= known.second) latestNicks[m.senderPub] = m.senderNick to at
            }
        }
        for (list in messages.values) {
            for (i in list.indices) {
                val m = list[i]
                val latest = latestNicks[m.senderPub]?.first
                if (!m.mine && latest != null && m.senderNick != latest) list[i] = m.copy(senderNick = latest)
            }
        }
    }

    /** 모르는 사람의 메시지가 저장소와 알림을 잠식하지 못하게 한다. 중계는 라우터가 그대로 한다. */
    private fun takeStrangerToken(roomId: String): Boolean {
        val now = clock()
        val (tokens, last) = strangerBudget[roomId] ?: (STRANGER_BURST to now)
        val refilled = (tokens + (now - last).coerceAtLeast(0) / STRANGER_REFILL_MS.toDouble()).coerceAtMost(STRANGER_BURST)
        val allowed = refilled >= 1.0
        strangerBudget[roomId] = (if (allowed) refilled - 1.0 else refilled) to now
        return allowed
    }

    // ---------- 그룹 관리(방장만) ----------

    /** 페어링을 끝낸 연락처만 초대할 수 있다. 키는 그 사람과의 1:1 암호 채널로만 보낸다. */
    fun addMember(groupId: String, contactRoomId: String): Boolean {
        val group = rooms[groupId]?.takeIf { it.kind == RoomKind.GROUP && it.ownerPub == identity.publicHex && !it.closed } ?: return false
        val contact = rooms[contactRoomId]?.takeIf { it.kind == RoomKind.DM } ?: return false
        val pub = contact.peerPub ?: return false
        if (group.members.any { it.pubHex == pub }) {
            sendInternal(contact, MessageKind.GROUP_KEY, groupPayload(group, includeKey = true))
            return true
        }
        if (group.members.size >= MAX_MEMBERS) return false
        val members = group.members + Member(pub, contact.name)
        val recipients = members.filter { it.pubHex != identity.publicHex }.map { contactOf(it.pubHex) ?: return false }
        val updated = group.copy(key = MeshCrypto.random(MeshCrypto.KEY_SIZE), keyVersion = group.keyVersion + 1,
            members = members, rosterVersion = group.rosterVersion + 1)
        rooms[groupId] = updated
        persist()
        val keyPayload = groupPayload(updated, includeKey = true)
        recipients.forEach { sendInternal(it, MessageKind.GROUP_KEY, keyPayload) }
        listener.onRoomsChanged()
        return true
    }

    /** 내보낸 사람은 옛 키를 갖고 있으므로 새 키를 만들어 남은 멤버에게 1:1로 다시 나눠 준다. */
    fun removeMember(groupId: String, memberPub: String): Boolean {
        val group = rooms[groupId]?.takeIf { it.kind == RoomKind.GROUP && it.ownerPub == identity.publicHex && !it.closed } ?: return false
        if (memberPub == identity.publicHex || group.members.none { it.pubHex == memberPub }) return false
        val updated = group.copy(
            key = MeshCrypto.random(MeshCrypto.KEY_SIZE),
            keyVersion = group.keyVersion + 1,
            rosterVersion = group.rosterVersion + 1,
            members = group.members.filterNot { it.pubHex == memberPub },
        )
        rooms[groupId] = updated
        persist()
        val keyPayload = groupPayload(updated, includeKey = true)
        updated.members.filter { it.pubHex != identity.publicHex }.forEach { member ->
            contactOf(member.pubHex)?.let { sendInternal(it, MessageKind.GROUP_KEY, keyPayload) }
        }
        contactOf(memberPub)?.let { contact ->
            sendInternal(contact, MessageKind.GROUP_REMOVED, JSONObject().put("id", groupId).put("keyVersion", updated.keyVersion).toString().toByteArray())
        }
        listener.onRoomsChanged()
        return true
    }

    private fun contactOf(pubHex: String): Room? = contacts().firstOrNull { it.peerPub == pubHex }

    private fun groupPayload(room: Room, includeKey: Boolean): ByteArray {
        val json = JSONObject()
            .put("id", room.id)
            .put("name", room.name)
            .put("owner", room.ownerPub)
            .put("keyVersion", room.keyVersion)
            .put("rosterVersion", room.rosterVersion)
            .put("members", membersToJson(room.members))
        if (includeKey) json.put("key", Base64.getEncoder().encodeToString(room.key))
        return json.toString().toByteArray(Charsets.UTF_8)
    }

    private fun onRoster(room: Room, inner: InnerMessage, senderHex: String) {
        if (senderHex != room.ownerPub) return
        val json = runCatching { JSONObject(inner.body.toString(Charsets.UTF_8)) }.getOrNull() ?: return
        val version = json.optInt("rosterVersion", 0)
        if (version <= room.rosterVersion) return
        val members = runCatching { withKnownNicks(membersFromJson(json.getJSONArray("members"))) }.getOrNull() ?: return
        if (members.size > MAX_MEMBERS) return
        rooms[room.id] = room.copy(rosterVersion = version, members = members)
        persist()
        listener.onRoomsChanged()
    }

    private fun onGroupKey(inner: InnerMessage, senderHex: String) {
        val json = runCatching { JSONObject(inner.body.toString(Charsets.UTF_8)) }.getOrNull() ?: return
        val parsed = runCatching {
            val id = json.getString("id")
            // 파일 이름으로도 쓰이므로 표준 소문자 16진수만 받는다. 어긋나면 다음 실행에서 엔진을 띄우지 못한다.
            require(id.length == InnerMessage.ROOM_ID_SIZE * 2 && id.all(::isLowerHex)) { "room id" }
            val key = Base64.getDecoder().decode(json.getString("key"))
            require(key.size == MeshCrypto.KEY_SIZE) { "key size" }
            Room(
                id, RoomKind.GROUP, sanitizeNick(json.getString("name")), key,
                ownerPub = json.getString("owner"),
                keyVersion = json.getInt("keyVersion"),
                rosterVersion = json.getInt("rosterVersion"),
                members = withKnownNicks(membersFromJson(json.getJSONArray("members"))),
            )
        }.getOrNull() ?: return
        // 방장만 키를 나눠 줄 수 있고, 다른 사람의 방 ID를 가로챌 수 없다.
        if (parsed.ownerPub != senderHex || parsed.members.size > MAX_MEMBERS) return
        if (parsed.members.none { it.pubHex == identity.publicHex }) return
        val existing = rooms[parsed.id]
        if (existing != null) {
            if (existing.kind != RoomKind.GROUP || existing.ownerPub != senderHex) return
            if (parsed.keyVersion < existing.keyVersion) return
            if (parsed.keyVersion == existing.keyVersion && parsed.rosterVersion <= existing.rosterVersion) return
        }
        rooms[parsed.id] = parsed
        messages.getOrPut(parsed.id) { mutableListOf() }
        persist()
        listener.onRoomsChanged()
    }

    private fun onGroupRemoved(inner: InnerMessage, senderHex: String) {
        val json = runCatching { JSONObject(inner.body.toString(Charsets.UTF_8)) }.getOrNull() ?: return
        val id = json.optString("id")
        val version = json.optInt("keyVersion", 0)
        val room = rooms[id] ?: return
        if (room.kind != RoomKind.GROUP || room.ownerPub != senderHex || version <= room.keyVersion) return
        // 키를 지워 이후 메시지를 읽거나 보낼 수 없게 한다. 받은 기록은 남긴다.
        rooms[id] = room.copy(closed = true, key = ByteArray(MeshCrypto.KEY_SIZE), keyVersion = version)
        persist()
        listener.onRoomsChanged()
    }

    // ---------- 저장 ----------

    private fun sosRoom() = Room(RoomIds.public(RoomIds.SOS_NAME), RoomKind.SOS, "기본 공용 비상채널", RoomIds.publicKey(RoomIds.SOS_NAME))

    private fun defaultRoom() = Room(RoomIds.DEFAULT_ID, RoomKind.PUBLIC, RoomIds.DEFAULT_NAME, RoomIds.publicKey(RoomIds.DEFAULT_NAME))

    private fun ensureRoom(room: Room) {
        if (room.id !in rooms) {
            rooms[room.id] = room
            persist()
        }
    }

    private fun persist() {
        val arr = JSONArray()
        rooms.values.forEach { arr.put(roomToJson(it)) }
        storage.saveState(JSONObject().put("nextSeq", nextSeq).put("rooms", arr).toString())
        chainsChanged = false
    }

    private fun loadState() {
        val raw = storage.loadState() ?: return
        // 못 읽으면 예외를 그대로 올린다. 건너뛰면 다음 저장에서 그 방의 키가 영영 사라진다.
        val json = JSONObject(raw)
        nextSeq = json.optInt("nextSeq", 1)
        val arr = json.getJSONArray("rooms")
        for (i in 0 until arr.length()) {
            val record = arr.getJSONObject(i)
            val room = roomFromJson(record)
            if (room.directChain) sessions[room.id] = DirectSession.read(record.getJSONObject("directChain"))
            rooms[room.id] = room
        }
    }

    private fun loadRoomMessages(roomId: String) {
        val list = mutableListOf<ChatMessage>()
        storage.readRoomLog(roomId).forEach { line ->
            val json = runCatching { JSONObject(line) }.getOrNull() ?: return@forEach
            if (json.has("del")) {
                val id = json.getString("del")
                list.removeAll { it.id == id }
                knownIds.add(id)
            } else if (json.has("status")) {
                val index = list.indexOfFirst { it.id == json.getString("status") }
                if (index >= 0) {
                    val status = runCatching { MsgStatus.valueOf(json.getString("value")) }.getOrNull()
                    if (status != null) list[index] = list[index].copy(status = status)
                }
            } else {
                runCatching { messageFromJson(json) }.getOrNull()?.let {
                    if (knownIds.add(it.id)) MessageOrder.insert(list, it)
                }
            }
        }
        messages[roomId] = list
        list.filter(::isUnforwarded).forEach { myUnforwarded[it.id] = roomId }
    }

    private fun roomToJson(r: Room) = JSONObject()
        .put("id", r.id).put("kind", r.kind.name).put("name", r.name)
        .put("key", Base64.getEncoder().encodeToString(r.key))
        .put("peerPub", r.peerPub ?: JSONObject.NULL)
        .put("ownerPub", r.ownerPub ?: JSONObject.NULL)
        .put("keyVersion", r.keyVersion).put("rosterVersion", r.rosterVersion)
        .put("members", membersToJson(r.members)).put("closed", r.closed)
        .put("alias", r.alias ?: JSONObject.NULL).put("memo", r.memo)
        .put("favorite", r.favorite).put("addedAt", r.addedAt).put("device", r.device)
        .also { if (r.directChain) it.put("directChain", sessions.getValue(r.id).json()) }

    private fun roomFromJson(o: JSONObject) = Room(
        o.getString("id"), RoomKind.valueOf(o.getString("kind")), o.getString("name"),
        Base64.getDecoder().decode(o.getString("key")),
        o.nullableString("peerPub"), o.nullableString("ownerPub"),
        o.optInt("keyVersion"), o.optInt("rosterVersion"),
        membersFromJson(o.getJSONArray("members")), o.optBoolean("closed"),
        alias = if (o.has("alias")) o.nullableString("alias") else null,
        memo = o.optString("memo"), favorite = o.optBoolean("favorite"), addedAt = o.optLong("addedAt"),
        device = o.optBoolean("device"), directChain = o.has("directChain"),
    )

    private fun membersToJson(list: List<Member>) = JSONArray().also { arr ->
        list.forEach { arr.put(JSONObject().put("pub", it.pubHex).put("nick", it.nick)) }
    }

    private fun membersFromJson(arr: JSONArray): List<Member> = (0 until arr.length()).map {
        val o = arr.getJSONObject(it)
        val pub = o.getString("pub")
        require(pub.length == MeshCrypto.PUB_SIZE * 2 && pub.all(::isLowerHex)) { "pub size" }
        Member(pub, sanitizeNick(o.optString("nick")))
    }

    private fun messageToJson(m: ChatMessage) = JSONObject()
        .put("id", m.id).put("room", m.roomId).put("from", m.senderPub).put("nick", m.senderNick)
        .put("time", m.timestamp).put("seq", m.seq).put("kind", m.kind).put("text", m.text)
        .put("lat", m.lat ?: JSONObject.NULL).put("lon", m.lon ?: JSONObject.NULL)
        .put("mine", m.mine).put("st", m.status.name).put("trusted", m.trusted)
        .also { o -> m.data?.let { o.put("data", Base64.getEncoder().encodeToString(it)) } }

    private fun messageFromJson(o: JSONObject) = ChatMessage(
        o.getString("id"), o.getString("room"), o.getString("from"), o.getString("nick"),
        o.getLong("time"), o.getInt("seq"), o.getInt("kind"), o.getString("text"),
        if (o.isNull("lat")) null else o.getDouble("lat"),
        if (o.isNull("lon")) null else o.getDouble("lon"),
        o.getBoolean("mine"), MsgStatus.valueOf(o.getString("st")), o.getBoolean("trusted"),
        if (o.has("data")) runCatching { Base64.getDecoder().decode(o.getString("data")) }.getOrNull() else null,
    )

    private fun JSONObject.nullableString(key: String): String? = if (isNull(key)) null else getString(key)

    companion object {
        const val MAX_TEXT_BYTES = 600
        const val MAX_SIGNAL_BYTES = 64
        // Only a decoded Android 16 negotiation frame gets the larger allowance.
        private fun fitsRangingEnvelope(body: ByteArray): Boolean = body.size <= MAX_SIGNAL_BYTES ||
            com.magicconch.survival.ranging.RadarSignal.decode(body) is com.magicconch.survival.ranging.RadarSignal.Radio
        /** 위성 메시지 본문 상한. 백업 조각이 가장 크다. 패킷 전체 4096바이트 안에 머리·서명이 들어간다. */
        const val MAX_SATELLITE_BYTES = 3400
        const val SATELLITE_TTL = 3
        const val MAX_MEMBERS = 24
        const val MAX_MESSAGES_PER_ROOM = 2000
        const val MAX_MESSAGES_OPEN_ROOM = 300
        private const val TRIM_BATCH = 50
        private const val MAX_KNOWN_IDS = 20_000
        private const val MAX_KNOWN_NICKS = 2_000
        private const val STRANGER_BURST = 20.0
        private const val STRANGER_REFILL_MS = 5_000L

        /** 사진 한 장의 본문 상한. 패킷 한계(4096B)에서 서명·공개키·헤더 몫을 뺀 값보다 충분히 작다. */
        const val MAX_IMAGE_BYTES = 3000
        const val MAX_CAPTION_BYTES = 120
        const val MAX_MEMO_BYTES = 300

        /** 조각으로 나눠 보내는 사진의 상한(고효율 HEIC 640px · 호환 WebP 480px 모두 이 안에 맞춘다). */
        const val MAX_PHOTO_BYTES = 12_000

        /** 조각 하나의 사진 바이트. 본문 헤더 11B를 더해도 패킷 한계(4096B) 안에 충분히 들어간다. */
        const val PHOTO_PART_BYTES = 2_800
        const val MAX_PHOTO_PARTS = 6
        private const val PHOTO_ID_SIZE = 8
        private const val MAX_PHOTO_ASSEMBLIES = 16
        private const val PHOTO_ASSEMBLY_TTL_MS = 2 * 60 * 60 * 1000L
        const val MAX_ROUTE_POINTS = 250
        private const val ROUTE_SCALE = 1_000_000.0

        /** UTF-8 바이트 수가 [max] 이하가 되도록 글자 단위로 자른다. */
        fun clipUtf8(s: String, max: Int): String {
            if (s.toByteArray(Charsets.UTF_8).size <= max) return s
            var end = s.length
            while (end > 0 && s.substring(0, end).toByteArray(Charsets.UTF_8).size > max) end--
            if (end > 0 && Character.isHighSurrogate(s[end - 1])) end--
            return s.substring(0, end)
        }

        /** 점 개수가 [max] 를 넘으면 처음·끝을 유지하며 고르게 솎아 낸다. */
        fun thin(points: List<Pair<Double, Double>>, max: Int = MAX_ROUTE_POINTS): List<Pair<Double, Double>> {
            if (points.size <= max) return points
            return List(max) { i -> points[(i.toLong() * (points.size - 1) / (max - 1)).toInt()] }
        }

        /** 이름(lp8) + 점 수(u16) + 점마다 위도·경도(백만분의 1도, 4B씩). 250점이면 약 2KB. */
        fun encodeRouteBody(name: String, points: List<Pair<Double, Double>>): ByteArray? {
            if (points.size < 2 || points.any { it.first.isNaN() || it.second.isNaN() }) return null
            val pts = thin(points)
            val w = ByteWriter().lp8(clipUtf8(name.trim().ifBlank { "동선" }, 60).toByteArray(Charsets.UTF_8)).u16(pts.size)
            pts.forEach { (lat, lon) ->
                w.u32(Math.round(lat.coerceIn(-90.0, 90.0) * ROUTE_SCALE).toInt())
                w.u32(Math.round(lon.coerceIn(-180.0, 180.0) * ROUTE_SCALE).toInt())
            }
            return w.toByteArray()
        }

        fun decodeRouteBody(body: ByteArray): Pair<String, List<Pair<Double, Double>>>? = try {
            val r = ByteReader(body)
            val name = r.lp8().toString(Charsets.UTF_8)
            val n = r.u16()
            if (n < 2 || n > MAX_ROUTE_POINTS) null else {
                val pts = List(n) { Pair(r.u32() / ROUTE_SCALE, r.u32() / ROUTE_SCALE) }
                if (r.remaining != 0 || pts.any { it.first !in -90.0..90.0 || it.second !in -180.0..180.0 }) null else name to pts
            }
        } catch (_: WireException) {
            null
        }

        fun encodeImageBody(caption: String, image: ByteArray): ByteArray =
            ByteWriter().lp8(caption.toByteArray(Charsets.UTF_8)).bytes(image).toByteArray()

        fun decodeImageBody(body: ByteArray, maxImage: Int = MAX_IMAGE_BYTES): Pair<String, ByteArray>? = try {
            val r = ByteReader(body)
            val caption = r.lp8()
            val image = r.rest()
            if (caption.size > MAX_CAPTION_BYTES || image.isEmpty() || image.size > maxImage) null
            else caption.toString(Charsets.UTF_8) to image
        } catch (_: WireException) {
            null
        }

        fun encodeLocationBody(lat: Double?, lon: Double?, note: String): ByteArray {
            val noteBytes = note.toByteArray(Charsets.UTF_8)
            require(noteBytes.size <= MAX_TEXT_BYTES)
            val w = ByteWriter().u8(if (lat != null && lon != null) 1 else 0)
            if (lat != null && lon != null) w.u64(lat.toRawBits()).u64(lon.toRawBits())
            return w.bytes(noteBytes).toByteArray()
        }

        fun decodeLocationBody(body: ByteArray): Triple<String, Double?, Double?>? = try {
            val r = ByteReader(body)
            val hasFix = r.u8() == 1
            val lat = if (hasFix) Double.fromBits(r.u64()) else null
            val lon = if (hasFix) Double.fromBits(r.u64()) else null
            val note = r.rest()
            when {
                note.size > MAX_TEXT_BYTES -> null
                lat != null && (lat.isNaN() || lat !in -90.0..90.0) -> null
                lon != null && (lon.isNaN() || lon !in -180.0..180.0) -> null
                else -> Triple(note.toString(Charsets.UTF_8), lat, lon)
            }
        } catch (_: WireException) {
            null
        }
    }
}

/**
 * 오프라인 기기는 시계가 틀릴 수 있어 시각으로 정렬하지 않는다. 기본은 도착 순서이고,
 * 같은 사람의 메시지끼리만 seq로 앞뒤를 바로잡는다.
 */
object MessageOrder {
    fun insert(list: MutableList<ChatMessage>, message: ChatMessage) {
        val firstLater = list.indexOfFirst { it.senderPub == message.senderPub && it.seq > message.seq }
        if (firstLater >= 0) list.add(firstLater, message) else list.add(message)
    }
}
