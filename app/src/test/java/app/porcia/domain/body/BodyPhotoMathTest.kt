package app.porcia.domain.body

import app.porcia.domain.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.PI
import kotlin.math.abs

class BodyPhotoMathTest {

    /**
     * Схематичный человек анфас 900 px ростом на кадре 600×1000: голова, шея 60 px, плечи,
     * корпус 160 px (талия), таз 190 px, ноги. Руки отведены в стороны.
     */
    private fun figure(waistPx: Int = 160): Pair<Silhouette, BodyKeypoints> {
        val w = 600
        val h = 1000
        val bits = BooleanArray(w * h)
        fun fill(x0: Int, x1: Int, y0: Int, y1: Int) {
            for (y in y0..y1) for (x in x0..x1) bits[y * w + x] = true
        }
        val cx = 300
        fill(cx - 55, cx + 55, 50, 190) // голова (макушка y=50)
        fill(cx - 30, cx + 30, 191, 240) // шея
        fill(cx - 110, cx + 110, 241, 330) // плечи и грудь
        fill(cx - waistPx / 2, cx + waistPx / 2, 331, 520) // талия
        fill(cx - 95, cx + 95, 521, 600) // таз
        fill(cx - 90, cx - 10, 601, 950) // ноги (пятки y=950)
        fill(cx + 10, cx + 90, 601, 950)
        fill(cx - 260, cx - 120, 250, 280) // руки в стороны
        fill(cx + 120, cx + 260, 250, 280)
        val kp = BodyKeypoints(
            nose = Pt(300f, 140f), mouthLeft = Pt(290f, 170f), mouthRight = Pt(310f, 170f),
            leftShoulder = Pt(400f, 250f), rightShoulder = Pt(200f, 250f),
            leftWrist = Pt(540f, 265f), rightWrist = Pt(60f, 265f),
            leftHip = Pt(360f, 560f), rightHip = Pt(240f, 560f),
            leftHeel = Pt(350f, 950f), rightHeel = Pt(250f, 950f), leftFoot = Pt(355f, 948f), rightFoot = Pt(245f, 948f),
        )
        return Silhouette(w, h, bits) to kp
    }

    @Test
    fun `measures a schematic front figure`() {
        val (mask, kp) = figure()
        val m = BodyPhotoMath.measure(mask, kp, heightCm = 180.0, sex = Sex.MALE) as PhotoMeasure.Ok
        assertEquals(PhotoView.FRONT, m.view)
        assertEquals(50, m.topY)
        assertEquals(950, m.bottomY)
        assertEquals(5.0, m.pxPerCm, 1e-9) // 900 px / 180 см
        assertEquals(161, m.waist.width)
        assertEquals(61, m.neck!!.width)
        assertEquals(191, m.hip!!.width)

        val e = BodyPhotoMath.estimate(Sex.MALE, 180.0, m, side = null)!!
        // Талия 32,2 см шириной, глубина 0,78 от ширины → обхват ≈ 89 см.
        assertEquals(BodyPhotoMath.ellipseCircumference(32.2, 32.2 * 0.78), e.waistCm, 0.01)
        assertEquals(PI * 12.2, e.neckCm!!, 0.01) // шея — круг
        assertNotNull(e.navyPercent)
        assertEquals(64 - 20 * 180.0 / e.waistCm, e.rfmPercent, 1e-9)
        assertEquals((e.rfmPercent + e.navyPercent!!) / 2, e.percent, 1e-9)
        assertEquals(5.0, e.errorPercent, 0.0)
    }

    @Test
    fun `explains what is wrong with the photo`() {
        val (mask, kp) = figure()
        val noFeet = kp.copy(
            leftHeel = Pt(0f, 0f, 0.1f), rightHeel = Pt(0f, 0f, 0.1f), leftFoot = Pt(0f, 0f, 0.1f), rightFoot = Pt(0f, 0f, 0.1f),
        )
        assertTrue((BodyPhotoMath.measure(mask, noFeet, 180.0, Sex.MALE) as PhotoMeasure.Problem).message.contains("ступней"))

        val (fat, kp2) = figure(waistPx = 300) // руки «прилипли» к корпусу — силуэт слишком широкий
        assertTrue((BodyPhotoMath.measure(fat, kp2, 180.0, Sex.MALE) as PhotoMeasure.Problem).message.contains("Руки"))

        val turned = kp.copy(leftShoulder = Pt(320f, 250f), rightShoulder = Pt(230f, 250f))
        assertTrue((BodyPhotoMath.measure(mask, turned, 180.0, Sex.MALE) as PhotoMeasure.Problem).message.contains("ровно"))
    }

    /** Профиль: кончик носа модель ставит на 6 px за краем силуэта головы — макушка всё равно находится. */
    @Test
    fun `finds the head in profile when the nose is just outside the silhouette`() {
        val w = 400
        val h = 1000
        val bits = BooleanArray(w * h)
        fun fill(x0: Int, x1: Int, y0: Int, y1: Int) {
            for (y in y0..y1) for (x in x0..x1) bits[y * w + x] = true
        }
        fill(150, 250, 50, 190) // голова
        fill(180, 230, 191, 240) // шея
        fill(140, 260, 241, 600) // корпус, глубина 121 px
        fill(150, 250, 601, 950) // ноги
        val kp = BodyKeypoints(
            nose = Pt(256f, 140f), mouthLeft = Pt(240f, 170f), mouthRight = Pt(238f, 168f),
            leftShoulder = Pt(200f, 250f), rightShoulder = Pt(205f, 250f),
            leftWrist = Pt(200f, 560f, 0.2f), rightWrist = Pt(205f, 560f),
            leftHip = Pt(200f, 560f), rightHip = Pt(203f, 560f),
            leftHeel = Pt(190f, 950f), rightHeel = Pt(195f, 950f), leftFoot = Pt(240f, 948f), rightFoot = Pt(242f, 948f),
        )
        val m = BodyPhotoMath.measure(Silhouette(w, h, bits), kp, 180.0, Sex.MALE) as PhotoMeasure.Ok
        assertEquals(PhotoView.SIDE, m.view)
        assertEquals(50, m.topY)
        assertEquals(121, m.waist.width)
    }

    /**
     * Анфас с опущенными руками: предплечья отделены от талии, а кисти касаются таза, и маска
     * сливает их с ним. [valley] — уверенность модели на стыке руки и таза (null — карты уверенности нет).
     */
    private fun armsDown(valley: Float?): PhotoMeasure.Ok {
        val w = 600
        val h = 1000
        val bits = BooleanArray(w * h)
        fun fill(x0: Int, x1: Int, y0: Int, y1: Int) {
            for (y in y0..y1) for (x in x0..x1) bits[y * w + x] = true
        }
        fill(245, 355, 50, 190) // голова
        fill(270, 330, 191, 240) // шея
        fill(190, 410, 241, 330) // плечи и грудь
        fill(220, 380, 331, 520) // талия 161 px
        fill(205, 395, 521, 600) // таз 191 px
        fill(210, 290, 601, 950) // ноги
        fill(310, 390, 601, 950)
        fill(180, 204, 250, 640) // руки вдоль тела: у таза касаются его
        fill(396, 420, 250, 640)
        val probability = valley?.let { v ->
            FloatArray(w * h) { i -> if (bits[i]) 1f else 0f }.also { p ->
                for (y in 521..600) {
                    p[y * w + 205] = v
                    p[y * w + 395] = v
                }
            }
        }
        val kp = BodyKeypoints(
            nose = Pt(300f, 140f), mouthLeft = Pt(290f, 170f), mouthRight = Pt(310f, 170f),
            leftShoulder = Pt(400f, 250f), rightShoulder = Pt(200f, 250f),
            leftWrist = Pt(408f, 580f), rightWrist = Pt(192f, 580f),
            leftHip = Pt(360f, 560f), rightHip = Pt(240f, 560f),
            leftHeel = Pt(350f, 950f), rightHeel = Pt(250f, 950f), leftFoot = Pt(355f, 948f), rightFoot = Pt(245f, 948f),
            leftElbow = Pt(408f, 420f), rightElbow = Pt(192f, 420f),
            leftIndex = Pt(408f, 615f), rightIndex = Pt(192f, 615f), leftPinky = Pt(410f, 612f), rightPinky = Pt(190f, 612f),
        )
        return BodyPhotoMath.measure(Silhouette(w, h, bits, probability), kp, 180.0, Sex.MALE) as PhotoMeasure.Ok
    }

    @Test
    fun `arms touching the hips are not counted in the hip width`() {
        // Провал уверенности на стыке — граница ровно по нему.
        val clear = armsDown(valley = 0.6f)
        assertEquals(161, clear.waist.width)
        assertEquals(Span(clear.hip!!.y, 205, 395), clear.hip)
        // Без карты уверенности — граница по оси и толщине руки, с точностью до пары пикселей.
        val guessed = armsDown(valley = null).hip!!
        assertTrue("hip ${guessed.width}", abs(guessed.width - 191) <= 4)
    }

    @Test
    fun `side photo replaces the typical depth`() {
        val (mask, kp) = figure()
        val front = BodyPhotoMath.measure(mask, kp, 180.0, Sex.MALE) as PhotoMeasure.Ok
        val side = front.copy(view = PhotoView.SIDE, waist = Span(400, 0, 119), neck = Span(200, 0, 59), hip = Span(560, 0, 129))
        val e = BodyPhotoMath.estimate(Sex.MALE, 180.0, front, side)!!
        assertTrue(e.usedSide)
        assertEquals(BodyPhotoMath.ellipseCircumference(32.2, 24.0), e.waistCm, 0.01)
        assertEquals(3.5, e.errorPercent, 0.0)
    }

    @Test
    fun `formulas match references`() {
        assertEquals(PI * 10, BodyPhotoMath.ellipseCircumference(10.0, 10.0), 1e-9)
        // Эллипс 2a=20, 2b=10: точный периметр 48,442.
        assertEquals(48.442, BodyPhotoMath.ellipseCircumference(20.0, 10.0), 0.01)
        assertEquals(24.0, BodyPhotoMath.rfm(Sex.MALE, 180.0, 90.0), 1e-9)
        assertEquals(26.0, BodyPhotoMath.rfm(Sex.FEMALE, 165.0, 66.0), 1e-9)
    }

    /** Настоящий выход MediaPipe (маска и точки позы) на тестовом фото — те же числа, что дал прототип на Python. */
    @Test
    fun `real MediaPipe output gives the prototype measurements`() {
        val img = ImageIO.read(File("src/test/resources/pose/pose_mask.png"))
        val bits = BooleanArray(img.width * img.height) { i -> (img.getRGB(i % img.width, i / img.width) and 0xFFFFFF) != 0 }
        val mask = Silhouette(img.width, img.height, bits)
        val points = File("src/test/resources/pose/pose_landmarks.txt").readLines().filter { !it.startsWith("#") }.map { l ->
            val (x, y, v) = l.trim().split(' ').map { it.toFloat() }
            Pt(x, y, v)
        }
        val kp = BodyKeypoints.fromPose(points)
        // На снимке — поза воина из йоги: широкий шаг приложение отклоняет…
        val strict = BodyPhotoMath.measure(mask, kp, 178.0, Sex.MALE) as PhotoMeasure.Problem
        assertTrue(strict.message.contains("шага"))
        // …а геометрию силуэта проверяем без этой проверки.
        val m = BodyPhotoMath.measure(mask, kp, 178.0, Sex.MALE, checkStance = false) as PhotoMeasure.Ok
        assertEquals(PhotoView.FRONT, m.view)
        assertTrue("top ${m.topY}", abs(m.topY - 239) <= 3)
        assertTrue("bottom ${m.bottomY}", abs(m.bottomY - 633) <= 2)
        assertTrue("waist ${m.waist.width}", abs(m.waist.width - 80) <= 4)
        assertTrue("neck ${m.neck?.width}", abs(m.neck!!.width - 51) <= 5)
        // Голова в профиль и руки у бёдер: шея и бёдра неправдоподобны и отбрасываются, талия остаётся.
        val e = BodyPhotoMath.estimate(Sex.MALE, 178.0, m, null)!!
        assertEquals(null, e.neckCm)
        assertEquals(null, e.navyPercent)
        assertTrue(e.waistCm in 90.0..110.0)
    }
}
