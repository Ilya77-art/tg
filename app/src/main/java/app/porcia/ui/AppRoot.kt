package app.porcia.ui

import androidx.compose.runtime.SideEffect
import app.porcia.ui.update.ReleaseNotes
import app.porcia.ui.update.UpdateConfirmLauncher
import app.porcia.ui.update.WhatsNewSheet
import app.porcia.ui.update.updateBadge
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.navigation.NavBackStackEntry
import app.porcia.ui.theme.PorciaMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.core.content.pm.ShortcutManagerCompat
import app.porcia.QuickAction
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import app.porcia.ui.diary.DiaryScreen
import app.porcia.ui.diary.LiftHost
import app.porcia.ui.diary.DiaryViewModel
import app.porcia.ui.food.ProductScreen
import app.porcia.ui.food.AdditivesScreen
import app.porcia.domain.food.AdditiveBook
import androidx.compose.runtime.produceState
import app.porcia.ui.food.ProductViewModel
import app.porcia.ui.food.CompareScreen
import app.porcia.ui.food.PantryScanScreen
import app.porcia.ui.food.PantryScanViewModel
import app.porcia.ui.food.PantryScreen
import app.porcia.ui.food.PantryViewModel
import app.porcia.ui.food.CompareViewModel
import app.porcia.ui.food.RECIPE_SAVED
import app.porcia.ui.food.RecipeScreen
import app.porcia.ui.food.RecipeViewModel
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
fun AppRoot(quick: QuickAction? = null, onQuickHandled: () -> Unit = {}) {
    val container = LocalContext.current.container
    val flow = remember { container.profileStore.profile.map { ProfileLoad.Loaded(it) } }
    val load by flow.collectAsState(initial = ProfileLoad.Loading)

    when (val l = load) {
        ProfileLoad.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        is ProfileLoad.Loaded -> if (l.profile == null) {
            // Анкета ещё не заполнена: ярлык не выполняем, чтобы после анкеты внезапно не открылась камера.
            LaunchedEffect(quick) { if (quick != null) onQuickHandled() }
            OnboardingScreen()
        } else {
            MainNav(container, quick = quick, onQuickHandled = onQuickHandled)
        }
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

/** Главные разделы — капсула вверху экрана. Профиль открывается кружком справа от неё. */
private enum class Tab(val route: String, val title: String) {
    DIARY("diary", "Дневник"),
    PROGRESS("progress", "Прогресс"),
    BODY("body", "Тело"),
}

/** Состояние на всё приложение: выбранный в дневнике день показывает и меняет плашка даты вверху. */
class MainNavViewModel : ViewModel() {
    val diaryDay = MutableStateFlow(LocalDate.now())

    /** Пришли с ярлыка «Записать вес»: Прогресс сразу открывает окно веса. */
    val weighNow = MutableStateFlow(false)
}

internal object Routes {
    const val PHOTO = "photo/{day}/{meal}"
    const val SCAN = "scan/{day}/{meal}"
    const val SEARCH = "search/{day}/{meal}?q={q}"
    const val PRODUCT = "product/{day}/{meal}?id={id}&barcode={barcode}"
    const val RECIPE = "recipe/{day}/{meal}?id={id}"
    const val COMPARE = "compare?a={a}&b={b}"
    const val PANTRY = "pantry"
    const val PANTRY_SCAN = "pantry/scan"
    const val NUTRIENTS = "nutrients/{day}"
    const val SOURCES = "sources"
    const val ADDITIVES = "additives"
    const val PROFILE = "profile"

    fun photo(day: LocalDate, meal: Meal) = "photo/${day.toEpochDay()}/${meal.name}"
    fun scan(day: LocalDate, meal: Meal) = "scan/${day.toEpochDay()}/${meal.name}"
    fun search(day: LocalDate, meal: Meal, query: String = "") =
        "search/${day.toEpochDay()}/${meal.name}?q=${android.net.Uri.encode(query)}"
    fun nutrients(day: LocalDate) = "nutrients/${day.toEpochDay()}"
    fun product(day: LocalDate, meal: Meal, id: String? = null, barcode: String? = null) =
        "product/${day.toEpochDay()}/${meal.name}?id=${id.orEmpty()}&barcode=${barcode.orEmpty()}"
    fun recipe(day: LocalDate, meal: Meal, id: String? = null) = "recipe/${day.toEpochDay()}/${meal.name}?id=${id.orEmpty()}"
    fun compare(a: String?, b: String? = null) =
        "compare?a=${android.net.Uri.encode(a.orEmpty())}&b=${android.net.Uri.encode(b.orEmpty())}"
}

private val dayMealArgs = listOf(
    navArgument("day") { type = NavType.LongType },
    navArgument("meal") { type = NavType.StringType },
)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun MainNav(
    container: AppContainer,
    nav: NavHostController = rememberNavController(),
    quick: QuickAction? = null,
    onQuickHandled: () -> Unit = {},
) {
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    val shared: MainNavViewModel = viewModel()
    val enableSummary = rememberEnableEveningSummary()
    val context = LocalContext.current
    var pickingDay by remember { mutableStateOf(false) }

    // Новая версия: тихая проверка раз в день, точка на профиле, системное окно установки.
    val updateState by container.updates.state.collectAsState()
    LaunchedEffect(Unit) { container.updates.maybeAutoCheck() }
    UpdateConfirmLauncher(container.updates)
    // После обновления — один раз «Что нового».
    val notes = remember { ReleaseNotes.forVersion(container.updates.installedVersion) }
    var whatsNew by remember { mutableStateOf(container.updates.whatsNewPending()) }
    if (whatsNew) {
        if (notes == null) {
            SideEffect { container.updates.whatsNewSeen() }
        } else {
            WhatsNewSheet(container.updates.installedVersion, notes) {
                container.updates.whatsNewSeen()
                whatsNew = false
            }
        }
    }

    fun act(action: AdviceAction) = when (action) {
        AdviceAction.LOG_FOOD -> nav.switchTab(Tab.DIARY.route)
        AdviceAction.MEASURE -> nav.switchTab(Tab.BODY.route)
        AdviceAction.PROFILE -> nav.navigate(Routes.PROFILE) { launchSingleTop = true }
        AdviceAction.WEIGH, AdviceAction.CALIBRATE -> nav.switchTab(Tab.PROGRESS.route)
    }

    // Ярлык на значке или кнопка виджета: в сегодняшний день, к нужному экрану.
    LaunchedEffect(quick) {
        val q = quick ?: return@LaunchedEffect
        nav.currentBackStackEntryFlow.first()
        onQuickHandled()
        when (q) {
            QuickAction.PHOTO, QuickAction.BARCODE -> {
                val today = LocalDate.now()
                shared.diaryDay.value = today
                nav.switchTab(Tab.DIARY.route)
                nav.navigate(if (q == QuickAction.PHOTO) Routes.photo(today, defaultMeal()) else Routes.scan(today, defaultMeal()))
            }
            QuickAction.WEIGH -> {
                shared.weighNow.value = true
                nav.switchTab(Tab.PROGRESS.route)
            }
        }
    }

    val chrome = rememberChromeState()
    val selected = Tab.entries.indexOfFirst { it.route == route }
    // Ушли из раздела или в другой раздел — шапка снова на месте.
    LaunchedEffect(route) { chrome.show() }
    // Над всем — слой «поднятой» записи дневника: под ним дневник с шапкой размываются.
    LiftHost(Modifier.background(MaterialTheme.colorScheme.background)) {
        val tabs = remember { Tab.entries.map { it.route }.toSet() }
        fun AnimatedContentTransitionScope<NavBackStackEntry>.isTabSwitch() =
            initialState.destination.route in tabs && targetState.destination.route in tabs
        // Дневник ↔ поиск: экраны лишь проявляются, а движение даёт капсула поиска, перетекающая между ними.
        fun AnimatedContentTransitionScope<NavBackStackEntry>.isSearchMorph(): Boolean {
            val from = initialState.destination.route
            val to = targetState.destination.route
            return from == Tab.DIARY.route && to == Routes.SEARCH || from == Routes.SEARCH && to == Tab.DIARY.route
        }
        // Сканер → карточка: рамка уже стала карточкой на месте будущей — экраны лишь сменяются проявлением.
        fun AnimatedContentTransitionScope<NavBackStackEntry>.isScanToProduct(): Boolean =
            initialState.destination.route == Routes.SCAN && targetState.destination.route == Routes.PRODUCT
        SharedTransitionLayout {
        CompositionLocalProvider(LocalChrome provides chrome, LocalSharedScope provides this) {
        NavHost(
            nav,
            startDestination = Tab.DIARY.route,
            // Шапка лежит поверх экранов; прокрутка любого из них решает, видна ли она.
            modifier = Modifier.fillMaxSize().nestedScroll(chrome.connection),
            // Между вкладками — «проявление»: старый экран быстро гаснет и чуть оседает, новый с паузой
            // проступает из глубины. Вглубь — экраны лежат слоями: новый тяжело наезжает справа,
            // а старый отступает назад — смещается, уменьшается и темнеет, как лист под листом.
            // Назад — всё в обратном порядке, уход быстрее прихода.
            enterTransition = {
                if (isScanToProduct()) {
                    fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 40, easing = PorciaMotion.EmphasizedDecelerate))
                } else if (isSearchMorph()) {
                    fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 90, easing = PorciaMotion.EmphasizedDecelerate))
                } else if (isTabSwitch()) {
                    fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 110, easing = PorciaMotion.EmphasizedDecelerate)) +
                        scaleIn(tween(PorciaMotion.LONG - 100, delayMillis = 110, easing = PorciaMotion.EmphasizedDecelerate), initialScale = 0.955f)
                } else {
                    slideInHorizontally(tween(PorciaMotion.LONG, easing = PorciaMotion.Heavy)) { it / 3 } +
                        fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 30, easing = PorciaMotion.EmphasizedDecelerate))
                }
            },
            exitTransition = {
                if (isScanToProduct()) {
                    fadeOut(tween(PorciaMotion.SHORT, delayMillis = 100))
                } else if (isSearchMorph()) {
                    fadeOut(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedAccelerate))
                } else if (isTabSwitch()) {
                    fadeOut(tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate)) +
                        scaleOut(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedAccelerate), targetScale = 0.985f)
                } else {
                    slideOutHorizontally(tween(PorciaMotion.LONG, easing = PorciaMotion.Heavy)) { -it / 7 } +
                        scaleOut(tween(PorciaMotion.LONG, easing = PorciaMotion.Heavy), targetScale = 0.95f) +
                        fadeOut(tween(PorciaMotion.MEDIUM, delayMillis = 160, easing = PorciaMotion.EmphasizedAccelerate))
                }
            },
            popEnterTransition = {
                if (isSearchMorph()) {
                    fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 90, easing = PorciaMotion.EmphasizedDecelerate))
                } else {
                    slideInHorizontally(tween(PorciaMotion.LONG - 120, easing = PorciaMotion.Heavy)) { -it / 7 } +
                        scaleIn(tween(PorciaMotion.LONG - 120, easing = PorciaMotion.Heavy), initialScale = 0.95f) +
                        fadeIn(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedDecelerate))
                }
            },
            popExitTransition = {
                if (isSearchMorph()) {
                    fadeOut(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedAccelerate))
                } else {
                    slideOutHorizontally(tween(PorciaMotion.MEDIUM + 60, easing = PorciaMotion.EmphasizedAccelerate)) { it / 3 } +
                        fadeOut(tween(PorciaMotion.SHORT, delayMillis = 120))
                }
            },
        ) {
            composable(Tab.DIARY.route) {
                val vm = viewModel { DiaryViewModel(container, shared.diaryDay) }
                CompositionLocalProvider(LocalNavScope provides this) {
                DiaryScreen(
                    vm,
                    onNutrients = { nav.navigate(Routes.nutrients(it)) },
                    onEnableSummary = enableSummary,
                    onSay = { text, day, meal -> nav.navigate(Routes.search(day, meal, text)) },
                    onPantry = { nav.navigate(Routes.PANTRY) { launchSingleTop = true } },
                ) { method, day, meal ->
                    // Лаунчер учится, чем человек пользуется чаще, и выше ставит этот ярлык.
                    when (method) {
                        AddMethod.PHOTO -> QuickAction.PHOTO
                        AddMethod.BARCODE -> QuickAction.BARCODE
                        AddMethod.MANUAL -> null
                    }?.let { reportShortcut(context, it) }
                    nav.navigate(
                        when (method) {
                            AddMethod.PHOTO -> Routes.photo(day, meal)
                            AddMethod.BARCODE -> Routes.scan(day, meal)
                            AddMethod.MANUAL -> Routes.search(day, meal)
                        },
                    )
                }
                }
            }
            composable(Tab.PROGRESS.route) {
                val weighNow by shared.weighNow.collectAsState()
                ProgressScreen(
                    viewModel { ProgressViewModel(container) },
                    onAction = ::act,
                    weighNow = weighNow,
                    onWeighShown = { shared.weighNow.value = false },
                )
            }
            composable(Tab.BODY.route) { BodyScreen(viewModel { BodyViewModel(container) }, onAction = ::act) }
            composable(Routes.PROFILE) {
                ProfileScreen(
                    viewModel { ProfileViewModel(container) },
                    onBack = { nav.popBackStack() },
                    onSources = { nav.navigate(Routes.SOURCES) },
                    onAdditives = { nav.navigate(Routes.ADDITIVES) },
                    onPantry = { nav.navigate(Routes.PANTRY) { launchSingleTop = true } },
                )
            }
            composable(Routes.PANTRY) {
                PantryScreen(
                    viewModel { PantryViewModel(container) },
                    onBack = { nav.popBackStack() },
                    onScan = { nav.navigate(Routes.PANTRY_SCAN) },
                    onDish = { name -> nav.navigate(Routes.search(LocalDate.now(), defaultMeal(), name)) },
                )
            }
            composable(Routes.PANTRY_SCAN) {
                val vm = viewModel { PantryScanViewModel(container) }
                // Вернулись с карточки незнакомого кода — то, что теперь есть в базе, ложится в кладовую.
                androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { vm.recheck() }
                PantryScanScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onDone = { nav.popBackStack() },
                    onFill = { code -> nav.navigate(Routes.product(LocalDate.now(), defaultMeal(), barcode = code)) },
                )
            }
            composable(Routes.SOURCES) { SourcesScreen(onBack = { nav.popBackStack() }) }
            composable(Routes.ADDITIVES) {
                val book by produceState<AdditiveBook?>(null) { value = container.additiveBook() }
                book?.let { AdditivesScreen(it, onBack = { nav.popBackStack() }) }
            }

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
            composable(
                Routes.SEARCH,
                arguments = dayMealArgs + navArgument("q") { type = NavType.StringType; defaultValue = "" },
            ) { e ->
                val (day, meal) = e.dayMeal()
                // Пришли с голосом — поиск сразу по сказанному.
                val said = e.arguments?.getString("q").orEmpty()
                val vm = viewModel { SearchViewModel(container, day, meal).also { if (said.isNotBlank()) it.query.value = said } }
                CompositionLocalProvider(LocalNavScope provides this) {
                    SearchScreen(
                        vm,
                        onBack = { nav.popBackStack() },
                        onProduct = { id -> nav.navigate(Routes.product(day, vm.meal, id = id)) },
                        onNewProduct = { nav.navigate(Routes.product(day, vm.meal)) },
                        onRecipe = { nav.navigate(Routes.recipe(day, vm.meal)) },
                        onAdded = { nav.popBackStack(Tab.DIARY.route, inclusive = false) },
                    )
                }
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
                // Вернулись из редактора рецепта — перечитываем продукт: цифры на 100 г и порция могли поменяться.
                val recipeSaved by e.savedStateHandle.getStateFlow<String?>(RECIPE_SAVED, null).collectAsState()
                LaunchedEffect(recipeSaved) {
                    if (recipeSaved != null) {
                        e.savedStateHandle[RECIPE_SAVED] = null
                        vm.load()
                    }
                }
                ProductScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onAdded = { nav.popBackStack(Tab.DIARY.route, inclusive = false) },
                    onAdditives = { nav.navigate(Routes.ADDITIVES) },
                    onEditRecipe = { pid -> nav.navigate(Routes.recipe(day, vm.meal, pid)) },
                    onCompare = { pid -> nav.navigate(Routes.compare(pid)) },
                )
            }
            composable(
                Routes.COMPARE,
                arguments = listOf(
                    navArgument("a") { type = NavType.StringType; defaultValue = "" },
                    navArgument("b") { type = NavType.StringType; defaultValue = "" },
                ),
            ) { e ->
                val a = e.arguments?.getString("a").orEmpty().ifEmpty { null }
                val b = e.arguments?.getString("b").orEmpty().ifEmpty { null }
                CompareScreen(viewModel { CompareViewModel(container, a, b) }, onBack = { nav.popBackStack() })
            }
            composable(
                Routes.RECIPE,
                arguments = dayMealArgs + navArgument("id") { type = NavType.StringType; defaultValue = "" },
            ) { e ->
                val (day, meal) = e.dayMeal()
                val id = e.arguments?.getString("id").orEmpty().ifEmpty { null }
                val vm = viewModel { RecipeViewModel(container, id) }
                RecipeScreen(
                    vm,
                    onBack = { nav.popBackStack() },
                    onSaved = { pid ->
                        if (id != null) {
                            // Правили рецепт с карточки продукта — возвращаемся к ней, она перечитает цифры.
                            nav.previousBackStackEntry?.savedStateHandle?.set(RECIPE_SAVED, pid)
                            nav.popBackStack()
                        } else {
                            nav.navigate(Routes.product(day, meal, id = pid)) { popUpTo(Routes.RECIPE) { inclusive = true } }
                        }
                    },
                )
            }
        }
        }
        }
        // Шапка разделов: поверх содержимого, уходит вверх при прокрутке вниз.
        var shownTab by remember { mutableStateOf(0) }
        if (selected >= 0) shownTab = selected
        AnimatedVisibility(
            visible = selected >= 0,
            enter = fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60)),
            exit = fadeOut(tween(PorciaMotion.SHORT)),
        ) {
            val day by shared.diaryDay.collectAsState()
            MainTopBar(
                tabs = Tab.entries.map { TopTab(it.title, it.route) },
                selected = shownTab,
                onTab = { i ->
                    if (i == shownTab) chrome.reselect.tryEmit(Tab.entries[i].route) else nav.switchTab(Tab.entries[i].route)
                },
                onProfile = { nav.navigate(Routes.PROFILE) { launchSingleTop = true } },
                profileBadge = updateBadge(updateState) != null,
                hide = { chrome.progress.value },
            ) { compact ->
                when (Tab.entries[shownTab]) {
                    Tab.DIARY -> TopPill(
                        text = pillDate(day, compact = compact),
                        description = "${spokenDate(day)}. Выбрать другой день",
                        onClick = { pickingDay = true },
                        order = day.toEpochDay(),
                    )
                    Tab.PROGRESS -> TopPill(
                        text = "Вес",
                        description = "Записать вес",
                        icon = PlateIcons.Plus,
                        onClick = { shared.weighNow.value = true },
                    )
                    Tab.BODY -> Unit
                }
            }
        }
    }
    if (pickingDay) {
        DayPickerDialog(
            day = shared.diaryDay.value,
            onPick = { shared.diaryDay.value = it },
            onDismiss = { pickingDay = false },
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

/** Сообщить лаунчеру, что действие из ярлыка выполнено (для подсказок и порядка ярлыков). */
internal fun reportShortcut(context: android.content.Context, action: QuickAction) {
    runCatching { ShortcutManagerCompat.reportShortcutUsed(context, action.shortcutId) }
}

private fun NavHostController.switchTab(route: String) {
    navigate(route) {
        popUpTo(graph.findStartDestination().id) { saveState = true }
        launchSingleTop = true
        restoreState = true
    }
}
