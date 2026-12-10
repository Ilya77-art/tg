package app.porcia.ui.theme

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView

/**
 * Свой «язык» вибраций: по отклику понятно, что случилось, даже не глядя на экран.
 *
 * - [added] — запись легла в дневник: мягкий двойной щелчок «тук-тук».
 * - [over] — норма перебрана: один глухой удар, без тревоги.
 * - [record] — рекорд (новый минимум веса, пройденный челлендж): нарастающая волна и щелчок.
 * - [tick] — переключили вид: один лёгкий тик.
 *
 * На телефонах без тонкого вибромотора — простые замены той же длины; если в системе отклик
 * касаний выключен, молчит.
 */
@Stable
class PorciaHaptics internal constructor(private val context: Context, private val view: View) {

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    private val enabled: Boolean
        get() = runCatching { Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0 }
            .getOrDefault(true)

    fun added() = play(
        primitives = listOf(Prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.45f, 0), Prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.3f, 70)),
        timings = longArrayOf(0, 12, 70, 10),
        amplitudes = intArrayOf(0, 110, 0, 70),
        fallback = HapticFeedbackConstants.CONFIRM,
    )

    fun over() = play(
        primitives = listOf(Prim(PRIMITIVE_THUD, 0.75f, 0)),
        timings = longArrayOf(0, 45),
        amplitudes = intArrayOf(0, 140),
        fallback = HapticFeedbackConstants.LONG_PRESS,
    )

    fun record() = play(
        primitives = listOf(Prim(PRIMITIVE_QUICK_RISE, 0.7f, 0), Prim(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 30)),
        timings = longArrayOf(0, 30, 30, 30, 30, 20, 40, 14),
        amplitudes = intArrayOf(0, 40, 80, 130, 190, 0, 0, 255),
        fallback = HapticFeedbackConstants.CONFIRM,
    )

    fun tick() = play(
        primitives = listOf(Prim(VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f, 0)),
        timings = longArrayOf(0, 8),
        amplitudes = intArrayOf(0, 70),
        fallback = HapticFeedbackConstants.CLOCK_TICK,
    )

    private class Prim(val id: Int, val scale: Float, val delay: Int)

    private fun play(primitives: List<Prim>, timings: LongArray, amplitudes: IntArray, fallback: Int) {
        if (!enabled) return
        val v = vibrator
        val effect = runCatching {
            when {
                v == null || !v.hasVibrator() -> null
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && v.areAllPrimitivesSupported(*primitives.map { it.id }.toIntArray()) ->
                    VibrationEffect.startComposition().apply { primitives.forEach { addPrimitive(it.id, it.scale, it.delay) } }.compose()
                v.hasAmplitudeControl() -> VibrationEffect.createWaveform(timings, amplitudes, -1)
                else -> null
            }
        }.getOrNull()
        if (effect == null || v == null) {
            view.performHapticFeedback(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) fallback else HapticFeedbackConstants.VIRTUAL_KEY)
            return
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
            }
        }.onFailure { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
    }

    private companion object {
        // Глухой удар и нарастание есть с Android 12; на 11 подбираем замену из доступных.
        val PRIMITIVE_THUD = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_THUD else VibrationEffect.Composition.PRIMITIVE_CLICK
        val PRIMITIVE_QUICK_RISE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) VibrationEffect.Composition.PRIMITIVE_QUICK_RISE else 0
    }
}

@Composable
fun rememberPorciaHaptics(): PorciaHaptics {
    val context = LocalContext.current
    val view = LocalView.current
    return remember(context, view) { PorciaHaptics(context.applicationContext, view) }
}
