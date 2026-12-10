package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.longClick
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.StoredProfile
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.db.FoodEntryEntity
import app.porcia.data.db.FoodSource
import app.porcia.data.db.Meal
import app.porcia.data.db.ProductEntity
import app.porcia.data.db.ProductSource
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Challenge
import app.porcia.domain.ChallengeKind
import app.porcia.domain.Sex
import app.porcia.domain.body.TestShapes
import app.porcia.ui.AppRoot
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.math.sin

/**
 * Скриншоты экранов на JVM (Robolectric + Roborazzi), чтобы видеть дизайн без телефона.
 * Запуск: ./gradlew :app:recordRoborazziDebug --tests 'app.porcia.screens.*'
 * Картинки: app/build/screens/{light,dark}/.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class ScreenshotTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"

    @Test
    fun tour() {
        seed()
        val app = ApplicationProvider.getApplicationContext<PorciaApp>()
        compose.setContent { PorciaTheme(darkTheme = dark) { AppRoot() } }
        settle()
        shot("01_diary")
        // Потянуть дневник вниз от самого верха: в щели вытягивается капсула поиска («Отпустите — поиск»).
        compose.onRoot().performTouchInput {
            down(Offset(centerX, bottom * 0.3f))
            repeat(14) { moveBy(Offset(0f, 30f)) }
        }
        compose.mainClock.advanceTimeBy(300)
        compose.onRoot().captureRoboImage("build/screens/$folder/01_pull_search.png")
        compose.onRoot().performTouchInput { up() }
        screen("01_pull_opened")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()
        shot("01_pull_back")
        // Ниже дуг — карточки приёмов с фото, быстрые кнопки и строка поиска.
        scroll(0.45f)
        shot("01a_diary_meals")
        scroll(0.6f)
        shot("01a2_diary_quick")
        // Быстрая кнопка: «+» на миг сменяется галочкой; «Отменить» убирает запись.
        compose.onAllNodes(hasContentDescription("Добавить: ", substring = true))[0].performClick()
        compose.mainClock.advanceTimeBy(350)
        compose.onRoot().captureRoboImage("build/screens/$folder/01a3_quick_added.png")
        tapText("Отменить")
        toTop()

        // Вечером над приёмами пищи стоит итог дня — докручиваем до записи.
        reveal("Кофе с молоком")
        // Смахивание записи: палец ещё на экране — видна подложка удаления.
        compose.onAllNodes(hasText("Кофе с молоком"))[0].performTouchInput {
            down(centerRight - Offset(20f, 0f))
            moveBy(Offset(-width * 0.3f, 0f))
            moveBy(Offset(-width * 0.3f, 0f))
        }
        // За серединой — «защёлка»: подложка налилась красным, корзина вздрогнула и стала крупнее.
        compose.mainClock.advanceTimeBy(400)
        compose.onRoot().captureRoboImage("build/screens/$folder/01b_diary_swipe.png")
        compose.onAllNodes(hasText("Кофе с молоком"))[0].performTouchInput {
            moveBy(Offset(width * 0.6f, 0f))
            up()
        }
        settle()

        // Долгое нажатие на запись — меню: изменить, ещё порция, удалить.
        compose.onAllNodes(hasText("Кофе с молоком"))[0].performTouchInput { longClick() }
        screen("01c_entry_menu")
        tapText("Изменить порцию")
        screen("02b_entry_sheet")
        tapText("Сохранить")

        // Долгое нажатие и, не отпуская, повести: сверху док приёмов, запись «в руке» над целью.
        val coffee = compose.onAllNodes(hasText("Кофе с молоком"))[0].fetchSemanticsNode().boundsInRoot.center
        compose.onRoot().performTouchInput { down(coffee) }
        compose.mainClock.advanceTimeBy(800)
        compose.onRoot().performTouchInput { repeat(4) { moveBy(Offset(0f, -40f)) } }
        compose.mainClock.advanceTimeBy(400)
        val lunch = compose.onAllNodes(hasText("Обед")).fetchSemanticsNodes().minBy { it.boundsInRoot.top }.boundsInRoot.center
        compose.onRoot().performTouchInput {
            val from = currentPosition()!!
            repeat(8) { i -> moveTo(from + (lunch - from) * ((i + 1) / 8f)) }
        }
        compose.mainClock.advanceTimeBy(400)
        compose.onRoot().captureRoboImage("build/screens/$folder/01c2_entry_drag.png")
        compose.onRoot().performTouchInput { up() }
        shot("01c3_entry_moved")
        tapText("Вернуть")

        // Нижняя строка: камера, штрихкод и поиск — листом поверх дневника. Камера сразу снимает.
        compose.onNodeWithContentDescription("Сфотографировать еду").performClick()
        shot("03_photo")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()

        // Скопировали список еды — в поиске появится «Вставить из буфера».
        compose.activityRule.scenario.onActivity {
            it.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("еда", "гречка 200 г, курица 150 г"))
        }
        // Лист поиска вырастает из капсулы: кадр посреди раскрытия.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Поиск еды").performClick()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        compose.mainClock.advanceTimeBy(260)
        compose.onRoot().captureRoboImage("build/screens/$folder/04a_search_opening.png")
        compose.mainClock.autoAdvance = true
        shot("04_search")
        compose.onNode(hasSetTextAction()).performTextInput("суп")
        settle()
        shot("04b_search_query")
        // Набрано в английской раскладке: «гречка», найденное подсвечено.
        compose.onNode(hasSetTextAction()).performTextClearance()
        compose.onNode(hasSetTextAction()).performTextInput("uhtxrf")
        settle()
        shot("04c_search_layout")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()

        // Подсказка к только что записанной еде: сладкий напиток.
        runBlocking {
            app.container.diary.log(
                entry(LocalDate.now().toEpochDay(), Meal.SNACK, "Кола", 330.0, 139.0, 0.0, 0.0, 35.0).copy(micros = "sug=35;na=30;caf=32"),
            )
        }
        shot("01e_diary_tip")

        // Прошлый день: дуги смахиваются вправо — вчера, там итог дня.
        toTop()
        compose.onRoot().performTouchInput {
            val y = height * 0.3f
            swipe(Offset(width * 0.15f, y), Offset(width * 0.85f, y), durationMillis = 250)
        }
        shot("01f_past_day")
        scroll(0.7f)
        shot("01g_past_day_review")
        toTop()
        // Плашка даты открывает календарь; «Сегодня» возвращает в текущий день.
        compose.onNodeWithContentDescription("Выбрать другой день", substring = true).performClick()
        screen("01h_day_picker")
        tapText("Сегодня")

        scroll()
        shot("02_diary_scrolled")
        scroll()
        tapText("Витамины и минералы")
        shot("18_nutrients")
        scroll()
        shot("18b_nutrients_scrolled")
        scroll()
        shot("18c_nutrients_scrolled2")
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        settle()

        tab("Прогресс")
        shot("05_progress")
        scroll(0.5f)
        shot("05b_progress_forecast")
        scroll(0.5f)
        shot("06_progress_scrolled")
        scroll()
        shot("07_progress_scrolled2")
        scroll()
        shot("07b_progress_scrolled3")

        tab("Тело")
        shot("08_body")
        scroll(0.6f)
        shot("08b_body_3d")
        scroll()
        shot("09_body_scrolled")
        scroll()
        shot("10_body_scrolled2")

        scroll()
        shot("10b_body_scrolled3")

        showBar()
        compose.onNodeWithContentDescription("Профиль и норма").performClick()
        shot("11_profile")
        scroll()
        shot("12_profile_scrolled")
        scroll()
        tapText("Источники данных")
        shot("19_sources")
        scroll()
        shot("19b_sources_scrolled")
    }

    /** Первый запуск: профиля нет — показывается знакомство. */
    @Test
    fun onboarding() {
        // DataStore живёт в памяти процесса между тестами — анкету стираем явно.
        runBlocking { ApplicationProvider.getApplicationContext<PorciaApp>().container.profileStore.clear() }
        compose.setContent { PorciaTheme(darkTheme = dark) { AppRoot() } }
        settle()
        shot("00_onboarding")
    }

    private fun shot(name: String) {
        settle()
        compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
    }

    /** Весь экран со всеми окнами (нижние листы и диалоги — отдельные окна). */
    private fun screen(name: String) {
        settle()
        captureScreenRoboImage("build/screens/$folder/$name.png")
    }

    private fun settle() {
        repeat(4) {
            Thread.sleep(120)
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
    }

    private fun scroll(part: Float = 1f) {
        compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.78f, endY = bottom * (0.78f - 0.6f * part)) }
        settle()
    }

    /** Прокрутить, пока [text] не окажется на экране выше нижней панели. */
    private fun reveal(text: String) {
        val height = compose.onRoot().fetchSemanticsNode().size.height
        repeat(8) {
            val visible = compose.onAllNodes(hasText(text)).fetchSemanticsNodes()
                .any { it.boundsInRoot.top > 0f && it.boundsInRoot.bottom < height * 0.82f }
            if (visible) return
            scroll(0.4f)
        }
    }

    private fun tapText(text: String) {
        compose.onAllNodes(hasText(text))[0].performClick()
        settle()
    }

    /** Дневник в самое начало — без жеста: смахивание вниз у верха открыло бы поиск. */
    private fun toTop() {
        compose.onAllNodes(hasScrollToIndexAction())[0].performScrollToIndex(0)
        settle()
    }

    /** Листнуть немного вверх — шапка, спрятанная при прокрутке вниз, возвращается. */
    private fun showBar() {
        compose.onRoot().performTouchInput { swipeDown(startY = bottom * 0.3f, endY = bottom * 0.62f) }
        settle()
    }

    private fun tab(title: String) {
        showBar()
        compose.onNode(hasText(title) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).performClick()
        settle()
    }

    private fun seed() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<PorciaApp>()
        val c = app.container
        val today = LocalDate.now()
        val start = today.minusDays(56)
        c.profileStore.save(
            StoredProfile(
                sex = Sex.FEMALE,
                age = 32,
                heightCm = 168.0,
                targetWeightKg = 62.0,
                activity = ActivityLevel.LIGHT,
                paceKgPerWeek = 0.5,
                startWeightKg = 74.0,
                startEpochDay = start.toEpochDay(),
            ),
        )
        for (d in 0..56 step 1) {
            if (d % 7 == 3) continue // пропущенные дни, как в жизни
            val w = 74.0 - d * 0.068 + 0.35 * sin(d * 1.7)
            c.body.setWeight(start.plusDays(d.toLong()), Math.round(w * 10) / 10.0)
        }
        listOf(Triple(0L, 33.4, 74.0), Triple(28L, 32.0, 72.1), Triple(53L, 30.9, 70.4)).forEach { (d, pct, w) ->
            c.body.addMeasurement(
                BodyMeasurementEntity(
                    epochDay = start.plusDays(d).toEpochDay(), weightKg = w, neckCm = 33.0, waistCm = 84.0 - d * 0.1,
                    hipCm = 104.0 - d * 0.08, navyPercent = pct + 0.4, bmiPercent = pct - 0.8, photoPercent = null,
                    finalPercent = pct, photoPath = null, comment = null,
                    shape = if (d == 0L) null else TestShapes.shape(168.0, waist = 1.0 - (d - 28) * 0.0024).encode(),
                ),
            )
        }
        // История питания за 4 недели.
        for (d in 1..27) {
            val day = today.minusDays(d.toLong()).toEpochDay()
            val kcal = 1650.0 + 260 * sin(d * 2.3) + if (d % 6 == 0) 450 else 0
            c.diary.add(entry(day, Meal.LUNCH, "Обед", 350.0, kcal, kcal * 0.075, kcal * 0.035, kcal * 0.11))
        }
        // Вчерашний ужин — сегодня в пустом ужине появится «Как вчера».
        val y = today.minusDays(1).toEpochDay()
        c.diary.addAll(
            listOf(
                entry(y, Meal.DINNER, "Гречка с курицей", 300.0, 420.0, 32.0, 11.0, 46.0),
                entry(y, Meal.DINNER, "Салат из огурцов", 150.0, 60.0, 1.2, 4.5, 3.6),
            ),
        )
        val t = today.toEpochDay()
        // Свои фото еды: рисованные снимки вместо настоящих (см. FakeFoodPhotos).
        val photos = java.io.File(app.filesDir, "photos/food")
        val oatmeal = FakeFoodPhotos.write(java.io.File(photos, "oatmeal.jpg"), FakeFoodPhotos.Dish.OATMEAL)
        val borscht = FakeFoodPhotos.write(java.io.File(photos, "borscht.jpg"), FakeFoodPhotos.Dish.BORSCHT)
        fun at(h: Int, m: Int) = today.atTime(h, m).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        c.diary.addAll(
            listOf(
                entry(t, Meal.BREAKFAST, "Овсянка на молоке с бананом", 320.0, 352.0, 12.4, 9.1, 55.0, FoodSource.PHOTO)
                    .copy(photoPath = oatmeal.absolutePath, createdAt = at(8, 30), micros = "fib=5.6;sug=21;sfa=4.6;mufa=2.5;pufa=1.4;chol=14;na=120;k=760;ca=260;mg=120;p=420;fe=2.4;zn=2.6;cu=0.3;mn=2.1;se=14;va=85;vd=0.4;ve=0.6;vk=1.5;vc=9;b1=0.42;b2=0.5;b3=1.6;b5=1.5;b6=0.6;b9=48;b12=1.1;cho=70"),
                entry(t, Meal.BREAKFAST, "Кофе с молоком", 250.0, 58.0, 3.0, 3.2, 4.6)
                    .copy(createdAt = at(8, 32), micros = "sug=4.6;sfa=2;na=45;k=330;ca=110;mg=18;p=95;va=30;vd=0.1;b2=0.2;b12=0.4;caf=80"),
                entry(t, Meal.LUNCH, "Борщ со сметаной", 350.0, 245.0, 9.8, 12.6, 22.4, FoodSource.PHOTO)
                    .copy(photoPath = borscht.absolutePath, createdAt = at(13, 10), micros = "fib=5.2;sug=11;sfa=5.4;mufa=3.8;pufa=1.6;chol=30;na=1050;k=840;ca=90;mg=50;p=150;fe=2.1;zn=1.6;cu=0.2;mn=0.5;se=6;va=180;vd=0.2;ve=1.1;vk=12;vc=21;b1=0.12;b2=0.15;b3=2.1;b5=0.6;b6=0.3;b9=70;b12=0.4;cho=40"),
                entry(t, Meal.LUNCH, "Хлеб ржаной", 40.0, 86.0, 2.6, 0.5, 16.6)
                    .copy(micros = "fib=2.3;sug=1;sfa=0.1;na=240;k=80;ca=12;mg=16;p=50;fe=0.9;zn=0.5;se=7;b1=0.09;b2=0.05;b3=0.6;b6=0.03;b9=20"),
                entry(t, Meal.LUNCH, "Котлета куриная", 110.0, 209.0, 19.6, 12.1, 6.0)
                    .copy(micros = "fib=0.3;sfa=3.4;mufa=5;pufa=2.6;chol=95;na=430;k=260;ca=20;mg=26;p=190;fe=1.1;zn=1.6;se=17;va=20;vd=0.2;ve=0.5;b1=0.08;b2=0.17;b3=6.5;b5=1;b6=0.4;b9=8;b12=0.3;cho=70"),
                entry(t, Meal.SNACK, "Творог 5%", 180.0, 216.0, 30.6, 9.0, 3.2, FoodSource.BARCODE),
            ),
        )
        // Челленджи: белок — пятый день из семи, без сладких напитков — седьмой из четырнадцати.
        c.profileStore.startChallenge(Challenge(ChallengeKind.PROTEIN, today.minusDays(4).toEpochDay(), 7))
        c.profileStore.startChallenge(Challenge(ChallengeKind.NO_SWEET_DRINKS, today.minusDays(6).toEpochDay(), 14))
        listOf(
            ProductEntity("4607001234567", "Творог 5%", "Простоквашино", 120.0, 17.0, 5.0, 1.8, 180.0, ProductSource.OPEN_FOOD_FACTS),
            ProductEntity("custom:1", "Гречка отварная", null, 110.0, 4.2, 1.1, 21.3, 200.0, ProductSource.USER),
            ProductEntity("4600000000001", "Кефир 1%", "Домик в деревне", 40.0, 3.0, 1.0, 4.0, 250.0, ProductSource.OPEN_FOOD_FACTS),
        ).forEach { c.diary.saveProduct(it) }
    }

    private fun entry(
        day: Long, meal: Meal, name: String, grams: Double, kcal: Double, p: Double, f: Double, cb: Double,
        source: FoodSource = FoodSource.MANUAL,
    ) = FoodEntryEntity(epochDay = day, meal = meal, name = name, grams = grams, kcal = kcal, protein = p, fat = f, carbs = cb, source = source)
}

class LightScreens : ScreenshotTour(dark = false)

class DarkScreens : ScreenshotTour(dark = true)
