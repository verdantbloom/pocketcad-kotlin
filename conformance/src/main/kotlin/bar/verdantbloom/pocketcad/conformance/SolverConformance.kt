package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.CircleEntity
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.PointEntity
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.SketchSolver
import bar.verdantbloom.pocketcad.core.Solution
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The solver cases of section 4: a sketch, one edit, and what solving must give. */
object SolverConformance {
    fun load(folder: File): List<Pair<String, String>> =
        folder.listFiles().orEmpty().filter { it.extension == "json" }.sorted().map { it.nameWithoutExtension to it.readText() }

    fun run(name: String, text: String): Outcome = Outcome(name, try {
        problem(Json.parseToJsonElement(text).jsonObject)
    } catch (e: CadException) {
        "${e.code}: ${e.message}"
    })

    private fun edited(sketch: JsonObject, edit: JsonElement?): JsonObject {
        if (edit !is JsonObject) return sketch
        edit["add"]?.let { return JsonObject(sketch + ("constraints" to JsonArray(sketch["constraints"]?.jsonArray.orEmpty() + it))) }
        val id = edit.getValue("id")
        return JsonObject(
            sketch.mapValues { (key, value) ->
                if (key != "entities" && key != "constraints") value else JsonArray(
                    value.jsonArray.map { if (it.jsonObject["id"] == id) JsonObject(it.jsonObject + edit.getValue("set").jsonObject) else it },
                )
            },
        )
    }

    private fun coordinates(s: Sketch): Map<Pair<String, String>, Double> = buildMap {
        for (e in s.entities) when (e) {
            is PointEntity -> {
                put(e.id to "x", e.x)
                put(e.id to "y", e.y)
            }
            is CircleEntity -> put(e.id to "r", e.r)
            else -> Unit
        }
    }

    internal fun problem(case: JsonObject): String? {
        val sketch = DocumentReader.readSketch(edited(case.getValue("sketch").jsonObject, case["edit"]))
        return problem(sketch, case.getValue("expected").jsonObject)
    }

    private fun problem(sketch: Sketch, want: JsonObject): String? {
        fun ids(key: String) = want.getValue(key).jsonArray.map { it.jsonPrimitive.content }.toSet()
        val got = SketchSolver.solve(sketch)
        if (want["status"] == JsonPrimitive("conflicting")) {
            if (got !is Solution.Failed) return "solved, but it should conflict"
            return if (got.conflicting == ids("conflicting")) null else "conflicting ${got.conflicting}, expected ${ids("conflicting")}"
        }
        if (got !is Solution.Solved) return "not solved; conflicting ${(got as Solution.Failed).conflicting}"
        val freedom = SketchSolver.freedom(got.sketch)
        if (freedom.worst > want.getValue("residual_limit").jsonPrimitive.double) return "the largest residual is ${freedom.worst}"
        if (freedom.dof != want.getValue("dof").jsonPrimitive.int) return "${freedom.dof} degrees of freedom, expected ${want["dof"]}"
        if (freedom.redundant != ids("redundant")) return "redundant ${freedom.redundant}, expected ${ids("redundant")}"
        val now = coordinates(got.sketch)
        for ((id, fields) in want.getValue("coordinates").jsonObject) for ((key, value) in fields.jsonObject) {
            val v = now.getValue(id to key)
            if (abs(v - value.jsonPrimitive.double) > 1e-6) return "$id.$key is $v, expected $value"
        }
        if (want.getValue("unchanged").jsonPrimitive.boolean && now != coordinates(sketch)) return "something moved"
        return null
    }
}
