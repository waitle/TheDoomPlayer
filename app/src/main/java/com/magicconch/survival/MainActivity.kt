package com.magicconch.survival

import android.os.Bundle; import androidx.activity.ComponentActivity; import androidx.activity.compose.setContent; import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding; import androidx.compose.material.icons.Icons; import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*; import androidx.compose.runtime.*; import androidx.compose.ui.Modifier; import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.*; import com.magicconch.survival.tools.*; import com.magicconch.survival.ui.*

private val tabs = listOf("home" to "홈", "chat" to "AI", "library" to "가이드", "map" to "지도", "tools" to "도구")
private val tabIcons = listOf(Icons.Default.Home, Icons.Default.Chat, Icons.Default.MenuBook, Icons.Default.Map, Icons.Default.Build)

private val toolScreens: Map<String, @Composable () -> Unit> = mapOf(
    "compass" to @Composable { CompassScreen() }, "sos" to @Composable { SosScreen() }, "cpr" to @Composable { CprScreen() },
    "checklist" to @Composable { ChecklistScreen() }, "timer" to @Composable { TimerScreen() },
)

private const val DISCLAIMER = "매직 소라는 통신이 어려운 상황을 돕는 참고 도구입니다.\n\n" +
    "• 위급하면 가장 먼저 119(바다는 122)에 신고하세요.\n• 내장 가이드와 AI 답변은 일반 정보이며 의사·구조대를 대체하지 않습니다. AI는 틀릴 수 있습니다.\n" +
    "• GPS·지도·나침반은 오차가 있습니다. 한 가지 도구에만 의존하지 마세요.\n• AI 모델과 지도는 한 번 인터넷으로 받아 두어야 오프라인에서 쓸 수 있습니다."

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as SurvivalApp
        setContent { CompositionLocalProvider(LocalApp provides app) { MagicTheme { Surface(color = MaterialTheme.colorScheme.background) { Root(app) } } } }
    }
}

@Composable
private fun Root(app: SurvivalApp) {
    val nav = rememberNavController()
    val route = nav.currentBackStackEntryAsState().value?.destination?.route
    var accepted by remember { mutableStateOf(app.prefs.disclaimerAccepted) }
    fun go(r: String) = nav.navigate(r) {
        if (tabs.any { it.first == r }) {
            popUpTo(nav.graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    }
    val article: (String) -> Unit = { go("article/$it") }
    val back: () -> Unit = { nav.popBackStack() }
    val screens: Map<String, @Composable () -> Unit> = remember(nav) { mapOf(
        "home" to @Composable { HomeScreen(onOpenArticle = article, onNav = ::go) },
        "chat" to @Composable { ChatScreen(onOpenArticle = article, onOpenSettings = { go("settings") }) },
        "library" to @Composable { LibraryScreen(onOpen = article) },
        "map" to @Composable { MapScreen(onOpenSettings = { go("settings") }) },
        "tools" to @Composable { ToolsHub(onNav = ::go) },
        "settings" to @Composable { SettingsScreen(onBack = back) },
    ) + toolScreens.mapKeys { "tool/${it.key}" } }
    Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
        if (tabs.any { it.first == route }) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
            tabs.forEachIndexed { i, (r, label) ->
                NavigationBarItem(route == r, { go(r) }, { Icon(tabIcons[i], label) }, label = { Text(label) },
                    colors = NavigationBarItemDefaults.colors(indicatorColor = MaterialTheme.colorScheme.surfaceVariant))
            }
        }
    }) { pad ->
        NavHost(nav, startDestination = "home", modifier = Modifier.padding(pad)) {
            screens.forEach { (r, screen) -> composable(r) { screen() } }
            composable("article/{id}") { ArticleScreen(it.arguments?.getString("id").orEmpty(), onBack = back) }
        }
    }
    if (!accepted) AlertDialog({}, { TextButton({ app.prefs.disclaimerAccepted = true; accepted = true }) { Text("확인하고 시작") } },
        title = { Text("사용 전 안내") }, text = { Text(DISCLAIMER) })
}
