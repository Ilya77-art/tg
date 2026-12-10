package app.porcia.ui.profile

import app.porcia.ui.theme.heavyFling
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.porcia.domain.advice.NormSource
import app.porcia.domain.food.FoodDataSource
import app.porcia.ui.components.NoteText
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.ScreenTitle
import app.porcia.ui.theme.appear

/**
 * Откуда что взято — всё в одном месте, в настройках. На рабочих экранах ссылок на источники нет,
 * чтобы не отвлекать; здесь — полные названия, авторы и лицензии.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourcesScreen(onBack: () -> Unit) {
    val hues = LocalHues.current
    val ctx = LocalContext.current
    val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Источники данных", style = ScreenTitle) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState(), flingBehavior = heavyFling())
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            SectionCard(Modifier.appear(0), title = "Продукты и состав", icon = PlateIcons.Leaf, hue = hues.sage) {
                Entry(
                    "Блюда и распознавание по фото",
                    "Собственный справочник приложения: калорийность и состав по средним рецептам.",
                )
                FoodDataSource.entries.forEach { Entry(it.short, it.credit) }
                Entry(
                    "Open Food Facts",
                    "Штрихкоды и поиск в интернете — открытая база openfoodfacts.org, данные заполняют покупатели. " +
                        "Офлайн-база штрихкодов в приложении — 2,3 млн продуктов из её выгрузки (декабрь 2026): все товары " +
                        "СНГ и продукты с КБЖУ, кроме продающихся только в США и Канаде; остальное приложение ищет онлайн. " +
                        "Примерное КБЖУ для продуктов без цифр — медианы похожих по названию продуктов оттуда же. " +
                        "Лицензия Open Database License (ODbL); производная база распространяется на тех же условиях, " +
                        "скрипт сборки — tools/barcodes.",
                )
                Entry(
                    "Фото продуктов",
                    "Фото упаковки на карточке продукта и в дневнике — снимки участников Open Food Facts, лицензия " +
                        "Creative Commons BY-SA 3.0. Загружаются по штрихкоду, когда есть интернет, и хранятся на телефоне. " +
                        "Ваши собственные фото еды остаются только на телефоне.",
                )
                Entry(
                    "Картинки блюд",
                    "Иллюстрации к блюдам справочника нарисованы заранее моделью SD-Turbo (Stability AI, " +
                        "Stability AI Community License) с декодером TAESD (лицензия MIT) и лежат в приложении. " +
                        "Это примерный вид блюда, а не фото конкретной порции. Powered by Stability AI.",
                )
                Entry("XZ for Java", "Распаковка офлайн-базы штрихкодов (LZMA2). Проект Tukaani, лицензия 0BSD.")
                Entry("Кофеин", "Для кофе, чая, колы и шоколада оценён по типу продукта.")
            }

            SectionCard(Modifier.appear(1), title = "Нормы и советы", icon = PlateIcons.Book, hue = hues.saffron) {
                Entry(
                    "Витамины и минералы",
                    "EFSA — Dietary Reference Values; соль, калий, насыщенные жиры, сахара и алкоголь — ВОЗ. " +
                        "Нормы для взрослых; при беременности, кормлении и болезнях их назначает врач.",
                )
                NormSource.entries.forEach { Entry(it.short, it.full) }
            }

            SectionCard(Modifier.appear(2), title = "Состав и вредность", icon = PlateIcons.Shield, hue = hues.clay) {
                Entry(
                    "Справочник добавок",
                    "Таксономия пищевых добавок Open Food Facts — названия, классы, оценки EFSA. Лицензия Open Database " +
                        "License (ODbL). Уровни риска и описания добавлены приложением по источникам ниже.",
                )
                Entry(
                    "EFSA",
                    "Европейское агентство по безопасности пищевых продуктов: переоценки добавок, допустимые суточные дозы, " +
                        "риск их превышения у детей и взрослых.",
                )
                Entry(
                    "МАИР (IARC)",
                    "Международное агентство по изучению рака: переработанное мясо и алкоголь — группа 1, аспартам и ряд " +
                        "добавок — группа 2B.",
                )
                Entry(
                    "ВОЗ",
                    "Пределы сахаров (50 г), соли (5 г) и насыщенных жиров в день; руководство по подсластителям (2023); " +
                        "призыв убрать промышленные трансжиры.",
                )
                Entry(
                    "Nutri-Score",
                    "Алгоритм 2023 года (Santé publique France и научный комитет стран Nutri-Score) — пищевая ценность " +
                        "с отдельными таблицами для напитков, жиров и сыров.",
                )
                Entry(
                    "NOVA",
                    "Классификация по степени обработки (Университет Сан-Паулу). Связь ультраобработанных продуктов " +
                        "с болезнями — обзор 45 метаанализов в BMJ (2024).",
                )
                Entry(
                    "Исследования добавок",
                    "Саутгемптонское исследование красителей (Lancet, 2007); эмульгаторы и сердце — когорта " +
                        "NutriNet-Santé (BMJ, 2023); светофор Агентства пищевых стандартов Великобритании.",
                )
            }

            SectionCard(Modifier.appear(2), title = "Распознавание", icon = PlateIcons.Camera, hue = hues.berry) {
                Entry(
                    "SigLIP 2 (Google)",
                    "Модель «картинка — текст» узнаёт блюда на фото, сравнивая снимок с описаниями блюд справочника. " +
                        "Работает через LiteRT (Google). Лицензия Apache 2.0.",
                )
                Entry(
                    "MediaPipe (Google)",
                    "Pose Landmarker — поза и силуэт для замера тела. Лицензия Apache 2.0.",
                )
                Entry("ML Kit (Google)", "Распознавание штрихкодов, строк текста и цифр на этикетках.")
                Entry(
                    "EasyOCR (Jaided AI)",
                    "Модель cyrillic_g2 читает русский текст состава с фото. Лицензия Apache 2.0. Работает через " +
                        "ONNX Runtime (Microsoft, лицензия MIT). Ошибки чтения исправляет словарь слов из составов " +
                        "Open Food Facts (ODbL).",
                )
                Entry(
                    "Gemini Nano (Google)",
                    "Второе мнение о фото еды — встроенная в Android модель, через ML Kit GenAI Prompt API и сервис " +
                        "AICore. Есть не на всех телефонах; модель скачивает и обновляет система. Условия — Google " +
                        "Generative AI Additional Terms of Service.",
                )
                Entry(
                    "Где работает",
                    "Всё распознавание — на телефоне, без интернета (Gemini Nano нужен интернет один раз, чтобы " +
                        "система скачала модель). Фото никуда не отправляются. Чтобы лучше " +
                        "узнавать ваши блюда, приложение помнит числовые «отпечатки» записанных фото — они тоже " +
                        "хранятся только на телефоне.",
                )
            }

            SectionCard(Modifier.appear(3), title = "Ваши данные", icon = PlateIcons.Shield, hue = hues.mint) {
                NoteText(
                    "Дневник, взвешивания, замеры и фото хранятся только на этом телефоне. Штрихкоды ищутся сначала " +
                        "в базе на телефоне; интернет нужен для состава продукта и поиска по названию в Open Food Facts — " +
                        "туда уходит только штрихкод или текст запроса.",
                )
            }

            SectionCard(Modifier.appear(4), title = "Шрифты", icon = PlateIcons.Pencil, hue = hues.plum) {
                Entry("Geologica и Golos Text", "SIL Open Font License 1.1.")
            }

            NoteText(
                "Приложение не заменяет консультацию врача. При заболеваниях, беременности и кормлении грудью " +
                    "обсудите снижение веса со специалистом." + (version?.let { "\n\nПорция $it" } ?: ""),
                Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@Composable
private fun Entry(title: String, text: String) {
    Column(Modifier.padding(bottom = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(2.dp))
        NoteText(text)
    }
}
