package app.porcia.screens

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.porcia.PorciaApp
import app.porcia.data.update.ReleaseInfo
import app.porcia.data.update.UpdateState
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SettingsRow
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.PorciaTheme
import app.porcia.ui.update.ReleaseNotes
import app.porcia.ui.update.UpdateContent
import app.porcia.ui.update.WhatsNewContent
import app.porcia.ui.update.updateBadge
import app.porcia.ui.update.updateSubtitle
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Обновления: новая версия, загрузка, готово к установке, ошибка; и «Что нового» после обновления. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-xxhdpi")
abstract class UpdateTour(private val dark: Boolean) {

    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val folder get() = if (dark) "dark" else "light"
    private val app get() = ApplicationProvider.getApplicationContext<PorciaApp>()

    private val info = ReleaseInfo(
        version = "2.9",
        title = "Порция 2.9",
        notes = "## Что нового\n- Меню сетей кафе с КБЖУ\n- Виджет воды на главном экране\n- Быстрее открывается дневник\n\nИсправлены ошибки в кладовой.",
        apkUrl = "https://github.com/Ilya77-art/tg/releases/download/v2.9/porcia-2.9.apk",
        apkName = "porcia-2.9.apk",
        apkSize = 19_400_000,
        sha256 = "0".repeat(64),
        pageUrl = null,
    )

    @Test
    fun updates() {
        val updates = app.container.updates
        updates.show(UpdateState.Available(info))
        var screen by mutableIntStateOf(0)
        compose.setContent {
            PorciaTheme(darkTheme = dark) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    when (screen) {
                        0 -> Column(Modifier.padding(top = 24.dp)) {
                            // Строка в настройках профиля, с меткой «Новое».
                            Column(Modifier.padding(horizontal = 16.dp)) {
                                val s by updates.state.collectAsState()
                                SettingsRow(PlateIcons.Spark, LocalHues.current.clay, "Обновления", updateSubtitle(s, "2.8"), updateBadge(s)) {}
                            }
                            UpdateContent(updates)
                        }
                        1 -> WhatsNewContent("2.8", ReleaseNotes.V2_8, onDone = {})
                        else -> Column(Modifier.padding(top = 24.dp)) { UpdateContent(updates) }
                    }
                }
            }
        }
        shot("33_update_available")
        updates.show(UpdateState.Downloading(info, 7_300_000, info.apkSize))
        shot("33b_update_downloading")
        updates.show(UpdateState.Ready(info, File("x.apk")))
        shot("33c_update_ready")
        updates.show(UpdateState.Failed(info, "Контрольная сумма не сошлась: файл повреждён в дороге. Скачаем его заново."))
        shot("33d_update_failed")
        updates.show(UpdateState.UpToDate(System.currentTimeMillis()))
        screen = 2
        shot("33e_update_latest")
        screen = 1
        shot("33f_whats_new")
    }

    private fun shot(name: String) {
        repeat(8) {
            Thread.sleep(120)
            compose.mainClock.advanceTimeBy(300)
            compose.waitForIdle()
        }
        compose.onRoot().captureRoboImage("build/screens/$folder/$name.png")
    }
}

class LightUpdateScreens : UpdateTour(dark = false)

class DarkUpdateScreens : UpdateTour(dark = true)
