package app.porcia.ui

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.graphics.graphicsLayer
import androidx.navigation.NavBackStackEntry
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.PorciaMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.porcia.AppContainer
import app.porcia.CrashLog
import app.porcia.container
import app.porcia.data.StoredProfile
import app.porcia.data.db.Meal
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.theme.ScreenTitle
import app.porcia.ui.body.BodyScreen
import app.porcia.ui.body.BodyViewModel
import app.porcia.ui.diary.AddMethod
import app.porcia.ui.diary.defaultMeal
import app.porcia.notify.rememberEnableEveningSummary
import app.porcia.domain.advice.AdviceAction
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import app.porcia.ui.diary.DiaryScreen
import app.porcia.ui.diary.DiaryViewModel
import app.porcia.ui.food.ProductScreen
import app.porcia.ui.food.ProductViewModel
import app.porcia.ui.food.SearchScreen
import app.porcia.ui.food.SearchViewModel
import app.porcia.ui.onboarding.OnboardingScreen
import app.porcia.ui.nutrients.NutrientsScreen
import app.porcia.ui.nutrients.NutrientsViewModel
import app.porcia.ui.photo.PhotoScreen
import app.porcia.ui.photo.PhotoViewModel
import app.porcia.ui.profile.ProfileScreen
import app.porcia.ui.profile.ProfileViewModel
import app.porcia.ui.profile.SourcesScreen
import app.porcia.ui.progress.ProgressScreen
import app.porcia.ui.progress.ProgressViewModel
import app.porcia.ui.scan.ScanScreen
import kotlinx.coroutines.flow.map
import java.time.LocalDate

private sealed interface ProfileLoad {
    data object Loading : ProfileLoad
    data class Loaded(val profile: StoredProfile?) : ProfileLoad
}

@Composable
fun AppRoot() {
    val container = LocalContext.current.container
    val flow = remember { container.profileStore.profile.map { ProfileLoad.Loaded(it) } }
    val load by flow.collectAsState(initial = ProfileLoad.Loading)

    when (val l = load) {
        ProfileLoad.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        is ProfileLoad.Loaded -> if (l.profile == null) OnboardingScreen() else MainNav(container)
    }
    CrashReportDialog()
}

/** Если в прошлый раз приложение упало — предложить поделиться отчётом. Сам отчёт никуда не уходит. */
@Composable
private fun CrashReportDialog() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(CrashLog.pending(context)) }
    val text = report ?: return
    fun done() {
        CrashLog.clear(context)
        report = null
    }
    AlertDialog(
        onDismissRequest = ::done,
        title = { Text("Приложение закрылось с ошибкой", style = ScreenTitle) },
        text = {
            Text(
                "В прошлый раз «Порция» неожиданно закрылась. Отправьте отчёт разработчику — так ошибку " +
                    "найти проще. В нём только техническая информация: модель телефона, версия Android " +
                    "и место в программе, где произошёл сбой.",
            )
        },
        confirmButton = {
            TextButton(onClick = {
                val send = Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, "Порция: отчёт об ошибке")
                    .putExtra(Intent.EXTRA_TEXT, text)
                runCatching { context.startActivity(Intent.createChooser(send, "Отправить отчёт")) }
                done()
            }) { Text("Поделиться отчётом") }
        },
        dismissButton = { TextButton(onClick = ::done) { Text("Не нужно") } },
    )
}

private enum class Tab(val route: String, val title: String, val icon: ImageVector) {
    DIARY("diary", "Дневник", PlateIcons.Diary),
    PROGRESS("progress", "Прогресс", PlateIcons.Progress),
    BODY("body", "Тело", PlateIcons.Body),
    PROFILE("profile", "Профиль", PlateIcons.Profile),
}

/** Состояние на всё приложение: выбранный в дневнике день нужен и кнопке «+» на панели. */
class MainNavViewModel : ViewModel() {
    val diaryDay = MutableStateFlow(LocalDate.now())
}

/** У каждого раздела свой оттенок капсулы — так панель подсказывает, где вы, ещё до подписи. */
private val Tab.hue: Hue
    @Composable get() = LocalHues.current.let {
        when (this) {
            Tab.DIARY -> it.clay
            Tab.PROGRESS -> it.berry
            Tab.BODY -> it.sage
            Tab.PROFILE -> it.plum
        }
    }

internal object Routes {
    const val PHOTO = "photo/{day}/{meal}"
    const val SCAN = "scan/{day}/{meal}"
    const val SEARCH = "search/{day}/{meal}"
    const val PRODUCT = "product/{day}/{meal}?id={id}&barcode={barcode}"
    const val NUTRIENTS = "nutrients/{day}"
    const val SOURCES = "sources"

    fun photo(day: LocalDate, meal: Meal) = "photo/${day.toEpochDay()}/${meal.name}"
    fun scan(day: LocalDate, meal: Meal) = "scan/${day.toEpochDay()}/${meal.name}"
    fun search(day: LocalDate, meal: Meal) = "search/${day.toEpochDay()}/${meal.name}"
    fun nutrients(day: LocalDate) = "nutrients/${day.toEpochDay()}"
    fun product(day: LocalDate, meal: Meal, id: String? = null, barcode: String? = null) =
        "product/${day.toEpochDay()}/${meal.name}?id=${id.orEmpty()}&barcode=${barcode.orEmpty()}"
}

private val dayMealArgs = listOf(
    navArgument("day") { type = NavType.LongType },
    navArgument("meal") { type = NavType.StringType },
)

@Composable
internal fun MainNav(container: AppContainer, nav: NavHostController = rememberNavController()) {
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val tabRoutes = Tab.entries.map { it.route }
    val shared: MainNavViewModel = viewModel()
    val dial = rememberAddDialState()
    var layerOrigin by remember { mutableStateOf(Offset.Zero) }
    val hues = LocalHues.current
    val addOptions = listOf(
        AddOption(AddMethod.BARCODE, "Штрихкод", PlateIcons.Barcode, hues.berry),
        AddOption(AddMethod.PHOTO, "Фото еды", PlateIcons.Camera, null),
        AddOption(AddMethod.MANUAL, "Вручную", PlateIcons.Pencil, hues.sage),
    )
    val enableSummary = rememberEnableEveningSummary()

    /** «+» добавляет в открытый в дневнике день; с других вкладок — в сегодня, и дневник переходит на сегодня. */
    fun addFood(method: AddMethod) {
        val today = LocalDate.now()
        val day = if (route == Tab.DIARY.route) shared.diaryDay.value else today.also { shared.diaryDay.value = it }
        val meal = if (day == today) defaultMeal() else Meal.LUNCH
        nav.navigate(
            when (method) {
                AddMethod.PHOTO -> Routes.photo(day, meal)
                AddMethod.BARCODE -> Routes.scan(day, meal)
                AddMethod.MANUAL -> Routes.search(day, meal)
            },
        )
    }

    fun act(action: AdviceAction) = nav.switchTab(
        when (action) {
            AdviceAction.LOG_FOOD -> Tab.DIARY
            AdviceAction.MEASURE -> Tab.BODY
            AdviceAction.PROFILE -> Tab.PROFILE
            AdviceAction.WEIGH, AdviceAction.CALIBRATE -> Tab.PROGRESS
        }.route,
    )

    // Ушли с вкладок (например, в сканер) — веер закрывается.
    LaunchedEffect(route) { if (route !in tabRoutes) dial.close() }

    Box(Modifier.fillMaxSize()) {
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        bottomBar = {
            if (route in tabRoutes) {
                val cs = MaterialTheme.colorScheme
                // Панель «Тарелки»: тёплая подложка, тонкая линия сверху, выбранный раздел — капсула
                // своего оттенка. В центре — место под «+»: добавить еду можно с любой вкладки.
                NavigationBar(
                    containerColor = cs.surfaceContainer,
                    tonalElevation = 0.dp,
                    modifier = Modifier.drawBehind {
                        drawLine(cs.outlineVariant, Offset(0f, 0f), Offset(size.width, 0f), 1.dp.toPx())
                    },
                ) {
                    Tab.entries.forEachIndexed { index, tab ->
                        if (index == 2) AddSlot(dial, layerOrigin = { layerOrigin }, modifier = Modifier.weight(1f).height(80.dp))
                        val selected = route == tab.route
                        val hue = tab.hue
                        // Иконка выбранного раздела слегка «подпрыгивает» — подтверждение, что нажатие принято.
                        val lift by animateFloatAsState(
                            if (selected) 1f else 0f,
                            spring(dampingRatio = 0.55f, stiffness = 600f),
                            label = "tabLift",
                        )
                        NavigationBarItem(
                            selected = selected,
                            onClick = { nav.switchTab(tab.route) },
                            icon = {
                                Icon(
                                    tab.icon,
                                    contentDescription = null,
                                    modifier = Modifier.graphicsLayer {
                                        val s = 1f + 0.08f * lift
                                        scaleX = s
                                        scaleY = s
                                    },
                                )
                            },
                            label = {
                                Text(
                                    tab.title,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                )
                            },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = hue.content,
                                selectedTextColor = cs.onSurface,
                                indicatorColor = hue.container,
                                unselectedIconColor = cs.onSurfaceVariant,
                                unselectedTextColor = cs.onSurfaceVariant,
                            ),
                        )
                    }
                }
            }
        },
    ) { padding ->
        val tabs = remember { Tab.entries.map { it.route }.toSet() }
        fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch() =
            initialState.destination.route in tabs && targetState.destination.route in tabs
        NavHost(
            nav,
            startDestination = Tab.DIARY.route,
            modifier = Modifier.padding(padding),
            // Между вкладками — «проявление»: старый экран быстро гаснет, новый проступает с лёгким
            // увеличением. Вглубь — общий горизонтальный сдвиг: новый экран приезжает справа,
            // назад — уезжает вправо, туда же, откуда пришёл.
            enterTransition = {
                if (isTabSwitch()) {
                    fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60, easing = PorciaMotion.EmphasizedDecelerate)) +
                        scaleIn(tween(PorciaMotion.MEDIUM, delayMillis = 60, easing = PorciaMotion.EmphasizedDecelerate), initialScale = 0.97f)
                } else {
                    slideInHorizontally(tween(PorciaMotion.LONG - 120, easing = PorciaMotion.Emphasized)) { it / 4 } +
                        fadeIn(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate))
                }
            },
            exitTransition = {
                if (isTabSwitch()) {
                    fadeOut(tween(90, easing = PorciaMotion.EmphasizedAccelerate))
                } else {
                    slideOutHorizontally(tween(PorciaMotion.LONG - 120, easing = PorciaMotion.Emphasized)) { -it / 10 } +
                        fadeOut(tween(PorciaMotion.SHORT))
                }
            },
            popEnterTransition = {
                slideInHorizontally(tween(PorciaMotion.LONG - 120, easing = PorciaMotion.Emphasized)) { -it / 10 } +
                    fadeIn(tween(PorciaMotion.MEDIUM))
            },
            popExitTransition = {
                slideOutHorizontally(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedAccelerate)) { it / 4 } +
                    fadeOut(tween(PorciaMotion.SHORT, delayMillis = 60))
            },
        ) {
            composable(Tab.DIARY.route) {
                val vm = viewModel { DiaryViewModel(container, shared.diaryDay) }
                DiaryScreen(
                    vm,
                    onNutrients = { nav.navigate(Routes.nutrients(it)) },
                    onEnableSummary = enableSummary,
                ) { method, day, meal ->
                    nav.navigate(
                        when (method) {
                            AddMethod.PHOTO -> Routes.photo(day, meal)
                            AddMethod.BARCODE -> Routes.scan(day, meal)
                            AddMethod.MANUAL -> Routes.search(day, meal)
                        },
                    )
                }
            }
            composable(Tab.PROGRESS.route) { ProgressScreen(viewModel { ProgressViewModel(container) }, onAction = ::act) }
            composable(Tab.BODY.route) { BodyScreen(viewModel { BodyViewModel(container) }, onAction = ::act) }
            composable(Tab.PROFILE.route) {
                ProfileScreen(viewModel { ProfileViewModel(container) }, onSources = { nav.navigate(Routes.SOURCES) })
            }
            composable(Routes.SOURCES) { SourcesScreen(onBack = { nav.popBackStack() }) }

            composable(Routes.PHOTO, arguments = dayMealArgs) { e ->
                val (day, meal) = e.dayMeal()
                val vm = viewModel { PhotoViewModel(container, day, meal) }
                PhotoScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onDone = { nav.popBackStack(Tab.DIARY.route, inclusive = false) },
                )
            }
            composable(Routes.SCAN, arguments = dayMealArgs) { e ->
                val (day, meal) = e.dayMeal()
                ScanScreen(
                    onBack = { nav.popBackStack() },
                    onCode = { code -> nav.openScannedProduct(day, meal, code) },
                )
            }
            composable(Routes.SEARCH, arguments = dayMealArgs) { e ->
                val (day, meal) = e.dayMeal()
                val vm = viewModel { SearchViewModel(container, day, meal) }
                SearchScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onProduct = { id -> nav.navigate(Routes.product(day, vm.meal, id = id)) },
                    onNewProduct = { nav.navigate(Routes.product(day, vm.meal)) },
                    onAdded = { nav.popBackStack(Tab.DIARY.route, inclusive = false) },
                )
            }
            composable(Routes.NUTRIENTS, arguments = listOf(navArgument("day") { type = NavType.LongType })) { e ->
                val day = e.arguments?.getLong("day")?.let(LocalDate::ofEpochDay) ?: LocalDate.now()
                NutrientsScreen(viewModel { NutrientsViewModel(container, day) }, onBack = { nav.popBackStack() })
            }
            composable(
                Routes.PRODUCT,
                arguments = dayMealArgs + listOf(
                    navArgument("id") { type = NavType.StringType; defaultValue = "" },
                    navArgument("barcode") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { e ->
                val (day, meal) = e.dayMeal()
                val id = e.arguments?.getString("id").orEmpty().ifEmpty { null }
                val barcode = e.arguments?.getString("barcode").orEmpty().ifEmpty { null }
                val vm = viewModel { ProductViewModel(container, day, meal, id, barcode) }
                ProductScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onAdded = { nav.popBackStack(Tab.DIARY.route, inclusive = false) },
                )
            }
        }
    }
    AddDialLayer(
        state = dial,
        options = addOptions,
        showButton = route in tabRoutes,
        onPick = ::addFood,
        onOrigin = { layerOrigin = it },
    )
    }
}

private fun androidx.navigation.NavBackStackEntry.dayMeal(): Pair<LocalDate, Meal> {
    val day = arguments?.getLong("day")?.let(LocalDate::ofEpochDay) ?: LocalDate.now()
    val meal = arguments?.getString("meal")?.let { runCatching { Meal.valueOf(it) }.getOrNull() } ?: Meal.SNACK
    return day to meal
}

/** После сканирования: карточка продукта вместо сканера, «Назад» ведёт туда, откуда пришли. */
internal fun NavHostController.openScannedProduct(day: LocalDate, meal: Meal, code: String) {
    navigate(Routes.product(day, meal, barcode = code)) {
        popUpTo(Routes.SCAN) { inclusive = true }
    }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
