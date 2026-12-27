package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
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

    private fun compare(mesh: Mesh, expected: JsonObject): String? {
        if (!mesh.isClosed()) return "the mesh is not closed"
        if (mesh.volume <= 0) return "the volume is not positive: ${mesh.volume}"
        val volume = expected.getValue("volume").jsonPrimitive.double
        if (abs(mesh.volume - volume) > 1e-3 * volume) return "volume ${mesh.volume}, expected $volume"

        val (lo, hi) = expected.getValue("bbox").jsonArray.map { corner ->
            corner.jsonArray.map { it.jsonPrimitive.double }
        }
        val tolerance = 1e-3 * sqrt(lo.indices.sumOf { (hi[it] - lo[it]) * (hi[it] - lo[it]) })
        val got = mesh.bounds.min.list() + mesh.bounds.max.list()
        val want = lo + hi
        if (got.indices.any { abs(got[it] - want[it]) > tolerance }) return "bounding box $got, expected $want"
        return null
    }

    private fun Vec3.list() = listOf(x, y, z)
}
