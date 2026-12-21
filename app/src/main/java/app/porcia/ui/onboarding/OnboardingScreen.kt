package app.porcia.ui.onboarding

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.getValue
import app.porcia.ui.theme.PorciaMotion
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.porcia.container
import app.porcia.ui.components.SectionCard
import app.porcia.ui.profile.ActivityPicker
import app.porcia.ui.profile.BodyBasicsFields
import app.porcia.ui.profile.PacePicker
import app.porcia.ui.profile.PlanSummary
import app.porcia.ui.profile.ProfileFormState
import app.porcia.ui.profile.WeightFields
import kotlinx.coroutines.launch
import java.time.LocalDate

private val steps = listOf(
    "Расскажите о себе" to "Пол, возраст и рост нужны, чтобы посчитать обмен веществ.",
    "Вес и цель" to "Подберём ориентир по калориям с учётом вашей цели.",
    "Ваша активность" to "Выберите вариант, который ближе к обычной неделе.",
    "Темп и норма" to "Мы посчитали норму под вашу цель. Её можно поменять в профиле.",
)

@Composable
fun OnboardingScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { ProfileFormState(null, null) }
    var step by rememberSaveable { mutableIntStateOf(0) }

    BackHandler(enabled = step > 0) { step-- }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
                Text(
                    "Шаг ${step + 1} из ${steps.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                val progress by animateFloatAsState((step + 1f) / steps.size, PorciaMotion.spatial(), label = "step")
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    drawStopIndicator = {},
                )
            }

            // Шаги сменяются общим горизонтальным сдвигом: вперёд — новый приезжает справа,
            // назад — слева. Заголовок и поля едут вместе, как одна страница.
            AnimatedContent(
                targetState = step,
                modifier = Modifier.weight(1f),
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(PorciaMotion.LONG - 120, easing = PorciaMotion.Emphasized)) { dir * it / 5 } +
                        fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60))) togetherWith
                        (slideOutHorizontally(tween(PorciaMotion.MEDIUM, easing = PorciaMotion.EmphasizedAccelerate)) { -dir * it / 8 } +
                            fadeOut(tween(PorciaMotion.SHORT)))
                },
                label = "onboardingStep",
            ) { s ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        steps[s].first,
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = app.porcia.ui.theme.Geologica, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                        modifier = Modifier.semantics { heading() },
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        steps[s].second,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(16.dp))
                    when (s) {
                        0 -> BodyBasicsFields(state)
                        1 -> WeightFields(state)
                        2 -> ActivityPicker(state)
                        else -> {
                            PacePicker(state)
                            Spacer(Modifier.height(16.dp))
                            state.plan()?.let { plan -> SectionCard { PlanSummary(plan) } }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }

            Row(Modifier.fillMaxWidth().padding(20.dp)) {
                if (step > 0) {
                    OutlinedButton(onClick = { step-- }, modifier = Modifier.weight(1f).height(52.dp)) {
                        Text("Назад")
                    }
                    Spacer(Modifier.width(12.dp))
                }
                Button(
                    onClick = {
                        val valid = when (step) {
                            0 -> state.bodyValid
                            1 -> state.weightsValid
                            else -> true
                        }
                        if (!valid) {
                            state.showErrors = true
                        } else if (step < steps.lastIndex) {
                            state.showErrors = false
                            step++
                        } else {
                            val stored = state.toStored(null) ?: return@Button
                            val weight = state.weightValue ?: return@Button
                            scope.launch {
                                context.container.body.setWeight(LocalDate.now(), weight)
                                context.container.profileStore.save(stored)
                            }
                        }
                    },
                    modifier = Modifier.weight(1f).height(52.dp),
                ) {
                    Text(if (step < steps.lastIndex) "Далее" else "Начать")
                }
            }
        }
    }
}
