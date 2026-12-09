package app.porcia.ui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.diary.DiarySearchBar
import app.porcia.ui.diary.QuickAddRow
import app.porcia.ui.diary.QuickFood
import app.porcia.ui.diary.TodayPill
import app.porcia.ui.theme.PorciaTheme
import com.github.takahirom.roborazzi.captureRoboImage
import java.time.LocalDate
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Узкий экран (360 dp): верхняя строка, быстрые кнопки и строка поиска помещаются без обрезки. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
class TopBarShots {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun narrow() {
        val tabs = listOf(TopTab("Дневник", "diary"), TopTab("Прогресс", "progress"), TopTab("Тело", "body"))
        val day = LocalDate.of(2026, 12, 8)
        compose.setContent {
            PorciaTheme(darkTheme = false) {
                Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    MainTopBar(tabs, selected = 0, onTab = {}, onProfile = {}) { compact ->
                        TopPill(pillDate(day, day, compact), "", onClick = {})
                    }
                    MainTopBar(tabs, selected = 1, onTab = {}, onProfile = {}) {
                        TopPill("Вес", "", onClick = {}, icon = PlateIcons.Plus)
                    }
                    // Середина ухода шапки: левая плашка уже почти скрылась, капсула — следом.
                    MainTopBar(tabs, selected = 0, onTab = {}, onProfile = {}, hide = { 0.45f }) { compact ->
                        TopPill(pillDate(day, day, compact), "", onClick = {})
                    }
                    TodayPill(onClick = {})
                    QuickAddRow(
                        listOf(
                            QuickFood("Творог", "Творог 5%", 180.0, 218.0, 31.0, 9.0, 3.2),
                            QuickFood("Куриная грудка", "Куриная грудка", 150.0, 205.0, 45.0, 3.0, 0.0),
                        ),
                        onAdd = {},
                        onMore = {},
                    )
                    DiarySearchBar(onSearch = {}, onVoice = {}, onCamera = {}, onScan = {})
                }
            }
        }
        compose.waitForIdle()
        compose.onRoot().captureRoboImage("build/screens/light/01y_narrow_bars.png")
    }
}
