package com.magicconch.survival

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import androidx.activity.compose.LocalActivity
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import com.magicconch.survival.ui.AppLook
import com.magicconch.survival.ui.HardKeys
import com.magicconch.survival.ui.ThemeMode
import com.magicconch.survival.ui.ToolFrame
import androidx.compose.ui.res.stringResource
import com.magicconch.survival.data.Prefs
import com.magicconch.survival.i18n.AppLocale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sos
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.runtime.key
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Color
import com.magicconch.survival.ui.ListDetail
import com.magicconch.survival.ui.ReadableWidth
import com.magicconch.survival.ui.Sos
import com.magicconch.survival.ui.Tablet
import com.magicconch.survival.ui.isTwoPaneScreen
import com.magicconch.survival.ui.isWideScreen
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import com.magicconch.survival.ui.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.MaterialTheme
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.magicconch.survival.tools.AltimeterScreen
import com.magicconch.survival.tools.RadioScreen
import androidx.compose.ui.unit.dp
import com.magicconch.survival.tools.ChecklistScreen
import com.magicconch.survival.tools.CompassScreen
import com.magicconch.survival.tools.CprScreen
import com.magicconch.survival.tools.SosScreen
import com.magicconch.survival.tools.TimerScreen
import com.magicconch.survival.tools.ToolsHub
import com.magicconch.survival.ui.ArticleScreen
import com.magicconch.survival.ui.ChatScreen
import com.magicconch.survival.ui.HomeScreen
import com.magicconch.survival.ui.LibraryScreen
import com.magicconch.survival.ui.LocalApp
import com.magicconch.survival.ui.LocalReduceMotion
import com.magicconch.survival.ui.MagicTheme
import com.magicconch.survival.ui.MapScreen
import com.magicconch.survival.ui.MotionScope
import com.magicconch.survival.ui.SettingsScreen
import com.magicconch.survival.ui.Tour
import com.magicconch.survival.ui.TourOverlay
import com.magicconch.survival.ui.TourTarget
import com.magicconch.survival.ui.tourTarget

private const val CPR_AUTO = "tool/cpr?auto=true"

/** 잠금 화면 위에 바로 띄울 화면인지. 경로 무늬("tool/cpr?auto={auto}")와 실제 경로를 모두 받는다. */
private fun isUrgentRoute(route: String?): Boolean =
    route == "tool/sos" || route?.startsWith("tool/cpr") == true || route == com.magicconch.survival.safety.SafetyService.ROUTE

/** 하단 탭 사이의 이동인지. 탭은 자주 오가므로 전환 효과 없이 바로 바꾼다. */
private fun tabSwitch(from: String?, to: String?): Boolean = tabs.any { it.route == from } && tabs.any { it.route == to }

/** [tour] 는 첫 실행 안내가 이 탭을 짚을 때 쓰는 이름. 홈은 안내가 그 위에서 진행되므로 짚지 않는다. */
private data class Tab(val route: String, val label: Int, val icon: ImageVector, val tour: TourTarget? = null)

private val tabs = listOf(
    Tab("home", R.string.tab_home, Icons.Default.Home),
    Tab("chat", R.string.tab_ai, Icons.Default.Chat, TourTarget.TAB_AI),
    Tab("library", R.string.tab_guide, Icons.Default.MenuBook, TourTarget.TAB_GUIDE),
    Tab("map", R.string.tab_map, Icons.Default.Map, TourTarget.TAB_MAP),
    Tab("tools", R.string.tab_tools, Icons.Default.Build, TourTarget.TAB_TOOLS),
)

class MainActivity : ComponentActivity() {
    /** 설정의 언어(기본: 휴대폰 언어)로 리소스를 읽게 한다. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase, Prefs(newBase).language))
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleIncoming(application as SurvivalApp, intent)
    }

    /** 다른 기기에서 Quick Share 등으로 받은 GPX 를 가져온다. */
    private fun handleIncoming(app: SurvivalApp, intent: android.content.Intent?) {
        intent ?: return
        // 재난문자 알림의 "상황 선택": 재난 모드를 켜고 종류 고르는 창을 띄운다.
        if (com.magicconch.survival.appearance.AlertPrompt.isValidPick(this, intent)) {
            com.magicconch.survival.appearance.AlertPrompt.cancel(this)
            if (app.disasterState.activate()) app.disasterState.askAgain()
            else android.widget.Toast.makeText(this, R.string.dm_failed, android.widget.Toast.LENGTH_SHORT).show()
            setIntent(android.content.Intent())
            return
        }
        // 앱 안의 알림과 위젯만 만드는 값이지만, 내보낸 액티비티라 다른 앱도 보낼 수 있어 레이더·라디오와 위젯 도구 화면만 허용한다.
        val openRoute = intent.getStringExtra(com.magicconch.survival.ranging.RadarManager.EXTRA_OPEN)
        if (openRoute == com.magicconch.survival.ranging.RadarManager.ROUTE || openRoute == com.magicconch.survival.tools.RadioService.ROUTE || openRoute == com.magicconch.survival.safety.SafetyService.ROUTE ||
            openRoute == com.magicconch.survival.tools.TimerAlarm.ROUTE || openRoute == com.magicconch.survival.tools.AltimeterService.ROUTE || com.magicconch.survival.widget.QuickTools.isRoute(openRoute) ||
            OpenRoute.isNotifyRoute(openRoute)
        ) {
            // 구조 신호와 심폐소생술은 잠금을 풀 겨를이 없을 때 쓰므로 잠금 화면 위에 바로 띄운다.
            if (isUrgentRoute(openRoute)) setShowWhenLocked(true)
            app.pendingRoute.value = openRoute
            setIntent(android.content.Intent())
            return
        }
        if (intent.action == android.content.Intent.ACTION_VIEW && intent.data?.scheme == com.magicconch.survival.game.nest.Invite.SCHEME) {
            // 알 수 없는 게임·범위 밖 번호는 find 가 걸러 낸다. 입장은 방의 메시 신호로만 이루어진다.
            com.magicconch.survival.game.nest.Invite.fromUri(intent.data)?.let {
                app.pendingInvite.value = it
                app.pendingRoute.value = it.route()
            }
            setIntent(android.content.Intent())
            return
        }
        val uri: android.net.Uri? = when (intent.action) {
            android.content.Intent.ACTION_VIEW -> intent.data
            android.content.Intent.ACTION_SEND ->
                if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM, android.net.Uri::class.java)
                else @Suppress("DEPRECATION") intent.getParcelableExtra(android.content.Intent.EXTRA_STREAM)
            else -> null
        }
        uri ?: return
        val r = com.magicconch.survival.map.GpxIO.import(app, uri)
        android.widget.Toast.makeText(this, if (r == null) getString(R.string.toast_gpx_fail) else if (r.empty) getString(R.string.toast_gpx_empty) else getString(R.string.toast_gpx_ok, r.describe(this)),
            android.widget.Toast.LENGTH_LONG).show()
        // 같은 인텐트를 다시 처리하지 않도록 비운다.
        setIntent(android.content.Intent())
    }

    override fun onResume() {
        super.onResume()
        com.magicconch.survival.ui.AppLock.onResume()
    }

    // 앱이 직접 띄운 화면(카메라·공유·파일 고르기·설정 등)에 다녀오는 것은 사용자가 앱을 떠난 것이 아니므로 잠금 유예를 준다.
    // 사진 찍기·권한 요청 같은 Activity Result 호출도 결국 startActivityForResult(intent, code, options) 로 온다.
    // 띄우지 못하면(받을 앱 없음 등) 앱을 떠나지 않았으므로 유예 표시를 바로 거둔다. 남겨 두면 다음에 홈으로 나갈 때 잠금이 늦어진다.
    override fun startActivity(intent: android.content.Intent, options: Bundle?) {
        com.magicconch.survival.ui.AppLock.onLaunchOut()
        try {
            super.startActivity(intent, options)
        } catch (t: Throwable) {
            com.magicconch.survival.ui.AppLock.onResume()
            throw t
        }
    }

    @Deprecated("Activity Result API 가 내부에서 부른다")
    @Suppress("DEPRECATION")
    override fun startActivityForResult(intent: android.content.Intent, requestCode: Int, options: Bundle?) {
        com.magicconch.survival.ui.AppLock.onLaunchOut()
        try {
            super.startActivityForResult(intent, requestCode, options)
        } catch (t: Throwable) {
            com.magicconch.survival.ui.AppLock.onResume()
            throw t
        }
    }

    override fun onStop() {
        super.onStop()
        val screenOff = !(getSystemService(POWER_SERVICE) as android.os.PowerManager).isInteractive
        com.magicconch.survival.ui.AppLock.onStop(screenOff)
    }

    override fun onStart() {
        super.onStart()
        val app = application as SurvivalApp
        com.magicconch.survival.ui.AppLock.onStart(app.prefs, strict = app.satellite.self.value.ownerRoom != null)
        // 잠금을 켜 두었으면 최근 앱 목록의 미리보기에 화면 내용이 보이지 않게 한다.
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(!com.magicconch.survival.ui.AppLock.enabled(app.prefs))
        com.magicconch.survival.beacon.BeaconService.resumeIfInterrupted(application as SurvivalApp)
        com.magicconch.survival.safety.SafetyService.resumeIfArmed(application as SurvivalApp)
        com.magicconch.survival.mesh.MeshService.resumeIfPending(application as SurvivalApp)
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        com.magicconch.survival.ui.AppLock.touched()
        return super.dispatchTouchEvent(ev)
    }

    /** 볼륨 내림 키를 화면이 쓰겠다고 등록했으면(무전 송신, 구조 신호) 음량을 바꾸지 않고 그쪽으로 넘긴다. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val handler = HardKeys.volumeDown
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && handler != null) {
            // 누르고 있으면 같은 키가 되풀이해 들어온다. 처음 한 번만 넘긴다.
            if (event.repeatCount == 0) handler(true)
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val handler = HardKeys.volumeDown
        if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN && handler != null) {
            handler(false)
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /**
     * 단색 모드. 창 전체를 밝기만 남긴 한 가지 색(암실은 빨강, 극한 효율은 초록)으로 걸러,
     * 앱이 따로 정한 색(도구 아이콘 색 등)까지 모두 그 색으로 바꾼다.
     * 따로 뜨는 창(대화상자)은 색 구성으로 같은 색이 되고, 지도는 지도 스타일에서 따로 칠한다.
     */
    private fun applyMonoFilter(variant: com.magicconch.survival.ui.DarkVariant) {
        val view = window.decorView
        val row = floatArrayOf(0.299f, 0.587f, 0.114f, 0f, 0f)
        val zero = floatArrayOf(0f, 0f, 0f, 0f, 0f)
        val rows = when (variant) {
            com.magicconch.survival.ui.DarkVariant.RED -> listOf(row, zero, zero)
            com.magicconch.survival.ui.DarkVariant.GREEN -> listOf(zero, row, zero)
            com.magicconch.survival.ui.DarkVariant.OFF -> null
        }
        if (rows != null) {
            val m = ColorMatrix(rows.flatMap { it.toList() }.toFloatArray() + floatArrayOf(0f, 0f, 0f, 1f, 0f))
            view.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(m) })
        } else {
            view.setLayerType(View.LAYER_TYPE_NONE, null)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Android 15부터는 시스템이 화면을 가장자리까지 그린다. 이전 버전도 같은 인셋을 받는다.
        if (Build.VERSION.SDK_INT < 35) WindowCompat.setDecorFitsSystemWindows(window, false)
        val app = application as SurvivalApp
        com.magicconch.survival.ui.AppLock.onCreate(app.prefs)
        // 기압 모니터링을 켜 둔 채 프로세스가 죽었다면 앱을 열 때 서비스를 다시 올린다.
        if (app.prefs.getString("baro_monitor") == "1") app.altimeter.resume()
        // 예전 적색 야간 모드("red")는 어두운 화면 + 암실 모드로 옮긴다.
        if (app.prefs.themeMode == "red") { app.prefs.darkVariant = "red"; app.prefs.themeMode = ThemeMode.DARK.key }
        // 단색 모드는 이제 완전 검정 화면이 켜져 있을 때만 적용된다. 예전에 단색 모드를 골라 둔 사람은
        // 그 모드가 검정 화면을 함께 켰으므로, 한 번만 완전 검정 화면을 켜 두어 보던 화면을 그대로 잇는다.
        if (app.prefs.getString("dark_variant_gated") == null) {
            if (app.prefs.darkVariant != "off" && app.prefs.themeMode != ThemeMode.LIGHT.key) app.power.setBlackTheme(true)
            app.prefs.putString("dark_variant_gated", "1")
        }
        AppLook.mode = ThemeMode.of(app.prefs.themeMode)
        AppLook.variant = com.magicconch.survival.ui.DarkVariant.of(app.prefs.darkVariant)
        AppLook.textScale = app.prefs.textScale
        // 이 앱에는 120Hz 가 필요한 화면이 없다. 60Hz 를 요청해 고주사율 화면에서 전기를 덜 쓴다. 시스템이 들어 주지 않을 수 있다.
        window.attributes = window.attributes.apply { preferredRefreshRate = 60f }
        // 휴대폰 설정에서 애니메이션을 꺼 둔 사람에게는 절전 때와 같이 움직임 없이 보여 준다.
        val systemNoMotion = runCatching { Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }.getOrDefault(false)
        // 프로세스가 죽었다 복원될 때는 처음 연 인텐트가 다시 들어오므로, 위젯·알림 경로를 또 열지 않는다.
        if (savedInstanceState == null) handleIncoming(app, intent)
        setContent {
            // 절전 중에는 화면 전환·눌림 물결·로딩 회전·스크롤 이동 같은 움직임을 모두 끈다.
            val saver by app.power.active.collectAsStateWithLifecycle()
            val blackTheme by app.power.blackTheme.collectAsStateWithLifecycle()
            val mode = AppLook.mode
            val light = AppLook.isLight(mode, saver)
            val black = AppLook.isBlack(mode, blackTheme, saver)
            val variant = AppLook.effectiveVariant(mode, AppLook.variant, blackTheme, saver)
            LaunchedEffect(light) {
                // 밝은 화면에서는 상태 표시줄 글자가 어두워야 보인다.
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = light
                    isAppearanceLightNavigationBars = light
                }
            }
            LaunchedEffect(variant) { applyMonoFilter(variant) }
            // 글자 크기를 하나하나 고치는 대신 글자 배율을 통째로 키운다. 휴대폰의 글자 크기 설정에 곱해진다.
            val density = LocalDensity.current
            val scaled = remember(density, AppLook.textScale) { Density(density.density, density.fontScale * AppLook.textScale) }
            CompositionLocalProvider(LocalApp provides app, LocalDensity provides scaled) {
                MagicTheme(black = black, light = light, saver = saver) {
                    MotionScope(saver || systemNoMotion) {
                        Surface(color = MaterialTheme.colorScheme.background) {
                            Root(app)
                            com.magicconch.survival.ui.SaverWarning(app)
                        }
                    }
                }
            }
        }
    }
}

/** 태블릿의 옆 레일. 탭 다섯 개 아래에 설정과 구조 신호를 두어 어느 화면에서든 한 번에 닿는다. */
@Composable
private fun AppRail(route: String?, go: (String) -> Unit) {
    val current = Tablet.railTab(route)
    NavigationRail(containerColor = MaterialTheme.colorScheme.surface, windowInsets = WindowInsets(0, 0, 0, 0)) {
        tabs.forEach { t ->
            NavigationRailItem(
                selected = current == t.route, onClick = { go(t.route) },
                icon = { Icon(t.icon, stringResource(t.label)) }, label = { Text(stringResource(t.label), maxLines = 1) },
                modifier = t.tour?.let { Modifier.tourTarget(it) } ?: Modifier,
                colors = NavigationRailItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.surfaceVariant),
            )
        }
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { go("settings") }) { Icon(Icons.Default.Settings, stringResource(R.string.hm_settings_cd)) }
        FilledIconButton(
            onClick = { go("tool/sos") },
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = Sos, contentColor = Color.White),
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp).size(52.dp),
        ) { Icon(Icons.Default.Sos, stringResource(R.string.hm_sos_action)) }
    }
}

/** 대화방 목록과 고른 대화를 나란히 둔다. [initial] 은 처음에 펼쳐 둘 방(목록만 열었으면 null). */
@Composable
private fun MeshSplit(initial: String?, go: (String) -> Unit, onBack: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf(initial) }
    ListDetail(
        list = {
            com.magicconch.survival.ui.MeshHomeScreen(
                onOpenRoom = { selected = it },
                onOpenPair = { go("mesh/pair") },
                onOpenFriends = { go("mesh/friends") },
                onBack = onBack,
            )
        },
        // 방마다 입력 중인 글과 검색 상태가 따로 있어야 하므로 방이 바뀌면 화면을 새로 만든다.
        detail = selected?.let { id ->
            { key(id) { com.magicconch.survival.ui.MeshRoomScreen(id, onBack = { selected = null }, onOpenWalkie = { go("tool/walkie") }) } }
        },
        empty = stringResource(R.string.ms_chats),
        // 대화방 목록은 방 이름·마지막 글·시각이 한 줄에 들어가야 해서 기본 목록 폭보다 넓게 둔다.
        listWidth = (androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp * 0.4f).dp.coerceIn(420.dp, 520.dp),
    )
}

/** 가이드 목록과 고른 문서를 나란히 둔다. */
@Composable
private fun LibrarySplit(onNav: (String) -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var section by rememberSaveable { mutableStateOf<Int?>(null) }
    var chunk by rememberSaveable { mutableStateOf<Long?>(null) }
    var fieldGuide by rememberSaveable { mutableStateOf(false) }
    androidx.activity.compose.BackHandler(enabled = selected != null || fieldGuide) { if (fieldGuide) fieldGuide = false else selected = null }
    if (fieldGuide) {
        ToolFrame({ fieldGuide = false }) { com.magicconch.survival.tools.FieldGuideScreen() }
        return
    }
    ListDetail(
        list = { LibraryScreen(onOpen = { target -> selected = target.id; section = target.section; chunk = target.chunk }, onNav = onNav,
            listHandlesBack = selected == null, onScopeChanged = { selected = null }, onFieldGuide = { selected = null; fieldGuide = true }) },
        detail = selected?.let { id -> { key(id, section, chunk) {
            ArticleScreen(id, onBack = { selected = null }, onAsk = {}, initialSection = section, initialChunk = chunk)
        } } },
        empty = stringResource(R.string.hm_lib_title),
    )
}

private const val TERRAIN_FORM = "terrain.coordinate.form"
private const val TERRAIN_SELECTION = "terrain.coordinate.selection"

@Composable
private fun TerrainAwareMap(entry: androidx.navigation.NavBackStackEntry, startTerrain: Boolean, go: (String) -> Unit, onExit: (() -> Unit)? = null) {
    val selection by entry.savedStateHandle.getStateFlow<DoubleArray?>(TERRAIN_SELECTION, null).collectAsStateWithLifecycle()
    val values = selection
    val origin = values?.let { com.magicconch.survival.map.LatLong(it[1], it[2]) }
    val target = values?.takeIf { it.size == 5 }?.let { com.magicconch.survival.map.LatLong(it[3], it[4]) }
    MapScreen(
        onOpenSettings = { go("settings/data/maps") }, onOpenCompass = { go("tool/compass") },
        teamRoomId = entry.arguments?.getString("room"),
        startTerrain = startTerrain, onTerrainExit = onExit, terrainOrigin = origin, terrainTarget = target,
        terrainThreshold = values?.firstOrNull() ?: 30.0,
        onTerrainCoordinates = { form ->
            entry.savedStateHandle[TERRAIN_FORM] = form
            go("tool/terrain/coordinates")
        },
        onTerrainSeedConsumed = { entry.savedStateHandle.set<DoubleArray?>(TERRAIN_SELECTION, null) },
    )
}

@Composable
private fun Root(app: SurvivalApp) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val activity = LocalActivity.current
    // 구조 신호와 심폐소생술 화면에 있는 동안만 잠금 화면 위에 보인다. 다른 화면으로 가면 잠금이 다시 가린다.
    LaunchedEffect(route) { if (route != null) activity?.setShowWhenLocked(isUrgentRoute(route)) }
    val back: () -> Unit = { nav.popBackStack() }
    var accepted by remember { mutableStateOf(app.prefs.disclaimerAccepted) }
    val reduceMotion = LocalReduceMotion.current

    fun go(r: String) {
        // 지금 보는 화면을 다시 누르면 아무것도 하지 않는다. 그대로 이동하면 popUpTo·saveState 때문에 같은 화면이 새로 만들어져 깜빡이고 스크롤·입력이 사라진다.
        if (nav.currentDestination?.route == r) return
        // 태블릿의 옆 레일은 탭이 아닌 화면에서도 눌린다. 그때 쌓인 화면까지 저장하면 나중에 홈을 눌렀을 때 그 화면이 되살아나므로 탭에서 떠날 때만 저장한다.
        val fromTab = tabs.any { it.route == route }
        nav.navigate(r) {
            if (tabs.any { it.route == r }) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = fromTab }
                launchSingleTop = true
                // 홈은 맨 아래 화면이라 되살릴 위쪽 화면이 없다. 그런데 내비게이션은 popUpTo(홈) 으로 저장한 다른 탭의 화면을
                // 홈 이름으로도 묶어 두어, 홈을 처음 떠난 길이 탭이 아니었다면(대시보드에서 무전·대화방을 연 뒤 옆 레일로 도구 탭으로 가는 등)
                // 홈을 누를 때 그 탭이 되살아나 도구 탭으로 가 버린다. 홈으로 갈 때는 되살리지 않는다.
                restoreState = r != "home"
            }
        }
    }

    val pendingRoute by app.pendingRoute.collectAsStateWithLifecycle()
    LaunchedEffect(pendingRoute, accepted) {
        val target = pendingRoute
        if (target != null && accepted) {
            app.pendingRoute.value = null
            // 위젯·바로가기·알림으로 연 심폐소생술은 누르는 단계 없이 바로 박자를 시작한다.
            if (route != target) go(if (target == "tool/cpr") CPR_AUTO else target)
        }
    }

    // 첫 실행 안내. 사용 전 안내를 확인한 직후 한 번 시작하고, 끝내기 전에 앱이 꺼졌으면 다음에 열 때 처음부터 다시 보여 준다.
    // 이미 쓰던 사람에게는 저절로 띄우지 않는다(설정에서 다시 볼 수 있다).
    LaunchedEffect(accepted) { if (accepted && app.prefs.tourPending && !Tour.active) Tour.start() }
    // 설정에서 다시 보기를 누르면 안내가 짚을 홈으로 먼저 간다.
    LaunchedEffect(Tour.homeRequested, route) {
        if (Tour.homeRequested && route != null) {
            Tour.homeRequested = false
            if (route != "home") go("home")
        }
    }
    // 설정의 '홈 구성'에서 홈에서 편집하기를 누르면 편집 모드로 홈에 간다.
    LaunchedEffect(com.magicconch.survival.ui.HomeEdit.homeRequested, route) {
        if (com.magicconch.survival.ui.HomeEdit.homeRequested && route != null) {
            com.magicconch.survival.ui.HomeEdit.homeRequested = false
            if (route != "home") go("home")
        }
    }

    // 태블릿에서는 하단 탭 대신 옆 레일을 쓴다. 레일은 탭이 아닌 화면에서도 남아 어디서든 한 번에 다른 탭·설정·구조 신호로 간다.
    val wide = isWideScreen()
    val twoPane = isTwoPaneScreen()
    val showRail = wide && !Tablet.hidesRail(route) && !isUrgentRoute(route)
    com.magicconch.survival.ui.DisasterTypeDialog()
    val drawingInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = drawingInsets,
        bottomBar = {
            if (!wide && tabs.any { it.route == route }) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    windowInsets = drawingInsets.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                ) {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = route == t.route, onClick = { go(t.route) },
                            icon = { Icon(t.icon, stringResource(t.label)) }, label = { Text(stringResource(t.label)) },
                            modifier = t.tour?.let { Modifier.tourTarget(it) } ?: Modifier,
                            colors = NavigationBarItemDefaults.colors(
                                // 바탕이 모두 검정인 화면에서는 고른 탭이 보이도록 글자색을 옅게 깐다.
                                indicatorColor = MaterialTheme.colorScheme.surfaceVariant.takeIf { it != Color.Black }
                                    ?: MaterialTheme.colorScheme.primary.copy(alpha = 0.3f),
                            ),
                        )
                    }
                }
            }
        },
    ) { pad ->
        Row(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad)) {
        if (showRail) AppRail(route) { r -> if (r != route && !(r == "settings" && route?.startsWith("settings") == true)) go(r) }
        // 화면 내용이 제 영역 밖으로 그려져 옆 레일을 덮지 않게 잘라 둔다.
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds()) {
        // 기본 전환은 0.15초 페이드다. 급할 때 화면이 바뀌기를 기다리지 않게 짧게 둔다. 하단 탭끼리는 전환 없이 바로 바꾼다.
        // 절전 중에도 전환 없이 바로 바꾼다. 뒤로 가기 전환도 그대로 따른다.
        // None 으로 두면 NavHost 가 전환을 마칠 때까지 떠나는 화면을 그대로 그려 두 화면이 잠깐 겹쳐 보인다.
        // 그래서 절전 중에는 snap 으로 떠나는 화면을 첫 프레임에 바로 투명하게 만든다.
        // 길을 따로 받지 않는 도구 화면도 다른 화면(외부 데이터 등)으로 갈 수 있게 한다.
        val journeyModel: com.magicconch.survival.journey.JourneyModel = androidx.lifecycle.viewmodel.compose.viewModel()
        CompositionLocalProvider(com.magicconch.survival.ui.LocalNav provides { r: String -> go(r) },
            com.magicconch.survival.journey.LocalJourney provides journeyModel) {
        NavHost(
            nav, startDestination = "home",
            enterTransition = { if (reduceMotion || tabSwitch(initialState.destination.route, targetState.destination.route)) fadeIn(snap()) else fadeIn(tween(150)) },
            exitTransition = { if (reduceMotion || tabSwitch(initialState.destination.route, targetState.destination.route)) fadeOut(snap()) else fadeOut(tween(150)) },
        ) {
            composable("home") {
                HomeScreen(onNav = { go(it) }, onAsk = { q ->
                    app.pendingChatQuestion.value = q
                    go("chat")
                })
            }
            composable("situation/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                // 상황 화면에서 고른 심폐소생술 박자는 급한 경우이므로 바로 시작한다.
                ReadableWidth { com.magicconch.survival.ui.SituationScreen(it.arguments?.getString("id").orEmpty(), onNav = { r -> go(if (r == "tool/cpr") CPR_AUTO else r) }, onBack = { nav.popBackStack() }) }
            }
            composable("guide/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                ReadableWidth { com.magicconch.survival.ui.DisasterGuideScreen(it.arguments?.getString("id").orEmpty(), onOpenArticle = { a -> go("article/$a") }, onBack = { nav.popBackStack() }) }
            }
            composable("locate") {
                ReadableWidth { com.magicconch.survival.ui.LocateScreen(onOpenArticle = { a -> go("article/$a") }, onBack = { nav.popBackStack() }) }
            }
            composable("chat") {
                ReadableWidth {
                    ChatScreen(onOpenArticle = { go("article/$it") }, onOpenSettings = { go("settings/ai/model") }, onOpenSupplies = { go("tool/supplies") })
                }
            }
            composable("library") {
                // 넓은 화면에서는 목록 옆에 문서를 바로 펼친다.
                if (twoPane) LibrarySplit(onNav = { go(it) }) else ReadableWidth {
                    LibraryScreen(onOpen = { target ->
                        go("article/${target.id}?section=${target.section ?: -1}&chunk=${target.chunk ?: -1L}")
                    }, onNav = { go(it) })
                }
            }
            composable("map") { TerrainAwareMap(it, false, ::go) }
            composable("tools") { ToolsHub(onNav = { go(it) }) }
            composable("settings") { ReadableWidth { SettingsScreen(onBack = { nav.popBackStack() }, onOpenTransfer = { nav.navigate("transfer") }) } }
            // 지도 없음·모델 없음 넛지에서 해당 소메뉴로 바로 들어온다.
            composable("settings/{page}", arguments = listOf(navArgument("page") { type = NavType.StringType })) {
                ReadableWidth { SettingsScreen(onBack = { nav.popBackStack() }, onOpenTransfer = { nav.navigate("transfer") }, startPage = it.arguments?.getString("page")) }
            }
            // 받을 것이 없는 화면에서 외부 데이터의 그 항목을 짚어 연다("settings/data/fieldguide" 등).
            composable("settings/{page}/{focus}", arguments = listOf(navArgument("page") { type = NavType.StringType }, navArgument("focus") { type = NavType.StringType })) {
                ReadableWidth {
                    SettingsScreen(
                        onBack = { nav.popBackStack() }, onOpenTransfer = { nav.navigate("transfer") },
                        startPage = it.arguments?.getString("page"), startFocus = it.arguments?.getString("focus"),
                    )
                }
            }
            composable("transfer") { ReadableWidth { com.magicconch.survival.ui.TransferScreen(onBack = { nav.popBackStack() }) } }
            composable("article/{id}?section={section}&chunk={chunk}", arguments = listOf(
                navArgument("id") { type = NavType.StringType },
                navArgument("section") { type = NavType.IntType; defaultValue = -1 },
                navArgument("chunk") { type = NavType.LongType; defaultValue = -1L },
            )) {
                ReadableWidth {
                    ArticleScreen(it.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }, onAsk = {},
                        initialSection = it.arguments?.getInt("section")?.takeIf { n -> n >= 0 },
                        initialChunk = it.arguments?.getLong("chunk")?.takeIf { n -> n >= 0 })
                }
            }
            composable("tool/optimize") { ToolFrame(back) { com.magicconch.survival.tools.AppOptimizeScreen() } }
            composable("tool/sky") { ToolFrame(back) { com.magicconch.survival.tools.SkyScreen(onOpenArticle = { go("article/$it") }) } }
            composable("tool/calc") { ToolFrame(back) { com.magicconch.survival.tools.CalculatorsScreen() } }
            composable("tool/phrases") { ToolFrame(back) { com.magicconch.survival.tools.PhrasesScreen() } }
            composable("tool/training") {
                ToolFrame(back) { com.magicconch.survival.tools.TrainingScreen(onOpenArticle = { go("article/$it") }, onOpenDrill = { go("tool/drill") }) }
            }
            composable("tool/family") { ToolFrame(back) { com.magicconch.survival.tools.FamilyPlanScreen(onNav = ::go) } }
            composable("tool/family/map") {
                ToolFrame(back) {
                    com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_family))
                    TerrainAwareMap(it, false, ::go)
                }
            }
            composable("tool/drill") { ToolFrame(back) { com.magicconch.survival.tools.DisasterDrillScreen(onNav = ::go) } }
            composable("tool/drill/map") {
                ToolFrame(back) {
                    com.magicconch.survival.ui.ToolTitle(stringResource(R.string.tool_drill))
                    TerrainAwareMap(it, false, ::go)
                }
            }
            composable("tool/compass") { ToolFrame(back) { CompassScreen(onPickOnMap = { go("map") }, onOpenLandNav = { go("tool/landnav") }) } }
            composable("tool/journey") {
                ToolFrame(back, wide = true) {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = androidx.compose.ui.Alignment.TopCenter,
                    ) {
                        val width = if (journeyModel.editing) 760.dp else 1120.dp
                        Box(Modifier.widthIn(max = width)) {
                            com.magicconch.survival.journey.JourneyScreen(journeyModel, ::go)
                        }
                    }
                }
            }
            composable("tool/journey/map") { e ->
                ToolFrame(back, wide = true) {
                    com.magicconch.survival.ui.ToolTitle(stringResource(R.string.jy_title))
                    MapScreen(onOpenSettings = { go("settings/data/maps") }, onOpenCompass = { go("tool/compass") },
                        onTerrainCoordinates = { form ->
                            e.savedStateHandle[TERRAIN_FORM] = form
                            go("tool/terrain/coordinates")
                        }, journeyBack = back)
                }
            }
            composable("tool/network") { ToolFrame(back) { com.magicconch.survival.mesh.NetworkScreen() } }
            composable("tool/diagnostics") { ToolFrame(back) { com.magicconch.survival.tools.DeviceChecks(::go) } }
            composable("tool/team") { ToolFrame(back) { com.magicconch.survival.tools.TeamScreen(onNav = ::go) } }
            composable("tool/team/map?room={room}", arguments = listOf(
                navArgument("room") { type = NavType.StringType; nullable = true; defaultValue = null }
            )) { e ->
                ToolFrame(back) {
                    com.magicconch.survival.ui.ToolTitle(stringResource(R.string.team_title))
                    TerrainAwareMap(e, false, ::go)
                }
            }
            composable("tool/board") { ToolFrame(back) { com.magicconch.survival.tools.SituationBoardScreen() } }
            composable("tool/ranging") { ToolFrame(back) { com.magicconch.survival.ranging.CooperativeRangingScreen() } }
            composable("tool/acoustic") { ToolFrame(back) { com.magicconch.survival.tools.AcousticModemScreen() } }
            composable("tool/terrain") { TerrainAwareMap(it, true, ::go, back) }
            composable("tool/terrain/coordinates") {
                ToolFrame(back) {
                    val form = nav.previousBackStackEntry?.savedStateHandle?.get<DoubleArray>(TERRAIN_FORM)
                    com.magicconch.survival.tools.TerrainAnalysisScreen(form) { origin, target, threshold ->
                        val values = doubleArrayOf(threshold, origin.lat, origin.lon)
                        nav.previousBackStackEntry?.savedStateHandle?.set(TERRAIN_SELECTION,
                            if (target == null) values else values + doubleArrayOf(target.lat, target.lon))
                        nav.popBackStack()
                    }
                }
            }
            composable("tool/gnss") { ToolFrame(back) { com.magicconch.survival.tools.GnssIntegrityScreen { go("tool/compass") } } }
            composable("tool/landnav") { ToolFrame(back) { com.magicconch.survival.tools.LandNavScreen(onOpenCompass = { if (!nav.popBackStack("tool/compass", false)) go("tool/compass") }) } }
            composable("tool/sos") { ToolFrame(back) { SosScreen() } }
            // 모스 수신 화면은 원본 배치를 그대로 두므로 뒤로 버튼 줄을 얹지 않는다.
            composable("tool/morse") { com.magicconch.survival.tools.MorseReceiverScreen() }
            composable("tool/beacon") { ToolFrame(back) { com.magicconch.survival.ui.BeaconScreen(onFind = { go("tool/find/$it") }) } }
            composable("tool/find/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                ToolFrame(back) { com.magicconch.survival.ui.FindScreen(it.arguments?.getString("id").orEmpty()) }
            }
            composable("tool/radar") { ToolFrame(back) { com.magicconch.survival.ui.RadarScreen(onOpenMesh = { go("tool/mesh") }) } }
            composable(
                "tool/cpr?auto={auto}",
                arguments = listOf(navArgument("auto") { type = NavType.BoolType; defaultValue = false }),
            ) { ToolFrame(back) { CprScreen(autoStart = it.arguments?.getBoolean("auto") == true) } }
            composable("tool/pulse") { ToolFrame(back) { com.magicconch.survival.tools.PulseScreen() } }
            composable("tool/checklist") { ToolFrame(back) { ChecklistScreen(onOpenFamily = { go("tool/family") }) } }
            composable("tool/timer") { ToolFrame(back) { TimerScreen() } }
            composable("tool/altimeter") { ToolFrame(back) { AltimeterScreen() } }
            composable("tool/radio") { ToolFrame(back) { RadioScreen() } }
            composable("tool/supplies?query={query}", arguments = listOf(navArgument("query") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                ToolFrame(back) {
                    com.magicconch.survival.tools.SuppliesScreen(
                        onOpenFormula = { go("tool/supplies/formula") }, initialQuery = it.arguments?.getString("query").orEmpty(),
                    )
                }
            }
            composable("tool/supplies/view/{filter}", arguments = listOf(navArgument("filter") { type = NavType.StringType })) {
                val (cat, status) = com.magicconch.survival.tools.SupplyFilter.parse(it.arguments?.getString("filter"))
                ToolFrame(back) { com.magicconch.survival.tools.SuppliesScreen(onOpenFormula = { go("tool/supplies/formula") }, initialCategory = cat, initialStatus = status) }
            }
            composable("tool/supplies/formula") { ToolFrame(back) { com.magicconch.survival.tools.SupplyFormulaScreen() } }
            composable("tool/drugs?id={id}", arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                ToolFrame(back) { com.magicconch.survival.tools.DrugSearchScreen(initialDrugId = it.arguments?.getString("id")) }
            }
            composable("tool/fieldguide?id={id}", arguments = listOf(navArgument("id") { type = NavType.StringType; nullable = true; defaultValue = null })) {
                ToolFrame(back) { com.magicconch.survival.tools.FieldGuideScreen(initialSpeciesKey = it.arguments?.getString("id")) }
            }
            composable("tool/medical") { ToolFrame(back) { com.magicconch.survival.tools.MedicalScreen(onOpenDrugs = { go("tool/drugs") }) } }
            composable("tool/checkin") { ToolFrame(back) { com.magicconch.survival.safety.CheckInScreen(onOpenBeacon = { go("tool/beacon") }) } }
            composable("tool/readiness") { ToolFrame(back) { com.magicconch.survival.tools.ReadinessScreen(onNav = { go(it) }) } }
            composable("tool/games") { ToolFrame(back) { com.magicconch.survival.game.GamesHub(onOpen = { go(it) }) } }
            composable(
                "tool/games/{id}?mode={mode}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType },
                    navArgument("mode") { type = NavType.StringType; defaultValue = "multi" },
                ),
            ) {
                com.magicconch.survival.game.GameRoute(
                    it.arguments?.getString("id").orEmpty(),
                    com.magicconch.survival.game.PlayMode.of(it.arguments?.getString("mode")),
                    onBack = { nav.popBackStack() },
                )
            }
            composable("tool/diary") {
                ToolFrame(back) {
                    com.magicconch.survival.diary.DiaryScreen(
                        onWrite = { date -> go("tool/diary/write?date=$date") },
                        onEdit = { id -> go("tool/diary/write?id=$id") },
                    )
                }
            }
            composable(
                "tool/diary/write?id={id}&date={date}",
                arguments = listOf(
                    navArgument("id") { type = NavType.StringType; defaultValue = "" },
                    navArgument("date") { type = NavType.StringType; defaultValue = "" },
                ),
            ) {
                ReadableWidth {
                    com.magicconch.survival.diary.DiaryWriteScreen(
                        entryId = it.arguments?.getString("id").orEmpty(),
                        dateArg = it.arguments?.getString("date").orEmpty(),
                        onDone = { nav.popBackStack() },
                    )
                }
            }
            composable("tool/mesh") {
                // 넓은 화면에서는 대화방 목록 옆에 고른 대화를 바로 펼친다.
                if (twoPane) MeshSplit(null, go = { r -> go(r) }, onBack = back)
                else ReadableWidth {
                    com.magicconch.survival.ui.MeshHomeScreen(
                        onOpenRoom = { go("mesh/room/$it") },
                        onOpenPair = { go("mesh/pair") },
                        onOpenFriends = { go("mesh/friends") },
                        onBack = { nav.popBackStack() },
                    )
                }
            }
            composable("mesh/friends") {
                ReadableWidth {
                    com.magicconch.survival.ui.MeshFriendsScreen(
                        onOpenRoom = { go("mesh/room/$it") },
                        onOpenPair = { go("mesh/pair") },
                        onBack = { nav.popBackStack() },
                    )
                }
            }
            composable("mesh/pair_device/{role}", arguments = listOf(navArgument("role") { type = NavType.StringType })) {
                val purpose = if (it.arguments?.getString("role") == "self") com.magicconch.survival.ui.PairPurpose.HELPER_SELF else com.magicconch.survival.ui.PairPurpose.HELPER_OWNER
                ReadableWidth {
                    com.magicconch.survival.ui.MeshPairScreen(onBack = { nav.popBackStack() }, onOpenRoom = { nav.popBackStack() }, purpose = purpose)
                }
            }
            composable("mesh/pair") {
                ReadableWidth {
                    com.magicconch.survival.ui.MeshPairScreen(
                        onBack = { nav.popBackStack() },
                        onOpenRoom = { id ->
                            nav.popBackStack()
                            go("mesh/room/$id")
                        },
                    )
                }
            }
            composable("mesh/room/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                val id = it.arguments?.getString("id").orEmpty()
                if (twoPane) MeshSplit(id, go = { r -> go(r) }, onBack = back)
                else ReadableWidth {
                    com.magicconch.survival.ui.MeshRoomScreen(
                        id,
                        onBack = { nav.popBackStack() },
                        onOpenWalkie = { go("tool/walkie") },
                    )
                }
            }
            composable("tool/walkie") { ToolFrame(back) { com.magicconch.survival.walkie.WalkieScreen() } }
            composable("tool/satellite") {
                ToolFrame(back) { com.magicconch.survival.satellite.SatelliteScreen(onOpenPair = { asOwner -> go("mesh/pair_device/" + if (asOwner) "owner" else "self") }) }
            }
        }
        }
        // 무전 화면에는 큰 송신 버튼이 있으므로 겹쳐 보이지 않게 한다.
        if (route != "tool/walkie") com.magicconch.survival.walkie.WalkieOverlay(onOpen = { go("tool/walkie") })
        // 라디오 화면에는 같은 조작 버튼이 있다.
        com.magicconch.survival.tools.RadioOverlay(
            hidden = route == "tool/radio",
            // 구조 신호 버튼을 가리면 안 되므로 홈에서는 그 위로, 무전 위젯이 떠 있으면 그 위로 올린다. 태블릿 홈에서는 구조 신호가 왼쪽 단에 있어 겹치지 않는다.
            lift = (if (route == "home" && !wide) 150 else 0).dp +
                (if (route != "tool/walkie" && com.magicconch.survival.walkie.WalkieEngine.role != com.magicconch.survival.walkie.WalkieEngine.Role.IDLE) 76 else 0).dp,
            onOpen = { go("tool/radio") },
        )
        }
        }
    }

    // 안내는 홈 화면의 요소를 짚으므로 홈에서만 보인다. 알림·위젯으로 다른 화면(구조 신호 등)이 열리면 비켜 있다가 홈으로 돌아오면 잇는다.
    if (Tour.active && accepted && route == "home" && !com.magicconch.survival.ui.AppLock.locked) {
        TourOverlay(onFinish = { app.prefs.tourPending = false; Tour.stop() })
    }

    // 위성 기기는 화면을 켠 채 놓아 두므로, 아무도 만지지 않으면 앞에 떠 있어도 잠근다.
    val satSelf by app.satellite.self.collectAsStateWithLifecycle()
    val isSatellite = satSelf.ownerRoom != null
    LaunchedEffect(isSatellite) {
        while (isSatellite) {
            com.magicconch.survival.ui.AppLock.lockIfIdle(app.prefs)
            kotlinx.coroutines.delay(5_000)
        }
    }

    // 잠겨 있어도 구조 신호·심폐소생술 화면은 가리지 않는다. 다른 화면으로 가면 잠금이 다시 가린다.
    // 주인이 위성의 화면 SOS 를 켜면 그 깜빡임도 가리지 않는다(끄면 잠금이 다시 가린다).
    val satFlash = route == "tool/satellite" && com.magicconch.survival.tools.SosSignal.screen != null
    if (com.magicconch.survival.ui.AppLock.locked && !isUrgentRoute(route) && !satFlash) {
        com.magicconch.survival.ui.LockScreen(
            note = if (isSatellite) stringResource(R.string.lock_satellite_note, satSelf.ownerName) else null,
            onEmergency = { go(if (it == "tool/cpr") CPR_AUTO else it) },
        )
    }

    if (!accepted) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.disc_title)) },
            text = { Text(stringResource(R.string.disc_body)) },
            confirmButton = { TextButton(onClick = { app.prefs.disclaimerAccepted = true; app.prefs.tourPending = true; accepted = true }) { Text(stringResource(R.string.disc_ok)) } },
        )
    }
}

