package app.porcia.ui.body

import android.content.Context
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.porcia.AppContainer
import app.porcia.data.Insights
import app.porcia.data.insights
import app.porcia.data.ImageTools
import app.porcia.data.StoredProfile
import app.porcia.data.db.BodyMeasurementEntity
import app.porcia.data.vision.VisionException
import app.porcia.domain.BodyFatCalculator
import app.porcia.domain.BodyFatEstimate
import app.porcia.domain.BodyFatMethod
import app.porcia.domain.MethodEstimate
import app.porcia.domain.bmi
import app.porcia.domain.body.BodyPhotoMath
import app.porcia.domain.body.BodyShape
import app.porcia.domain.body.PhotoBodyEstimate
import app.porcia.domain.body.PhotoMeasure
import app.porcia.domain.body.PhotoView
import app.porcia.ui.fmt1
import app.porcia.ui.fmtInt
import app.porcia.ui.parseNumber
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File
import java.time.LocalDate

data class BodyData(
    val profile: StoredProfile? = null,
    val currentWeight: Double? = null,
    val measurements: List<BodyMeasurementEntity> = emptyList(),
)

enum class BodySlot(val title: String, val hint: String) {
    FRONT("Анфас", "обязательно"),
    SIDE("Боком", "точнее на ±1,5%"),
}

/** Состояние одного снимка: пусто, считается, измерен (с разметкой) или не подошёл. */
sealed interface SlotState {
    data object Empty : SlotState
    data class Working(val file: File?) : SlotState
    data class Measured(val file: File, val overlay: File, val measure: PhotoMeasure.Ok) : SlotState
    data class Problem(val file: File?, val message: String) : SlotState
}

data class BodyResult(
    val estimate: BodyFatEstimate,
    val navy: Double?,
    val bmiValue: Double,
    val photo: PhotoBodyEstimate?,
)

class BodyViewModel(private val container: AppContainer) : ViewModel() {
    val data: StateFlow<BodyData> = combine(
        container.profileStore.profile,
        container.body.latestWeight,
        container.body.measurements,
    ) { p, w, m -> BodyData(p, w?.weightKg, m) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), BodyData())

    /** ИМТ, талия и советы про тело — только когда к ним есть повод. */
    val insights: StateFlow<Insights?> = container.insights()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var weight by mutableStateOf("")
    var neck by mutableStateOf("")
    var waist by mutableStateOf("")
    var hip by mutableStateOf("")
    var front by mutableStateOf<SlotState>(SlotState.Empty)
        private set
    var side by mutableStateOf<SlotState>(SlotState.Empty)
        private set
    var result by mutableStateOf<BodyResult?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var prefilled = false

    fun prefill(d: BodyData) {
        if (prefilled || d.profile == null) return
        prefilled = true
        d.currentWeight?.let { weight = fmt1(it) }
        d.measurements.lastOrNull()?.let { m ->
            m.neckCm?.let { neck = fmt1(it) }
            m.waistCm?.let { waist = fmt1(it) }
            m.hipCm?.let { hip = fmt1(it) }
        }
    }

    fun slot(slot: BodySlot) = if (slot == BodySlot.FRONT) front else side

    @VisibleForTesting
    internal fun setSlot(slot: BodySlot, state: SlotState) {
        if (slot == BodySlot.FRONT) front = state else side = state
        result = null
    }

    fun onPhoto(context: Context, slot: BodySlot, uri: Uri) = viewModelScope.launch {
        val p = data.value.profile ?: return@launch
        clear(slot)
        setSlot(slot, SlotState.Working(null))
        val photo = try {
            ImageTools.prepare(context, uri, "body")
        } catch (e: Exception) {
            setSlot(slot, SlotState.Problem(null, ImageTools.describe(e)))
            return@launch
        }
        setSlot(slot, SlotState.Working(photo.file))
        val analysis = try {
            container.bodyAnalyzer.analyze(photo.bitmap, p.heightCm, p.sex)
        } catch (e: VisionException) {
            setSlot(slot, SlotState.Problem(photo.file, e.message.orEmpty()))
            return@launch
        }
        val state = when (val m = analysis.measure) {
            is PhotoMeasure.Problem -> SlotState.Problem(photo.file, m.message)
            is PhotoMeasure.Ok -> when {
                slot == BodySlot.FRONT && m.view == PhotoView.SIDE ->
                    SlotState.Problem(photo.file, "Это снимок боком — его место во втором окне. Здесь нужен анфас.")
                slot == BodySlot.SIDE && m.view == PhotoView.FRONT ->
                    SlotState.Problem(photo.file, "Это снимок анфас. Для второго фото повернитесь к камере боком.")
                else -> {
                    val overlay = analysis.overlay?.let { runCatching { ImageTools.save(context, it, "body") }.getOrNull() }
                    if (overlay == null) {
                        SlotState.Problem(photo.file, "Не удалось сохранить разметку. Попробуйте ещё раз.")
                    } else {
                        SlotState.Measured(photo.file, overlay, m)
                    }
                }
            }
        }
        setSlot(slot, state)
    }

    fun clear(slot: BodySlot) {
        when (val s = slot(slot)) {
            is SlotState.Measured -> {
                s.file.delete(); s.overlay.delete()
            }
            is SlotState.Problem -> s.file?.delete()
            else -> Unit
        }
        setSlot(slot, SlotState.Empty)
    }

    /** Обхваты и % жира по фото: нужен анфас, профиль уточняет глубину тела. */
    val photoEstimate: PhotoBodyEstimate?
        get() {
            val f = (front as? SlotState.Measured)?.measure ?: return null
            val s = (side as? SlotState.Measured)?.measure
            val p = data.value.profile ?: return null
            return BodyPhotoMath.estimate(p.sex, p.heightCm, f, s)
        }

    /** Объёмная модель по силуэтам этих фото: анфас обязателен, профиль даёт настоящую глубину. */
    val shape: BodyShape?
        get() {
            val f = (front as? SlotState.Measured)?.measure ?: return null
            val s = (side as? SlotState.Measured)?.measure
            val p = data.value.profile ?: return null
            return BodyShape.build(p.heightCm, f.profile, s?.profile?.takeIf { it.isNotEmpty() })
        }

    fun calculate() {
        error = null
        result = null
        val p = data.value.profile ?: return
        val w = parseNumber(weight)?.takeIf { it in 30.0..300.0 }
        if (w == null) {
            error = "Укажите вес от 30 до 300 кг."
            return
        }
        val n = parseNumber(neck)
        val wa = parseNumber(waist)
        val h = parseNumber(hip)
        val navy = if (n != null && wa != null) BodyFatCalculator.navy(p.sex, p.heightCm, n, wa, h) else null
        val bmiValue = BodyFatCalculator.deurenberg(p.sex, p.age, bmi(w, p.heightCm))
        val photo = photoEstimate
        val parts = buildList {
            navy?.let { add(MethodEstimate(BodyFatMethod.NAVY, it)) }
            photo?.let { add(MethodEstimate(BodyFatMethod.PHOTO, it.percent)) }
            add(MethodEstimate(BodyFatMethod.BMI, bmiValue))
        }
        val estimate = BodyFatCalculator.combine(p.sex, w, parts) ?: return
        result = BodyResult(estimate, navy, bmiValue, photo)
    }

    suspend fun save() {
        val r = result ?: return
        val w = parseNumber(weight) ?: return
        val frontShot = front as? SlotState.Measured
        container.body.addMeasurement(
            BodyMeasurementEntity(
                epochDay = LocalDate.now().toEpochDay(),
                weightKg = w,
                neckCm = parseNumber(neck),
                waistCm = parseNumber(waist),
                hipCm = parseNumber(hip),
                navyPercent = r.navy,
                bmiPercent = r.bmiValue,
                photoPercent = r.photo?.percent,
                finalPercent = r.estimate.percent,
                photoPath = frontShot?.overlay?.absolutePath,
                comment = r.photo?.let(::photoSummary),
                shape = shape?.encode(),
            ),
        )
        // В истории остаётся только разметка анфас; исходники и второй снимок больше не нужны.
        frontShot?.file?.delete()
        front = SlotState.Empty
        clear(BodySlot.SIDE)
        result = null
    }

    fun delete(m: BodyMeasurementEntity) = viewModelScope.launch {
        m.photoPath?.let { File(it).delete() }
        container.body.deleteMeasurement(m)
    }
}

/** «По фото: шея 38, талия 84, бёдра 98 см» — для истории замеров. */
fun photoSummary(e: PhotoBodyEstimate): String = "По фото: " + listOfNotNull(
    e.neckCm?.let { "шея ${fmtInt(it)}" },
    "талия ${fmtInt(e.waistCm)}",
    e.hipCm?.let { "бёдра ${fmtInt(it)}" },
).joinToString(", ") + " см"
