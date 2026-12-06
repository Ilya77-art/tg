package app.porcia.domain.food

import app.porcia.domain.Sex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NutrientsTest {

    @Test
    fun encodeDecodeRoundTrip() {
        val n = Nutrients.of(Nutrient.VIT_C to 12.345, Nutrient.SODIUM to 480.0, Nutrient.CAFFEINE to 80.0)
        val back = Nutrients.decode(n.encode())
        assertEquals(12.3, back[Nutrient.VIT_C]!!, 0.06)
        assertEquals(480.0, back[Nutrient.SODIUM]!!, 0.01)
        assertEquals(80.0, back[Nutrient.CAFFEINE]!!, 0.01)
        assertNull(back[Nutrient.IRON])
    }

    @Test
    fun decodeSkipsGarbageAndUnknownKeys() {
        val n = Nutrients.decode("vc=10;zz=5;fe=abc;;na=-3;k=NaN;ca=120")
        assertEquals(setOf(Nutrient.VIT_C, Nutrient.CALCIUM), n.keys)
        assertTrue(Nutrients.decode(null).isEmpty)
        assertTrue(Nutrients.decode("").isEmpty)
        assertNull(Nutrients.EMPTY.encode())
    }

    @Test
    fun scaledPlusAndReplaced() {
        val a = Nutrients.of(Nutrient.FIBER to 4.0, Nutrient.VIT_C to 10.0)
        val b = Nutrients.of(Nutrient.FIBER to 1.0, Nutrient.IRON to 2.0)
        val sum = a.scaled(0.5) + b
        assertEquals(3.0, sum[Nutrient.FIBER]!!, 1e-9)
        assertEquals(5.0, sum[Nutrient.VIT_C]!!, 1e-9)
        assertEquals(2.0, sum[Nutrient.IRON]!!, 1e-9)
        val r = a.replaced(Nutrient.FIBER to null, Nutrient.SUGARS to 7.0)
        assertNull(r[Nutrient.FIBER])
        assertEquals(7.0, r[Nutrient.SUGARS]!!, 1e-9)
        assertEquals(10.0, r[Nutrient.VIT_C]!!, 1e-9)
    }

    @Test
    fun normsDependOnPerson() {
        val woman = NutrientNorms.forPerson(Sex.FEMALE, 30, 1800.0).associateBy { it.nutrient }
        val man = NutrientNorms.forPerson(Sex.MALE, 30, 2600.0).associateBy { it.nutrient }
        assertEquals(16.0, woman.getValue(Nutrient.IRON).amount!!, 0.01)
        assertEquals(11.0, man.getValue(Nutrient.IRON).amount!!, 0.01)
        assertEquals(NormKind.LIMIT, woman.getValue(Nutrient.SODIUM).kind)
        assertEquals(400.0, woman.getValue(Nutrient.CAFFEINE).amount!!, 0.01)
        // насыщенные жиры — меньше 10% калорий
        assertEquals(20.0, woman.getValue(Nutrient.SAT_FAT).amount!!, 0.5)
        assertEquals(Nutrient.entries.toSet(), woman.keys)
    }

    @Test
    fun statusByKind() {
        val norms = NutrientNorms.forPerson(Sex.FEMALE, 30, 2000.0).associateBy { it.nutrient }
        val vc = norms.getValue(Nutrient.VIT_C)
        assertEquals(NutrientStatus.GOOD, NutrientNorms.status(vc, vc.amount!!))
        assertEquals(NutrientStatus.CLOSE, NutrientNorms.status(vc, vc.amount!! * 0.8))
        assertEquals(NutrientStatus.LOW, NutrientNorms.status(vc, vc.amount!! * 0.3))
        val na = norms.getValue(Nutrient.SODIUM)
        assertEquals(NutrientStatus.GOOD, NutrientNorms.status(na, 1500.0))
        assertEquals(NutrientStatus.OVER, NutrientNorms.status(na, 2600.0))
        val d = norms.getValue(Nutrient.VIT_D)
        assertEquals(NutrientStatus.ABOVE_UPPER, NutrientNorms.status(d, 150.0))
    }
}

class NutrientAnalysisTest {

    private val norms = NutrientNorms.forPerson(Sex.FEMALE, 30, 2000.0)

    @Test
    fun emptyReport() {
        val r = NutrientAnalysis.report(emptyList(), norms)
        assertTrue(r.isEmpty)
        assertTrue(r.gaps.isEmpty())
    }

    @Test
    fun averagesOverLoggedDaysOnly() {
        val r = NutrientAnalysis.report(
            listOf(
                NutrientIntake(1, 1000.0, "vc=100"),
                NutrientIntake(3, 1000.0, "vc=50"),
            ),
            norms,
        )
        assertEquals(2, r.loggedDays)
        assertEquals(75.0, r.line(Nutrient.VIT_C)!!.value, 0.01)
        assertEquals(1.0, r.coverage, 0.001)
    }

    @Test
    fun lowCoverageGivesNoVerdict() {
        val r = NutrientAnalysis.report(
            listOf(
                NutrientIntake(1, 300.0, "vc=5"),
                NutrientIntake(1, 1500.0, null), // «только калории»
            ),
            norms,
        )
        val vc = r.line(Nutrient.VIT_C)!!
        assertFalse(vc.enoughData)
        assertEquals(NutrientStatus.NONE, vc.status)
        assertFalse(vc in r.gaps)
    }

    @Test
    fun caffeineCountsWithoutCoverage() {
        val r = NutrientAnalysis.report(
            listOf(
                NutrientIntake(1, 5.0, "caf=300"),
                NutrientIntake(1, 5.0, "caf=200"),
                NutrientIntake(1, 2000.0, null),
            ),
            norms,
        )
        val caf = r.line(Nutrient.CAFFEINE)!!
        assertEquals(500.0, caf.value, 0.01)
        assertEquals(NutrientStatus.OVER, caf.status)
        assertTrue(caf in r.excess)
    }

    @Test
    fun gapsAreSortedFromFurthest() {
        val r = NutrientAnalysis.report(listOf(NutrientIntake(1, 2000.0, "vc=10;fe=10;ca=100;fib=20")), norms)
        val gaps = r.gaps.map { it.nutrient }
        assertTrue(Nutrient.VIT_C in gaps && Nutrient.CALCIUM in gaps)
        assertTrue(gaps.indexOf(Nutrient.VIT_C) < gaps.indexOf(Nutrient.FIBER).let { if (it < 0) Int.MAX_VALUE else it })
        val fractions = r.gaps.map { it.fraction!! }
        assertEquals(fractions.sorted(), fractions)
    }
}
