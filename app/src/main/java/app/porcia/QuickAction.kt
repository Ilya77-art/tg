package app.porcia

import android.content.Intent

/**
 * Быстрые действия снаружи приложения: ярлыки на значке (долгое нажатие) и кнопка на виджете.
 * Приходят в [MainActivity] как action интента.
 */
enum class QuickAction(val action: String, val shortcutId: String) {
    PHOTO("app.porcia.action.PHOTO", "photo"),
    BARCODE("app.porcia.action.BARCODE", "barcode"),
    WEIGH("app.porcia.action.WEIGH", "weigh"),
    ;

    companion object {
        fun from(intent: Intent?): QuickAction? = intent?.action?.let { a -> entries.firstOrNull { it.action == a } }
    }
}
