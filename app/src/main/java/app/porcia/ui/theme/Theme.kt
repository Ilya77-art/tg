package app.porcia.ui.theme

import app.porcia.R
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Палитра «бумага и хвоя»: тёплый светлый фон, глубокий хвойный зелёный как основной,
 * хурма как акцент. Цвета данных (БЖУ и графики) проверены валидатором палитр
 * dataviz: светлая тема на #FFFDF8 и тёмная на #24221D проходят все проверки,
 * включая различимость при дальтонизме.
 */

private val LightColors = lightColorScheme(
    primary = Color(0xFF24533A),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCFE5D3),
    onPrimaryContainer = Color(0xFF0B2716),
    secondary = Color(0xFF6B5E47),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEADFC9),
    onSecondaryContainer = Color(0xFF241A07),
    tertiary = Color(0xFFA8481A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFDCC7),
    onTertiaryContainer = Color(0xFF3A1400),
    error = Color(0xFFA4262C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF9DAD6),
    onErrorContainer = Color(0xFF410006),
    background = Color(0xFFF4F0E6),
    onBackground = Color(0xFF1F1C17),
    surface = Color(0xFFF4F0E6),
    onSurface = Color(0xFF1F1C17),
    surfaceVariant = Color(0xFFE7E0D1),
    onSurfaceVariant = Color(0xFF5C564B),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFDF8),
    surfaceContainer = Color(0xFFF9F5EC),
    surfaceContainerHigh = Color(0xFFEEE8DB),
    surfaceContainerHighest = Color(0xFFE7E0D1),
    outline = Color(0xFF8A8273),
    outlineVariant = Color(0xFFD9D1C1),
    inverseSurface = Color(0xFF34302A),
    inverseOnSurface = Color(0xFFF7F1E6),
    inversePrimary = Color(0xFF9FD0AE),
    scrim = Color(0xFF000000),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9FD0AE),
    onPrimary = Color(0xFF0B2716),
    primaryContainer = Color(0xFF2E5A40),
    onPrimaryContainer = Color(0xFFCFE5D3),
    secondary = Color(0xFFD4C6AA),
    onSecondary = Color(0xFF3A2F1B),
    secondaryContainer = Color(0xFF524631),
    onSecondaryContainer = Color(0xFFF1E2C5),
    tertiary = Color(0xFFF0A070),
    onTertiary = Color(0xFF4F1F04),
    tertiaryContainer = Color(0xFF6A2E0D),
    onTertiaryContainer = Color(0xFFFFDCC7),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF171612),
    onBackground = Color(0xFFECE6DA),
    surface = Color(0xFF171612),
    onSurface = Color(0xFFECE6DA),
    surfaceVariant = Color(0xFF3D3930),
    onSurfaceVariant = Color(0xFFB8B0A1),
    surfaceContainerLowest = Color(0xFF12110E),
    surfaceContainerLow = Color(0xFF24221D),
    surfaceContainer = Color(0xFF1E1C18),
    surfaceContainerHigh = Color(0xFF2D2A24),
    surfaceContainerHighest = Color(0xFF38342D),
    outline = Color(0xFF857D6F),
    outlineVariant = Color(0xFF3D3930),
    inverseSurface = Color(0xFFECE6DA),
    inverseOnSurface = Color(0xFF34302A),
    inversePrimary = Color(0xFF24533A),
    scrim = Color(0xFF000000),
)

/** Цвета данных — только для меток на графиках и полос БЖУ, никогда для текста. */
@Immutable
data class DataColors(
    val series1: Color,
    val series2: Color,
    val series3: Color,
    val surface: Color,
    val grid: Color,
) {
    val protein get() = series1
    val fat get() = series2
    val carbs get() = series3
}

private val LightData = DataColors(
    series1 = Color(0xFF00816B),
    series2 = Color(0xFFCC5F1F),
    series3 = Color(0xFF7D51A8),
    surface = Color(0xFFFFFDF8),
    grid = Color(0xFFE7E0D1),
)

private val DarkData = DataColors(
    series1 = Color(0xFF2BAA90),
    series2 = Color(0xFFE07A3C),
    series3 = Color(0xFFA88BE0),
    surface = Color(0xFF24221D),
    grid = Color(0xFF3D3930),
)

val LocalDataColors = staticCompositionLocalOf { LightData }

/*
 * Шрифты (оба — SIL Open Font License, лицензии в assets/licenses):
 * Onest — современный гротеск с тщательно проработанной кириллицей, спокойный и хорошо
 * читается мелким кеглем: им набран весь текст, подписи и кнопки.
 * Lora — книжная антиква с мягкими засечками и полноценной кириллицей: заголовки и
 * крупные числа (норма, остаток калорий, % жира). Вместе с бумажной палитрой даёт
 * ощущение дневника, а не спортивного трекера. Цифры у Lora равной высоты — 1 470
 * читается как число, а не как текст со «скачущими» цифрами.
 */
val Onest = FontFamily(
    Font(R.font.onest_regular, FontWeight.Normal),
    Font(R.font.onest_medium, FontWeight.Medium),
    Font(R.font.onest_semibold, FontWeight.SemiBold),
    Font(R.font.onest_bold, FontWeight.Bold),
)

val Lora = FontFamily(
    Font(R.font.lora_semibold, FontWeight.SemiBold),
    Font(R.font.lora_bold, FontWeight.Bold),
)

private val base = Typography()

private fun TextStyle.serif(tracking: Double = 0.0) =
    copy(fontFamily = Lora, fontWeight = FontWeight.SemiBold, letterSpacing = tracking.sp)

// Отбивка Material подобрана под Roboto; Onest шире, поэтому разрядка у текста меньше.
private fun TextStyle.sans(weight: FontWeight = FontWeight.Normal, tracking: Double = 0.0) =
    copy(fontFamily = Onest, fontWeight = weight, letterSpacing = tracking.sp)

private val AppTypography = Typography(
    displayLarge = base.displayLarge.serif(-1.0),
    displayMedium = base.displayMedium.serif(-0.5),
    displaySmall = base.displaySmall.serif(-0.25),
    headlineLarge = base.headlineLarge.serif(-0.25),
    headlineMedium = base.headlineMedium.serif(),
    headlineSmall = base.headlineSmall.serif(),
    titleLarge = base.titleLarge.serif(),
    titleMedium = base.titleMedium.sans(FontWeight.SemiBold, 0.1),
    titleSmall = base.titleSmall.sans(FontWeight.SemiBold, 0.1),
    bodyLarge = base.bodyLarge.sans(tracking = 0.15),
    bodyMedium = base.bodyMedium.sans(tracking = 0.1),
    bodySmall = base.bodySmall.sans(tracking = 0.2),
    labelLarge = base.labelLarge.sans(FontWeight.SemiBold, 0.1),
    labelMedium = base.labelMedium.sans(FontWeight.Medium, 0.3),
    labelSmall = base.labelSmall.sans(FontWeight.Medium, 0.3),
)

/** Цифры одинаковой ширины — только там, где числа выравниваются в столбик (оси, списки). */
val TabularNumbers = TextStyle(fontFeatureSettings = "tnum")

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun PorciaTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Динамический цвет Material You намеренно не используем: палитра — часть дизайна.
    val colors: ColorScheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(LocalDataColors provides if (darkTheme) DarkData else LightData) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
