package app.porcia.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import androidx.activity.ComponentActivity
import androidx.core.content.res.ResourcesCompat
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.R
import app.porcia.data.ImageTools
import app.porcia.data.StoredProfile
import app.porcia.data.db.Meal
import app.porcia.data.vision.BodyOverlay
import app.porcia.data.vision.FoodAssistant
import app.porcia.data.vision.FoodRecognition
import app.porcia.data.vision.GeminiNano
import app.porcia.data.vision.NanoDownload
import app.porcia.data.vision.NanoStatus
import app.porcia.domain.food.NanoFood
import app.porcia.ui.photo.NanoUi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import app.porcia.domain.ActivityLevel
import app.porcia.domain.Sex
import app.porcia.domain.body.BodyKeypoints
import app.porcia.domain.body.BodyPhotoMath
import app.porcia.domain.body.PhotoMeasure
import app.porcia.domain.body.Pt
import app.porcia.domain.body.Silhouette
import app.porcia.domain.food.FoodRanking
import app.porcia.ui.body.BodyScreen
import app.porcia.ui.body.BodySlot
import app.porcia.ui.body.BodyViewModel
import app.porcia.ui.body.SlotState
import app.porcia.ui.photo.PhotoScreen
import app.porcia.ui.photo.PhotoViewModel
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.runBlocking
import app.porcia.domain.food.IngredientsText
import app.porcia.domain.food.OcrLine
import app.porcia.domain.food.Quad
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.robolectric.shadows.ShadowLooper
import org.junit.Rule
import app.porcia.domain.food.LabelParser
import app.porcia.ui.food.ProductScreen
import app.porcia.ui.food.ProductViewModel
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

/**
 * Состояния экранов с компьютерным зрением. Модели MediaPipe на JVM не запускаются,
 * поэтому сюда подаются готовые ответы: оценки классов для еды и силуэт для замера тела.
 * Разметка тела рисуется настоящим кодом приложения (BodyPhotoMath + BodyOverlay).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class VisionTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    @Test
    fun foodResult() {
        val file = runBlocking { ImageTools.save(app, plate(), "food") }
        // Вероятности — как у модели на настоящем фото борща: суп выделяется, хлеб виден в углу кадра.
        val probabilities = mapOf("borscht" to 0.62f, "shchi" to 0.08f, "gen_soup" to 0.4f, "kharcho" to 0.012f)
        val catalog = app.container.catalog
        val extras = FoodRanking.rank(mapOf("rye_bread" to 0.4f), catalog)
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.show(file, FoodRecognition(FoodRanking.rank(probabilities, catalog), extras = extras), 420)
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        shot("20_photo_result")
        scroll()
        shot("21_photo_result_scrolled")
    }

    /** Основная модель колеблется между щами и борщом — спрашиваем Gemini Nano (здесь — заготовленный ответ). */
    @Test
    fun foodNano() {
        app.container.foodAssistant = object : FoodAssistant {
            override suspend fun status() = NanoStatus.Available
            override fun download(): Flow<NanoDownload> = emptyFlow()
            override suspend fun lookAt(bitmap: Bitmap) = NanoFood.parse(
                "borscht | борщ | 350 g\nrye bread | ржаной хлеб | about 60 g\nsour cream | сметана | 20 g\nmicrogreens | микрозелень | 5 g",
            )
        }
        val file = runBlocking { ImageTools.save(app, plate(), "food") }
        val probabilities = mapOf("shchi" to 0.31f, "borscht" to 0.27f, "gen_soup" to 0.4f, "kharcho" to 0.1f)
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.show(file, FoodRecognition(FoodRanking.rank(probabilities, app.container.catalog)), 410, bitmap = plate())
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        settle()
        compose.onNode(hasText("Попробовать с Gemini Nano")).performScrollTo()
        shot("20c_photo_nano_offer")
        vm.askNano()
        repeat(60) { if (vm.nano !is NanoUi.Answer) { Thread.sleep(250); compose.mainClock.advanceTimeBy(250); compose.waitForIdle() } }
        val answer = vm.nano as NanoUi.Answer
        assertEquals("borscht", answer.picks.first().food?.id)
        assertEquals(350.0, answer.picks.first().grams, 0.0)
        compose.onNode(hasText("Ещё раз")).performScrollTo()
        shot("20d_photo_nano_answer")
        vm.takeAll(answer.picks)
        settle()
        assertTrue(vm.items.any { it.food.id == "borscht" && it.g == 350.0 })
    }

    @Test
    fun foodNanoUnavailable() {
        app.container.foodAssistant = object : FoodAssistant {
            override suspend fun status() = NanoStatus.Unavailable(GeminiNano.UNSUPPORTED)
            override fun download(): Flow<NanoDownload> = emptyFlow()
            override suspend fun lookAt(bitmap: Bitmap) = error("недоступна")
        }
        val file = runBlocking { ImageTools.save(app, plate(), "food") }
        val vm = PhotoViewModel(app.container, LocalDate.now(), Meal.LUNCH)
        vm.show(file, FoodRecognition(FoodRanking.rank(mapOf("borscht" to 0.62f, "shchi" to 0.08f), app.container.catalog)), 380, bitmap = plate())
        compose.setContent { PorciaTheme(darkTheme = dark) { InSheetPage { PhotoScreen(vm, {}, {}) } } }
        settle()
        assertTrue(vm.nano is NanoUi.Unavailable)
        compose.onNode(hasText("Как включить")).performScrollTo().performClick()
        settle()
        compose.onNode(hasText("AICore в Google Play")).performScrollTo()
        shot("20e_photo_nano_unavailable")
    }

    @Test
    fun bodyMeasured() {
        runBlocking {
            app.container.profileStore.save(
                StoredProfile(Sex.FEMALE, 32, 168.0, 62.0, ActivityLevel.LIGHT, 0.5, 74.0, LocalDate.now().minusDays(30).toEpochDay()),
            )
            app.container.body.setWeight(LocalDate.now(), 70.4)
        }
        val (photo, mask, kp) = figure()
        val measure = BodyPhotoMath.measure(mask, kp, 168.0, Sex.FEMALE) as PhotoMeasure.Ok
        val photoFile = runBlocking { ImageTools.save(app, photo, "body") }
        val overlayFile = runBlocking { ImageTools.save(app, BodyOverlay.draw(photo, mask, measure, ResourcesCompat.getFont(app, R.font.golos_semibold)), "body") }

        val vm = BodyViewModel(app.container)
        compose.setContent { PorciaTheme(darkTheme = dark) { BodyScreen(vm) } }
        settle()
        vm.setSlot(BodySlot.FRONT, SlotState.Measured(photoFile, overlayFile, measure))
        vm.weight = "70,4"
        vm.neck = "33"
        vm.waist = "79"
        vm.hip = "104"
        settle()
        compose.onNode(hasText("По фото")).performScrollTo()
        shot("22_body_photo")
        compose.onNode(hasText("Крутите модель пальцем — после взмаха она докрутится сама.")).performScrollTo()
        shot("22b_body_3d_photo")
        vm.calculate()
        settle()
        compose.onNode(hasText("Результат")).performScrollTo()
        shot("23_body_result")
    }

    @Test
    fun productLabel() {
        val vm = ProductViewModel(app.container, LocalDate.now(), Meal.SNACK, null, null)
        compose.setContent { PorciaTheme(darkTheme = dark) { ProductScreen(vm, {}, {}) } }
        settle()
        vm.name = "Сырок глазированный"
        vm.applyLabel(
            LabelParser.parse(
                "Пищевая ценность на 100 г: белки 85 г, жиры 23,0 г, углеводы 32,0 г, в т.ч. сахара 28 г. " +
                    "Энергетическая ценность 368 ккал / 1540 кДж",
            ),
        )
        settle()
        shot("24_product_label")
        scroll()
        shot("24b_product_label_scrolled")
    }

    @Test
    fun productIngredients() {
        val vm = ProductViewModel(app.container, LocalDate.now(), Meal.SNACK, null, null)
        compose.setContent { PorciaTheme(darkTheme = dark) { ProductScreen(vm, {}, {}) } }
        settle()
        vm.name = "Йогурт клубничный"
        vm.applyLabel(LabelParser.parse("Пищевая ценность на 100 г: белки 2,8 г, жиры 2,5 г, углеводы 14,1 г. Энергетическая ценность 90 ккал"))
        val found = IngredientsText.extract(
            listOf(
                OcrLine("Состав: молоко нормализованное, сахар, наполни-", Quad.box(0f, 0f, 900f, 40f)),
                OcrLine("тель «Клубника» (клубника, вода, сахар, загусти-", Quad.box(0f, 50f, 900f, 90f)),
                OcrLine("тель модифицированный крахмал E1422, пектин,", Quad.box(0f, 100f, 900f, 140f)),
                OcrLine("ароматизатор натуральный, краситель кармин),", Quad.box(0f, 150f, 900f, 190f)),
                OcrLine("закваска. Может содержать следы арахиса.", Quad.box(0f, 200f, 900f, 240f)),
            ),
        )!!
        runBlocking { vm.applyIngredients(found) }
        vm.showIngredientsResult(found)
        settle()
        repeat(4) { ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS) }
        settle()
        compose.onNode(hasText("Прочитали", substring = true)).performScrollTo()
        shot("24c_product_ingredients")
        compose.onNode(hasText("Сохранить продукт")).performScrollTo()
        shot("24d_product_ingredients_score")
    }

    private fun shot(name: String) {
        settle()
        compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
    }

    private fun settle() {
        repeat(5) {
            Thread.sleep(150)
            compose.mainClock.advanceTimeBy(400)
            compose.waitForIdle()
        }
    }

    private fun scroll() {
        compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.78f, endY = top + bottom * 0.18f) }
        settle()
    }

    /** Тарелка борща сверху — вместо настоящего фото. */
    private fun plate(): Bitmap {
        val b = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        c.drawColor(0xFF8A6A4E.toInt())
        p.color = 0xFFF3EFE8.toInt(); c.drawCircle(600f, 450f, 360f, p)
        p.color = 0xFFE4DED4.toInt(); c.drawCircle(600f, 450f, 270f, p)
        p.color = 0xFF9E2B25.toInt(); c.drawCircle(600f, 450f, 250f, p)
        p.color = 0xFFB8432F.toInt(); c.drawCircle(560f, 420f, 120f, p)
        p.color = 0xFFF7F3EA.toInt(); c.drawOval(600f, 400f, 720f, 470f, p)
        p.color = 0xFF4E7A35.toInt(); c.drawCircle(500f, 520f, 14f, p); c.drawCircle(530f, 560f, 10f, p)
        return b
    }

    /** Схематичный силуэт женщины анфас на однотонном фоне, маска и точки позы к нему. */
    private fun figure(): Triple<Bitmap, Silhouette, BodyKeypoints> {
        val w = 900
        val h = 1200
        val bg = 0xFFD9D2C5.toInt()
        val body = 0xFF5F5A52.toInt()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(bg)
        val p = Paint().apply { color = body; isAntiAlias = false }
        c.drawOval(395f, 100f, 505f, 240f, p) // голова
        c.drawRect(415f, 235f, 485f, 292f, p) // шея
        c.drawPath(
            Path().apply {
                moveTo(330f, 290f); lineTo(570f, 290f)
                quadTo(590f, 400f, 537f, 520f)
                quadTo(575f, 600f, 570f, 660f)
                lineTo(570f, 700f); lineTo(330f, 700f); lineTo(330f, 660f)
                quadTo(325f, 600f, 363f, 520f)
                quadTo(310f, 400f, 330f, 290f)
                close()
            },
            p,
        )
        c.drawRect(340f, 690f, 445f, 1120f, p) // ноги
        c.drawRect(455f, 690f, 560f, 1120f, p)
        val arm = Paint(p).apply { style = Paint.Style.STROKE; strokeWidth = 46f; strokeCap = Paint.Cap.ROUND }
        c.drawLine(340f, 305f, 220f, 660f, arm)
        c.drawLine(560f, 305f, 680f, 660f, arm)
        val pixels = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val mask = Silhouette(w, h, BooleanArray(w * h) { pixels[it] == body })
        val kp = BodyKeypoints(
            nose = Pt(450f, 185f), mouthLeft = Pt(460f, 215f), mouthRight = Pt(440f, 215f),
            leftShoulder = Pt(545f, 300f), rightShoulder = Pt(355f, 300f),
            leftWrist = Pt(680f, 660f), rightWrist = Pt(220f, 660f),
            leftHip = Pt(510f, 640f), rightHip = Pt(390f, 640f),
            leftHeel = Pt(500f, 1118f), rightHeel = Pt(400f, 1118f), leftFoot = Pt(505f, 1116f), rightFoot = Pt(395f, 1116f),
        )
        return Triple(b, mask, kp)
    }
}

class LightVisionScreens : VisionTour(dark = false)

class DarkVisionScreens : VisionTour(dark = true)
