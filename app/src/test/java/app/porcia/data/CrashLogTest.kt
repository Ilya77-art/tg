package app.porcia.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.porcia.CrashLog
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CrashLogTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun uncaughtErrorIsKeptUntilShown() {
        // Предыдущий обработчик — пустой, чтобы «падение» не уронило сам тест.
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> }
        CrashLog.install(context)
        CrashLog.clear(context)
        assertNull(CrashLog.pending(context))

        val error = IllegalStateException("камера занята")
        Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), error)

        val report = CrashLog.pending(context)!!
        assertTrue(report, report.startsWith("Порция "))
        assertTrue(report, "IllegalStateException: камера занята" in report)
        assertTrue(report, "CrashLogTest" in report)

        CrashLog.clear(context)
        assertNull(CrashLog.pending(context))
    }
}
