package app.porcia.ui.diary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.NotificationsNone
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.porcia.domain.advice.DayReview
import app.porcia.domain.advice.Tip
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.components.SwipeToDismiss
import app.porcia.ui.components.hue
import app.porcia.ui.components.icon

/**
 * Подсказка сразу после записи — к этой еде и этому дню. Тонированная карточка, чтобы было видно:
 * это ответ на то, что вы только что сделали. Смахните в любую сторону или нажмите крестик.
 */
@Composable
fun TipCard(tip: Tip, about: String, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val hue = tip.tone.hue
    val cs = MaterialTheme.colorScheme
    SwipeToDismiss(onDismiss = onDismiss, modifier = modifier, actionLabel = "Скрыть подсказку") {
        Surface(
            shape = MaterialTheme.shapes.large,
            color = hue.container,
            modifier = Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(Modifier.padding(start = 16.dp, top = 14.dp, bottom = 16.dp, end = 4.dp), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.padding(top = 2.dp).size(36.dp).clip(CircleShape).background(cs.surface.copy(alpha = 0.75f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(tip.tone.icon, contentDescription = null, tint = hue.content, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f).padding(top = 2.dp)) {
                    Text(
                        about,
                        style = MaterialTheme.typography.labelMedium,
                        color = hue.content,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(tip.title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface, modifier = Modifier.padding(top = 2.dp))
                    Text(tip.text, style = MaterialTheme.typography.bodyMedium, color = cs.onSurface, modifier = Modifier.padding(top = 4.dp))
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Outlined.Close, contentDescription = "Скрыть подсказку", tint = hue.content)
                }
            }
        }
    }
}

/**
 * Итог дня: вердикт по калориям одной строкой и до трёх конкретных шагов. Вечером — за сегодня,
 * для прошедших дней — всегда. [onNotify] — предложить присылать итог уведомлением (если ещё не включено).
 */
@Composable
fun DayReviewCard(review: DayReview, onNotify: (() -> Unit)?, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val tone = review.tone.hue
    SectionCard(modifier, title = "Итог дня", icon = PlateIcons.Dinner, hue = tone) {
        Text(review.headline, style = MaterialTheme.typography.titleMedium, color = tone.content)
        Text(
            review.detail,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        if (review.tips.isNotEmpty()) {
            HorizontalDivider(Modifier.padding(vertical = 12.dp), color = cs.outlineVariant)
            Text("Что можно сделать", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                review.tips.forEach { t ->
                    val h = t.tone.hue
                    Row(verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier.padding(top = 1.dp).size(28.dp).clip(CircleShape).background(h.container),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(t.tone.icon, contentDescription = null, tint = h.content, modifier = Modifier.size(16.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.title, style = MaterialTheme.typography.titleSmall)
                            Text(t.text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (onNotify != null) {
            TextButton(onClick = onNotify, modifier = Modifier.padding(top = 4.dp)) {
                Icon(Icons.Outlined.NotificationsNone, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Присылать итог в 21:00")
            }
        }
    }
}
