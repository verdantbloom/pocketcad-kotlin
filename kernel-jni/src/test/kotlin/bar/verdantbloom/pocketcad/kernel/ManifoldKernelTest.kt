package bar.verdantbloom.pocketcad.kernel

import bar.verdantbloom.pocketcad.core.BooleanOp
import bar.verdantbloom.pocketcad.core.Box
import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.ErrorCode
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.KernelException
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.Sphere
import bar.verdantbloom.pocketcad.core.Tessellator
import bar.verdantbloom.pocketcad.core.Vec3
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ManifoldKernelTest {
    private val kernel = ManifoldKernel()

    private fun document(boxSize: Int) = DocumentReader.read(
        """{"format":"pocketcad","version":1,"name":"n","root":"s","features":[
        {"id":"p","type":"box","x":40,"y":30,"z":$boxSize},
        {"id":"c","type":"cylinder","r":5,"h":50,"segments":32},
        {"id":"m","type":"transform","input":"c","translate":[0,0,-5],"rotate":[0,0,0]},
        {"id":"s","type":"subtract","inputs":["p","m"]}]}""",
    )

    @Test fun meshSurvivesTheRoundTrip() {
        val mesh = Tessellator.sphere(Sphere("s", 10.0, 33))
        kernel.fromMesh(mesh).use {
            assertEquals(mesh.volume, it.volume, 1e-9)
            val back = it.toMesh()
            assertTrue(back.isClosed())
            assertEquals(mesh.triangleCount, back.triangleCount)
            assertEquals(mesh.volume, back.volume, 1e-9)
        }
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun volumesOfRandomBooleansAddUp() {
        val random = Random(7)
        fun solid() = Tessellator.transform(
            if (random.nextBoolean()) Tessellator.sphere(Sphere("s", random.nextDouble(5.0, 10.0), random.nextInt(3, 40)))
            else Tessellator.box(Box("b", random.nextDouble(5.0, 20.0), random.nextDouble(5.0, 20.0), random.nextDouble(5.0, 20.0))),
            Vec3(random.nextDouble(-6.0, 6.0), random.nextDouble(-6.0, 6.0), random.nextDouble(-6.0, 6.0)),
            Vec3(random.nextDouble(360.0), random.nextDouble(360.0), random.nextDouble(360.0)),
        )
        repeat(200) { round ->
            val a = kernel.fromMesh(solid())
            val b = kernel.fromMesh(solid())
            val results = BooleanOp.entries.associateWith { kernel.combine(it, listOf(a, b)) }
            val meshes = results.mapValues { it.value.toMesh() }
            assertTrue(meshes.values.all(Mesh::isClosed), "round $round is closed")
            val union = meshes.getValue(BooleanOp.UNION).volume
            val subtract = meshes.getValue(BooleanOp.SUBTRACT).volume
            val intersect = meshes.getValue(BooleanOp.INTERSECT).volume
            assertTrue(abs(union + intersect - a.volume - b.volume) < 1e-6 * union, "round $round union")
            assertTrue(abs(subtract + intersect - a.volume) < 1e-6 * a.volume, "round $round subtract")
            (results.values + a + b).forEach { it.close() }
        }
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun subtractingASolidFromItselfIsEmpty() {
        kernel.fromMesh(Tessellator.box(Box("b", 1.0, 2.0, 3.0))).use { a ->
            kernel.combine(BooleanOp.SUBTRACT, listOf(a, a)).use { assertTrue(it.toMesh().isEmpty) }
        }
    }

    @Test fun nativeErrorsBecomeExceptions() {
        val open = Tessellator.box(Box("b", 1.0, 1.0, 1.0)).let { Mesh(it.positions, it.triangles.copyOf(33)) }
        val e = assertFailsWith<KernelException> { kernel.fromMesh(open) }
        assertTrue(!e.message.isNullOrBlank())
        val closed = kernel.fromMesh(Mesh(DoubleArray(0), IntArray(0))).also { it.close() }
        assertFailsWith<KernelException> { closed.toMesh() }
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun onlyChangedFeaturesAreComputedAgain() {
        Evaluator(kernel).use { evaluator ->
            assertEquals(4, evaluator.evaluate(document(10)).computed)
            assertEquals(0, evaluator.evaluate(document(10)).computed)
            assertEquals(2, evaluator.evaluate(document(12)).computed)
        }
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun theCacheStaysWithinItsBudget() {
        Evaluator(kernel, cacheBytes = 0).use { evaluator ->
            for (size in 10..20) evaluator.evaluate(document(size))
            // The last document's plate, tool and result.
            assertEquals(3, kernel.liveSolids)
        }
        assertEquals(0, kernel.liveSolids)
    }

    @Test fun hugeSizesGiveAReadableError() {
        val text = """{"format":"pocketcad","version":1,"name":"n","root":"t","features":[
            {"id":"b","type":"box","x":1e308,"y":1e308,"z":1e308},
            {"id":"t","type":"transform","input":"b","translate":[1.7e308,1.7e308,1.7e308],"rotate":[45,45,45]}]}"""
        val e = assertFailsWith<CadException> { Evaluator(kernel).evaluate(DocumentReader.read(text)) }
        assertEquals(ErrorCode.INVALID, e.code)
        assertEquals("t", e.featureId)
    }
}
