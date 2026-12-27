package bar.verdantbloom.pocketcad.app

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.conformance.Conformance
import bar.verdantbloom.pocketcad.conformance.CornerConformance
import bar.verdantbloom.pocketcad.conformance.Fixture
import bar.verdantbloom.pocketcad.conformance.SolverConformance
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.Stl
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The same fixtures and rules as the host tests, through the library built for the phone. */
@RunWith(AndroidJUnit4::class)
class DeviceConformanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun load(folder: String, prefix: String = ""): List<Fixture> {
        val assets = instrumentation.context.assets
        fun read(name: String) = assets.open("$folder/$name").use { it.readBytes().decodeToString() }
        return assets.list(folder).orEmpty().filter { it.endsWith(".pcad") }.sorted().map {
            val name = it.removeSuffix(".pcad")
            Fixture(prefix + name, read(it), read("$name.expected.json"))
        }
    }

    private fun runAll(label: String) {
        val invalid = load("fixtures/$label/invalid", "invalid/")
        val fixtures = load("fixtures/$label") + invalid
        assertTrue("both kinds of fixture must be present", invalid.isNotEmpty() && fixtures.size > invalid.size)
        val kernel = ManifoldKernel()
        val failed = Evaluator(kernel).use { e -> fixtures.map { Conformance.run(it, e) } }.filter { it.problem != null }
        Log.i("pocketcad", "$label fixtures: ${fixtures.size - failed.size} of ${fixtures.size} passed (${invalid.size} of them must be rejected)")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun sharedFixtures() = runAll("shared")

    @Test fun sharedVersion2Fixtures() = runAll("shared-v2")

    @Test fun sharedRimFixtures() = runAll("rims")

    @Test fun theKernelTakesEveryRim() {
        val valid = load("fixtures/rims")
        val kernel = ManifoldKernel()
        val failed = valid.map { Conformance.runKernel(it, kernel) }.filter { it.problem != null }
        Log.i("pocketcad", "rims through Manifold: ${valid.size - failed.size} of ${valid.size} passed")
        assertTrue(valid.isNotEmpty())
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun sharedSketchCorners() {
        val assets = instrumentation.context.assets
        fun cases(folder: String) = assets.list(folder).orEmpty().filter { it.endsWith(".json") }.sorted().map { "$folder/$it" }
        val refused = cases("fixtures/corners/refused")
        val all = cases("fixtures/corners") + refused
        assertTrue(refused.isNotEmpty() && all.size > refused.size)
        val failed = all.map { CornerConformance.run(it, assets.open(it).use { s -> s.readBytes().decodeToString() }) }.filter { it.problem != null }
        Log.i("pocketcad", "sketch corners: ${all.size - failed.size} of ${all.size} passed (${refused.size} of them must be refused)")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
    }

    @Test fun sharedSolverCases() {
        val assets = instrumentation.context.assets
        val cases = assets.list("fixtures/solve").orEmpty().filter { it.endsWith(".json") }.sorted()
        assertTrue(cases.isNotEmpty())
        val failed = cases.map { name ->
            SolverConformance.run(name, assets.open("fixtures/solve/$name").use { it.readBytes().decodeToString() })
        }.filter { it.problem != null }
        Log.i("pocketcad", "solver cases: ${cases.size - failed.size} of ${cases.size} passed")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
    }

    @Test fun localFixtures() = runAll("local")

    @Test fun samplesExportMatchingStl() {
        val assets = instrumentation.targetContext.assets
        val samples = assets.list("samples").orEmpty()
        assertTrue(samples.isNotEmpty())
        Evaluator(ManifoldKernel()).use { evaluator ->
            for (sample in samples) {
                val text = assets.open("samples/$sample").use { it.readBytes().decodeToString() }
                val start = System.nanoTime()
                val mesh = evaluator.evaluate(DocumentReader.read(text)).mesh
                Log.i("pocketcad", "$sample: ${mesh.triangleCount} triangles in ${(System.nanoTime() - start) / 1_000_000} ms")
                val back = Stl.read(Stl.write(mesh))
                assertEquals(mesh.triangleCount, back.triangleCount)
                assertTrue(abs(back.volume / mesh.volume - 1) < 1e-5)
            }
        }
    }
}
