package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** Reads and validates a sketch feature. [top] complains about the sketch itself. */
internal class SketchReader(private val top: Fields) {
    private val entities = LinkedHashMap<String, Entity>()
    private val seen = HashSet<String>()

    fun read(): Sketch {
        val plane = Plane.entries.find { it.name == top.text("plane") } ?: top.bad("needs \"plane\" to be \"XY\", \"XZ\" or \"YZ\"")
        val offset = top.finite("offset", 0.0)
        val items = list("entities", required = true).map { entity(it) }
        // Points may come after the curves that use them.
        for ((f, e) in items) for ((key, id) in pointKeys(e)) {
            if (entities[id] !is PointEntity) f.bad("needs \"$key\" to name a point of the sketch, but it is \"$id\"")
        }
        val constraints = list("constraints", required = false).map { constraint(it) }
        val sketch = Sketch(top.id, plane, offset, items.map { it.second }, constraints)
        geometryProblem(SketchIndex(sketch))?.let { (id, problem) -> top.bad("has a ${word(entities.getValue(id))} \"$id\" that $problem") }
        return sketch
    }

    private fun list(name: String, required: Boolean): List<Fields> {
        val a = top.o[name] ?: if (required) top.bad("has no \"$name\" list") else return emptyList()
        if (a !is JsonArray) top.bad("needs \"$name\" to be a list")
        return a.mapIndexed { i, e ->
            if (e !is JsonObject) top.bad("has something in \"$name\", number ${i + 1}, that is not an object")
            val id = Values.string(e["id"])
            if (id == null || !DocumentReader.ID.matches(id)) top.bad("has something in \"$name\", number ${i + 1}, with a missing or malformed id")
            if (!seen.add(id)) top.bad("uses the id \"$id\" more than once")
            Fields(top.id, "${top.what}: ${if (name == "entities") "entity" else "constraint"} \"$id\"", e, id)
        }
    }

    private fun entity(f: Fields): Pair<Fields, Entity> {
        val construction = f.flag("construction", false)
        fun ref(key: String) = f.text(key) ?: f.bad("needs \"$key\" to name a point")
        val e = when (val type = f.text("type")) {
            "point" -> PointEntity(f.own, f.finite("x"), f.finite("y"), construction)
            "line" -> LineEntity(f.own, ref("a"), ref("b"), construction)
            "circle" -> CircleEntity(f.own, ref("center"), f.finite("r"), f.count("segments", CIRCLE_SEGMENTS), construction)
            "arc" -> ArcEntity(f.own, ref("center"), ref("start"), ref("end"), f.count("segments", ARC_SEGMENTS), construction)
            null -> f.bad("has no \"type\"")
            else -> f.bad("has the unknown type \"$type\"")
        }
        entities[e.id] = e
        return f to e
    }

    private fun pointKeys(e: Entity): List<Pair<String, String>> = when (e) {
        is PointEntity -> emptyList()
        is LineEntity -> listOf("a" to e.a, "b" to e.b)
        is CircleEntity -> listOf("center" to e.center)
        is ArcEntity -> listOf("center" to e.center, "start" to e.start, "end" to e.end)
    }

    private fun constraint(f: Fields): Constraint {
        val word = f.text("type") ?: f.bad("has no \"type\"")
        // Kept and never judged; what its other fields mean is not known.
        val type = ConstraintType.of(word) ?: return Constraint(f.own, null, word)
        val refs = (f.o["refs"] as? JsonArray ?: f.bad("has no \"refs\" list")).map {
            val id = Values.string(it) ?: f.bad("has something in \"refs\" that is not an id")
            if (id !in entities) f.bad("refers to \"$id\", which is not an entity of this sketch")
            id
        }
        if (refs.toSet().size != refs.size) f.bad("refers to the same entity twice")
        formProblem(type, refs, entities::getValue)?.let { f.bad(it) }
        val driving = f.flag("driving", true)
        val value = when {
            type.value == ValueRule.NONE -> null
            // Never read, so nothing about it can be wrong.
            !driving -> Values.number(f.o["value"])?.takeIf(Double::isFinite)
            type.value == ValueRule.POSITIVE -> f.size("value")
            else -> f.finite("value")
        }
        return Constraint(f.own, type, word, refs, value, driving)
    }

    companion object {
        val CIRCLE_SEGMENTS = 3..1024
        val ARC_SEGMENTS = 1..1024

        fun word(e: Entity) = when (e) {
            is PointEntity -> "point"
            is LineEntity -> "line"
            is CircleEntity -> "circle"
            is ArcEntity -> "arc"
        }

        /** What is wrong with these refs for this type, phrased to follow the constraint's name, or null. */
        fun formProblem(type: ConstraintType, refs: List<String>, entity: (String) -> Entity): String? {
            if (type.forms.none { form -> form == refs.map { entity(it).kind } }) {
                return "is of type \"${type.word}\", which does not take ${refs.joinToString(", ") { word(entity(it)) }.ifEmpty { "nothing" }}"
            }
            if (type != ConstraintType.TANGENT) return null
            val one = entity(refs[0]).ends
            val two = entity(refs[1]).ends
            return when {
                refs.size == 2 && one.any(two::contains) -> "must name the end point that its curves share as a third ref"
                refs.size == 3 && refs[2] !in one && refs[2] !in two -> "needs its third ref to be an end point of one of its curves"
                else -> null
            }
        }
    }
}
