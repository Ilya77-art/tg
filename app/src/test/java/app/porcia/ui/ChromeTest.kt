package app.porcia.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChromeTest {
    @Test
    fun `intent ignores small moves and resets on direction change`() {
        val i = ScrollIntent(hideAfter = 50f, showAfter = 30f)
        assertNull(i.feed(-20f))
        assertNull(i.feed(-20f))
        // Палец пошёл обратно — счёт вниз обнулился.
        assertNull(i.feed(10f))
        assertNull(i.feed(-45f))
        assertEquals(true, i.feed(-10f))
        assertNull(i.feed(25f))
        assertEquals(false, i.feed(10f))
        assertNull(i.feed(0f))
    }

    private fun ChromeState.scroll(dy: Float, overscroll: Float = 0f) {
        connection.onPostScroll(Offset(0f, dy), Offset(0f, overscroll), NestedScrollSource.UserInput)
    }

    private suspend fun settle() = repeat(3) { yield() }

    @Test
    fun `bar hides when scrolling down away from the top and returns on scroll up`() = runBlocking {
        val chrome = ChromeState(this, hideAfterPx = 50f, showAfterPx = 30f, reduced = true)
        chrome.atTop(false)
        chrome.scroll(-30f)
        settle()
        assertFalse(chrome.hidden)
        chrome.scroll(-30f)
        settle()
        assertTrue(chrome.hidden)
        assertEquals(1f, chrome.progress.value)
        chrome.scroll(40f)
        settle()
        assertFalse(chrome.hidden)
        assertEquals(0f, chrome.progress.value)
    }

    @Test
    fun `bar stays near the top, for TalkBack, and comes back on overscroll`() = runBlocking {
        val chrome = ChromeState(this, hideAfterPx = 50f, showAfterPx = 30f, reduced = true)
        chrome.atTop(true)
        chrome.scroll(-200f)
        settle()
        assertFalse("у начала списка шапка видна", chrome.hidden)

        chrome.atTop(false)
        chrome.pinned = true
        chrome.scroll(-200f)
        settle()
        assertFalse("с TalkBack шапка не прячется", chrome.hidden)

        chrome.pinned = false
        chrome.scroll(-200f)
        settle()
        assertTrue(chrome.hidden)
        // Дошли до начала и тянут дальше — шапка возвращается сразу.
        chrome.scroll(0f, overscroll = 20f)
        settle()
        assertFalse(chrome.hidden)

        chrome.scroll(-200f)
        settle()
        assertTrue(chrome.hidden)
        chrome.show()
        settle()
        assertFalse(chrome.hidden)
    }
}
