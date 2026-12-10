package app.porcia.ui.diary

import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.components.gramTick
import app.porcia.ui.components.stepGrams
import app.porcia.ui.components.gramStep
import app.porcia.ui.components.RepeatStepButton
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.SweepGradientShader
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.container
import app.porcia.data.db.Meal
import app.porcia.domain.food.VoiceMeal
import app.porcia.ui.components.PlateIcons
import app.porcia.domain.food.Spread
import app.porcia.ui.fmtApprox
import app.porcia.ui.fmtInt
import app.porcia.ui.navAccent
import app.porcia.ui.theme.Geologica
import app.porcia.ui.theme.Golos
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.pressScale
import kotlinx.coroutines.delay

/**
 * Голос прямо в строке поиска, как в Telegram: строка загорается, слева — красная точка и время,
 * над строкой — сказанное по мере речи, и в нём сразу видно, какие слова поняты как еда и количество.
 * Распознаёт система (на большинстве телефонов — и без интернета), разбирает фразу [VoiceMeal].
 */
@Stable
internal class VoiceInput(private val context: Context) {
    /** Строка в режиме голоса. */
    var active by mutableStateOf(false)
        private set

    /** Сказанное на сейчас: промежуточный текст распознавания. */
    var text by mutableStateOf("")
        private set

    /** Громкость голоса 0…1 — от неё дышит свечение и точка. */
    var level by mutableFloatStateOf(0f)
        private set

    var startedAt by mutableLongStateOf(0L)
        private set

    /** Речь закончилась или нажали «Готово» — дослушиваем последние слова. */
    var finishing by mutableStateOf(false)
        private set

    private var recognizer: SpeechRecognizer? = null
    private var session = 0
    private var onDone: (String) -> Unit = {}
    private var onFail: (String) -> Unit = {}

    val available: Boolean get() = runCatching { SpeechRecognizer.isRecognitionAvailable(context) }.getOrDefault(false)

    fun start(onDone: (String) -> Unit, onFail: (String) -> Unit) {
        release()
        this.onDone = onDone
        this.onFail = onFail
        text = ""
        level = 0f
        finishing = false
        startedAt = SystemClock.elapsedRealtime()
        active = true
        val id = ++session
        val r = try {
            SpeechRecognizer.createSpeechRecognizer(context)
        } catch (e: RuntimeException) {
            fail(id, "На телефоне нет распознавания речи — найдите еду поиском")
            return
        }
        recognizer = r
        r.setRecognitionListener(Listener(id))
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // Перечисляют с паузами («гречка… и котлета»): не обрываем на первой.
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2000L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
        try {
            r.startListening(intent)
        } catch (e: RuntimeException) {
            fail(id, "Не получилось включить микрофон")
        }
    }

    /** «Готово»: дослушать и отдать текст. Если распознавание молчит — отдаём то, что уже есть. */
    suspend fun finish() {
        if (!active) return
        val id = session
        finishing = true
        runCatching { recognizer?.stopListening() }
        delay(1800)
        if (id == session && active) deliver(id, text)
    }

    /** Для снимков экрана: строка так, будто человек говорит. */
    @androidx.annotation.VisibleForTesting
    internal fun pretend(said: String, level: Float, elapsedMs: Long) {
        active = true
        text = said
        this.level = level
        startedAt = SystemClock.elapsedRealtime() - elapsedMs
    }

    fun cancel() {
        session++
        release()
        active = false
        finishing = false
        text = ""
        level = 0f
    }

    private fun deliver(id: Int, said: String) {
        if (id != session) return
        session++
        release()
        active = false
        finishing = false
        level = 0f
        if (said.isBlank()) onFail("Не расслышали — скажите ещё раз") else onDone(said.trim())
    }

    private fun fail(id: Int, message: String) {
        if (id != session) return
        session++
        release()
        active = false
        finishing = false
        onFail(message)
    }

    private fun release() {
        val r = recognizer ?: return
        recognizer = null
        runCatching { r.cancel() }
        runCatching { r.destroy() }
    }

    private inner class Listener(private val id: Int) : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit

        override fun onRmsChanged(rmsdB: Float) {
            if (id == session) level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
        }

        override fun onEndOfSpeech() {
            if (id == session) finishing = true
        }

        override fun onPartialResults(partialResults: Bundle?) {
            if (id != session) return
            first(partialResults)?.takeIf { it.isNotBlank() }?.let { text = it }
        }

        override fun onResults(results: Bundle?) = deliver(id, first(results)?.takeIf { it.isNotBlank() } ?: text)

        override fun onError(error: Int) {
            if (id != session) return
            if (text.isNotBlank()) return deliver(id, text)
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> deliver(id, "")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    fail(id, "Для распознавания речи нужна связь — или найдите еду поиском")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail(id, "Нет доступа к микрофону")
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> fail(id, "Микрофон занят — попробуйте ещё раз")
                else -> fail(id, "Не получилось распознать речь")
            }
        }

        private fun first(b: Bundle?): String? = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
    }
}

@Composable
internal fun rememberVoiceInput(): VoiceInput {
    val context = LocalContext.current
    val voice = remember(context) { VoiceInput(context.applicationContext) }
    DisposableEffect(voice) { onDispose { voice.cancel() } }
    return voice
}

/** «0:07,4» — как у диктофона. */
internal fun voiceClock(ms: Long): String {
    val tenths = ms / 100
    val s = tenths / 10
    return "%d:%02d,%d".format(s / 60, s % 60, tenths % 10)
}

private val ClockText = TextStyle(fontFamily = Geologica, fontWeight = FontWeight.Normal, fontSize = 17.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum")
private val CancelText = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 20.sp, fontFeatureSettings = "tnum")
private val SaidText = TextStyle(fontFamily = Golos, fontWeight = FontWeight.Normal, fontSize = 19.sp, lineHeight = 26.sp, fontFeatureSettings = "tnum")

/** Цвета свечения — продукты на тарелке: шалфей, мята, шафран, терракота. */
@Composable
private fun glowColors(): List<Color> {
    val h = LocalHues.current
    return listOf(h.sage.accent, h.mint.accent, h.saffron.accent, h.clay.accent, h.sage.accent)
}

/** Мягкое свечение вокруг капсулы: несколько расходящихся контуров с затуханием — без размытия, на любом телефоне. */
private fun DrawScope.halo(colors: List<Color>, spin: Float, level: Float, inset: Float = 0f) {
    val brush = rotatedSweep(colors, spin, center)
    val rings = 8
    for (i in 1..rings) {
        val grow = i * 2.4.dp.toPx()
        val fade = (1f - i / (rings + 1f))
        val alpha = 0.42f * fade * fade * (0.5f + 0.5f * level)
        drawRoundRect(
            brush = brush,
            topLeft = Offset(inset - grow, inset - grow),
            size = Size(size.width - 2 * inset + 2 * grow, size.height - 2 * inset + 2 * grow),
            cornerRadius = CornerRadius((size.height - 2 * inset) / 2 + grow),
            style = Stroke(3.dp.toPx()),
            alpha = alpha,
        )
    }
}

private fun rotatedSweep(colors: List<Color>, degrees: Float, center: Offset): Brush = object : ShaderBrush() {
    override fun createShader(size: Size) = SweepGradientShader(center, colors).apply {
        setLocalMatrix(android.graphics.Matrix().apply { setRotate(degrees, center.x, center.y) })
    }
}

/**
 * Строка поиска в режиме голоса: капсула светится и дышит громкостью, слева — запись и время,
 * в середине — «Отмена», справа — «Готово».
 */
@Composable
internal fun VoiceBar(voice: VoiceInput, onCancel: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val bar = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest
    val reduced = LocalReducedMotion.current
    val colors = glowColors()
    val spin = if (reduced) {
        remember { mutableFloatStateOf(0f) }
    } else {
        rememberInfiniteTransition(label = "voice").animateFloat(0f, 360f, infiniteRepeatable(tween(3600, easing = LinearEasing)), label = "spin")
    }
    val level by animateFloatAsState(voice.level, spring(dampingRatio = 1f, stiffness = 300f), label = "level")
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(voice.active) {
        while (voice.active) {
            now = SystemClock.elapsedRealtime()
            delay(100)
        }
    }
    Box(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to cs.background.copy(alpha = 0f), 0.35f to cs.background.copy(alpha = 0.9f), 1f to cs.background))
            .navigationBarsPadding()
            .padding(start = 10.dp, end = 10.dp, top = 18.dp, bottom = 10.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(66.dp)
                .drawBehind { halo(colors, spin.value, level) }
                .clip(CircleShape)
                .background(bar)
                .drawWithContent {
                    drawContent()
                    drawRoundRect(
                        brush = rotatedSweep(colors, spin.value, center),
                        cornerRadius = CornerRadius(size.height / 2),
                        style = Stroke(2.dp.toPx()),
                        alpha = 1f,
                    )
                }
                .padding(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(16.dp))
            // Красная точка записи — чуть увеличивается, когда говорят громче.
            Box(
                Modifier
                    .size(10.dp)
                    .scale(1f + 0.45f * level)
                    .clip(CircleShape)
                    .background(Color(0xFFE5484D)),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                voiceClock(now - voice.startedAt),
                style = ClockText,
                color = cs.onSurface,
                modifier = Modifier.widthIn(min = 64.dp),
            )
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                Text(
                    "Отмена",
                    style = CancelText,
                    color = navAccent(),
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onCancel)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
            val source = remember { MutableInteractionSource() }
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .clickable(interactionSource = source, indication = null, role = Role.Button, onClick = onDone)
                    .semantics { contentDescription = "Готово" },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .pressScale(source, 0.9f)
                        .clip(CircleShape)
                        .background(navAccent()),
                    contentAlignment = Alignment.Center,
                ) {
                    AnimatedContent(voice.finishing, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "done") { finishing ->
                        Icon(if (finishing) PlateIcons.Check else PlateIcons.ArrowUp, contentDescription = null, tint = Color.White, modifier = Modifier.size(24.dp))
                    }
                }
            }
        }
    }
}

/**
 * Сказанное над строкой — крупно, по мере речи. Еда выделена плашкой, количество — цветом,
 * остальное приглушено: видно, что именно взято в дело.
 */
@Composable
internal fun VoiceTranscript(text: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.4f
    val marks = remember(text) {
        val p = VoiceMeal.parse(text)
        p.marks + p.items.flatMap { i -> i.words.filter { it.norm != "с" }.map { VoiceMeal.Mark(it.start, it.end, VoiceMeal.Role.FOOD) } }
    }
    Surface(
        shape = RoundedCornerShape(26.dp),
        color = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest,
        shadowElevation = 8.dp,
        modifier = modifier.padding(horizontal = 14.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp)) {
            Text("Говорите, что съели", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            if (text.isBlank()) {
                Text("Например: «гречка 200 грамм и котлета»", style = SaidText, color = cs.onSurfaceVariant.copy(alpha = 0.7f))
            } else {
                Text(
                    said(text, marks),
                    style = SaidText,
                    color = cs.onSurface,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

/** Сказанное с подсветкой: еда — плашкой, количество — шафраном, приём пищи — синим, остальное приглушено. */
@Composable
internal fun said(text: String, marks: List<VoiceMeal.Mark>): AnnotatedString {
    val cs = MaterialTheme.colorScheme
    val h = LocalHues.current
    val dim = SpanStyle(color = cs.onSurfaceVariant.copy(alpha = 0.72f))
    return remember(text, marks, cs, h) {
        val sorted = marks.sortedBy { it.start }
        buildAnnotatedString {
            var at = 0
            for (m in sorted) {
                if (m.start < at || m.end > text.length) continue
                if (m.start > at) withStyle(dim) { append(text.substring(at, m.start)) }
                val style = when (m.role) {
                    VoiceMeal.Role.FOOD -> SpanStyle(color = h.sage.content, background = h.sage.container, fontWeight = FontWeight.SemiBold)
                    VoiceMeal.Role.AMOUNT -> SpanStyle(color = h.saffron.content, fontWeight = FontWeight.SemiBold)
                    VoiceMeal.Role.MEAL -> SpanStyle(color = h.berry.content, fontWeight = FontWeight.Medium)
                }
                withStyle(style) { append(text.substring(m.start, m.end)) }
                at = m.end
            }
            if (at < text.length) withStyle(dim) { append(text.substring(at)) }
        }
    }
}

/** Строка результата в листе: что нашли и сколько. */
internal class VoicePick(val line: VoiceMeal.Line, grams: Double) {
    var grams by mutableStateOf(grams)
    val included: Boolean get() = line.food != null && grams > 0
    val kcal: Double get() = line.food?.let { it.kcal100 * grams / 100 } ?: 0.0
}

/**
 * Лист «Записать сказанное»: фраза с подсветкой выбранных слов, найденные блюда с граммами
 * (− и + меняют порцию, − на последнем шаге убирает строку), выбор приёма и «Добавить».
 * Ненайденное — строкой с «Найти»: откроется поиск с этими словами.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoiceSheet(
    result: VoiceMeal.Result,
    meal: Meal,
    onMeal: (Meal) -> Unit,
    onAdd: (List<VoicePick>) -> Unit,
    onSearch: (String) -> Unit,
    onRetry: (() -> Unit)?,
    onDismiss: () -> Unit,
    title: String = "Записать сказанное",
) {
    val cs = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val picks = remember(result) { mutableStateListOf(*result.lines.map { VoicePick(it, it.grams) }.toTypedArray()) }
    val total = picks.filter { it.included }.sumOf { it.kcal }
    val count = picks.count { it.included }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(10.dp))
            Text(said(result.said, result.marks), style = SaidText.copy(fontSize = 17.sp, lineHeight = 24.sp), color = cs.onSurface)
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Meal.entries.forEach { m ->
                    FilterChip(
                        selected = m == meal,
                        onClick = { onMeal(m) },
                        label = { Text(m.title, maxLines = 1) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = LocalHues.current.sage.container,
                            selectedLabelColor = LocalHues.current.sage.content,
                        ),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            picks.forEach { p ->
                VoiceRow(
                    p,
                    onStep = { up, phase ->
                        val next = when {
                            up && p.grams <= 0 -> p.line.grams.coerceAtLeast(gramStep(0.0))
                            else -> stepGrams(p.grams, up, phase)
                        }
                        // Удержанием до нуля не уводим: убрать строку — отдельным нажатием на корзину.
                        if (next != p.grams && !(phase > 0 && next <= 0)) {
                            p.grams = next
                            haptics.gramTick(next)
                        }
                    },
                    onSearch = { onSearch(p.line.query) },
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                if (onRetry != null) {
                    OutlinedButton(onClick = onRetry, modifier = Modifier.height(52.dp)) {
                        Icon(PlateIcons.Mic, contentDescription = null, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Ещё раз")
                    }
                }
                Button(
                    onClick = {
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        onAdd(picks.filter { it.included })
                    },
                    enabled = count > 0,
                    modifier = Modifier.weight(1f).height(52.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = navAccent(), contentColor = Color.White),
                ) {
                    Text(if (count > 0) "Добавить · ${fmtInt(total)} ккал" else "Нечего добавить", maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun VoiceRow(p: VoicePick, onStep: (up: Boolean, phase: Int) -> Unit, onSearch: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val food = p.line.food
    val off = food != null && p.grams <= 0
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 68.dp)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DishThumb(food)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                food?.name ?: "«${p.line.phrase}»",
                style = MaterialTheme.typography.titleSmall,
                color = if (off) cs.onSurfaceVariant else cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                when {
                    food == null -> "Не нашли в справочнике"
                    off -> "Не добавлять"
                    else -> "${fmtApprox(p.kcal, food.spread)} ккал · «${p.line.phrase}»"
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (food == null) {
            TextButton(onClick = onSearch) { Text("Найти") }
        } else {
            Stepper(p.grams, onStep)
        }
    }
}

/** − 200 г +: на последнем шаге «−» превращается в корзину — строку можно убрать. */
@Composable
private fun Stepper(grams: Double, onStep: (up: Boolean, phase: Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .clip(CircleShape)
            .border(1.dp, cs.outlineVariant, CircleShape),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val last = grams > 0 && grams <= gramStep(grams - 0.1)
        RepeatStepButton(
            if (last) PlateIcons.Trash else PlateIcons.Minus,
            if (last) "Не добавлять" else "Меньше",
            enabled = grams > 0,
            onStep = { onStep(false, it) },
        )
        // Число прокручивается в сторону изменения: больше — въезжает снизу, меньше — сверху.
        androidx.compose.animation.AnimatedContent(
            targetState = grams,
            transitionSpec = {
                val up = targetState > initialState
                val enter = androidx.compose.animation.slideInVertically(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedDecelerate)) { h -> if (up) h / 2 else -h / 2 } +
                    androidx.compose.animation.fadeIn(tween(PorciaMotion.SHORT, easing = PorciaMotion.EmphasizedDecelerate))
                val exit = androidx.compose.animation.slideOutVertically(tween(PorciaMotion.QUICK + 30, easing = PorciaMotion.EmphasizedAccelerate)) { h -> if (up) -h / 2 else h / 2 } +
                    androidx.compose.animation.fadeOut(tween(PorciaMotion.QUICK, easing = PorciaMotion.EmphasizedAccelerate))
                enter togetherWith exit
            },
            contentAlignment = Alignment.Center,
            label = "grams",
        ) { g ->
            Text(
                if (g > 0) "${fmtInt(g)} г" else "—",
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = cs.onSurface,
                modifier = Modifier.widthIn(min = 52.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
        RepeatStepButton(PlateIcons.Plus, "Больше", enabled = true, onStep = { onStep(true, it) })
    }
}

/** Картинка блюда: нарисованная для справочника, а нет её — эмодзи на мягкой подложке. */
@Composable
private fun DishThumb(food: VoiceMeal.Food?) {
    if (food == null) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) { Text("?", fontSize = 22.sp, lineHeight = 26.sp) }
    } else {
        app.porcia.ui.food.DishThumb(food.name, catalogId = food.catalogId, barcode = food.barcode, size = 48.dp)
    }
}
