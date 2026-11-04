package com.magicconch.survival

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.MaterialTheme
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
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
import com.magicconch.survival.ui.MagicTheme
import com.magicconch.survival.ui.MapScreen
import com.magicconch.survival.ui.SettingsScreen

private data class Tab(val route: String, val label: String, val icon: ImageVector)

private val tabs = listOf(
    Tab("home", "홈", Icons.Default.Home),
    Tab("chat", "AI", Icons.Default.Chat),
    Tab("library", "가이드", Icons.Default.MenuBook),
    Tab("map", "지도", Icons.Default.Map),
    Tab("tools", "도구", Icons.Default.Build),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as SurvivalApp
        setContent {
            CompositionLocalProvider(LocalApp provides app) {
                MagicTheme { Surface(color = MaterialTheme.colorScheme.background) { Root(app) } }
            }
        }
    }
}

@Composable
private fun Root(app: SurvivalApp) {
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    var accepted by remember { mutableStateOf(app.prefs.disclaimerAccepted) }

    fun go(r: String) {
        nav.navigate(r) {
            if (tabs.any { it.route == r }) {
                popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (tabs.any { it.route == route }) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    tabs.forEach { t ->
                        NavigationBarItem(
                            selected = route == t.route, onClick = { go(t.route) },
                            icon = { Icon(t.icon, t.label) }, label = { Text(t.label) },
                            colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.surfaceVariant),
                        )
                    }
                }
            }
        },
    ) { pad ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad)) {
            composable("home") { HomeScreen(onOpenArticle = { go("article/$it") }, onNav = { go(it) }) }
            composable("chat") { ChatScreen(onOpenArticle = { go("article/$it") }, onOpenSettings = { go("settings") }) }
            composable("library") { LibraryScreen(onOpen = { go("article/$it") }) }
            composable("map") { MapScreen(onOpenSettings = { go("settings") }) }
            composable("tools") { ToolsHub(onNav = { go(it) }) }
            composable("settings") { SettingsScreen(onBack = { nav.popBackStack() }) }
            composable("article/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                ArticleScreen(it.arguments?.getString("id").orEmpty(), onBack = { nav.popBackStack() }, onAsk = {})
            }
            composable("tool/compass") { CompassScreen() }
            composable("tool/sos") { SosScreen() }
            composable("tool/cpr") { CprScreen() }
            composable("tool/checklist") { ChecklistScreen() }
            composable("tool/timer") { TimerScreen() }
        }
    }

    if (!accepted) {
        AlertDialog(
            onDismissRequest = {},
            title = { Text("사용 전 안내") },
            text = {
                Text(
                    "매직 소라는 통신이 어려운 상황을 돕는 참고 도구입니다.\n\n" +
                        "• 위급하면 가장 먼저 119(바다는 122)에 신고하세요.\n" +
                        "• 내장 가이드와 AI 답변은 일반 정보이며 의사·구조대를 대체하지 않습니다. AI는 틀릴 수 있습니다.\n" +
                        "• GPS·지도·나침반은 오차가 있습니다. 한 가지 도구에만 의존하지 마세요.\n" +
                        "• AI 모델과 지도는 한 번 인터넷으로 받아 두어야 오프라인에서 쓸 수 있습니다.",
                )
            },
            confirmButton = { TextButton(onClick = { app.prefs.disclaimerAccepted = true; accepted = true }) { Text("확인하고 시작") } },
        )
    }
}

