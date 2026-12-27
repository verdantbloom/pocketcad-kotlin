package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HostConformanceTest {
    private fun runAll(label: String, property: String) {
        val folder = File(System.getProperty(property))
        val fixtures = Conformance.load(folder)
        val kernel = ManifoldKernel()
        val failed = Evaluator(kernel).use { e -> fixtures.map { Conformance.run(it, e) } }.filter { it.problem != null }
        val invalid = fixtures.count { it.name.startsWith("invalid") }
        println("$label fixtures: ${fixtures.size - failed.size} of ${fixtures.size} passed ($invalid of them must be rejected)")
        assertTrue(fixtures.size > invalid && invalid > 0, "both kinds of fixture must be present in $folder")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun sharedFixtures() = runAll("Shared", "pocketcad.fixtures")

    @Test fun localFixtures() = runAll("Local", "pocketcad.fixtures.local")

    @Test fun bundledSamplesAreSolid() {
        val samples = File(System.getProperty("pocketcad.samples")).listFiles().orEmpty()
        assertTrue(samples.isNotEmpty())
        Evaluator(ManifoldKernel()).use { evaluator ->
            for (sample in samples) {
                val mesh = evaluator.evaluate(DocumentReader.read(sample.readText())).mesh
                println("Sample ${sample.name}: ${mesh.triangleCount} triangles, ${mesh.volume} mm3")
                assertTrue(mesh.isClosed() && mesh.volume > 0, sample.name)
            }
        }
    }
}
