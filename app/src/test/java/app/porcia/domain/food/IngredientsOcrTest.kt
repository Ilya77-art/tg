package app.porcia.domain.food

import app.porcia.data.vision.CyrillicReader
import java.io.File
import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IngredientsOcrTest {

    private fun file(path: String): File = File(path).takeIf { it.exists() } ?: File("app/$path")

    private val lexicon by lazy { IngredientLexicon.parse(file("src/main/assets/models/ingredients_lexicon.txt").readText()) }

    // ---------- Разбор выхода модели ----------

    private fun probs(vararg cols: Pair<Char?, Float>, also: Map<Int, Pair<Char, Float>> = emptyMap()): FloatArray {
        val n = CyrillicCharset.classes
        val out = FloatArray(cols.size * n)
        cols.forEachIndexed { t, (c, p) ->
            val k = c?.let { CyrillicCharset.classOf(it) } ?: 0
            out[t * n + k] = p
            also[t]?.let { (c2, p2) -> out[t * n + CyrillicCharset.classOf(c2)] = p2 }
        }
        return out
    }

    @Test
    fun ctcCollapsesRepeatsAndDropsBlanks() {
        val p = probs('с' to 0.9f, 'с' to 0.95f, null to 0.9f, 'о' to 0.8f, null to 0.9f, 'к' to 0.99f)
        val d = CtcDecoder.decode(p, 6)
        assertEquals("сок", d.text)
        assertEquals(0.95f, d.confidence[0], 1e-6f)
    }

    @Test
    fun ctcPrefersCommaOverSemicolon() {
        val p = probs('а' to 0.9f, ';' to 0.9f, also = mapOf(1 to (',' to 0.05f)))
        assertEquals("а,", CtcDecoder.decode(p, 2).text)
        // запятая совсем невероятна — оставляем «;»
        val q = probs('а' to 0.9f, ';' to 0.99f, also = mapOf(1 to (',' to 0.001f)))
        assertEquals("а;", CtcDecoder.decode(q, 2).text)
    }

    @Test
    fun ctcNeverPicksLettersOfOtherAlphabets() {
        val p = probs('і' to 0.6f, also = mapOf(0 to ('и' to 0.3f)))
        assertEquals("и", CtcDecoder.decode(p, 1).text)
    }

    // ---------- Чистка строки ----------

    private fun clean(text: String, lex: IngredientLexicon? = null, conf: Float = 0.99f) =
        OcrCleanup.line(DecodedLine(text, FloatArray(text.length) { conf }), lex)

    @Test
    fun mixedAlphabetsBecomeOne() {
        assertEquals("сахар, вода", clean("сaхар , вoда"))
        assertEquals("На растителна основа", clean("Ha растителна основа"))
        assertEquals("ензими с микробиален", clean("ензими c микробиален"))
        assertEquals("Rainforest Alliance", clean("Rainfоrest Alliance"))
    }

    @Test
    fun additiveCodesBecomeLatin() {
        assertEquals("крахмал E1422, лецитин (E322)", clean("крахмал Е 1422 , лецитин ( Е322)"))
        assertEquals("краситель E160a", clean("краситель Е160а"))
    }

    @Test
    fun quotesAndCaseAreRestored() {
        assertEquals("наполнитель «Клубника-Маракуйя» (сок)", clean("наполнитель кКлубника-Маракуйях (сок)"))
        assertEquals("продукт «Сгущенка вареная", clean("продукт <Сгущенка вареная"))
        assertEquals("свинско месо", clean("свИНсКО месо"))
    }

    @Test
    fun lexiconFixesOnlyUncertainWords() {
        assertTrue(lexicon.size > 4000)
        assertEquals("стабилизатор", clean("стабилизатар", lexicon, conf = 0.5f))
        // Уверенно прочитанное слово не трогаем, даже если его нет в словаре.
        assertEquals("стабилизатар", clean("стабилизатар", lexicon, conf = 0.99f))
        // Регистр сохраняется.
        assertEquals("Стабилизатор", clean("Стабилизатар", lexicon, conf = 0.5f))
    }

    @Test
    fun lexiconDistanceCountsSwaps() {
        assertEquals(1, IngredientLexicon.distance("сахра", "сахар", 2))
        assertEquals(3, IngredientLexicon.distance("абвгд", "вгдеж", 2))
    }

    // ---------- Где на снимке состав ----------

    private fun line(text: String, top: Float, left: Float = 10f, width: Float = 600f, h: Float = 30f) =
        OcrLine(text, Quad.box(left, top, left + width, top + h))

    @Test
    fun headerIsFoundInLatinAndInSlightlyWrongCyrillic() {
        assertTrue(IngredientsText.looksLikeHeader("COCTAB: monoko"))
        assertTrue(IngredientsText.looksLikeHeader("Сосгав: молоко"))
        assertTrue(IngredientsText.looksLikeHeader("Ингредиенты: мука"))
        assertFalse(IngredientsText.looksLikeHeader("Пищевая ценность"))
    }

    @Test
    fun extractsTheColumnUnderTheHeaderAndStopsAtNutrition() {
        val lines = listOf(
            line("Йогурт фруктовый", 0f),
            line("Состав: молоко, сахар, крах-", 50f),
            line("мал, наполнитель «Клубника-", 85f),
            line("Маракуйя», E1422. Может", 120f),
            line("содержать следы арахиса.", 155f),
            line("Пищевая ценность в 100 г:", 190f),
            line("белки 3 г", 225f),
            // соседняя колонка правее — не наша
            line("Изготовитель: ООО «Ромашка»", 85f, left = 700f),
        )
        val found = IngredientsText.extract(lines, lexicon)
        assertNotNull(found)
        found!!
        assertTrue(found.headerFound)
        assertEquals("Молоко, сахар, крахмал, наполнитель «Клубника-Маракуйя», E1422.", found.ingredients)
        assertEquals("следы арахиса", found.traces)
        val c = found.composition()
        assertEquals(listOf("en:milk"), c.allergens)
        assertEquals(listOf("en:peanuts"), c.traces)
    }

    @Test
    fun typedTextKeepsTracesApart() {
        val t = IngredientsText.typed("Мука пшеничная, сахар. Может содержать следы арахиса.")!!
        assertEquals("Мука пшеничная, сахар.", t.ingredients)
        assertEquals("следы арахиса", t.traces)
        assertEquals(listOf("en:gluten"), t.composition().allergens)
        assertEquals(listOf("en:peanuts"), t.composition().traces)
    }

    @Test
    fun withoutHeaderOnlyAListCounts() {
        val list = IngredientsText.extract(listOf(line("Вода, соль, сахар, уксус.", 0f)))
        assertEquals("Вода, соль, сахар, уксус.", list?.ingredients)
        assertNull(IngredientsText.extract(listOf(line("Срок годности 30 суток", 0f))))
    }

    @Test
    fun allergensFromRussianText() {
        assertEquals(
            listOf("en:milk", "en:gluten", "en:eggs", "en:soybeans"),
            Allergens.find("Мука пшеничная, сливочное масло, меланж яичный, лецитин соевый"),
        )
        // Кокосовое молоко — не молоко; «сырокопчёная» — не сыр.
        assertEquals(emptyList<String>(), Allergens.find("кокосовое молоко, колбаса сырокопченая, соус"))
        assertEquals(listOf("en:sulphur-dioxide-and-sulphites"), Allergens.find("консервант E220"))
    }

    // ---------- Весь путь на «снимке» с настоящей моделью ----------

    @Test
    fun readsIngredientsFromALabelPhotoAndAnalysesThem() {
        val img = ImageIO.read(file("src/test/resources/ocr/label.jpg"))
        val argb = img.getRGB(0, 0, img.width, img.height, null, 0, img.width)
        val gray = GrayImage.fromArgb(img.width, img.height, argb)
        val rows = file("src/test/resources/ocr/label.lines.tsv").readLines().filter { it.isNotBlank() }.map { row ->
            val (pts, text) = row.split('\t')
            val v = pts.split(' ').map(String::toFloat)
            Quad(Point(v[0], v[1]), Point(v[2], v[3]), Point(v[4], v[5]), Point(v[6], v[7])) to text
        }
        val reader = CyrillicReader({ file("src/main/assets/models/cyrillic_ocr.onnx").readBytes() }, { lexicon })
        val read = reader.read(gray, rows.map { it.first })
        // Каждая строка — почти без ошибок.
        val truth = rows.map { OcrCleanup.tidy(it.second.replace("Е1422", "E1422")) }
        var errors = 0
        var chars = 0
        read.zip(truth).forEach { (got, want) ->
            println("  ${got.text}")
            errors += levenshtein(got.text, want)
            chars += want.length
        }
        println("ошибок символов: $errors из $chars")
        assertTrue("ошибок $errors из $chars", errors <= chars * 0.02)

        val found = IngredientsText.extract(read, lexicon)!!
        println(found)
        assertTrue(found.headerFound)
        assertTrue(found.ingredients, found.ingredients.startsWith("Молоко нормализованное, сахар, наполнитель «Клубника»"))
        assertTrue(found.ingredients, "загуститель модифицированный крахмал E1422" in found.ingredients)
        assertTrue(found.ingredients, found.ingredients.endsWith("закваска."))
        assertEquals(listOf("en:peanuts", "en:sesame-seeds"), found.composition().traces)

        // Тот же анализ, что для продукта по штрихкоду: добавки, NOVA, вредность.
        val book = AdditiveBook.parse(file("src/main/assets/additives.json").readText())
        val harm = HarmScoring.score(HarmInput("Йогурт", 90.0, 2.8, 2.5, 14.1, Nutrients.EMPTY, found.composition()), book)
        val codes = harm.additives.map { it.code }
        assertTrue(codes.toString(), "E1422" in codes)
        assertTrue(codes.toString(), "E120" in codes || "E330" in codes)
        assertEquals(4, harm.nova)
    }

    private fun levenshtein(a: String, b: String): Int {
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return prev[b.length]
    }
}
