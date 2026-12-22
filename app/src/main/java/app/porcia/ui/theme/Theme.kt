package app.porcia.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.porcia.R

/** Единый акцент для основных действий и нейтральные поверхности. */
private val LightColors = lightColorScheme(
    primary = Color(0xFF105C42),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDCEBCF),
    onPrimaryContainer = Color(0xFF105C42),
    secondary = Color(0xFF59645F),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF1EBDE),
    onSecondaryContainer = Color(0xFF152F26),
    tertiary = Color(0xFF005B8A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD9E6EE),
    onTertiaryContainer = Color(0xFF00334F),
    error = Color(0xFFA4262C),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFF7DCD8),
    onErrorContainer = Color(0xFF410006),
    background = Color(0xFFFCF7ED),
    onBackground = Color(0xFF152F26),
    surface = Color(0xFFFCF7ED),
    onSurface = Color(0xFF152F26),
    surfaceVariant = Color(0xFFF1EBDE),
    onSurfaceVariant = Color(0xFF5F6459),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFF5EFE1),
    surfaceContainerHigh = Color(0xFFF1EBDE),
    surfaceContainerHighest = Color(0xFFE0E6DF),
    outline = Color(0xFF817D72),
    outlineVariant = Color(0xFFE2DBCD),
    inverseSurface = Color(0xFF1F2F27),
    inverseOnSurface = Color(0xFFFCF7ED),
    inversePrimary = Color(0xFF97D0B7),
    scrim = Color(0xFF000000),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF97D0B7),
    onPrimary = Color(0xFF0C3023),
    primaryContainer = Color(0xFF214635),
    onPrimaryContainer = Color(0xFFD2EFDF),
    secondary = Color(0xFFC2CEC6),
    onSecondary = Color(0xFF17251E),
    secondaryContainer = Color(0xFF2A3830),
    onSecondaryContainer = Color(0xFFEBF1EB),
    tertiary = Color(0xFF8CBBE0),
    onTertiary = Color(0xFF0B2A40),
    tertiaryContainer = Color(0xFF1F3A50),
    onTertiaryContainer = Color(0xFFD3E6F5),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
    errorContainer = Color(0xFF8C1D18),
    onErrorContainer = Color(0xFFF9DEDC),
    background = Color(0xFF131915),
    onBackground = Color(0xFFEBF1EB),
    surface = Color(0xFF131915),
    onSurface = Color(0xFFEBF1EB),
    surfaceVariant = Color(0xFF232D26),
    onSurfaceVariant = Color(0xFFADBDB2),
    surfaceContainerLowest = Color(0xFF161F19),
    surfaceContainerLow = Color(0xFF1A241D),
    surfaceContainer = Color(0xFF1E2823),
    surfaceContainerHigh = Color(0xFF232D26),
    surfaceContainerHighest = Color(0xFF3A332C),
    outline = Color(0xFF859A8E),
    outlineVariant = Color(0xFF303F36),
    inverseSurface = Color(0xFFEBF1EB),
    inverseOnSurface = Color(0xFF152F26),
    inversePrimary = Color(0xFF105C42),
    scrim = Color(0xFF000000),
)

/**
 * Цвета данных — только для меток на графиках и полос БЖУ, никогда для текста.
 * Оттенки из макета (синий, охра, бирюза); светлота и насыщенность подняты так,
 * чтобы пройти проверки валидатора палитр dataviz (полоса светлоты, порог насыщенности,
 * различимость при дальтонизме) на светлой карточке #FDFBF7 и тёмной #26211D.
 */
@Immutable
data class DataColors(
    val series1: Color,
    val series2: Color,
    val series3: Color,
    val surface: Color,
    val grid: Color,
    /** Калории — оранжевая внешняя дуга дневника и столбики калорий. */
    val kcal: Color,
) {
    val protein get() = series1
    val fat get() = series2
    val carbs get() = series3
}

// Цвета графиков всегда дублируются подписями.
private val LightData = DataColors(
    series1 = Color(0xFF286650),
    series2 = Color(0xFFB56338),
    series3 = Color(0xFF6075A2),
    surface = Color(0xFFFFFFFF),
    grid = Color(0xFFE2DBCD),
    kcal = Color(0xFF3A7860),
)

private val DarkData = DataColors(
    series1 = Color(0xFF5A9BE6),
    series2 = Color(0xFFF2785F),
    series3 = Color(0xFF3CC3D8),
    surface = Color(0xFF1A241D),
    grid = Color(0xFF303F36),
    kcal = Color(0xFFF5A23F),
)

val LocalDataColors = staticCompositionLocalOf { LightData }

/** Детали «Тарелки», которых нет в схеме Material: кольцо, дорожки полос, линии в карточках. */
@Immutable
data class PlateColors(
    /** Подложка сводки дня — «овсянка». */
    val oat: Color,
    /** Дорожка кольца калорий. */
    val ringTrack: Color,
    /** Тонкий обод «тарелки» внутри кольца. */
    val plateRim: Color,
    /** Дорожка полос БЖУ. */
    val meterTrack: Color,
    /** Разделители строк внутри карточек — тише рамки карточки. */
    val rowDivider: Color,
    /** Начало градиента кольца калорий — абрикос; конец — терракота. */
    val ringStart: Color,
)

private val LightPlate = PlateColors(
    oat = Color(0xFFF1EBDE),
    ringTrack = Color(0xFFD8CBB3),
    plateRim = Color(0xFFDCCFB8),
    meterTrack = Color(0xFFE0E6DF),
    rowDivider = Color(0xFFE2DBCD),
    ringStart = Color(0xFFE0973A),
)

private val DarkPlate = PlateColors(
    oat = Color(0xFF2E2823),
    ringTrack = Color(0xFF4A4035),
    plateRim = Color(0xFF3E352D),
    meterTrack = Color(0xFF3A332C),
    rowDivider = Color(0xFF2F2924),
    ringStart = Color(0xFFF0B45C),
)

val LocalPlateColors = staticCompositionLocalOf { LightPlate }

/**
 * Оттенок «кухни»: заливка для полос и меток ([accent], ≥3:1 к дорожке), светлая плашка
 * ([container]) и текст или иконка на ней ([content], ≥5,5:1 и к плашке, и к карточке).
 */
@Immutable
data class Hue(val accent: Color, val container: Color, val content: Color)

/**
 * Палитра вокруг терракоты — продукты на тарелке: шафран, шалфей, слива, мята, черника, глина.
 * Каждый приём пищи, группа нутриентов и раздел приложения получает свой оттенок, чтобы экраны
 * различались с первого взгляда. Цвет нигде не единственный носитель смысла: рядом всегда подпись.
 */
@Immutable
data class Hues(
    val clay: Hue,
    val saffron: Hue,
    val sage: Hue,
    val mint: Hue,
    val berry: Hue,
    val plum: Hue,
)

private val LightHues = Hues(
    clay = Hue(Color(0xFFC4603D), Color(0xFFF6DFD3), Color(0xFF8E3B22)),
    saffron = Hue(Color(0xFFA86C00), Color(0xFFFBE9C8), Color(0xFF7A4A00)),
    sage = Hue(Color(0xFF4C833A), Color(0xFFDFEBD3), Color(0xFF33622A)),
    mint = Hue(Color(0xFF23806F), Color(0xFFD3ECE6), Color(0xFF145F55)),
    berry = Hue(Color(0xFF2F6FA8), Color(0xFFDCE8F2), Color(0xFF0F4C75)),
    plum = Hue(Color(0xFFA0548F), Color(0xFFF1DEEC), Color(0xFF6E3462)),
)

private val DarkHues = Hues(
    clay = Hue(Color(0xFFE0896A), Color(0xFF43261C), Color(0xFFF2B49C)),
    saffron = Hue(Color(0xFFE3A53C), Color(0xFF3A2C12), Color(0xFFF4C46E)),
    sage = Hue(Color(0xFF7DB463), Color(0xFF22301B), Color(0xFFA8D28F)),
    mint = Hue(Color(0xFF4DB3A2), Color(0xFF163330), Color(0xFF8FD6C7)),
    berry = Hue(Color(0xFF5B9BD5), Color(0xFF1D3446), Color(0xFFA9CDEE)),
    plum = Hue(Color(0xFFC87AB6), Color(0xFF382133), Color(0xFFE7B2DB)),
)

val LocalHues = staticCompositionLocalOf { LightHues }

/*
 * Шрифты (оба — SIL Open Font License, тексты лицензий в assets/licenses):
 * Geologica — заголовки экранов и карточек. Golos Text — весь остальной текст и все крупные
 * числа (жирное начертание), подписи и кнопки.
 */
val Geologica = FontFamily(
    Font(R.font.geologica_light, FontWeight.Light),
    Font(R.font.geologica_regular, FontWeight.Normal),
    Font(R.font.geologica_medium, FontWeight.Medium),
)

val Golos = FontFamily(
    Font(R.font.golos_regular, FontWeight.Normal),
    Font(R.font.golos_medium, FontWeight.Medium),
    Font(R.font.golos_semibold, FontWeight.SemiBold),
    Font(R.font.golos_bold, FontWeight.Bold),
)

private fun geologica(weight: FontWeight, size: Int, line: Int, tracking: Double = 0.0) = TextStyle(
    fontFamily = Geologica,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
    // Цифры одинаковой ширины везде: счётчики не дёргаются, столбцы выравниваются.
    fontFeatureSettings = "tnum",
)

private fun golos(weight: FontWeight, size: Int, line: Int) = TextStyle(
    fontFamily = Golos,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = 0.sp,
    fontFeatureSettings = "tnum",
)

/** Крупные числа — Golos Bold, как на главном экране: одна система цифр на всех экранах. */
private fun number(size: Int, line: Int, tracking: Double) = TextStyle(
    fontFamily = Golos,
    fontWeight = FontWeight.Bold,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = tracking.em,
    fontFeatureSettings = "tnum",
)

private val AppTypography = Typography(
    // Крупные числа: остаток калорий, норма, % жира. Плотный гротеск, как у главного экрана
    // (HeroNumber в DayArcs.kt), чтобы цифры на всех экранах были одной системы.
    displayLarge = number(57, 64, -0.03),
    displayMedium = number(44, 48, -0.03),
    displaySmall = number(36, 44, -0.02),
    // Числа второго плана: «1 166 съедено», плитки статистики.
    headlineLarge = number(32, 40, -0.02),
    headlineMedium = number(28, 36, -0.02),
    headlineSmall = number(24, 32, -0.01),
    // Заголовки приёмов пищи и карточек.
    titleLarge = golos(FontWeight.SemiBold, 18, 24),
    titleMedium = golos(FontWeight.Medium, 16, 22),
    titleSmall = golos(FontWeight.SemiBold, 14, 20),
    bodyLarge = golos(FontWeight.Normal, 16, 24),
    bodyMedium = golos(FontWeight.Normal, 14, 20),
    bodySmall = golos(FontWeight.Normal, 13, 18),
    labelLarge = golos(FontWeight.SemiBold, 14, 20),
    labelMedium = golos(FontWeight.Medium, 13, 18),
    labelSmall = golos(FontWeight.Medium, 12, 16),
)

/** Цифры одинаковой ширины. Уже включены во все стили приложения; нужен для стилей Material по умолчанию. */
val TabularNumbers = TextStyle(fontFeatureSettings = "tnum")

/** Название продукта в списках: на полшага крупнее обычного текста, среднее начертание. */
val ItemTitle = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Medium, fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum")

/** Заголовок экрана в верхней панели. */
val ScreenTitle = TextStyle(
    fontFamily = Golos,
    fontWeight = FontWeight.SemiBold,
    fontSize = 22.sp,
    lineHeight = 28.sp,
    letterSpacing = (-0.01).em,
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(22.dp),
)

@Composable
fun PorciaTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Динамический цвет Material You намеренно не используем: палитра — часть дизайна.
    val colors: ColorScheme = if (darkTheme) DarkColors else LightColors
    CompositionLocalProvider(
        LocalDataColors provides if (darkTheme) DarkData else LightData,
        LocalPlateColors provides if (darkTheme) DarkPlate else LightPlate,
        LocalHues provides if (darkTheme) DarkHues else LightHues,
        LocalReducedMotion provides rememberReducedMotion(),
    ) {
        MaterialTheme(colorScheme = colors, typography = AppTypography, shapes = AppShapes, content = content)
    }
}
