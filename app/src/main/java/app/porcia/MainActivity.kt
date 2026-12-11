package app.porcia

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.compose.runtime.DisposableEffect
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.porcia.data.ThemeMode
import app.porcia.ui.AppRoot
import app.porcia.ui.theme.PorciaTheme
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    /** Ярлык на значке или кнопка виджета, ещё не выполненные. */
    private val quick = MutableStateFlow<QuickAction?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Android 12+: заставка не обрывается, а перетекает в сводку дня — значок плывёт вверх, туда,
        // где стоит кольцо дуг, вырастает до его размера и тает, а дуги в этот момент наливаются.
        // Если запуск с ярлыка (камера, сканер) — дуг под заставкой нет: значок просто тает на месте.
        if (Build.VERSION.SDK_INT >= 31) {
            val toRing = savedInstanceState == null && QuickAction.from(intent) == null
            splashScreen.setOnExitAnimationListener { view ->
                val icon = view.iconView
                if (icon != null && toRing && view.width > 0 && icon.width > 0) {
                    val density = resources.displayMetrics.density
                    val statusTop = view.rootWindowInsets
                        ?.getInsets(android.view.WindowInsets.Type.statusBars())?.top ?: 0
                    // Центр кольца: под строкой состояния и шапкой (64 dp), примерно на половину
                    // ширины экрана ниже — как считает ArcGeometry.
                    val ringCenterY = statusTop + 64f * density + view.width * 0.5f
                    val iconCenterY = icon.top + icon.height / 2f
                    val grow = (view.width * 0.62f / icon.width).coerceIn(1f, 2.4f)
                    icon.animate()
                        .translationY(ringCenterY - iconCenterY)
                        .scaleX(grow).scaleY(grow)
                        .alpha(0f)
                        .setDuration(520L)
                        .setInterpolator(PathInterpolator(0.3f, 0f, 0.08f, 1f))
                        .start()
                    view.animate()
                        .alpha(0f)
                        .setStartDelay(120L)
                        .setDuration(400L)
                        .setInterpolator(DecelerateInterpolator())
                        .withEndAction { view.remove() }
                        .start()
                } else {
                    icon?.animate()
                        ?.scaleX(1.2f)?.scaleY(1.2f)?.alpha(0f)
                        ?.setDuration(240L)
                        ?.setInterpolator(AccelerateInterpolator())
                        ?.start()
                    view.animate()
                        .alpha(0f)
                        .setStartDelay(60L)
                        .setDuration(280L)
                        .setInterpolator(DecelerateInterpolator())
                        .withEndAction { view.remove() }
                        .start()
                }
            }
        }
        // При пересоздании (поворот, возврат из фона) ярлык уже выполнен — второй раз не открываем.
        if (savedInstanceState == null) quick.value = QuickAction.from(intent)
        val store = container.profileStore
        setContent {
            val mode by store.themeMode.collectAsState(initial = ThemeMode.SYSTEM)
            val dark = when (mode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Значки строки состояния — под выбранное оформление, а не под системное.
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
                )
                onDispose {}
            }
            PorciaTheme(darkTheme = dark) {
                val pending by quick.collectAsState()
                AppRoot(quick = pending, onQuickHandled = { quick.value = null })
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        QuickAction.from(intent)?.let { quick.value = it }
    }
}

private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
