package app.porcia.data.vision

import android.graphics.Bitmap
import android.util.Log
import app.porcia.domain.food.ProductCodes
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

/** Коды товаров: EAN-13/8 (Россия и Европа), UPC-A/E (США). */
fun isProductBarcode(code: String): Boolean = code.all { it.isDigit() } && code.length in setOf(8, 12, 13, 14)

/** Чтение штрихкода товара (ML Kit, модель в приложении, без интернета). */
object BarcodeReader {

    private const val TAG = "PorciaScan"

    /**
     * Товарные коды и квадратные коды маркировки «Честный знак» (DataMatrix): из них берётся номер товара
     * ([ProductCodes]). QR — только если в нём ссылка GS1 с номером товара; рекламные QR пропускаются.
     */
    fun client(): BarcodeScanner = BarcodeScanning.getClient(
        BarcodeScannerOptions.Builder()
            .setBarcodeFormats(
                Barcode.FORMAT_EAN_13, Barcode.FORMAT_EAN_8, Barcode.FORMAT_UPC_A, Barcode.FORMAT_UPC_E,
                Barcode.FORMAT_DATA_MATRIX, Barcode.FORMAT_QR_CODE,
            )
            .build(),
    )

    /** Номер товара из найденных на кадре кодов; обычный штрихкод — в первую очередь. */
    fun productCode(codes: List<Barcode>): String? =
        codes.sortedBy { if (it.format == Barcode.FORMAT_DATA_MATRIX || it.format == Barcode.FORMAT_QR_CODE) 1 else 0 }
            .firstNotNullOfOrNull { ProductCodes.parse(it.rawValue) }

    /** Код товара со снимка или null. Снимок мог лечь боком — пробуем и с поворотом. */
    suspend fun read(bitmap: Bitmap): String? = withContext(Dispatchers.Default) {
        val scanner = client()
        try {
            for (rotation in listOf(0, 90)) {
                val codes = scanner.process(InputImage.fromBitmap(bitmap, rotation)).await()
                productCode(codes)?.let { return@withContext it }
            }
            null
        } catch (e: Exception) {
            Log.w(TAG, "Штрихкод со снимка не прочитан", e)
            throw e
        } finally {
            scanner.close()
        }
    }

    /** Все коды на снимке как есть — для QR кассового чека. Ничего не нашли или не вышло — пусто. */
    suspend fun readRaw(bitmap: Bitmap): List<String> = withContext(Dispatchers.Default) {
        val scanner = BarcodeScanning.getClient(BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build())
        try {
            listOf(0, 90).flatMap { rotation ->
                runCatching { scanner.process(InputImage.fromBitmap(bitmap, rotation)).await() }.getOrDefault(emptyList())
                    .mapNotNull { it.rawValue }
            }.distinct()
        } finally {
            scanner.close()
        }
    }

    /** Короткое техническое описание ошибки: его можно показать и переслать разработчику. */
    fun describe(e: Throwable): String {
        var root: Throwable = e
        while (root.cause != null && root.cause !== root) root = root.cause!!
        val name = root.javaClass.simpleName.ifBlank { root.javaClass.name }
        return listOfNotNull(name, root.message?.take(160)).joinToString(": ")
    }
}
