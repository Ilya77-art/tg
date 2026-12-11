package app.porcia.ui.food

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.porcia.container
import app.porcia.data.db.ProductEntity
import app.porcia.ui.diary.MonogramText
import app.porcia.ui.diary.foodInitial
import coil3.compose.AsyncImage

/** id блюда справочника, из которого сделан свой продукт («custom:catalog:borscht» → «borscht»). */
internal fun catalogIdOf(productId: String): String? =
    productId.removePrefix(ProductEntity.CUSTOM_PREFIX + "catalog:").takeIf { it != productId }

/**
 * Квадратик с картинкой блюда для строк списков: нарисованная для справочника, уже скачанное фото
 * упаковки или — если нет ни того ни другого — первая буква названия на мягкой подложке. В сеть не ходит: в списке
 * десятки строк, качать их фото ради миниатюр незачем.
 */
@Composable
internal fun DishThumb(
    name: String,
    modifier: Modifier = Modifier,
    catalogId: String? = null,
    barcode: String? = null,
    size: Dp = 44.dp,
) {
    val pictures = LocalContext.current.container.pictures
    val model: Any? = remember(name, catalogId, barcode) {
        pictures.dish(catalogId) ?: barcode?.let(pictures::cachedProduct) ?: pictures.dishByName(name)
    }
    val shape = RoundedCornerShape(size * 0.3f)
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        if (model != null) {
            AsyncImage(model = model, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
        } else {
            val glyph = size.value * 0.4f
            Text(
                foodInitial(name),
                style = MonogramText.copy(fontSize = glyph.sp, lineHeight = (glyph * 1.2f).sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Большая картинка блюда в карточке продукта из справочника. Нет картинки — карточка без неё. */
@Composable
internal fun DishPhoto(product: ProductEntity, modifier: Modifier = Modifier) {
    val pictures = LocalContext.current.container.pictures
    val url = remember(product.id, product.name) { pictures.dish(catalogIdOf(product.id)) ?: pictures.dishByName(product.name) } ?: return
    AsyncImage(
        model = url,
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .fillMaxWidth()
            .height(190.dp)
            .clip(MaterialTheme.shapes.medium)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
    )
    Spacer(Modifier.height(12.dp))
}
