package app.porcia.ui.profile

import app.porcia.ui.theme.heavyFling
import androidx.compose.runtime.saveable.rememberSaveable
import app.porcia.ui.update.updateSubtitle
import app.porcia.ui.update.updateBadge
import app.porcia.ui.update.UpdateSheet
import app.porcia.container
import app.porcia.data.DataExport
import app.porcia.ui.theme.ScreenTitle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import app.porcia.data.vision.ModelState
import app.porcia.data.vision.FoodModelSource
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.StoredProfile
import app.porcia.ui.components.Disclosure
import app.porcia.ui.components.NoteText
import app.porcia.data.ThemeMode
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SegmentedChoice
import app.porcia.ui.components.SettingsRow
import app.porcia.ui.components.SettingsSwitch
import app.porcia.notify.disableEveningSummary
import app.porcia.notify.rememberEnableEveningSummary
import androidx.compose.ui.platform.LocalContext
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.appear
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtKg
import app.porcia.ui.plural
import app.porcia.data.LearnedCorrection
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Чему научилось распознавание по фото. [rows] — «видела → записали» с названиями. */
data class PhotoLearning(val photos: Int, val rows: List<LearnedRow>) {
    val isEmpty get() = photos == 0 && rows.isEmpty()
}

data class LearnedRow(val correction: LearnedCorrection, val seen: String, val chosen: String)

data class ProfileUi(
    val loaded: Boolean = false,
    val stored: StoredProfile? = null,
    val currentWeight: Double? = null,
    val bodyFat: Double? = null,
)

class ProfileViewModel(private val container: AppContainer) : ViewModel() {
    val ui: StateFlow<ProfileUi> = combine(
        container.profileStore.profile,
        container.body.latestWeight,
        container.body.latestMeasurement,
    ) { p, w, m -> ProfileUi(true, p, w?.weightKg, m?.finalPercent) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUi())

    val ring = container.profileStore.ringSummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun setRing(on: Boolean) = viewModelScope.launch { container.profileStore.setRingSummary(on) }

    val theme: StateFlow<ThemeMode> = container.profileStore.themeMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ThemeMode.SYSTEM)

    fun setTheme(mode: ThemeMode) = viewModelScope.launch { container.profileStore.setThemeMode(mode) }

    /** Модель распознавания еды: скачана ли, качается ли. */
    val foodModel: StateFlow<ModelState> = container.foodModelState
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ModelState.Ready)

    fun downloadFoodModel(wifiOnly: Boolean) = container.downloadFoodModel(wifiOnly)

    fun cancelFoodModel() = container.cancelFoodModel()

    fun deleteFoodModel() = container.deleteFoodModel()

    var learning by mutableStateOf<PhotoLearning?>(null)
        private set

    init {
        loadLearning()
    }

    fun loadLearning() = viewModelScope.launch {
        val names = { id: String -> container.catalog[id]?.name }
        val rows = container.diary.photoCorrections().mapNotNull { c ->
            val seen = names(c.seenId) ?: return@mapNotNull null
            val chosen = names(c.chosenId) ?: return@mapNotNull null
            LearnedRow(c, seen, chosen)
        }
        learning = PhotoLearning(container.diary.rememberedPhotos(), rows.take(12))
    }

    fun forget(row: LearnedRow) = viewModelScope.launch {
        container.diary.forgetCorrection(row.correction)
        learning = learning?.let { it.copy(rows = it.rows - row) }
    }

    fun forgetAll() = viewModelScope.launch {
        container.diary.forgetPhotoLearning()
        learning = PhotoLearning(0, emptyList())
    }

    val eveningSummary: StateFlow<Boolean> = container.profileStore.eveningSummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    suspend fun save(state: ProfileFormState): Boolean {
        val stored = state.toStored(ui.value.stored) ?: return false
        container.profileStore.save(stored)
        return true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(
    vm: ProfileViewModel,
    onBack: (() -> Unit)? = null,
    onSources: () -> Unit = {},
    onAdditives: () -> Unit = {},
    onPantry: () -> Unit = {},
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val ring by vm.ring.collectAsStateWithLifecycle()
    val theme by vm.theme.collectAsStateWithLifecycle()
    val summaryOn by vm.eveningSummary.collectAsStateWithLifecycle()
    val foodModel by vm.foodModel.collectAsStateWithLifecycle()
    var modelDialog by remember { mutableStateOf(false) }
    var updateSheet by rememberSaveable { mutableStateOf(false) }
    val enableSummary = rememberEnableEveningSummary()
    val context = LocalContext.current
    if (!ui.loaded || ui.stored == null) return
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    // Форма пересоздаётся, когда меняется сохранённый профиль или вес.
    val form = remember(ui.stored, ui.currentWeight, ui.bodyFat) {
        ProfileFormState(ui.stored, ui.currentWeight, ui.bodyFat)
    }

    Scaffold(
        contentWindowInsets = WindowInsets(0),
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Профиль и норма", style = ScreenTitle) },
                navigationIcon = {
                    if (onBack != null) {
                        IconButton(onClick = onBack) { Icon(PlateIcons.ChevronLeft, contentDescription = "Назад") }
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            form.plan()?.let { plan -> SectionCard(Modifier.appear(0)) { PlanSummary(plan) } }

            SectionCard(Modifier.appear(1)) {
                Disclosure("Как считается норма") {
                    NoteText(
                        "1. Обмен в покое — сколько энергии тело тратит без движения. Если вы сделали замер процента жира, " +
                            "используется более точная формула по сухой массе.\n" +
                            "2. Расход с активностью — обмен в покое × коэффициент активности.\n" +
                            "3. Для снижения веса вычитаем дефицит под выбранный темп (1 кг жира ≈ 7 700 ккал), " +
                            "но не больше 25% от расхода и не ниже безопасного минимума.\n" +
                            "4. Белок — 1,8–2,2 г на кг (сохраняет мышцы при дефиците), жиры — около 28% калорий, " +
                            "остальное — углеводы.\n" +
                            "Через 2–3 недели сверьте темп на вкладке «Прогресс»: если вес стоит, уменьшите норму на 100–150 ккал " +
                            "или добавьте активности.",
                    )
                }
            }

            SectionCard(Modifier.appear(2), title = "Параметры") {
                BodyBasicsFields(form)
                Spacer(Modifier.height(12.dp))
                NoteText(
                    "Текущий вес берётся из последнего взвешивания: " +
                        "${ui.currentWeight?.let { fmtKg(it) } ?: "—"}. Добавить новое — на вкладке «Прогресс».",
                )
                Spacer(Modifier.height(8.dp))
                WeightFields(form, showCurrent = false)
                Spacer(Modifier.height(16.dp))
                Text("Активность", style = MaterialTheme.typography.labelLarge)
                ActivityPicker(form)
                Spacer(Modifier.height(12.dp))
                PacePicker(form)
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = {
                        form.showErrors = true
                        scope.launch {
                            val ok = vm.save(form)
                            snackbar.showSnackbar(if (ok) "Сохранено, норма пересчитана" else "Проверьте поля с ошибками")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().height(52.dp),
                ) { Text("Сохранить") }
            }

            SectionCard(Modifier.appear(3), title = "Настройки") {
                Text("Оформление", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(8.dp))
                SegmentedChoice(ThemeMode.entries, theme, { it.title }, vm::setTheme)
                Spacer(Modifier.height(8.dp))
                HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                SettingsSwitch(
                    PlateIcons.Progress,
                    LocalHues.current.sage,
                    "Кольцо калорий",
                    "Показывать круговую шкалу в дневнике",
                    checked = ring,
                    onChange = { vm.setRing(it) },
                )
                HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                SettingsSwitch(
                    PlateIcons.Dinner,
                    LocalHues.current.plum,
                    "Итог дня в 21:00",
                    "Краткая сводка из дневника",
                    checked = summaryOn,
                    onChange = { on -> if (on) enableSummary() else scope.launch { disableEveningSummary(context) } },
                )
                HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                SettingsRow(
                    PlateIcons.Camera,
                    LocalHues.current.berry,
                    "Распознавание еды по фото",
                    foodModel.describe(),
                    onClick = { modelDialog = true },
                )
                HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                SettingsRow(
                    PlateIcons.Export,
                    LocalHues.current.sage,
                    "Выгрузить данные",
                    "Дневник, вес и замеры — таблицами для Excel или Google Таблиц",
                    onClick = {
                        scope.launch {
                            val shared = runCatching { DataExport.share(context) }
                            when {
                                shared.isFailure -> snackbar.showSnackbar("Не получилось подготовить файлы")
                                shared.getOrNull() == false -> snackbar.showSnackbar("Пока нечего выгружать — дневник пуст")
                            }
                        }
                    },
                )
                HorizontalDivider(color = LocalPlateColors.current.rowDivider)
                SettingsRow(
                    PlateIcons.Pot,
                    LocalHues.current.sage,
                    "Кладовая",
                    "Что есть дома: покупки по штрихкодам, идеи блюд",
                    onClick = onPantry,
                )
                SettingsRow(
                    PlateIcons.Shield,
                    LocalHues.current.clay,
                    "Справочник добавок",
                    "Пищевые добавки E: риск, описание, оценки EFSA",
                    onClick = onAdditives,
                )
                SettingsRow(
                    PlateIcons.Book,
                    LocalHues.current.saffron,
                    "Источники данных",
                    "Базы продуктов, нормы, распознавание, лицензии",
                    onClick = onSources,
                )
                val updates = context.container.updates
                val update by updates.state.collectAsStateWithLifecycle()
                SettingsRow(
                    PlateIcons.Spark,
                    LocalHues.current.clay,
                    "Обновления",
                    updateSubtitle(update, updates.installedVersion),
                    badge = updateBadge(update),
                    onClick = { updateSheet = true },
                )
            }
            vm.learning?.takeUnless { it.isEmpty }?.let { learning ->
                PhotoLearningCard(learning, onForget = vm::forget, onForgetAll = vm::forgetAll)
            }
            if (updateSheet) {
                UpdateSheet(context.container.updates, onDismiss = { updateSheet = false })
            }
            if (modelDialog) {
                FoodModelDialog(
                    foodModel,
                    onDownload = { vm.downloadFoodModel(it); modelDialog = false },
                    onCancel = { vm.cancelFoodModel(); modelDialog = false },
                    onDelete = { vm.deleteFoodModel(); modelDialog = false },
                    onDismiss = { modelDialog = false },
                )
            }
            NoteText(
                "Приложение не заменяет консультацию врача.",
                Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

private fun ModelState.describe(): String {
    val mb = 1_000_000L
    return when (this) {
        ModelState.Ready -> "Модель скачана, работает без интернета"
        is ModelState.Downloading -> "Загружено ${bytes / mb} из ${(total + mb / 2) / mb} МБ"
        is ModelState.Waiting -> if (wifiOnly) "Ожидание Wi-Fi · ${bytes / mb} из ${(total + mb / 2) / mb} МБ" else "Ожидание сети · ${bytes / mb} из ${(total + mb / 2) / mb} МБ"
        is ModelState.Missing -> "Модель не скачана · ${(total + mb / 2) / mb} МБ"
    }
}

/** Скачать, отменить или удалить модель — по тому, в каком она состоянии. */
/**
 * Видно, чему распознавание научилось на ваших исправлениях: «Рис → Булгур · 3 раза».
 * Всё хранится только на телефоне; любое исправление можно забыть.
 */
@Composable
private fun PhotoLearningCard(
    learning: PhotoLearning,
    onForget: (LearnedRow) -> Unit,
    onForgetAll: () -> Unit,
) {
    var confirm by remember { mutableStateOf(false) }
    SectionCard(Modifier.appear(4), title = "Распознавание учится", icon = PlateIcons.Camera, hue = LocalHues.current.berry) {
        Text(
            buildString {
                append("Запомнено снимков: ${learning.photos}")
                if (learning.rows.isNotEmpty()) append(" · исправлений: ${learning.rows.size}")
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(4.dp))
        learning.rows.forEach { row ->
            HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("${row.seen} → ${row.chosen}", style = MaterialTheme.typography.bodyLarge, maxLines = 2)
                    Text(
                        "${row.correction.count} ${plural(row.correction.count, "раз", "раза", "раз")}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                TextButton(onClick = { onForget(row) }) { Text("Забыть") }
            }
        }
        NoteText("Без интернета: исправления и отпечатки снимков (не сами фото) хранятся только на телефоне.")
        TextButton(onClick = { confirm = true }) { Text("Забыть всё") }
    }
    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Забыть всё?") },
            text = { Text("Распознавание перестанет учитывать ваши прошлые фото и исправления.") },
            confirmButton = { TextButton(onClick = { onForgetAll(); confirm = false }) { Text("Забыть") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun FoodModelDialog(
    state: ModelState,
    onDownload: (wifiOnly: Boolean) -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val mb = 1_000_000L
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Модель распознавания") },
        text = {
            Text(
                when (state) {
                    ModelState.Ready -> "Модель занимает ${(FoodModelSource.PARTS.sumOf { it.size } + mb / 2) / mb} МБ. После удаления для распознавания понадобится повторная загрузка."
                    is ModelState.Missing -> "Модель весит ${(state.total + mb / 2) / mb} МБ и скачивается один раз. Фото распознаются на телефоне и никуда не отправляются."
                    else -> "Загрузка идёт в фоне и продолжится после обрыва связи."
                },
            )
        },
        confirmButton = {
            when (state) {
                ModelState.Ready -> TextButton(onClick = onDelete) { Text("Удалить") }
                is ModelState.Missing -> TextButton(onClick = { onDownload(true) }) { Text("По Wi-Fi") }
                is ModelState.Waiting -> TextButton(onClick = { onDownload(false) }) { Text("Качать сейчас") }
                is ModelState.Downloading -> TextButton(onClick = onCancel) { Text("Отменить загрузку") }
            }
        },
        dismissButton = {
            when (state) {
                is ModelState.Missing -> TextButton(onClick = { onDownload(false) }) { Text("Сейчас, по любой сети") }
                is ModelState.Waiting -> TextButton(onClick = onCancel) { Text("Отменить") }
                else -> TextButton(onClick = onDismiss) { Text("Закрыть") }
            }
        },
    )
}
