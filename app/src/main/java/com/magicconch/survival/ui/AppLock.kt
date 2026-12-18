package com.magicconch.survival.ui

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.magicconch.survival.R
import com.magicconch.survival.data.Prefs
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * 앱 잠금. 숫자 비밀번호를 기기 안에만 소금과 함께 해시로 저장한다.
 * 백업 화이트리스트에 들어 있지 않으므로 내보내거나 되돌려지지 않는다.
 */
object AppLock {
    const val MIN_LEN = 4
    const val MAX_LEN = 8

    private const val KEY_HASH = "lock_hash"
    private const val KEY_SALT = "lock_salt"
    private const val KEY_LEN = "lock_len"
    private const val KEY_FAILS = "lock_fails"
    private const val KEY_BLOCKED = "lock_blocked_until"
    private const val ITERATIONS = 60_000

    /**
     * 앱이 직접 띄운 화면(카메라·공유 창·파일 고르기 등)에 다녀올 때만 주는 유예. 이보다 오래 있다 돌아오면 잠근다.
     * 사용자가 홈·최근 앱·다른 앱으로 스스로 나가면 유예 없이 바로 잠근다.
     */
    private const val GRACE_MS = 30_000L
    /** 위성 기기는 화면을 켠 채 놓아 두므로, 이 시간 동안 아무도 만지지 않으면 앞에 떠 있어도 잠근다. */
    const val SATELLITE_IDLE_MS = 30_000L
    private const val FREE_TRIES = 5
    private const val PENALTY_MS = 30_000L

    var locked by mutableStateOf(false)
        private set

    /** 비밀번호를 켜고 끌 때마다 바뀐다. 화면이 이 값을 읽어 두면 [enabled] 가 바뀔 때 다시 그려진다. */
    var revision by mutableIntStateOf(0)
        private set

    private var initialized = false
    private var stoppedAt = 0L
    /** 화면이 꺼지며 멈췄다. 유예 없이 바로 잠근다. */
    private var stoppedByScreenOff = false
    private var lastTouch = SystemClock.elapsedRealtime()

    fun enabled(prefs: Prefs): Boolean = !prefs.getString(KEY_HASH).isNullOrEmpty()

    /** 비밀번호 길이. 잠금 화면이 이 길이만큼 눌리면 바로 확인한다. */
    fun length(prefs: Prefs): Int = prefs.getLong(KEY_LEN, MIN_LEN.toLong()).toInt().coerceIn(MIN_LEN, MAX_LEN)

    /** 프로세스가 새로 뜬 처음에만 잠근다. 화면 회전·언어 변경으로 액티비티만 다시 만들어질 때는 그대로 둔다. */
    fun onCreate(prefs: Prefs) {
        if (initialized) return
        initialized = true
        locked = enabled(prefs)
    }

    /** 앱이 방금 다른 화면(액티비티)을 직접 띄웠다. 그 때문에 멈추는 것이면 [GRACE_MS] 유예를 준다. */
    private var launchedOut = false
    /** 이번 멈춤이 앱이 직접 띄운 화면 때문이었다. */
    private var stoppedForOwnLaunch = false

    /** 액티비티가 다른 화면을 띄울 때 부른다(startActivity·startActivityForResult). */
    fun onLaunchOut() {
        launchedOut = true
    }

    /** 앞에 다시 보였다. 반투명 창(권한 창 등)만 떴다 사라져 멈추지 않았으면 표시를 지운다. */
    fun onResume() {
        launchedOut = false
    }

    /** [screenOff] 는 화면이 꺼져서 멈췄는지. */
    fun onStop(screenOff: Boolean) {
        stoppedAt = SystemClock.elapsedRealtime()
        stoppedByScreenOff = screenOff
        stoppedForOwnLaunch = launchedOut
        launchedOut = false
    }

    /**
     * 사용자가 스스로 앱을 떠났다 돌아오면 바로 잠근다. 앱이 띄운 화면에 다녀온 것이면 [GRACE_MS] 까지는 그대로 둔다.
     * [strict] 이면(보조 디바이스) 어떤 경우든 떠났다 오기만 해도 잠근다.
     */
    fun onStart(prefs: Prefs, strict: Boolean) {
        val away = stoppedAt != 0L
        val long = away && SystemClock.elapsedRealtime() - stoppedAt > GRACE_MS
        if (enabled(prefs) && away && (long || stoppedByScreenOff || strict || !stoppedForOwnLaunch)) locked = true
        stoppedAt = 0L
        stoppedByScreenOff = false
        stoppedForOwnLaunch = false
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** 화면을 만질 때마다 부른다. 위성 기기가 놓여 있는 동안 잠글 때를 잰다. */
    fun touched() {
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** 위성 기기에서 [SATELLITE_IDLE_MS] 넘게 아무도 만지지 않았으면 잠근다. */
    fun lockIfIdle(prefs: Prefs) {
        if (!locked && enabled(prefs) && SystemClock.elapsedRealtime() - lastTouch > SATELLITE_IDLE_MS) locked = true
    }

    fun setPin(prefs: Prefs, pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.putString(KEY_SALT, salt.toHex())
        prefs.putLong(KEY_LEN, pin.length.toLong())
        prefs.putString(KEY_HASH, hash(pin, salt).toHex())
        revision++
    }

    fun clear(prefs: Prefs) {
        prefs.putString(KEY_HASH, "")
        prefs.putString(KEY_SALT, "")
        prefs.putLong(KEY_FAILS, 0L)
        prefs.putLong(KEY_BLOCKED, 0L)
        locked = false
        revision++
    }

    /**
     * 설정에서 현재 비밀번호를 확인할 때도 쓴다. 틀림이 쌓이면 잠시 막는다.
     * 틀린 횟수와 막힌 시각은 저장해 두어, 앱을 강제로 끄고 다시 열어 막힘을 풀 수 없게 한다.
     */
    fun check(prefs: Prefs, pin: String): Boolean {
        if (waitSeconds(prefs) > 0) return false
        val salt = prefs.getString(KEY_SALT).orEmpty().fromHex()
        val saved = prefs.getString(KEY_HASH).orEmpty().fromHex()
        val ok = saved.isNotEmpty() && MessageDigest.isEqual(saved, hash(pin, salt))
        if (ok) {
            prefs.putLong(KEY_FAILS, 0L)
        } else {
            val fails = prefs.getLong(KEY_FAILS, 0L) + 1
            prefs.putLong(KEY_FAILS, fails)
            if (fails % FREE_TRIES == 0L) prefs.putLong(KEY_BLOCKED, System.currentTimeMillis() + PENALTY_MS)
        }
        return ok
    }

    fun unlock(prefs: Prefs, pin: String): Boolean = check(prefs, pin).also { if (it) markUnlocked() }

    /** [check] 가 맞다고 한 뒤 화면 스레드에서 부른다. */
    fun markUnlocked() {
        locked = false
        lastTouch = SystemClock.elapsedRealtime()
    }

    /** 막힌 동안 남은 초. 막혀 있지 않으면 0. 시계를 뒤로 돌려도 [PENALTY_MS] 보다 길게 막지는 않는다. */
    fun waitSeconds(prefs: Prefs): Int {
        val left = (prefs.getLong(KEY_BLOCKED, 0L) - System.currentTimeMillis()).coerceAtMost(PENALTY_MS)
        return if (left > 0) ((left + 999) / 1000).toInt() else 0
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, 256)).encoded

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
    private fun String.fromHex(): ByteArray =
        if (length % 2 != 0) ByteArray(0) else ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toIntOrNull(16)?.toByte() ?: 0 }
}

/**
 * 잠금 화면. 모든 화면 위를 덮는다. 구조 신호와 심폐소생술은 잠금을 풀 겨를이 없을 때 쓰므로 여기서 바로 열 수 있다.
 *
 * 따로 뜨는 창(대화상자)으로 띄운다. 앱 화면 안에 그리면 잠기기 전에 열려 있던 대화상자가 그 위에 남아
 * 비밀번호 없이 눌리고, 화면 낭독기도 잠금 뒤의 화면을 읽는다. 나중에 뜬 창이 위에 오므로 이미 떠 있던 대화상자를 덮는다.
 * [note] 는 제목 아래에 덧붙이는 한 줄(위성 기기임을 알리는 등).
 */
@Composable
fun LockScreen(note: String? = null, onEmergency: (String) -> Unit) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = {},
        properties = androidx.compose.ui.window.DialogProperties(
            // 뒤로 가기·바깥 누르기로 닫히지 않는다. 홈으로 나가는 것만 된다.
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) { LockContent(note, onEmergency) }
}

@Composable
private fun LockContent(note: String?, onEmergency: (String) -> Unit) {
    val prefs = LocalApp.current.prefs
    val length = remember { AppLock.length(prefs) }
    var pin by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    var wait by remember { mutableIntStateOf(AppLock.waitSeconds(prefs)) }
    BackHandler { }
    LaunchedEffect(wait) {
        if (wait > 0) {
            kotlinx.coroutines.delay(1000)
            wait = AppLock.waitSeconds(prefs)
        }
    }

    // 비밀번호 확인(PBKDF2)은 수십~수백 ms 걸린다. 화면 스레드에서 바로 돌리면 마지막 점이 채워지기 전에
    // 화면이 멈춰 입력이 늦게 먹는 것처럼 보이므로, 점을 먼저 그리고 확인은 뒤에서 돌린다. 확인하는 동안은 입력을 받지 않는다.
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    fun submit() {
        if (checking || wait > 0 || pin.length < AppLock.MIN_LEN) return
        checking = true
        val entered = pin
        scope.launch {
            val ok = withContext(Dispatchers.Default) { AppLock.check(prefs, entered) }
            checking = false
            if (ok) {
                AppLock.markUnlocked()
            } else {
                wrong = true
                pin = ""
                wait = AppLock.waitSeconds(prefs)
            }
        }
    }

    // 잠금 화면은 따로 뜨는 전체 화면 창이라 뒤 화면으로 손길이 새지 않는다. 여기서 모든 손길을 먹어 버리면
    // 손가락이 조금만 움직여도 숫자 버튼의 누름이 취소되어 입력이 씹히므로, 아무것도 가로채지 않는다.
    androidx.compose.foundation.layout.BoxWithConstraints(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding(),
        contentAlignment = Alignment.Center,
    ) {
        val info: @Composable () -> Unit = {
            Text(stringResource(R.string.lock_title), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
            if (note != null) Text(note, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary, textAlign = TextAlign.Center)
            Text(
                when {
                    wait > 0 -> stringResource(R.string.lock_wait, wait)
                    wrong -> stringResource(R.string.lock_wrong)
                    else -> stringResource(R.string.lock_enter)
                },
                color = if (wait > 0 || wrong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 14.sp, textAlign = TextAlign.Center,
            )
            PinDots(pin.length, length)
        }
        val keypad: @Composable () -> Unit = {
            Keypad(
                onDigit = {
                    if (!checking && pin.length < AppLock.MAX_LEN && wait == 0) {
                        wrong = false
                        pin += it
                        if (pin.length == length) submit()
                    }
                },
                onBack = { if (!checking && pin.isNotEmpty()) pin = pin.dropLast(1) },
                onOk = ::submit,
            )
        }
        val emergency: @Composable () -> Unit = {
            Text(stringResource(R.string.lock_emergency), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onEmergency("tool/sos") }) { Text(stringResource(R.string.tool_sos), maxLines = 1) }
                OutlinedButton(onClick = { onEmergency("tool/cpr") }) { Text(stringResource(R.string.tool_cpr), maxLines = 1) }
            }
        }
        // 낮고 넓은 화면(폰 가로)에서는 위아래로 다 쌓으면 숫자판 아래 줄(⌫ 0 ✓)이 잘리므로 숫자판을 옆에 둔다.
        if (maxWidth > maxHeight && maxHeight < LOCK_STACK_MIN_HEIGHT) Row(
            Modifier.padding(24.dp), horizontalArrangement = Arrangement.spacedBy(48.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                info()
                Spacer(Modifier.height(4.dp))
                emergency()
            }
            keypad()
        } else Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
            info()
            Spacer(Modifier.height(4.dp))
            keypad()
            Spacer(Modifier.height(4.dp))
            emergency()
        }
    }
}

/** 이보다 낮은 가로 화면에서는 숫자판을 옆에 둔다. 제목·점·숫자판·긴급 버튼을 위아래로 쌓으면 대략 이만큼 든다. */
private val LOCK_STACK_MIN_HEIGHT = 600.dp

@Composable
private fun PinDots(filled: Int, total: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.height(20.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(maxOf(total, filled)) { i ->
            val on = i < filled
            Box(
                Modifier.size(14.dp)
                    .background(if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape),
            )
        }
    }
}

@Composable
private fun Keypad(onDigit: (Char) -> Unit, onBack: () -> Unit, onOk: () -> Unit) {
    val rows = listOf("123", "456", "789")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { row.forEach { KeyButton(it.toString()) { onDigit(it) } } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            KeyButton("⌫", stringResource(R.string.common_back), onBack)
            KeyButton("0") { onDigit('0') }
            KeyButton("✓", stringResource(R.string.common_ok), onOk)
        }
    }
}

@Composable
private fun KeyButton(label: String, description: String = label, onClick: () -> Unit) {
    Box(
        Modifier.size(68.dp)
            .tile(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
            .clickable(onClick = onClick)
            .semantics { contentDescription = description; role = Role.Button },
        contentAlignment = Alignment.Center,
    ) { Text(label, fontSize = 24.sp, fontWeight = FontWeight.Bold) }
}

private enum class LockDialog { SET, CHANGE, OFF }

/**
 * 설정 > 일반에 넣는 잠금 항목. 켜기·바꾸기·끄기 모두 대화상자로 처리한다.
 * 위성 기기는 잠금을 끌 수 없다(위성에서 나와야 끌 수 있다).
 */
@Composable
fun LockSettingRows() {
    val app = LocalApp.current
    val prefs = app.prefs
    val satellite by app.satellite.self.collectAsStateWithLifecycle()
    val isSatellite = satellite.ownerRoom != null
    val on = remember(AppLock.revision) { AppLock.enabled(prefs) }
    var dialog by remember { mutableStateOf<LockDialog?>(null) }
    SettingSwitchRow(
        stringResource(R.string.lock_setting), on,
        value = if (isSatellite && on) stringResource(R.string.lock_satellite_required) else null,
        enabled = !(isSatellite && on),
    ) { dialog = if (it) LockDialog.SET else LockDialog.OFF }
    if (on) SettingNavRow(stringResource(R.string.lock_change)) { dialog = LockDialog.CHANGE }
    dialog?.let { mode ->
        PinDialog(
            mode,
            onDone = {
                dialog = null
                app.satellite.onLockChanged()
            },
            onDismiss = { dialog = null },
        )
    }
}

/** 비밀번호를 새로 정하는 대화상자. 위성이 되기 전에 잠금을 켜게 할 때 쓴다. */
@Composable
fun LockSetupDialog(onDone: () -> Unit, onDismiss: () -> Unit) {
    val app = LocalApp.current
    PinDialog(LockDialog.SET, onDone = { app.satellite.onLockChanged(); onDone() }, onDismiss = onDismiss)
}

@Composable
private fun PinDialog(mode: LockDialog, onDone: () -> Unit, onDismiss: () -> Unit) {
    val prefs = LocalApp.current.prefs
    val needCurrent = mode != LockDialog.SET
    val needNew = mode != LockDialog.OFF
    var current by remember { mutableStateOf("") }
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Int?>(null) }
    var wait by remember { mutableIntStateOf(AppLock.waitSeconds(prefs)) }
    LaunchedEffect(wait) {
        if (wait > 0) {
            kotlinx.coroutines.delay(1000)
            wait = AppLock.waitSeconds(prefs)
        }
    }

    fun submit() {
        if (wait > 0) return
        if (needCurrent && !AppLock.check(prefs, current)) {
            error = R.string.lock_wrong
            current = ""
            wait = AppLock.waitSeconds(prefs)
            return
        }
        if (needNew) {
            if (first.length < AppLock.MIN_LEN) { error = R.string.lock_too_short; return }
            if (first != second) { error = R.string.lock_mismatch; return }
            AppLock.setPin(prefs, first)
        } else {
            AppLock.clear(prefs)
        }
        onDone()
    }

    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (mode == LockDialog.OFF) R.string.lock_off_title else if (mode == LockDialog.CHANGE) R.string.lock_change else R.string.lock_set_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (needCurrent) PinField(stringResource(R.string.lock_current), current) { current = it; error = null }
                if (needNew) {
                    PinField(stringResource(R.string.lock_new), first) { first = it; error = null }
                    PinField(stringResource(R.string.lock_again), second) { second = it; error = null }
                }
                val message = if (wait > 0) stringResource(R.string.lock_wait, wait) else error?.let { stringResource(it) }
                if (message != null) Text(message, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton(onClick = ::submit) { Text(stringResource(R.string.common_ok)) } },
        dismissButton = { androidx.compose.material3.TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun PinField(label: String, value: String, onChange: (String) -> Unit) {
    androidx.compose.material3.OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter { it.isDigit() }.take(AppLock.MAX_LEN)) },
        label = { Text(label) },
        singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
    )
}
