package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.Chamfer
import bar.verdantbloom.pocketcad.core.CornerRefused
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Fillet
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.SketchEdits
import bar.verdantbloom.pocketcad.core.SketchSolver
import java.io.File
import kotlin.math.hypot
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The cases for rounding and bevelling a corner of a sketch. */
object CornerConformance {
    fun load(folder: File): List<Pair<String, String>> =
        folder.walk().filter { it.extension == "json" }.sorted().map { it.relativeTo(folder).path to it.readText() }.toList()

    fun run(name: String, text: String): Outcome = Outcome(
        name,
        try {
            problem(Json.parseToJsonElement(text).jsonObject)
        } catch (e: Exception) {
            e.toString()
        },
    )

    /** The sketch in a file, with a solid because every file needs one. */
    private fun fileWith(sketch: JsonObject) = JsonObject(
        mapOf(
            "format" to JsonPrimitive("pocketcad"), "version" to JsonPrimitive(2), "requires" to JsonArray(listOf(JsonPrimitive("sketch"))),
            "features" to JsonArray(listOf(sketch, Json.parseToJsonElement("""{"id":"a-box","type":"box","x":1,"y":1,"z":1}"""))),
            "root" to JsonPrimitive("a-box"),
        ),
    )

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    private fun problem(case: JsonObject): String? {
        val before = case.getValue("sketch").jsonObject
        val want = case.getValue("expected").jsonObject
        val operation = case.getValue("operation").jsonObject
        fun size(key: String) = operation.getValue(key).jsonPrimitive.double
        val shape = when (operation.text("type")) {
            "fillet" -> Fillet(size("r"), operation.getValue("segments").jsonPrimitive.int)
            else -> Chamfer(size("d"), if ("d2" in operation) size("d2") else size("d"))
        }
        val (one, two) = operation.getValue("lines").jsonArray.map { it.jsonPrimitive.content }
        val document = DocumentReader.read(fileWith(before))
        val done = try {
            SketchEdits.addCorner(document, before.text("id"), one, two, shape)
        } catch (e: CornerRefused) {
            return if (want.text("status") == "refused" && want.text("reason") == e.reason) null else "refused for \"${e.reason}\": ${e.message}"
        }
        if (want.text("status") != "done") return "it was done, but it should be refused for ${want["reason"]}"

        val after = done.document.source.getValue("features").jsonArray[0].jsonObject
        val wanted = want.getValue("sketch").jsonObject
        difference(before, after, wanted)?.let { return it }
        for ((name, o) in listOf("made" to after, "expected" to wanted)) {
            val freedom = SketchSolver.freedom(DocumentReader.readSketch(o))
            if (!freedom.isSolved) return "$name: the largest residual is ${freedom.worst}"
            if (freedom.dof != want.getValue("dof").jsonPrimitive.int) return "$name: ${freedom.dof} degrees of freedom, expected ${want["dof"]}"
            val redundant = want.getValue("redundant").jsonArray.map { it.jsonPrimitive.content }.toSet()
            if (freedom.redundant != redundant) return "$name: redundant ${freedom.redundant}, expected $redundant"
        }
        // The edits name the new things as the fixture calls them, so they are made on its sketch.
        for ((i, step) in case["then"]?.jsonArray.orEmpty().withIndex()) {
            SolverConformance.problem(JsonObject(step.jsonObject + ("sketch" to wanted)))?.let { return "edit ${i + 1}: $it" }
        }
        val reread: Sketch = DocumentReader.read(done.document.toJson()).feature(before.text("id")) as Sketch
        return if (reread == done.document.feature(before.text("id"))) null else "it changed when it was saved"
    }

    private fun things(sketch: JsonObject, key: String) = sketch[key]?.jsonArray.orEmpty().map { it.jsonObject }

    /** Equal up to the ids of new things: new points are matched by place, everything else by what it names. */
    private fun difference(before: JsonObject, got: JsonObject, want: JsonObject): String? {
        val old = (things(before, "entities") + things(before, "constraints")).map { it.text("id") }.toSet()
        val name = HashMap<String, String>()
        val (points, curves) = things(got, "entities").partition { it.text("type") == "point" }
        val (wantedPoints, wantedCurves) = things(want, "entities").partition { it.text("type") == "point" }
        for (p in points) {
            val id = p.text("id")
            fun at(o: JsonObject, key: String) = o.getValue(key).jsonPrimitive.double
            val twins = if (id in old) wantedPoints.filter { it.text("id") == id && at(it, "x") == at(p, "x") && at(it, "y") == at(p, "y") }
            else wantedPoints.filter { it.text("id") !in old && hypot(at(it, "x") - at(p, "x"), at(it, "y") - at(p, "y")) <= 1e-9 }
            name[id] = twins.singleOrNull()?.text("id") ?: return "no single match for $p"
        }
        fun value(e: JsonElement?): Any? = (e as? JsonPrimitive)?.let { p -> if (p.isString) name[p.content] ?: p.content else p.booleanOrNull ?: p.double }
        fun content(o: JsonObject) = o.filterKeys { it != "id" }.mapValues { value(it.value) }
        fun raw(o: JsonObject) = o.filterKeys { it != "id" }.mapValues { (_, e) -> e.jsonPrimitive.let { p -> if (p.isString) p.content else p.booleanOrNull ?: p.double } }
        for (c in curves) {
            val id = c.text("id")
            val twins = wantedCurves.filter { w -> (w.text("id") == id || id !in old && w.text("id") !in old) && raw(w) == content(c) }
            name[id] = twins.singleOrNull()?.text("id") ?: return "no single match for $c"
        }
        if (name.values.toSet().size != wantedPoints.size + wantedCurves.size) return "different numbers of entities"

        fun rule(k: JsonObject, own: Boolean): List<Any?> = listOf(
            k.text("id").takeIf { it in old }, k.text("type"), k.getValue("refs").jsonArray.map { it.jsonPrimitive.content }.map { if (own) name.getValue(it) else it },
            k["value"]?.jsonPrimitive?.double, k["driving"]?.jsonPrimitive?.booleanOrNull ?: true,
        )
        val made = things(got, "constraints").map { rule(it, true) }.groupingBy { it }.eachCount()
        val wanted = things(want, "constraints").map { rule(it, false) }.groupingBy { it }.eachCount()
        return if (made == wanted) null else "constraints made ${made.keys - wanted.keys}, expected ${wanted.keys - made.keys}"
    }
}
