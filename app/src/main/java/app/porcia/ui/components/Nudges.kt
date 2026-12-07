package app.porcia.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.porcia.domain.advice.Advice
import app.porcia.domain.advice.AdviceAction
import app.porcia.domain.advice.Level
import app.porcia.domain.advice.Priority
import app.porcia.domain.advice.TipTone
import app.porcia.ui.theme.Hue
import app.porcia.ui.theme.LocalHues
import app.porcia.ui.theme.pressScale

/** Срочность совета → оттенок: важно — глина, стоит сделать — шафран, всё хорошо — шалфей. */
val Priority.hue: Hue
    @Composable get() = LocalHues.current.let {
        when (this) {
            Priority.HIGH -> it.clay
            Priority.MEDIUM -> it.saffron
            Priority.LOW -> it.sage
        }
    }

val Priority.icon: ImageVector
    get() = when (this) {
        Priority.HIGH -> Icons.Outlined.WarningAmber
        Priority.MEDIUM -> Icons.Outlined.Info
        Priority.LOW -> Icons.Outlined.Check
    }

/** Тон подсказки → оттенок: хорошо — шалфей, идея — ягода, осторожно — шафран. */
val TipTone.hue: Hue
    @Composable get() = LocalHues.current.let {
        when (this) {
            TipTone.GOOD -> it.sage
            TipTone.IDEA -> it.berry
            TipTone.CAUTION -> it.saffron
        }
    }

val TipTone.icon: ImageVector
    get() = when (this) {
        TipTone.GOOD -> Icons.Outlined.Check
        TipTone.IDEA -> PlateIcons.Advice
        TipTone.CAUTION -> Icons.Outlined.WarningAmber
    }

/**
 * Совет к ситуации на экране, где он уместен: значок срочности, заголовок с цифрой, объяснение и,
 * если есть, одно действие. Появляется, только когда в данных есть повод, и исчезает, когда его нет.
 */
@Composable
fun NudgeCard(
    advice: Advice,
    modifier: Modifier = Modifier,
    actionLabel: String? = advice.action?.label,
    onAction: ((AdviceAction) -> Unit)? = null,
) {
    val hue = advice.priority.hue
    SectionCard(modifier) {
        Row(verticalAlignment = Alignment.Top) {
            HueBadge(advice.priority.icon, hue, size = 36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(advice.title, style = MaterialTheme.typography.titleMedium)
                Text(
                    advice.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
        val action = advice.action
        if (action != null && actionLabel != null && onAction != null) {
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                val source = remember { MutableInteractionSource() }
                FilledTonalButton(
                    onClick = { onAction(action) },
                    interactionSource = source,
                    modifier = Modifier.pressScale(source),
                    colors = ButtonDefaults.filledTonalButtonColors(containerColor = hue.container, contentColor = hue.content),
                ) { Text(actionLabel) }
            }
        }
    }
}

/** Оценка показателя: цвет всегда вместе со словом и значком. */
@Composable
fun LevelPill(level: Level, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val h = LocalHues.current
    val (bg, fg) = when (level) {
        Level.GOOD -> h.sage.container to h.sage.content
        Level.WATCH -> h.saffron.container to h.saffron.content
        Level.RISK -> cs.errorContainer to cs.onErrorContainer
        Level.HIGH_RISK -> cs.error to cs.onError
    }
    val icon = when (level) {
        Level.GOOD -> Icons.Outlined.Check
        Level.WATCH -> Icons.Outlined.Info
        else -> Icons.Outlined.WarningAmber
    }
    Pill(level.label, icon, bg, fg, modifier)
}

@Composable
fun Pill(text: String, icon: ImageVector, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Row(
        modifier.clip(CircleShape).background(bg).padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}
