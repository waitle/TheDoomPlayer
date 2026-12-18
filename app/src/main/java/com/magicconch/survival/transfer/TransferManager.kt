package com.magicconch.survival.transfer

import android.os.SystemClock
import com.magicconch.survival.SurvivalApp
import com.magicconch.survival.i18n.AppLocale
import com.magicconch.survival.llm.LlmEngine
import com.magicconch.survival.llm.ModelCatalog
import com.magicconch.survival.llm.ModelManager
import com.magicconch.survival.llm.ModelSpec
import com.magicconch.survival.map.MapManager
import com.magicconch.survival.mesh.Room
import com.magicconch.survival.walkie.WalkieEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class TransferFailure(val reason: Reason) : Exception(reason.name) {
    enum class Reason { WIFI_OFF, LOCATION_OFF, UNSUPPORTED, GROUP_FAILED, NOT_FOUND, LOST, BAD_DATA, NO_SPACE, INSTALL, SOURCE_CHANGED }
}

/**
 * 자주 오는 진행량을 모아 두었다가 [intervalMs] 에 한 번만 [emit] 으로 내보낸다.
 * 여러 스레드가 함께 불러도 내보낸 양의 합은 받은 양의 합과 같다. 남은 양은 [flush] 가 내보낸다.
 */
internal class ProgressThrottle(private val intervalMs: Long, private val clock: () -> Long, private val emit: (Long) -> Unit) {
    private val pending = AtomicLong()
    private val last = AtomicLong(clock())

    fun add(n: Long) {
        pending.addAndGet(n)
        val now = clock()
        val prev = last.get()
        if (now - prev >= intervalMs && last.compareAndSet(prev, now)) flush()
    }

    fun flush() {
        val n = pending.getAndSet(0)
        if (n > 0) emit(n)
    }
}

/**
 * 설치된 AI 모델과 지도를 근처 기기로 Wi-Fi Direct 를 통해 복사한다.
 * 보내는 쪽은 설치된 것을 모두 내놓고 받는 쪽이 고른다. 끊기면 받은 데까지 남겨 두고 이어 받는다.
 * 앱 전역에 두어 화면을 벗어나도 전송이 이어진다.
 */
class TransferManager(private val app: SurvivalApp) {

    /** 받는 쪽에 보여 줄 항목. [title] 은 이 기기 언어로 된 이름. */
    data class Offer(
        val item: TransferItem,
        val title: String,
        val status: Status,
        /** 이 기기의 메모리에 비해 큰 모델. 경고만 하고 막지는 않는다. */
        val lowRam: Boolean,
        /** 이어 받을 수 있어 이미 가진 바이트. */
        val partial: Long,
        /** 이 지도 지역의 고도 칸. 보내는 쪽에 고도가 없으면 비어 있다. */
        val hills: List<TransferItem> = emptyList(),
        val routing: List<TransferItem> = emptyList(),
    ) {
        enum class Status { NEW, HAVE, OTHER_VERSION, BUSY }

        val missingMap: Boolean get() = item.kind == TransferItem.Kind.MAP &&
            (status == Status.NEW || status != Status.BUSY && routing.isNotEmpty())
    }

    sealed interface State {
        data object Idle : State
        data class Hosting(val code: String, val items: List<String>, val ready: Boolean, val connections: Int, val sent: Long) : State
        data object Joining : State
        data object Reconnecting : State
        data class Choosing(val offers: List<Offer>, val freeBytes: Long, val missingMapsOnly: Boolean = false) : State
        data class Receiving(
            val index: Int, val count: Int, val title: String, val done: Long, val total: Long,
            val bytesPerSecond: Long, val reconnecting: Boolean = false,
        ) : State
        data class Done(val titles: List<String>) : State
        data class Failed(val reason: TransferFailure.Reason) : State
    }

    /**
     * 전송 한 번. 멈춘 세션이 뒤늦게 화면 상태를 덮어쓰거나 다음 세션의 소켓을 닫지 못하게
     * 상태 쓰기와 소켓을 세션별로 묶는다.
     */
    private data class Selection(val offers: List<Offer>, val withHills: Boolean, val withRouting: Boolean)

    private inner class Session(val automaticRoom: String? = null) {
        val selection = CompletableDeferred<Selection>()
        var failure: TransferFailure.Reason? = null
        private val sockets = ConcurrentHashMap.newKeySet<Closeable>()
        @Volatile private var closed = false

        fun show(state: State) {
            if (state is State.Failed) failure = state.reason
            update { state }
        }

        fun update(change: (State) -> State) = synchronized(this@TransferManager) {
            if (session === this) _state.value = change(_state.value)
        }

        /** 닫힌 뒤에 만든 소켓은 바로 닫는다. 그러지 않으면 멈춘 세션이 accept 에서 영영 깨어나지 못한다. */
        fun <T : Closeable> track(c: T): T {
            sockets.add(c)
            if (closed) { release(c); throw CancellationException() }
            return c
        }

        fun release(c: Closeable) { sockets.remove(c); runCatching { c.close() } }

        fun forget(c: Closeable) { sockets.remove(c) }

        fun interruptNetwork() { sockets.toList().forEach { release(it) } }
        fun closeAll() { closed = true; interruptNetwork() }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private var session: Session? = null
    private var job: Job? = null
    private val approvals = MutableStateFlow(app.prefs.getSet(MapSync.PREF))
    internal val trustedMaps: StateFlow<Set<String>> = approvals

    @Synchronized
    internal fun approveMaps(room: Room, allow: Boolean) {
        val token = MapSync.token(room) ?: return
        val next = if (allow) approvals.value + token else approvals.value - token
        if (next == approvals.value) return
        approvals.value = next
        app.prefs.putSet(MapSync.PREF, next)
        if (allow) app.mesh.offerMaps(room.id) else {
            app.mesh.pauseMaps(room.id)
            stopAutomatic(room.id)
        }
    }

    @Synchronized
    internal fun stopAutomatic(roomId: String? = null) {
        val active = session?.automaticRoom ?: return
        if (roomId == null || active == roomId) stop()
    }

    @Synchronized
    internal fun awaitMapReconnect(roomId: String) {
        if (session?.automaticRoom == roomId && state.value is State.Failed) {
            _state.value = State.Reconnecting
        }
    }

    internal fun canSync(room: Room): Boolean {
        val token = MapSync.token(room) ?: return false
        if (token !in approvals.value || WalkieEngine.role != WalkieEngine.Role.IDLE) return false
        val permission = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.NEARBY_WIFI_DEVICES
            else android.Manifest.permission.ACCESS_FINE_LOCATION
        return (android.os.Build.VERSION.SDK_INT >= 33 ||
            app.getSystemService(android.location.LocationManager::class.java)?.isLocationEnabled == true) &&
            app.checkSelfPermission(permission) == android.content.pm.PackageManager.PERMISSION_GRANTED &&
            app.getSystemService(android.net.wifi.WifiManager::class.java)?.isWifiEnabled == true
    }

    /** An authenticated BLE invitation authorizes two separate, oppositely directed transfers. */
    @Synchronized
    internal fun syncMaps(room: Room, code: String, host: Boolean, finished: (Boolean, Boolean) -> Unit): Boolean {
        if (job?.isCompleted == false || !canSync(room)) return false
        begin(State.Joining, room.id, finished) { s, link ->
            android.util.Log.i("MapSync", "Negotiated Wi-Fi Direct, host=$host")
            val spec = TransferLinkSpec(code)
            val catalogue = MapManager.catalog.mapTo(hashSetOf()) { it.fileName }
            val outgoing = MapSync.outgoing(shareable(mapsOnly = true), catalogue)
            val server = if (host) s.track(bind(link.host(spec, false))).apply { soTimeout = 60_000 } else null
            if (!host) delay(2_000)
            val address = if (!host) link.join(spec) else null
            // A broken group can leave a blocking socket write alive after the peer has gone.
            val watchdog = launch {
                while (true) {
                    delay(2_000)
                    if (!link.groupFormed || !canSync(room)) {
                        s.interruptNetwork()
                        break
                    }
                }
            }
            val completed = mutableListOf<String>()
            try {
                for (sending in listOf(host, !host)) {
                    ensureActive()
                    if (!canSync(room)) throw TransferFailure(TransferFailure.Reason.LOST)
                    val socket = if (server != null) s.track(server.accept()) else connectSocket(s, requireNotNull(address))
                    if (sending) {
                        s.show(State.Hosting("", outgoing.filter { it.item.kind == TransferItem.Kind.MAP }.map { titleOf(it.item) }, true, 1, 0))
                        val sent = ProgressThrottle(PROGRESS_MS, SystemClock::elapsedRealtime) { n ->
                            s.update { current -> if (current is State.Hosting) current.copy(sent = current.sent + n) else current }
                        }
                        TransferProtocol.serve(socket, spec.key, outgoing, sent::add)
                    } else {
                        s.show(State.Joining)
                        val client = TransferProtocol.connect(socket, spec.key)
                        val tiles = client.items.filter { it.kind == TransferItem.Kind.ROUTING }.associateBy { it.id }
                        val maps = client.items.filter { it.kind == TransferItem.Kind.MAP && it.id in catalogue }
                        val missing = MapSync.missing(maps.mapNotNull { offerOf(it, emptyMap(), tiles) }, catalogue)
                            .distinctBy { it.item.id }
                        android.util.Log.i("MapSync", "Missing regions: ${missing.size}")
                        completed += receiveSelection(s, client, missing, true, Selection(missing, false, true)) {
                            throw TransferFailure(TransferFailure.Reason.LOST)
                        }
                    }
                    s.release(socket)
                }
            } finally {
                watchdog.cancel()
            }
            s.show(State.Done(completed))
        }
        return true
    }

    /** 지금 보낼 수 있는 파일. 연결마다 새로 만들어 그사이 바뀐 파일을 옛 목록으로 내놓지 않는다. */
    fun shareable(mapsOnly: Boolean = false): List<TransferFile> {
        val models = if (mapsOnly) emptyList() else app.models.installedFiles().map { (spec, file) ->
            TransferFile(TransferItem(TransferItem.Kind.MODEL, spec.id, file.length(), file.lastModified()), file)
        }
        // 지도마다 그 지역의 고도 칸 이름을 싣고, 칸 파일은 따로 내놓는다(이웃 지역과 겹치는 칸은 한 번만).
        val cells = LinkedHashMap<String, File>()
        val routes = LinkedHashMap<String, File>()
        val maps = app.maps.installed.value
            .filter { TransferProtocol.isSafeMapName(it.name) }
            .map { file ->
                val mine = app.maps.hills.cellFiles(file.name.removeSuffix("." + MapManager.EXT)).orEmpty()
                mine.forEach { cells[it.name] = it }
                val routeFiles = app.routes.segmentsForTransfer(file).filter { RoutingSegment.validSize(it.length()) }
                routeFiles.forEach { routes[it.name] = it }
                TransferFile(
                    TransferItem(TransferItem.Kind.MAP, file.name, file.length(), file.lastModified(), mine.map { it.name }, routeFiles.map { it.name }),
                    file,
                )
            }
        val dem = cells.values.map { f -> TransferFile(TransferItem(TransferItem.Kind.DEM, f.name, f.length(), f.lastModified()), f) }
        val routing = routes.values.map { f -> TransferFile(TransferItem(TransferItem.Kind.ROUTING, f.name, f.length(), f.lastModified()), f) }
        return models + maps + dem + routing
    }

    fun startSending(fast: Boolean, mapsOnly: Boolean = false) {
        val titles = shareable(mapsOnly)
            .filter { it.item.kind == TransferItem.Kind.MAP || it.item.kind == TransferItem.Kind.MODEL }.map { titleOf(it.item) }
        if (titles.isEmpty()) return
        begin(State.Hosting("", titles, ready = false, connections = 0, sent = 0)) { s, link ->
            val code = TransferCode.generate()
            val spec = TransferLinkSpec(code)
            s.update { (it as? State.Hosting)?.copy(code = code) ?: it }
            // 그룹 주소에만 열어 같은 공유기나 모바일망 쪽에서는 닿지 않게 한다.
            val server = s.track(bind(link.host(spec, fast)))
            server.soTimeout = ACCEPT_POLL_MS
            s.update { (it as? State.Hosting)?.copy(ready = true) ?: it }
            // 조각(1MB)을 보낼 때마다 화면 상태를 새로 쓰지 않고, 받는 쪽처럼 모아서 올린다. 연결이 여럿이어도 합은 그대로다.
            val sentProgress = ProgressThrottle(PROGRESS_MS, SystemClock::elapsedRealtime) { n ->
                s.update { st -> (st as? State.Hosting)?.let { h -> h.copy(sent = h.sent + n) } ?: st }
            }
            var idleSince = android.os.SystemClock.elapsedRealtime()
            while (true) {
                ensureActive()
                // 보내다 멈춘 연결이 남긴 나머지도 화면에 올린다.
                sentProgress.flush()
                // 아무도 받으러 오지 않는 채 화면만 열어 두면 6시간짜리 깨우기 잠금과 Wi-Fi 고성능 잠금이 그대로 남는다. 일정 시간 뒤 스스로 닫는다.
                val connected = (_state.value as? State.Hosting)?.connections ?: 0
                val now = android.os.SystemClock.elapsedRealtime()
                if (connected > 0) idleSince = now
                else if (now - idleSince > HOST_IDLE_MS) { stop(); return@begin }
                // Wi-Fi 를 끄면 그룹이 사라진다. 코드를 계속 띄워 두면 받는 쪽만 헛되이 찾게 된다.
                if (!link.groupFormed) throw TransferFailure(TransferFailure.Reason.GROUP_FAILED)
                val socket = try { s.track(server.accept()) } catch (_: SocketTimeoutException) { continue }
                s.update { (it as? State.Hosting)?.let { h -> h.copy(connections = h.connections + 1) } ?: it }
                launch {
                    // 한 연결의 실패로 다른 받는 기기까지 멈추지 않게 여기서 끝낸다.
                    runCatching { TransferProtocol.serve(socket, spec.key, shareable(mapsOnly)) { n -> sentProgress.add(n) } }
                    sentProgress.flush()
                    s.release(socket)
                    s.update { (it as? State.Hosting)?.let { h -> h.copy(connections = (h.connections - 1).coerceAtLeast(0)) } ?: it }
                }
            }
        }
    }

    fun startReceiving(code: String, missingMapsOnly: Boolean = false) {
        begin(State.Joining) { s, link ->
            val spec = TransferLinkSpec(code)
            val client = open(s, link, spec)
            val dem = client.items.filter { it.kind == TransferItem.Kind.DEM }.associateBy { it.id }
            val routes = client.items.filter { it.kind == TransferItem.Kind.ROUTING }.associateBy { it.id }
            val offered = client.items.mapNotNull { offerOf(it, dem, routes) }.filter { offer ->
                !missingMapsOnly || offer.missingMap
            }
            s.show(State.Choosing(offered, freeBytes(), missingMapsOnly))
            val installed = receiveSelection(s, client, offered, missingMapsOnly, s.selection.await()) { open(s, link, spec) }
            s.show(State.Done(installed))
        }
    }

    private suspend fun CoroutineScope.receiveSelection(
        s: Session, first: TransferProtocol.Client, offered: List<Offer>, missingMapsOnly: Boolean,
        selection: Selection, reconnect: suspend () -> TransferProtocol.Client,
    ): List<String> {
        var client: TransferProtocol.Client? = first
        val (selected, withHills, withRouting) = selection
        val chosen = selected.filter { it in offered && (!missingMapsOnly || it.status == Offer.Status.NEW || withRouting) }.distinct()

        // 이웃 지역과 겹치는 칸은 한 번만 받는다.
        fun transferBase(offer: Offer) = !missingMapsOnly || offer.status == Offer.Status.NEW
        val cells = if (withHills) chosen.filter(::transferBase).flatMap { it.hills } else emptyList()
        val routeFiles = if (withRouting) chosen.flatMap { it.routing } else emptyList()
        val total = (chosen.filter(::transferBase).map { it.item } + cells + routeFiles).distinct().sumOf { item ->
            item.bytes - partFile(item, s.automaticRoom).length().coerceAtMost(item.bytes)
        }
        if (total + SPACE_MARGIN > freeBytes()) throw TransferFailure(TransferFailure.Reason.NO_SPACE)

        val startedAt = SystemClock.elapsedRealtime()
        val received = AtomicLong()
        var lastEmit = 0L
        val installed = ArrayList<String>()
        val adopted = HashSet<String>()
        val adoptedRoutes = HashSet<String>()
        chosen.forEachIndexed { i, offer ->
            var lastGrowth = SystemClock.elapsedRealtime()
            fun progress(now: Long) {
                val seconds = ((now - startedAt) / 1000).coerceAtLeast(1)
                s.show(State.Receiving(i, chosen.size, offer.title, received.get(), total, received.get() / seconds))
            }
            progress(SystemClock.elapsedRealtime())
            /** [item] 을 [part] 에 끝까지 받는다. 끊기면 받은 데서 이어 받는다. */
            suspend fun pull(item: TransferItem, part: File) {
                if (s.automaticRoom == null) dropStaleParts(part)
                while (true) {
                    val before = part.length()
                    // 횟수가 아니라 시간으로 센다. 실패가 바로 돌아오면 횟수는 금방 차서 그룹이 돌아올 틈이 없다.
                    suspend fun retryLater(cause: Exception) {
                        ensureActive()
                        android.util.Log.w("Transfer", "retrying: $cause")
                        client?.let { s.release(it) }
                        client = null
                        val now = SystemClock.elapsedRealtime()
                        if (part.length() > before) lastGrowth = now
                        if (now - lastGrowth >= RETRY_WINDOW_MS) throw TransferFailure(TransferFailure.Reason.LOST)
                        s.update { (it as? State.Receiving)?.copy(reconnecting = true, bytesPerSecond = 0) ?: it }
                        delay(RETRY_DELAY_MS)
                    }
                    try {
                        val c = client ?: reconnect().also {
                            client = it
                            progress(SystemClock.elapsedRealtime())
                        }
                        if (item !in c.items) throw TransferFailure(TransferFailure.Reason.SOURCE_CHANGED)
                        c.fetch(item, part) { n ->
                            received.addAndGet(n)
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastEmit >= PROGRESS_MS) { lastEmit = now; progress(now) }
                        }
                        break
                    } catch (_: TransferIntegrityException) {
                        throw TransferFailure(TransferFailure.Reason.BAD_DATA)
                    } catch (_: TransferDiskException) {
                        throw TransferFailure(TransferFailure.Reason.NO_SPACE)
                    } catch (e: IOException) {
                        // An automatic session must renegotiate both directions over the still-live BLE link.
                        if (s.automaticRoom != null) throw TransferFailure(TransferFailure.Reason.LOST)
                        retryLater(e)
                    } catch (e: TransferFailure) {
                        // 받는 도중 그룹에서 떨어지면 다시 찾는 것도 재시도로 친다.
                        if (e.reason != TransferFailure.Reason.NOT_FOUND) throw e
                        retryLater(e)
                    }
                }
            }
            if (transferBase(offer)) {
                val part = partFile(offer.item, s.automaticRoom)
                pull(offer.item, part)
                ensureActive()
                if (!install(offer.item, part, replaceExisting = !missingMapsOnly)) throw TransferFailure(TransferFailure.Reason.INSTALL)
            }
            if (transferBase(offer) && withHills && offer.hills.isNotEmpty()) {
                val parts = HashMap<String, File>()
                for (cell in offer.hills) {
                    if (cell.id in adopted) continue
                    val p = partFile(cell)
                    pull(cell, p)
                    p.setLastModified(cell.stamp)
                    parts[cell.id] = p
                }
                val ok = app.maps.installReceivedHills(offer.item.id, offer.hills.map { it.id }, parts, offer.hills.minOf { it.stamp })
                if (!ok) throw TransferFailure(TransferFailure.Reason.INSTALL)
                adopted += parts.keys
            }
            if (withRouting) for (segment in offer.routing) {
                if (segment.id in adoptedRoutes || app.routes.hasSegment(segment.id)) continue
                val part = partFile(segment, s.automaticRoom)
                pull(segment, part)
                ensureActive()
                part.setLastModified(segment.stamp)
                if (!app.routes.receiveSegment(offer.item.id, segment.id, part)) throw TransferFailure(TransferFailure.Reason.BAD_DATA)
                adoptedRoutes += segment.id
            }
            installed += offer.title
        }
        client?.let { s.release(it) }
        return installed
    }

    @Synchronized
    fun choose(offers: List<Offer>, withHills: Boolean, withRouting: Boolean = false) {
        session?.selection?.complete(Selection(offers, withHills, withRouting))
    }

    /** 전송을 멈춘다. 받던 파일은 다음에 이어 받도록 남겨 둔다. */
    @Synchronized
    fun stop() {
        session?.automaticRoom?.let(app.mesh::pauseMaps)
        closeSession()
    }

    private fun closeSession() {
        // 세션을 먼저 떼어 내야 소켓을 닫아 생긴 오류가 실패 화면으로 보이지 않는다.
        val s = session
        session = null
        job?.cancel()
        job = null
        s?.closeAll()
        _state.value = State.Idle
    }

    /** 끝났거나 실패한 결과 화면을 닫는다. */
    @Synchronized
    fun dismiss() {
        val s = _state.value
        if (s is State.Done || s is State.Failed) _state.value = State.Idle
    }

    fun leftoverBytes(): Long = leftovers().sumOf { it.length() }

    fun deleteLeftovers() { leftovers().forEach { it.delete() } }

    private fun leftovers(): List<File> = listOf(app.models.dir, app.maps.dir, app.maps.hills.dir, app.routes.transferDir)
        .flatMap { d -> d.listFiles { f -> f.name.endsWith(PART_SUFFIX) }?.toList().orEmpty() }

    @Synchronized
    private fun begin(
        initial: State,
        automaticRoom: String? = null,
        finished: ((Boolean, Boolean) -> Unit)? = null,
        body: suspend CoroutineScope.(Session, WifiDirectLink) -> Unit,
    ) {
        val previous = job
        if (automaticRoom == null) stop() else closeSession()
        val s = Session(automaticRoom)
        session = s
        _state.value = initial
        TransferService.start(app)
        val started = scope.launch {
            // 앞 세션의 removeGroup 이 새 그룹을 지우지 않게 정리가 끝나길 기다린다.
            previous?.join()
            var link: WifiDirectLink? = null
            try {
                // 그룹을 지우면 무전기(Nearby)의 연결까지 끊기므로 함께 쓰지 않는다.
                if (WalkieEngine.role != WalkieEngine.Role.IDLE) throw TransferFailure(TransferFailure.Reason.GROUP_FAILED)
                link = WifiDirectLink(app, automaticRoom != null)
                body(s, link)
            } catch (e: CancellationException) {
                throw e
            } catch (e: TransferFailure) {
                s.show(State.Failed(e.reason))
            } catch (_: TransferIntegrityException) {
                s.show(State.Failed(TransferFailure.Reason.BAD_DATA))
            } catch (e: Exception) {
                android.util.Log.w("Transfer", "session failed", e)
                s.show(State.Failed(TransferFailure.Reason.LOST))
            } finally {
                s.closeAll()
                link?.let {
                    // 그룹을 바로 지우면 소켓을 닫는 신호가 상대에게 못 가서, 상대 화면에 연결이 유휴 제한까지 남는다.
                    withContext(NonCancellable) { delay(CLOSE_GRACE_MS) }
                    it.close()
                }
            }
        }
        job = started
        started.invokeOnCompletion { cause ->
            synchronized(this@TransferManager) {
                if (session === s || session == null) TransferService.stop(app)
            }
            if (finished != null) {
                val failure = s.failure
                val retry = cause == null && failure in setOf(
                    TransferFailure.Reason.WIFI_OFF, TransferFailure.Reason.LOCATION_OFF,
                    TransferFailure.Reason.NOT_FOUND, TransferFailure.Reason.GROUP_FAILED,
                    TransferFailure.Reason.LOST,
                )
                android.util.Log.i("MapSync", "Finished: ${failure?.name ?: if (cause == null) "complete" else "stopped"}")
                finished(retry, cause == null && failure == null)
            }
        }
    }

    /** 그룹이 만들어진 직후에는 시스템이 주소를 아직 붙이지 않았을 수 있다. */
    private suspend fun bind(address: InetAddress): ServerSocket {
        repeat(BIND_RETRIES) {
            try {
                return ServerSocket(TransferProtocol.PORT, 8, address)
            } catch (_: BindException) {
                delay(BIND_DELAY_MS)
            }
        }
        throw TransferFailure(TransferFailure.Reason.GROUP_FAILED)
    }

    /** 첫 연결과 재연결. 그룹이 끊겼으면 다시 들어간다. */
    private suspend fun open(s: Session, link: WifiDirectLink, spec: TransferLinkSpec): TransferProtocol.Client {
        val socket = connectSocket(s, link.join(spec))
        val client = TransferProtocol.connect(socket, spec.key)
        s.forget(socket)
        return s.track(client)
    }

    private suspend fun connectSocket(s: Session, address: InetAddress): Socket {
        var last: IOException? = null
        // 그룹이 만들어진 직후에는 주소 할당이 끝나지 않아 몇 번 실패할 수 있다.
        repeat(CONNECT_RETRIES) {
            val socket = s.track(Socket())
            try {
                socket.connect(InetSocketAddress(address, TransferProtocol.PORT), CONNECT_TIMEOUT_MS)
                return socket
            } catch (e: IOException) {
                s.release(socket)
                last = e
                delay(RETRY_DELAY_MS)
            }
        }
        throw last ?: IOException("connect failed")
    }

    private fun freeBytes(): Long = minOf(app.models.dir.usableSpace, app.maps.dir.usableSpace)

    private fun titleOf(item: TransferItem): String = when (item.kind) {
        TransferItem.Kind.MODEL -> ModelCatalog.byId(item.id)?.name ?: item.id
        TransferItem.Kind.MAP -> MapManager.catalog.firstOrNull { it.fileName == item.id }
            ?.label(AppLocale.effectiveLocale(app.prefs.language)) ?: item.id
        TransferItem.Kind.DEM, TransferItem.Kind.ROUTING -> item.id
    }

    /** 대화 중에 엔진을 닫으면 네이티브 코드가 죽을 수 있어, 올라와 있는 모델은 바꾸지 않는다. */
    private fun modelInUse(spec: ModelSpec): Boolean =
        spec.id == app.models.spec.id && app.llm.state.value !is LlmEngine.State.Unloaded

    /** 이 앱 버전이 모르는 모델은 쓸 수 없으니 보여 주지 않는다. */
    private fun offerOf(item: TransferItem, dem: Map<String, TransferItem>, routes: Map<String, TransferItem>): Offer? {
        val status = when (item.kind) {
            TransferItem.Kind.MODEL -> {
                val spec = ModelCatalog.byId(item.id) ?: return null
                when (val st = app.models.states.value[spec.id]) {
                    is ModelManager.State.Downloading, is ModelManager.State.Importing -> Offer.Status.BUSY
                    is ModelManager.State.Installed -> when {
                        st.bytes == item.bytes -> Offer.Status.HAVE
                        modelInUse(spec) -> Offer.Status.BUSY
                        else -> Offer.Status.OTHER_VERSION
                    }
                    else -> Offer.Status.NEW
                }
            }
            TransferItem.Kind.MAP -> {
                val have = File(app.maps.dir, item.id)
                when {
                    app.maps.isBusy(item.id) -> Offer.Status.BUSY
                    !have.exists() -> Offer.Status.NEW
                    have.length() == item.bytes -> Offer.Status.HAVE
                    else -> Offer.Status.OTHER_VERSION
                }
            }
            // 고도 칸은 지도에 딸려 받는다. 따로 고르는 항목이 아니다.
            TransferItem.Kind.DEM, TransferItem.Kind.ROUTING -> return null
        }
        // 칸이 하나라도 목록에 없으면 그 지역의 고도는 받을 수 없다.
        val hills = item.cells.mapNotNull { dem[it] }.takeIf { it.size == item.cells.size }.orEmpty()
        val lowRam = item.kind == TransferItem.Kind.MODEL &&
            (ModelCatalog.byId(item.id)?.minRamGb ?: 0.0) > app.models.totalRamGb()
        val part = partFile(item)
        val localMap = File(app.maps.dir, item.id).takeIf { item.kind == TransferItem.Kind.MAP && it.isFile }
        val covered = localMap?.let { app.routes.tilesOf(it).mapTo(hashSetOf()) { tile -> "$tile.rd5" } }
        val routing = item.routes.filter { covered == null || it in covered }.filterNot(app.routes::hasSegment).mapNotNull(routes::get)
        return Offer(item, titleOf(item), status, lowRam, part.length().coerceAtMost(item.bytes), hills, routing)
    }

    private fun partFile(item: TransferItem): File = when (item.kind) {
        TransferItem.Kind.MODEL -> File(app.models.dir, "${ModelCatalog.byId(item.id)!!.fileName}.${item.fingerprint}$PART_SUFFIX")
        TransferItem.Kind.MAP -> File(app.maps.dir, "${item.id}.${item.fingerprint}$PART_SUFFIX")
        TransferItem.Kind.DEM -> File(app.maps.hills.dir, "${item.id}.${item.fingerprint}$PART_SUFFIX")
        TransferItem.Kind.ROUTING -> File(app.routes.transferDir, "${item.id}.${item.fingerprint}$PART_SUFFIX")
    }

    private fun partFile(item: TransferItem, automaticRoom: String?): File {
        val manual = partFile(item)
        if (automaticRoom == null) return manual
        val peer = app.mesh.anyRoom(automaticRoom)?.let(MapSync::token)?.takeIf { it in approvals.value }
            ?: throw TransferFailure(TransferFailure.Reason.LOST)
        return File(manual.parentFile, "sync-${peer.take(16)}-${manual.name}")
    }

    internal fun remainingBytes(item: TransferItem): Long = item.bytes - partFile(item).length().coerceAtMost(item.bytes)

    /** 같은 항목의 다른 버전을 받다 남은 임시 파일. 공간을 수 GB 차지할 수 있다. */
    private fun dropStaleParts(part: File) {
        val base = part.name.removeSuffix(PART_SUFFIX).substringBeforeLast('.')
        part.parentFile?.listFiles { f -> f.name != part.name && f.name.startsWith("$base.") && f.name.endsWith(PART_SUFFIX) }
            ?.forEach { it.delete() }
    }

    /** Install only a new pack. A swarm invitation never authorizes replacing an installed file. */
    internal suspend fun installSwarm(copy: PackCache): Boolean = withContext(Dispatchers.IO) {
        val name = copy.index.name
        val model = ModelCatalog.all.singleOrNull { it.fileName == name }
        val dir = if (model == null) app.maps.dir else app.models.dir
        val item = when {
            model != null -> TransferItem(TransferItem.Kind.MODEL, model.id, copy.index.size, 0)
            TransferProtocol.isSafeMapName(name) -> TransferItem(TransferItem.Kind.MAP, name, copy.index.size, 0)
            else -> return@withContext false
        }
        if (File(dir, name).exists() || dir.usableSpace < copy.index.size + SPACE_MARGIN) return@withContext false
        val part = File.createTempFile("swarm-", ".incoming", dir)
        try {
            part.outputStream().buffered().use { copy.export(it) }
            ensureActive()
            !File(dir, name).exists() && install(item, part)
        } finally { part.delete() }
    }

    private fun install(item: TransferItem, part: File, replaceExisting: Boolean = true): Boolean {
        // 받은 시각이 아니라 원본 시각을 남긴다. 지도 업데이트 확인이 파일 시각을 서버와 비교한다.
        part.setLastModified(item.stamp)
        return when (item.kind) {
            TransferItem.Kind.MODEL -> {
                val spec = ModelCatalog.byId(item.id)!!
                !modelInUse(spec) && app.models.installReceived(spec, part)
            }
            TransferItem.Kind.MAP -> app.maps.installReceived(item.id, part, replaceExisting)
            // 고도 칸은 지역의 칸을 다 받은 뒤 한꺼번에 둔다(MapManager.installReceivedHills).
            TransferItem.Kind.DEM, TransferItem.Kind.ROUTING -> false
        }
    }

    private companion object {
        const val PART_SUFFIX = ".xfer"
        const val SPACE_MARGIN = 50_000_000L
        const val PROGRESS_MS = 300L
        const val RETRY_WINDOW_MS = 90_000L
        const val RETRY_DELAY_MS = 3_000L
        const val CONNECT_RETRIES = 5
        const val CONNECT_TIMEOUT_MS = 8_000
        const val ACCEPT_POLL_MS = 1_000
        /** 받는 기기가 하나도 없는 채로 보내기를 열어 둘 수 있는 시간. */
        const val HOST_IDLE_MS = 10 * 60_000L
        const val BIND_RETRIES = 10
        const val BIND_DELAY_MS = 1_000L
        const val CLOSE_GRACE_MS = 1_000L
    }
}
