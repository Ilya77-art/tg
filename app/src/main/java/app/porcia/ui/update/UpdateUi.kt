package app.porcia.ui.update

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.porcia.data.update.AppUpdates
import app.porcia.data.update.NoteBlock
import app.porcia.data.update.ReleaseInfo
import app.porcia.data.update.UpdateManager
import app.porcia.data.update.UpdateSource
import app.porcia.data.update.UpdateState
import app.porcia.ui.components.HueBadge
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SettingsSwitch
import app.porcia.ui.fmt1
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.LocalPlateColors
import app.porcia.ui.theme.LocalReducedMotion
import app.porcia.ui.theme.PorciaMotion
import app.porcia.ui.theme.ScreenTitle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Пункт «Что нового»: значок цветом раздела, заголовок и одна-две строки. */
data class WhatsNewItem(val icon: ImageVector, val hue: (app.porcia.ui.theme.Hues) -> Hue, val title: String, val text: String)

/** Что появилось в версии — показывается один раз после обновления и по кнопке в «Обновлениях». */
object ReleaseNotes {
    val V2_7 = listOf(
        WhatsNewItem(PlateIcons.Pot, { it.clay }, "Рецепты", "Соберите блюдо из продуктов, взвесьте готовое — и записывайте его порциями."),
        WhatsNewItem(PlateIcons.Compare, { it.mint }, "Сравнение двух продуктов", "Калории, БЖУ, состав и сколько стоят 100 г белка — рядом, с коротким выводом."),
        WhatsNewItem(PlateIcons.Barcode, { it.sage }, "Кладовая", "Отсканируйте покупки подряд — советы начнут предлагать то, что уже есть дома."),
        WhatsNewItem(PlateIcons.Search, { it.saffron }, "Поиск прощает ошибки", "Найдёт «малако», «uhtxrf» и «макарошки», а «сладкое» и «фрукты» — по смыслу."),
        WhatsNewItem(PlateIcons.Diary, { it.plum }, "Жесты в дневнике", "Удерживайте запись — меню и перенос в другой приём. Потяните дневник вниз — поиск."),
        WhatsNewItem(PlateIcons.Scale, { it.berry }, "Честные цифры", "У оценок по фото и по названию стоит «≈», а за день — вилка калорий."),
        WhatsNewItem(PlateIcons.Spark, { it.clay }, "Обновления здесь же", "Новая версия скачивается и ставится из настроек — с проверкой подписи."),
    )

    val V2_8 = listOf(
        WhatsNewItem(PlateIcons.Spark, { it.clay }, "Движение с весом", "Анимации стали плавнее и неторопливее: всё трогается, разгоняется и мягко садится на место."),
        WhatsNewItem(PlateIcons.Trash, { it.berry }, "Удаление — только нарочно", "Смахнуть запись теперь нужно за середину: на пороге щелчок и красная «защёлка», вернули палец — передумали."),
        WhatsNewItem(PlateIcons.Diary, { it.plum }, "Запись в руке", "Удерживайте запись: она «заряжается» под пальцем, поднимается и плавно опускает остальное в тень."),
        WhatsNewItem(PlateIcons.Plus, { it.sage }, "Кнопки «−» и «+»", "Короткое нажатие — один шаг, удержание — счёт побежит сам. Случайное касание при прокрутке ничего не меняет."),
        WhatsNewItem(PlateIcons.Scan, { it.mint }, "Экраны слоями", "Новый экран наезжает поверх, а прежний отступает в глубину; сканер ловит код в несколько фаз."),
    )

    val V2_9 = listOf(
        WhatsNewItem(PlateIcons.Camera, { it.clay }, "Камера сразу", "Поиск, камера и штрихкод открываются поверх дневника. Снимать можно в первую секунду, галерея — у края."),
        WhatsNewItem(PlateIcons.Book, { it.berry }, "Меню, чек и рецепт по ссылке", "Меню кафе — с калориями и отметкой «лёгкое»; чек — покупками в кладовую; ссылка на рецепт — ингредиентами."),
        WhatsNewItem(PlateIcons.Scale, { it.sage }, "Без весов", "Порция по ладони или кулаку, мерка по карте или вилке рядом с тарелкой, обводка пропущенного соуса пальцем."),
        WhatsNewItem(PlateIcons.Spark, { it.plum }, "Учится на ваших правках", "Исправили рис на булгур — в следующий раз булгур будет первым. Что запомнено, видно в профиле."),
        WhatsNewItem(PlateIcons.Check, { it.mint }, "Отклик рукой", "Двойной щелчок при записи, глухой толчок при выходе за норму и нарастающий — на рекорде. Кольца плещутся."),
    )

    val V3_0 = listOf(
        WhatsNewItem(PlateIcons.Dinner, { it.plum }, "Поздний ужин — ещё вчера", "До 4:00 утра записи идут во вчерашний день: ужин после полуночи не начинает новые сутки."),
        WhatsNewItem(PlateIcons.Diary, { it.clay }, "«Сегодня» и «Вчера»", "Вверху дневника — понятные слова вместо даты. «К сегодня» больше не закрывает записи и уезжает при прокрутке."),
        WhatsNewItem(PlateIcons.Progress, { it.saffron }, "Кольца без повторов", "На дугах — только названия, цифры — под кольцами. Нажмите на центр: покажет, сколько съедено, а не сколько осталось."),
        WhatsNewItem(PlateIcons.Pencil, { it.sage }, "Длинные названия целиком", "Название блюда занимает до двух строк, а ряд быстрых кнопок мягко тает у края — видно, что он листается."),
    )

    fun forVersion(version: String): List<WhatsNewItem>? = when (AppUpdates.versionOf(version)?.split('.')?.take(2)?.joinToString(".")) {
        "3.0" -> V3_0
        "2.9" -> V2_9
        "2.8" -> V2_8
        "2.7" -> V2_7
        else -> null
    }
}

/** «Что нового в версии»: пункты выходят по очереди снизу, как карточки на стол. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WhatsNewSheet(version: String, items: List<WhatsNewItem>, onDone: () -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    fun close() = scope.launch { sheet.hide() }.invokeOnCompletion { onDone() }
    ModalBottomSheet(onDismissRequest = onDone, sheetState = sheet) {
        WhatsNewContent(version, items, onDone = { close() })
    }
}

@Composable
fun WhatsNewContent(version: String, items: List<WhatsNewItem>, onDone: () -> Unit) {
    val hues = LocalHues.current
    val reduced = LocalReducedMotion.current
    Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
        Column(
            Modifier
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp),
        ) {
            Appear(0, reduced) {
                Column {
                    Text(
                        "Что нового",
                        style = MaterialTheme.typography.headlineMedium.copy(fontFamily = app.porcia.ui.theme.Geologica, fontWeight = androidx.compose.ui.text.font.FontWeight.Normal),
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text("в «Порции» $version", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(20.dp))
            items.forEachIndexed { i, item ->
                Appear(i + 1, reduced) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(item.hue(hues).container),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(item.icon, contentDescription = null, tint = item.hue(hues).content, modifier = Modifier.size(24.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.title, style = MaterialTheme.typography.titleMedium)
                            Text(item.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Appear(items.size + 1, reduced) {
            Button(
                onClick = onDone,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).height(52.dp),
            ) { Text("Продолжить") }
        }
    }
}

/** Появление по очереди: сдвиг снизу и проявление, у каждого следующего — небольшая задержка. */
@Composable
private fun Appear(order: Int, reduced: Boolean, content: @Composable () -> Unit) {
    val p = remember { Animatable(if (reduced) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (reduced) return@LaunchedEffect
        delay(140L + order * PorciaMotion.STAGGER)
        p.animateTo(1f, tween(PorciaMotion.LONG, easing = PorciaMotion.EmphasizedDecelerate))
    }
    Box(
        Modifier.graphicsLayer {
            alpha = p.value
            translationY = (1f - p.value) * 18.dp.toPx()
        },
    ) { content() }
}

/** Подпись строки «Обновления» в настройках. */
fun updateSubtitle(state: UpdateState, installed: String): String = when (state) {
    is UpdateState.Available -> "Доступна версия ${state.info.version}"
    is UpdateState.Downloading -> "Скачивается ${state.info.version}: ${percent(state.bytes, state.total)}"
    is UpdateState.Verifying -> "Проверяем ${state.info.version}…"
    is UpdateState.Ready -> "Версия ${state.info.version} готова к установке"
    is UpdateState.Installing -> "Устанавливается ${state.info.version}…"
    is UpdateState.UpToDate -> "Версия $installed — последняя"
    else -> "Версия $installed"
}

fun updateBadge(state: UpdateState): String? = when (state) {
    is UpdateState.Available, is UpdateState.Ready -> "Новое"
    else -> null
}

private fun percent(bytes: Long, total: Long) = if (total > 0) "${(bytes * 100 / total).coerceIn(0, 100)} %" else "${bytes / UpdateManager.MB} МБ"

private fun mb(bytes: Long): String = fmt1(bytes / UpdateManager.MB.toDouble()) + " МБ"

/** Лист «Обновления»: версия, что нового, загрузка с проверкой и установка. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UpdateSheet(updates: UpdateManager, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        UpdateContent(updates)
    }
}

@Composable
fun UpdateContent(updates: UpdateManager) {
    val state by updates.state.collectAsState()
    val auto by updates.autoCheck.collectAsState()
    val hues = LocalHues.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var whatsNew by remember { mutableStateOf(false) }
    // Разрешение ставить приложения меняется в настройках Android — перечитываем по возвращении.
    var canInstall by remember { mutableStateOf(updates.canInstall()) }
    LifecycleResumeEffect(Unit) {
        canInstall = updates.canInstall()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) { if (state is UpdateState.Idle) updates.check() }

    val current = ReleaseNotes.forVersion(updates.installedVersion)
    if (whatsNew && current != null) {
        WhatsNewSheet(updates.installedVersion, current, onDone = { whatsNew = false })
    }

    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            HueBadge(PlateIcons.Spark, hues.clay, size = 44.dp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Обновления", style = ScreenTitle, modifier = Modifier.semantics { heading() })
                Text(
                    "Установлена версия ${updates.installedVersion}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        AnimatedContent(
            targetState = state,
            contentKey = { it::class },
            transitionSpec = {
                (fadeIn(tween(PorciaMotion.MEDIUM, delayMillis = 60)) togetherWith fadeOut(tween(PorciaMotion.SHORT)))
                    .using(SizeTransform(clip = false) { _, _ -> tween(PorciaMotion.MEDIUM, easing = PorciaMotion.Emphasized) })
            },
            label = "update",
        ) { s ->
            when (s) {
                UpdateState.Idle, UpdateState.Checking -> Busy("Спрашиваем GitHub, нет ли новой версии…")
                is UpdateState.UpToDate -> Column {
                    StatusLine(PlateIcons.Check, hues.sage, "У вас последняя версия", "Проверено ${checkedAgo(s.checkedAt)}")
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onClick = { scope.launch { updates.check() } }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text("Проверить ещё раз")
                    }
                }
                is UpdateState.Available -> Column {
                    ReleaseCard(s.info)
                    Spacer(Modifier.height(16.dp))
                    Button(onClick = updates::download, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                        Text(if (s.info.apkSize > 0) "Скачать · ${mb(s.info.apkSize)}" else "Скачать")
                    }
                }
                is UpdateState.Downloading -> Column {
                    ReleaseCard(s.info)
                    Spacer(Modifier.height(16.dp))
                    val target = if (s.total > 0) (s.bytes.toFloat() / s.total).coerceIn(0f, 1f) else 0f
                    val shown by animateFloatAsState(target, tween(PorciaMotion.MEDIUM), label = "dl")
                    LinearProgressIndicator(
                        progress = { shown },
                        modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                        color = hues.clay.accent,
                        trackColor = LocalPlateColors.current.meterTrack,
                        drawStopIndicator = {},
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (s.total > 0) "${mb(s.bytes)} из ${mb(s.total)}" else mb(s.bytes),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = updates::cancelDownload) { Text("Остановить") }
                    }
                }
                is UpdateState.Verifying -> Column {
                    ReleaseCard(s.info)
                    Spacer(Modifier.height(16.dp))
                    Busy("Проверяем файл: контрольную сумму и подпись…")
                }
                is UpdateState.Ready -> Column {
                    ReleaseCard(s.info)
                    Spacer(Modifier.height(16.dp))
                    StatusLine(PlateIcons.Shield, hues.sage, "Файл проверен", "Подпись та же, что у установленной «Порции», контрольная сумма сошлась.")
                    s.note?.let {
                        Spacer(Modifier.height(8.dp))
                        NoteText(it)
                    }
                    Spacer(Modifier.height(16.dp))
                    if (canInstall) {
                        Button(onClick = updates::install, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Text("Установить ${s.info.version}")
                        }
                        Spacer(Modifier.height(6.dp))
                        NoteText("Android спросит подтверждение, приложение перезапустится. Дневник и настройки останутся.")
                    } else {
                        NoteText(
                            "Android разрешает ставить приложения только тем, кому вы это позволили. Разрешите «Порции» " +
                                "один раз — и вернитесь сюда.",
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(
                            onClick = {
                                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                                try {
                                    context.startActivity(intent)
                                } catch (_: ActivityNotFoundException) {
                                    context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().height(52.dp),
                        ) { Text("Разрешить установку") }
                    }
                }
                is UpdateState.Installing -> Busy("Открываем установщик Android…")
                is UpdateState.Failed -> Column {
                    s.info?.let {
                        ReleaseCard(it)
                        Spacer(Modifier.height(16.dp))
                    }
                    StatusLine(PlateIcons.Flag, hues.berry, "Не получилось", s.message)
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        onClick = { if (s.info != null) updates.download() else scope.launch { updates.check() } },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text("Повторить") }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
        HorizontalDivider(color = LocalPlateColors.current.rowDivider)
        SettingsSwitch(
            PlateIcons.Repeat,
            hues.saffron,
            "Проверять раз в день",
            "Один короткий запрос к GitHub при запуске",
            checked = auto,
            onChange = updates::setAutoCheck,
        )
        if (current != null) {
            HorizontalDivider(color = LocalPlateColors.current.rowDivider)
            TextButton(onClick = { whatsNew = true }, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 12.dp)) {
                Text("Что нового в версии ${updates.installedVersion}")
            }
        }
        Spacer(Modifier.height(4.dp))
        NoteText(
            "Обновления берём со страницы релизов приложения на GitHub. Перед установкой сверяем контрольную сумму " +
                "файла и что он подписан тем же ключом, что и установленная «Порция» — подменённую сборку приложение не поставит.",
        )
    }
}

@Composable
private fun ReleaseCard(info: ReleaseInfo) {
    val blocks = remember(info.notes) { AppUpdates.noteBlocks(info.notes) }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            // Лист снизу — surfaceContainerLow; карточка на тон выше, чтобы читалась отдельно.
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(info.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (info.apkSize > 0) {
                Text(mb(info.apkSize), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (blocks.isNotEmpty()) Spacer(Modifier.height(8.dp))
        blocks.take(14).forEach { b ->
            when (b) {
                is NoteBlock.Heading -> Text(
                    b.text,
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
                )
                is NoteBlock.Bullet -> Row(Modifier.padding(vertical = 2.dp)) {
                    Text("•", style = MaterialTheme.typography.bodyMedium, color = LocalHues.current.clay.accent)
                    Spacer(Modifier.width(8.dp))
                    Text(b.text, style = MaterialTheme.typography.bodyMedium)
                }
                is NoteBlock.Text -> Text(b.text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 2.dp))
            }
        }
        if (blocks.size > 14) {
            NoteText("Полный список — на странице релиза.")
        }
    }
}

@Composable
private fun StatusLine(icon: ImageVector, hue: Hue, title: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        HueBadge(icon, hue, size = 32.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun Busy(text: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = LocalHues.current.clay.accent)
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

private fun checkedAgo(at: Long): String {
    val now = System.currentTimeMillis()
    return if (now - at < DateUtils.MINUTE_IN_MILLIS) "только что" else DateUtils.getRelativeTimeSpanString(at, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/**
 * Системное окно «Обновить приложение?» открываем с экрана, который на виду: так Android его
 * точно покажет. Живёт в корне приложения.
 */
@Composable
fun UpdateConfirmLauncher(updates: UpdateManager) {
    val context = LocalContext.current
    val confirm by updates.confirm.collectAsState()
    LaunchedEffect(confirm) {
        val intent = confirm ?: return@LaunchedEffect
        updates.confirmShown()
        runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

/** Ссылка на страницу релизов — на случай, если поставить из приложения не выходит. */
fun releasesPage(): Uri = Uri.parse(UpdateSource.PAGE)
