package com.magicconch.survival.ui

import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val SosDark = Color(0xFFE53935)
private val AmberDark = Color(0xFFF2C14E)
private val MossDark = Color(0xFF7BC47F)
private val SkyDark = Color(0xFF64B5F6)

// 밝은 화면에서는 같은 색이 흰 바탕에 묻히므로 글자로 읽을 수 있을 만큼 어두운 값을 쓴다.
// 극한 효율(초록)·암실(빨강) 모드에서는 모든 강조색이 그 한 가지 색의 밝기 차이로만 남는다.
val Sos: Color get() = AppLook.monoHue?.let { monoShade(it, 1f) } ?: if (AppLook.light) Color(0xFFC62828) else SosDark
val Amber: Color get() = AppLook.monoHue?.let { monoShade(it, 0.9f) } ?: if (AppLook.light) Color(0xFF8A5A00) else AmberDark
val Moss: Color get() = AppLook.monoHue?.let { monoShade(it, 0.75f) } ?: if (AppLook.light) Color(0xFF256B2B) else MossDark
val Sky: Color get() = AppLook.monoHue?.let { monoShade(it, 0.8f) } ?: if (AppLook.light) Color(0xFF0D5FA8) else SkyDark

/** 단색 모드의 기본 색. 초록은 극한 효율, 빨강은 암실. */
val MonoGreen = Color(0xFF00E05A)
val MonoRed = Color(0xFFFF2A1A)

/** 단색 [hue] 를 [k] 배 밝기로. 알파는 그대로 둔다. */
fun monoShade(hue: Color, k: Float): Color = Color(hue.red * k, hue.green * k, hue.blue * k, hue.alpha)

/** 단색 모드의 색 구성. 바탕은 모두 검정이고, 글자·아이콘·선은 [hue] 한 가지 색의 밝기만 다르다. */
private fun monoScheme(hue: Color) = darkColorScheme(
    primary = hue,
    onPrimary = Color.Black,
    primaryContainer = Color.Black,
    onPrimaryContainer = hue,
    secondary = monoShade(hue, 0.85f),
    onSecondary = Color.Black,
    secondaryContainer = Color.Black,
    onSecondaryContainer = hue,
    tertiary = monoShade(hue, 0.8f),
    onTertiary = Color.Black,
    tertiaryContainer = Color.Black,
    onTertiaryContainer = hue,
    background = Color.Black,
    onBackground = hue,
    surface = Color.Black,
    onSurface = hue,
    surfaceVariant = Color.Black,
    onSurfaceVariant = monoShade(hue, 0.7f),
    surfaceTint = Color.Black,
    surfaceBright = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color.Black,
    surfaceContainerHigh = Color.Black,
    surfaceContainerHighest = Color.Black,
    inverseSurface = Color.Black,
    inverseOnSurface = hue,
    inversePrimary = hue,
    outline = monoShade(hue, 0.55f),
    outlineVariant = monoShade(hue, 0.3f),
    error = hue,
    onError = Color.Black,
    errorContainer = Color.Black,
    onErrorContainer = hue,
    scrim = Color.Black,
)

private val greenScheme = monoScheme(MonoGreen)
private val redScheme = monoScheme(MonoRed)

private val scheme = darkColorScheme(
    primary = AmberDark,
    onPrimary = Color(0xFF241A00),
    // 정하지 않으면 Material 기본 보라색이 들어가 앱 색과 어긋난다(홈 편집 띠 등).
    primaryContainer = Color(0xFF3A2D0A),
    onPrimaryContainer = Color(0xFFFFE3A0),
    secondary = MossDark,
    tertiary = SkyDark,
    background = Color(0xFF0B0F0C),   // OLED 절전: 거의 검정
    surface = Color(0xFF111713),
    surfaceVariant = Color(0xFF1B241E),
    onSurface = Color(0xFFE8EEE9),
    onSurfaceVariant = Color(0xFFB8C4BB),
    error = SosDark,
)

/**
 * 완전 검정 화면. OLED 는 검은 화소를 끄므로 어두운 회색보다 전기를 덜 쓴다.
 * 버튼·카드·목록 줄·칩·대화상자의 바탕(모든 surface·container 색)을 #000000 으로 두고, 모양은 테두리 선으로만 보인다.
 * 채워진 면이 없으므로 고른 칩처럼 "채워서" 보이던 상태는 글자색(강조색)으로 드러낸다.
 */
private val blackScheme = scheme.copy(
    background = Color.Black,
    surface = Color.Black,
    surfaceVariant = Color.Black,
    surfaceTint = Color.Black,
    surfaceBright = Color.Black,
    surfaceDim = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainer = Color.Black,
    surfaceContainerHigh = Color.Black,
    surfaceContainerHighest = Color.Black,
    primaryContainer = Color.Black,
    onPrimaryContainer = AmberDark,
    secondaryContainer = Color.Black,
    onSecondaryContainer = AmberDark,
    tertiaryContainer = Color.Black,
    onTertiaryContainer = SkyDark,
    inverseSurface = Color.Black,
    inverseOnSurface = Color(0xFFE8EEE9),
    outline = BlackOutlineNeutral,
    outlineVariant = Color(0xFF3E4C42),
)

/** 햇빛 아래에서 읽기 위한 밝은 고대비 화면. 글자는 거의 검정, 바탕은 흰색이다. */
private val lightScheme = lightColorScheme(
    primary = Color(0xFF7A4F00),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE2A8),
    onPrimaryContainer = Color(0xFF2A1A00),
    secondary = Color(0xFF256B2B),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7E8D4),
    onSecondaryContainer = Color(0xFF0E2A11),
    tertiary = Color(0xFF0D5FA8),
    onTertiary = Color.White,
    background = Color.White,
    onBackground = Color(0xFF10140F),
    surface = Color(0xFFF6F7F4),
    onSurface = Color(0xFF10140F),
    surfaceVariant = Color(0xFFE3E8E1),
    onSurfaceVariant = Color(0xFF3A443D),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF2F4EF),
    surfaceContainer = Color(0xFFEDF0EA),
    surfaceContainerHigh = Color(0xFFE6EAE4),
    surfaceContainerHighest = Color(0xFFDFE4DD),
    outline = Color(0xFF5E6A61),
    outlineVariant = Color(0xFFB5BFB7),
    error = Color(0xFFC62828),
    onError = Color.White,
)

/** 화면 모드. 설정에 저장하는 값은 [key] 다. 예전 "red"(적색 야간)는 어두운 화면 + 암실 모드로 읽는다. */
enum class ThemeMode(val key: String) {
    DARK("dark"), LIGHT("light");

    companion object {
        fun of(key: String?): ThemeMode = entries.firstOrNull { it.key == key } ?: DARK
    }
}

/** 어두운 화면의 세부 설정. 극한 효율은 모든 색을 초록 한 가지로, 암실은 빨강 한 가지로 바꾼다. */
enum class DarkVariant(val key: String) {
    OFF("off"), GREEN("green"), RED("red");

    companion object {
        fun of(key: String?): DarkVariant = entries.firstOrNull { it.key == key } ?: OFF
    }
}

/** 설정에서 고를 수 있는 글자 배율. 휴대폰의 글자 크기 설정에 곱해진다. */
val TEXT_SCALES = listOf(1f, 1.15f, 1.3f)

/**
 * 지금 화면이 어떤 모습인지. 게임 색처럼 테마 객체 밖에서 그리는 곳도 이 값을 본다.
 * [mode] 와 [textScale] 은 설정이 바꾸고, [black]·[light] 는 절전까지 따진 실제 모습이다.
 */
object AppLook {
    var black by mutableStateOf(false)
    var light by mutableStateOf(false)
    /** 절전 중인지. 버튼이 검정 바탕 + 가장자리 선으로 바뀐다. */
    var saver by mutableStateOf(false)
    var mode by mutableStateOf(ThemeMode.DARK)
    /** 어두운 화면의 세부 설정(고른 값). 완전 검정 화면일 때만 적용된다([effectiveVariant]). */
    var variant by mutableStateOf(DarkVariant.OFF)
    var textScale by mutableFloatStateOf(1f)

    /** 채운 면 대신 검정 바탕 + 테두리 선으로 그리는지. 완전 검정 화면(적색 야간 포함)과 절전에서 켜진다. */
    val outlined: Boolean get() = black || saver

    /**
     * 실제로 쓰는 단색 모드. 완전 검정 화면(절전 설정의 완전 검정 화면, 또는 절전 중)일 때만 고른 모드를 따르고
     * 그 밖에는 꺼진다. 밝은 화면에서는 절전이 아니면 검정 화면이 아니므로 역시 꺼진다.
     */
    fun effectiveVariant(mode: ThemeMode, variant: DarkVariant, blackPref: Boolean, saver: Boolean): DarkVariant =
        if (isBlack(mode, blackPref, saver)) variant else DarkVariant.OFF

    /** 암실 모드. 검정 화면 위에 창 전체를 붉은 단색으로 거른다. */
    val red: Boolean get() = black && variant == DarkVariant.RED

    /** 극한 효율 모드. 창 전체를 초록 단색으로 거른다. */
    val green: Boolean get() = black && variant == DarkVariant.GREEN

    /** 단색 모드의 색. 아니면 null. */
    val monoHue: Color? get() = when {
        red -> MonoRed
        green -> MonoGreen
        else -> null
    }

    /** 절전 중에는 밝은 화면을 쓰지 않는다. 흰 화소가 전기를 가장 많이 쓴다. */
    fun isLight(mode: ThemeMode, saver: Boolean): Boolean = mode == ThemeMode.LIGHT && !saver

    /** 완전 검정 화면인지. 절전 중이거나, 어두운 화면에서 완전 검정 화면을 켰을 때. */
    fun isBlack(mode: ThemeMode, blackPref: Boolean, saver: Boolean): Boolean =
        saver || (mode != ThemeMode.LIGHT && blackPref)
}

@Composable
fun MagicTheme(black: Boolean = false, light: Boolean = false, saver: Boolean = false, content: @Composable () -> Unit) {
    SideEffect { AppLook.black = black; AppLook.light = light; AppLook.saver = saver }
    val mono = if (black) AppLook.variant else DarkVariant.OFF
    MaterialTheme(
        colorScheme = when {
            light -> lightScheme
            mono == DarkVariant.GREEN -> greenScheme
            mono == DarkVariant.RED -> redScheme
            black -> blackScheme
            else -> scheme
        },
        content = content,
    )
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier.padding(vertical = 6.dp), fontSize = 13.sp, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.secondary)
}

@Composable
fun InfoCard(
    modifier: Modifier = Modifier,
    container: Color = MaterialTheme.colorScheme.surfaceVariant,
    border: androidx.compose.foundation.BorderStroke? = null,
    content: @Composable () -> Unit,
) {
    // 완전 검정 화면에서는 바탕색을 테두리로 옮긴다(빨간 경고 카드는 빨간 선이 된다).
    val outlined = AppLook.outlined
    Card(modifier = modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), border = if (outlined) border ?: outlineStroke(container) else border,
        colors = CardDefaults.cardColors(containerColor = if (outlined) Color.Black else container)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
    }
}

@Composable
fun LabelValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
        Text(value, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
    }
}

/** 급한 항목의 바탕. 색만으로 가리지 않도록 쓰는 쪽에서 [UrgentBorder] 와 경고 아이콘을 함께 둔다. */
val UrgentContainer: Color get() = Sos.copy(alpha = if (AppLook.light) 0.12f else 0.2f)
val UrgentBorder: androidx.compose.foundation.BorderStroke get() = androidx.compose.foundation.BorderStroke(1.5.dp, Sos)

/** 지도 스타일에 넘길 단색 모드 값([com.magicconch.survival.map.MapDisplay.MONO_GREEN] 등). */
fun mapMono(): Int = when {
    AppLook.red -> com.magicconch.survival.map.MapDisplay.MONO_RED
    AppLook.green -> com.magicconch.survival.map.MapDisplay.MONO_GREEN
    else -> 0
}
