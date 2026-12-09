package app.porcia.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import java.io.File
import kotlin.random.Random

/**
 * Рисованные «фото» блюд для скриншотов: стол, тарелка, еда с фактурой. Настоящих снимков в
 * репозитории нет (и не должно быть чужих фото), а проверить, как карточка выглядит с фото, нужно.
 */
object FakeFoodPhotos {
    enum class Dish { OATMEAL, BORSCHT }

    fun write(file: File, dish: Dish, seed: Int = 7): File {
        val w = 1200
        val h = 800
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val rnd = Random(seed)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // Деревянный стол: тёплый градиент и волокна.
        p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), Color.rgb(120, 82, 52), Color.rgb(70, 45, 28), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        p.style = Paint.Style.STROKE
        repeat(70) {
            val y = rnd.nextFloat() * h
            p.color = Color.argb(28 + rnd.nextInt(30), 40, 24, 12)
            p.strokeWidth = 1f + rnd.nextFloat() * 3f
            c.drawLine(0f, y, w.toFloat(), y + rnd.nextFloat() * 60f - 30f, p)
        }
        p.style = Paint.Style.FILL

        // Тарелка справа: тень, обод, глубина.
        val cx = w * 0.70f
        val cy = h * 0.52f
        val r = h * 0.42f
        p.shader = RadialGradient(cx + 18f, cy + 26f, r * 1.12f, Color.argb(120, 0, 0, 0), Color.argb(0, 0, 0, 0), Shader.TileMode.CLAMP)
        c.drawCircle(cx + 18f, cy + 26f, r * 1.12f, p)
        p.shader = RadialGradient(cx - r * 0.2f, cy - r * 0.25f, r * 1.3f, Color.rgb(252, 250, 246), Color.rgb(214, 208, 198), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r, p)
        p.shader = RadialGradient(cx, cy, r * 0.8f, Color.rgb(236, 232, 224), Color.rgb(205, 198, 186), Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, r * 0.8f, p)

        val fr = r * 0.72f
        when (dish) {
            Dish.OATMEAL -> {
                p.shader = RadialGradient(cx - fr * 0.2f, cy - fr * 0.2f, fr * 1.2f, Color.rgb(236, 214, 170), Color.rgb(196, 160, 106), Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, fr, p)
                p.shader = null
                repeat(900) {
                    val a = rnd.nextDouble() * Math.PI * 2
                    val d = Math.sqrt(rnd.nextDouble()) * fr * 0.96
                    p.color = if (rnd.nextBoolean()) Color.argb(90, 150, 112, 60) else Color.argb(110, 250, 238, 210)
                    c.drawCircle(cx + (d * Math.cos(a)).toFloat(), cy + (d * Math.sin(a)).toFloat(), 2f + rnd.nextFloat() * 4f, p)
                }
                // Кружки банана и ягоды.
                repeat(7) { i ->
                    val a = i * 0.9 + 0.3
                    val bx = cx + (fr * 0.48 * Math.cos(a)).toFloat()
                    val by = cy + (fr * 0.48 * Math.sin(a)).toFloat()
                    p.color = Color.rgb(246, 230, 170)
                    c.drawCircle(bx, by, fr * 0.16f, p)
                    p.color = Color.rgb(220, 196, 120)
                    c.drawCircle(bx, by, fr * 0.05f, p)
                }
                repeat(9) {
                    val a = rnd.nextDouble() * Math.PI * 2
                    val d = rnd.nextDouble() * fr * 0.3
                    p.color = Color.rgb(62, 52, 110)
                    c.drawCircle(cx + (d * Math.cos(a)).toFloat(), cy + (d * Math.sin(a)).toFloat(), fr * 0.07f, p)
                }
            }
            Dish.BORSCHT -> {
                p.shader = RadialGradient(cx - fr * 0.25f, cy - fr * 0.25f, fr * 1.25f, Color.rgb(196, 48, 58), Color.rgb(120, 18, 36), Shader.TileMode.CLAMP)
                c.drawCircle(cx, cy, fr, p)
                p.shader = null
                repeat(260) {
                    val a = rnd.nextDouble() * Math.PI * 2
                    val d = Math.sqrt(rnd.nextDouble()) * fr * 0.95
                    p.color = Color.argb(120, 230, 120, 60)
                    c.drawCircle(cx + (d * Math.cos(a)).toFloat(), cy + (d * Math.sin(a)).toFloat(), 3f + rnd.nextFloat() * 7f, p)
                }
                // Сметана и укроп.
                p.color = Color.rgb(250, 246, 236)
                c.drawCircle(cx + fr * 0.1f, cy - fr * 0.05f, fr * 0.24f, p)
                p.style = Paint.Style.STROKE
                p.strokeWidth = 4f
                repeat(60) {
                    val a = rnd.nextDouble() * Math.PI * 2
                    val d = Math.sqrt(rnd.nextDouble()) * fr * 0.8
                    val x = cx + (d * Math.cos(a)).toFloat()
                    val y = cy + (d * Math.sin(a)).toFloat()
                    p.color = Color.rgb(70, 130, 50)
                    c.drawLine(x, y, x + rnd.nextFloat() * 16f - 8f, y + rnd.nextFloat() * 16f - 8f, p)
                }
                p.style = Paint.Style.FILL
            }
        }
        file.parentFile?.mkdirs()
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        return file
    }
}
