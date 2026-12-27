package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.BooleanOp
import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.Kernel
import bar.verdantbloom.pocketcad.core.KernelException
import bar.verdantbloom.pocketcad.core.KernelSolid
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.Vec3
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class Fixture(val name: String, val document: String, val expected: String)

/** [problem] is null when the fixture passed. */
class Outcome(val name: String, val problem: String?)

/** The rules of section 4 of the shared format, used by both the host and the device tests. */
object Conformance {
    /** Every fixture under [folder], including sub-folders. Fails when one has no expected file. */
    fun load(folder: File): List<Fixture> {
        require(folder.isDirectory) {
            "No fixtures at $folder. Check out verdantbloom/pocketcad and set POCKETCAD_FIXTURES to its fixtures/cad."
        }
        return folder.walk().filter { it.extension == "pcad" }.sorted().map {
            val expected = File(it.path.removeSuffix(".pcad") + ".expected.json")
            Fixture(it.relativeTo(folder).path.removeSuffix(".pcad"), it.readText(), expected.readText())
        }.toList()
    }

    fun run(fixture: Fixture, evaluator: Evaluator): Outcome = Outcome(fixture.name, problem(fixture, evaluator))

    private fun problem(fixture: Fixture, evaluator: Evaluator): String? {
        val expected = Json.parseToJsonElement(fixture.expected).jsonObject
        val wantedError = expected["error"]?.jsonPrimitive?.content
        val mesh = try {
            evaluator.evaluate(DocumentReader.read(fixture.document)).mesh
        } catch (e: CadException) {
            return when {
                wantedError == null -> "unexpected ${e.code}: ${e.message}"
                e.code != wantedError -> "expected $wantedError but got ${e.code}: ${e.message}"
                e.message.isNullOrBlank() -> "the error has no message"
                else -> null
            }
        }
        if (wantedError != null) return "expected $wantedError but it was accepted"
        return compare(mesh, expected)
    }

    /**
     * Gives the solid of a valid fixture to [kernel] by itself, which evaluating does not do for a round or bevel that is
     * the result, and cuts it in two along x. The two parts must add up.
     */
    fun runKernel(fixture: Fixture, kernel: Kernel): Outcome = Outcome(
        fixture.name,
        try {
            val mesh = Evaluator(kernel).use { it.evaluate(DocumentReader.read(fixture.document)).mesh }
            kernel.fromMesh(mesh).use { solid -> kernel.fromMesh(leftHalf(mesh)).use { half -> split(mesh, kernel, solid, half) } }
        } catch (e: CadException) {
            "${e.code}: ${e.message}"
        } catch (e: KernelException) {
            "the kernel refused it: ${e.message}"
        },
    )

    private fun split(mesh: Mesh, kernel: Kernel, solid: KernelSolid, half: KernelSolid): String? {
        fun near(a: Double, b: Double) = abs(a - b) <= 1e-6 * mesh.volume
        if (!near(solid.volume, mesh.volume)) return "the kernel has volume ${solid.volume}, the mesh ${mesh.volume}"
        if (!solid.toMesh().isClosed()) return "the mesh from the kernel is not closed"
        val parts = listOf(BooleanOp.SUBTRACT, BooleanOp.INTERSECT).map { op ->
            kernel.combine(op, listOf(solid, half)).use { it.volume to it.toMesh().isClosed() }
        }
        if (parts.any { (volume, closed) -> !(volume > 0) || !closed }) return "a part of it is empty or not closed: $parts"
        val sum = parts.sumOf { it.first }
        return if (near(sum, mesh.volume)) null else "its two parts have volume $sum, not ${mesh.volume}"
    }

    private fun leftHalf(mesh: Mesh): Mesh {
        val (lo, hi) = mesh.bounds.min to mesh.bounds.max
        val middle = lo.x + (hi.x - lo.x) * 0.47
        val p = DoubleArray(24) { i ->
            val corner = i / 3
            when (i % 3) {
                0 -> if (corner and 1 == 0) lo.x - 1 else middle
                1 -> if (corner and 2 == 0) lo.y - 1 else hi.y + 1
                else -> if (corner and 4 == 0) lo.z - 1 else hi.z + 1
            }
        }
        return Mesh(p, intArrayOf(0, 2, 1, 1, 2, 3, 4, 5, 6, 5, 7, 6, 0, 1, 4, 1, 5, 4, 2, 6, 3, 3, 6, 7, 0, 4, 2, 2, 4, 6, 1, 3, 5, 3, 7, 5))
    }

    private fun compare(mesh: Mesh, expected: JsonObject): String? {
        if (!mesh.isClosed()) return "the mesh is not closed"
        if (mesh.volume <= 0) return "the volume is not positive: ${mesh.volume}"
        val volume = expected.getValue("volume").jsonPrimitive.double
        if (abs(mesh.volume - volume) > 1e-3 * volume) return "volume ${mesh.volume}, expected $volume"

        val (lo, hi) = expected.getValue("bbox").jsonArray.map { corner ->
            corner.jsonArray.map { it.jsonPrimitive.double }
        }
        val tolerance = 1e-3 * sqrt(lo.indices.sumOf { (hi[it] - lo[it]) * (hi[it] - lo[it]) })
        expected["area"]?.jsonPrimitive?.double?.let { area ->
            val measured = area(mesh)
            if (abs(measured - area) > 1e-3 * area) return "surface area $measured, expected $area"
        }
        val got = mesh.bounds.min.list() + mesh.bounds.max.list()
        val want = lo + hi
        if (got.indices.any { abs(got[it] - want[it]) > tolerance }) return "bounding box $got, expected $want"
        return null
    }

    private fun area(mesh: Mesh): Double {
        val p = mesh.positions
        return mesh.triangles.asIterable().chunked(3).sumOf { (a, b, c) ->
            val u = DoubleArray(3) { p[b * 3 + it] - p[a * 3 + it] }
            val v = DoubleArray(3) { p[c * 3 + it] - p[a * 3 + it] }
            val x = u[1] * v[2] - u[2] * v[1]
            val y = u[2] * v[0] - u[0] * v[2]
            val z = u[0] * v[1] - u[1] * v[0]
            sqrt(x * x + y * y + z * z) / 2
        }
    }

    private fun Vec3.list() = listOf(x, y, z)
}
