package app.porcia.ui.body

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.porcia.domain.advice.Indicator
import app.porcia.ui.components.LevelPill
import app.porcia.ui.components.PlateIcons
import app.porcia.ui.components.SectionCard
import app.porcia.ui.theme.LocalHues

/** ИМТ, талия и талия к росту: число, оценка словом и цветом, норма для вашего роста. */
@Composable
fun IndicatorsCard(indicators: List<Indicator>, modifier: Modifier = Modifier) {
    if (indicators.isEmpty()) return
    SectionCard(modifier, title = "Показатели здоровья", icon = PlateIcons.Shield, hue = LocalHues.current.berry) {
        indicators.forEachIndexed { index, ind ->
            if (index > 0) HorizontalDivider(Modifier.padding(vertical = 10.dp), color = MaterialTheme.colorScheme.outlineVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ind.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(ind.value, style = MaterialTheme.typography.headlineSmall)
                }
                LevelPill(ind.level)
            }
            Text(ind.verdict, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            Text(
                "Норма: ${ind.norm}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
