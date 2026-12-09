package app.porcia.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import org.junit.Assert.assertEquals
import org.junit.Test

class ChromeTest {
    private val eps = 1e-4f

    @Test
    fun `small moves stay inside the slack, then the bar follows the scroll`() {
        val f = ScrollFollow(hideSlack = 10f, showSlack = 40f, travel = 100f)
        assertEquals(0f, f.feed(-8f), eps)
        // 8 + 52 = 60 вниз: 10 ушло на люфт, 50 — половина пути.
        assertEquals(0.5f, f.feed(-52f), eps)
        // Палец остановился — шапка так и остаётся на полпути.
        assertEquals(0.5f, f.feed(0f), eps)
        // Чуть вверх — меньше люфта: шапка не появляется.
        assertEquals(0.5f, f.feed(30f), eps)
        // Ещё 30 вверх: 60 всего, 20 сверх люфта — шапка вернулась на пятую часть.
        assertEquals(0.3f, f.feed(30f), eps)
        // Снова вниз — люфт заново: первые 10 ничего не меняют.
        assertEquals(0.3f, f.feed(-10f), eps)
        assertEquals(1f, f.feed(-500f), eps)
        assertEquals(0f, f.feed(1000f), eps)
    }

    private fun ChromeState.scroll(dy: Float, overscroll: Float = 0f) {
        connection.onPostScroll(Offset(0f, dy), Offset(0f, overscroll), NestedScrollSource.UserInput)
    }

    @Test
    fun `bar follows the scroll away from the top and rests where the finger stopped`() {
        val chrome = ChromeState(hideSlackPx = 10f, showSlackPx = 40f, travelPx = 100f)
        chrome.atTop(false)
        chrome.scroll(-60f)
        assertEquals(0.5f, chrome.target, eps)
        chrome.scroll(-100f)
        assertEquals(1f, chrome.target, eps)
        chrome.scroll(20f)
        assertEquals("лёгкое движение вверх шапку не возвращает", 1f, chrome.target, eps)
        chrome.scroll(70f)
        assertEquals(0.5f, chrome.target, eps)
    }

    @Test
    fun `bar stays near the top, for TalkBack, and comes back on overscroll`() {
        val chrome = ChromeState(hideSlackPx = 10f, showSlackPx = 40f, travelPx = 100f)
        chrome.atTop(true)
        chrome.scroll(-200f)
        assertEquals("у начала списка шапка видна", 0f, chrome.target, eps)

        chrome.atTop(false)
        chrome.pinned = true
        chrome.scroll(-200f)
        assertEquals("с TalkBack шапка не прячется", 0f, chrome.target, eps)

        chrome.pinned = false
        chrome.scroll(-200f)
        assertEquals(1f, chrome.target, eps)
        // Дошли до начала и тянут дальше — шапка возвращается сразу.
        chrome.scroll(0f, overscroll = 20f)
        assertEquals(0f, chrome.target, eps)

        chrome.scroll(-200f)
        assertEquals(1f, chrome.target, eps)
        chrome.show()
        assertEquals(0f, chrome.target, eps)
        // После show() люфт считается заново.
        chrome.scroll(-10f)
        assertEquals(0f, chrome.target, eps)
    }
}
