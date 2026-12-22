package app.porcia.ui.diary

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.R
import app.porcia.data.db.Meal
import app.porcia.ui.theme.Golos

/** Четыре маленьких знака для приёмов без своей фотографии. */
@Composable
internal fun MealStamp(meal: Meal) {
    Canvas(Modifier.size(46.dp)) {
        scale(size.width / 46f, pivot = Offset.Zero) {
            fun disc(ink: Long, x: Float, y: Float, r: Float) = drawCircle(Color(ink), r, Offset(x,y))
            when (meal) {
                Meal.BREAKFAST -> {
                    disc(0xFFFFE6A4,23f,23f,22f)
                    drawArc(Color(0xFFEF6428),180f,180f,true,Offset(11f,14f),Size(24f,24f))
                    for (i in 0..2) drawLine(Color(0xFF753624),Offset(7f + 4*i,26f+4*i),
                        Offset(39f - 4*i,26f+4*i), 2f, StrokeCap.Round)
                }
                Meal.LUNCH -> {
                    disc(0xFFFBD3BD,23f,23f,22f)
                    repeat(10) { i -> rotate(i * 36f, pivot = Offset(23f,23f)) {
                        drawLine(Color(0xFFC63820),Offset(23f,7f),Offset(23f,11f),2.6f,StrokeCap.Round)
                    } }
                    disc(0xFFE8421D,23f,23f,9f)
                }
                Meal.DINNER -> {
                    disc(0xFFCCDAF8,23f,23f,22f)
                    disc(0xFF234A91,22f,23f,13f)
                    disc(0xFFCCDAF8,27f,18f,11f)
                    disc(0xFF234A91,30f,14f,2.4f)
                    disc(0xFF234A91,36f,20f,1.4f)
                }
                Meal.SNACK -> {
                    disc(0xFFDCEAC1,23f,23f,22f)
                    val stem = Path().apply {
                        moveTo(14f,29f); quadraticTo(15f,18f,29f,9f); quadraticTo(26f,17f,31f,26f)
                    }
                    drawPath(stem,Color(0xFF204B2C),style=androidx.compose.ui.graphics.drawscope.Stroke(2.2f))
                    disc(0xFFBF1743,15f,30f,7f)
                    disc(0xFFEB3724,31f,27f,7f)
                    disc(0xFFFFC5AC,13f,28f,1.6f)
                    disc(0xFFFFC5AC,29f,25f,1.6f)
                }
            }
        }
    }
}

@Composable
internal fun WeekLinks(planned: String, shopping: String, open: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val isDark = cs.background.luminance() < .4f
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)
        .height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(false, true).forEach { basket ->
            val fill = when {
                basket && isDark -> Color(0xFF48332D)
                isDark -> Color(0xFF243950)
                basket -> Color(0xFFFFD8BF)
                else -> Color(0xFFD6E5F8)
            }
            Box(Modifier.weight(1f).fillMaxHeight().heightIn(min = 84.dp)
                .clip(RoundedCornerShape(16.dp)).background(fill)
                .clickable(role = Role.Button) { open(basket) }) {
                Image(painterResource(if (basket) R.drawable.print_basket else R.drawable.print_cookbook), null,
                    Modifier.align(Alignment.BottomEnd).offset(x = 9.dp, y = 10.dp).size(73.dp))
                Column(Modifier.align(Alignment.CenterStart).padding(start = 13.dp, end = 57.dp, top = 12.dp, bottom = 12.dp)) {
                    Text(if (basket) "Покупки" else "Меню", fontFamily = Golos, fontSize = 19.sp,
                        fontWeight = FontWeight.Bold, color = cs.onSurface)
                    Text(if (basket) shopping else planned, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                }
            }
        }
    }
}
