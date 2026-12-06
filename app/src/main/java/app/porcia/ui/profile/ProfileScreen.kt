package app.porcia.ui.profile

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
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.StoredProfile
import app.porcia.data.remote.ClaudeVision
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.SectionCard
import app.porcia.ui.fmtKg
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ProfileUi(
    val loaded: Boolean = false,
    val stored: StoredProfile? = null,
    val currentWeight: Double? = null,
    val bodyFat: Double? = null,
    val apiKey: String = "",
)

class ProfileViewModel(private val container: AppContainer) : ViewModel() {
    val ui: StateFlow<ProfileUi> = combine(
        container.profileStore.profile,
        container.body.latestWeight,
        container.body.latestMeasurement,
        container.profileStore.apiKey,
    ) { p, w, m, key -> ProfileUi(true, p, w?.weightKg, m?.finalPercent, key) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ProfileUi())

    suspend fun save(state: ProfileFormState): Boolean {
        val stored = state.toStored(ui.value.stored) ?: return false
        container.profileStore.save(stored)
        return true
    }

    fun saveKey(key: String) = viewModelScope.launch { container.profileStore.saveApiKey(key) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(vm: ProfileViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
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
        topBar = { TopAppBar(title = { Text("Профиль и норма") }) },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            form.plan()?.let { plan -> SectionCard { PlanSummary(plan) } }

            SectionCard(title = "Как считается норма") {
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

            SectionCard(title = "Параметры") {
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

            ApiKeyCard(ui.apiKey, onSave = { key ->
                vm.saveKey(key)
                scope.launch { snackbar.showSnackbar(if (key.isBlank()) "Ключ удалён" else "Ключ сохранён") }
            })

            SectionCard(title = "Источники данных") {
                NoteText(
                    "Штрихкоды — открытая база Open Food Facts (openfoodfacts.org, лицензия ODbL). " +
                        "Распознавание фото — модель ${ClaudeVision.MODEL} от Anthropic. " +
                        "Дневник, замеры и фото хранятся только на этом телефоне.",
                )
                HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                NoteText(
                    "Приложение не заменяет консультацию врача. При заболеваниях, беременности и кормлении грудью " +
                        "обсудите снижение веса со специалистом.",
                )
            }
        }
    }
}

@Composable
private fun ApiKeyCard(current: String, onSave: (String) -> Unit) {
    val field = rememberTextFieldState(current)
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(current) { field.setTextAndPlaceCursorAtEnd(current) }
    val key = field.text.toString().trim()
    SectionCard(title = "Распознавание фото") {
        NoteText(
            "Для фото еды и оценки % жира по фото нужен API-ключ Anthropic. Получить его: console.anthropic.com → " +
                "API Keys → Create Key. Запросы оплачиваются с вашего аккаунта Anthropic по их тарифам. " +
                "Ключ хранится только на телефоне.",
        )
        Spacer(Modifier.height(8.dp))
        OutlinedSecureTextField(
            state = field,
            label = { Text("API-ключ") },
            placeholder = { Text("sk-ant-…") },
            textObfuscationMode = if (visible) TextObfuscationMode.Visible else TextObfuscationMode.RevealLastTyped,
            trailingIcon = {
                IconButton(onClick = { visible = !visible }) {
                    Icon(
                        if (visible) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                        contentDescription = if (visible) "Скрыть ключ" else "Показать ключ",
                    )
                }
            },
            supportingText = {
                Text(if (current.isBlank()) "Ключ не задан — фото распознаваться не будут" else "Ключ задан")
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = { onSave(key) }, enabled = key != current, modifier = Modifier.fillMaxWidth().height(48.dp)) {
            Text("Сохранить ключ")
        }
        if (current.isNotBlank()) {
            OutlinedButton(onClick = { onSave("") }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Удалить ключ")
            }
        }
    }
}
