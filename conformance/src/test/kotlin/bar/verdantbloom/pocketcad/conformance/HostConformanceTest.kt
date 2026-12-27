package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HostConformanceTest {
    private val shared = File(System.getProperty("pocketcad.fixtures"))

    private fun runAll(label: String, folder: File) {
        val fixtures = Conformance.load(folder)
        val kernel = ManifoldKernel()
        val failed = Evaluator(kernel).use { e -> fixtures.map { Conformance.run(it, e) } }.filter { it.problem != null }
        val invalid = fixtures.count { it.name.startsWith("invalid") }
        println("$label fixtures: ${fixtures.size - failed.size} of ${fixtures.size} passed ($invalid of them must be rejected)")
        assertTrue(fixtures.size > invalid && invalid > 0, "both kinds of fixture must be present in $folder")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun sharedFixtures() = runAll("Shared v1", shared)

    @Test fun sharedVersion2Fixtures() = runAll("Shared v2", shared.resolveSibling("cad-v2"))

    @Test fun sharedRimFixtures() = runAll("Shared rims", shared.resolveSibling("cad-v2-rims"))

    @Test fun theKernelTakesEveryRim() {
        val valid = Conformance.load(shared.resolveSibling("cad-v2-rims")).filterNot { it.name.startsWith("invalid") }
        val kernel = ManifoldKernel()
        val failed = valid.map { Conformance.runKernel(it, kernel) }.filter { it.problem != null }
        println("Shared rims through Manifold: ${valid.size - failed.size} of ${valid.size} passed")
        assertTrue(valid.isNotEmpty())
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun sharedSketchCorners() {
        val folder = shared.resolveSibling("cad-v2-corners")
        val cases = CornerConformance.load(folder)
        val refused = cases.count { it.first.startsWith("refused") }
        assertTrue(refused > 0 && cases.size > refused)
        val failed = cases.map { (name, text) -> CornerConformance.run(name, text) }.filter { it.problem != null }
        println("Shared sketch corners: ${cases.size - failed.size} of ${cases.size} passed ($refused of them must be refused)")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
    }

    @Test fun sharedSolverCases() {
        val cases = SolverConformance.load(shared.resolveSibling("cad-v2-solve"))
        assertTrue(cases.isNotEmpty())
        val failed = cases.map { (name, text) -> SolverConformance.run(name, text) }.filter { it.problem != null }
        println("Shared solver cases: ${cases.size - failed.size} of ${cases.size} passed")
        assertEquals("", failed.joinToString("\n") { "${it.name}: ${it.problem}" })
    }

    @Test fun localFixtures() = runAll("Local", File(System.getProperty("pocketcad.fixtures.local")))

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
