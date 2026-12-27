package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Reads and validates format version 1. Every rejection is a [CadException]. */
object DocumentReader {
    val ID = Regex("[A-Za-z0-9_.-]{1,64}")
    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
    val SEGMENTS = 3..1024

    fun read(text: String): Document {
        val json = try {
            Json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw CadException(ErrorCode.INVALID, null, "This file is not valid JSON", e)
        }
        return read(json as? JsonObject ?: invalid(null, "This file is not a pocketcad document"))
    }

    fun read(top: JsonObject): Document {
        if (string(top["format"]) != "pocketcad") {
            invalid(null, "This file is not a pocketcad document (wrong \"format\")")
        }
        val version = number(top["version"]) ?: invalid(null, "The document has no valid \"version\"")
        if (version != 1.0) {
            invalid(null, "Version ${plain(top["version"])} is not supported; this app reads version 1")
        }

        val list = top["features"] as? JsonArray ?: invalid(null, "The document has no \"features\" list")
        val seen = LinkedHashSet<String>()
        val features = list.mapIndexed { index, element ->
            val feature = readFeature(index, element, seen)
            seen += feature.id
            feature
        }

        val root = string(top["root"]) ?: invalid(null, "The document has no \"root\"")
        if (root !in seen) invalid(null, "The root \"$root\" is not a feature in this document")
        return Document(string(top["name"]).orEmpty(), 1, features, root, top)
    }

    private fun readFeature(index: Int, element: JsonElement, earlier: Set<String>): Feature {
        val where = "Feature number ${index + 1}"
        val o = element as? JsonObject ?: invalid(null, "$where is not an object")
        val id = string(o["id"]) ?: invalid(null, "$where has no \"id\"")
        if (!ID.matches(id)) {
            invalid(id.take(64), "$where has a malformed id; use 1 to 64 letters, digits, '_', '.' or '-'")
        }
        if (id in earlier) invalid(id, "The id \"$id\" is used by more than one feature")

        val f = Fields(id, o, earlier)
        return when (val type = string(o["type"])) {
            null -> f.bad("has no \"type\"")
            "box" -> Box(id, f.size("x"), f.size("y"), f.size("z"))
            "cylinder" -> Cylinder(id, f.size("r"), f.size("h"), f.segments())
            "sphere" -> Sphere(id, f.size("r"), f.segments())
            "extrude" -> Extrude(id, f.polygon(), f.size("h"))
            "transform" -> Transform(id, f.input(), f.vector("translate"), f.vector("rotate"))
            "union" -> Combine(id, BooleanOp.UNION, f.inputs())
            "subtract" -> Combine(id, BooleanOp.SUBTRACT, f.inputs())
            "intersect" -> Combine(id, BooleanOp.INTERSECT, f.inputs())
            else -> f.bad("has the unknown type \"$type\"")
        }
    }

    private class Fields(val id: String, val o: JsonObject, val earlier: Set<String>) {
        fun bad(problem: String): Nothing = invalid(id, "Feature \"$id\" $problem")

        fun size(name: String): Double {
            val v = finite(o[name], name)
            if (v <= 0.0) bad("needs \"$name\" to be greater than 0, but it is ${plain(o[name])}")
            return v
        }

        fun segments(): Int {
            val v = finite(o["segments"], "segments")
            if (v != Math.rint(v) || v < SEGMENTS.first || v > SEGMENTS.last) {
                bad("needs \"segments\" to be a whole number from 3 to 1024, but it is ${plain(o["segments"])}")
            }
            return v.toInt()
        }

        fun vector(name: String): Vec3 {
            val a = o[name] as? JsonArray
            if (a == null || a.size != 3) bad("needs \"$name\" to be a list of 3 numbers")
            return Vec3(finite(a[0], name), finite(a[1], name), finite(a[2], name))
        }

        fun input(): String = reference(o["input"] ?: bad("has no \"input\""))

        fun inputs(): List<String> {
            val a = o["inputs"] as? JsonArray ?: bad("has no \"inputs\" list")
            if (a.isEmpty()) bad("has an empty \"inputs\" list")
            val ids = a.map(::reference)
            ids.groupBy { it }.values.firstOrNull { it.size > 1 }
                ?.let { bad("uses the input \"${it[0]}\" more than once") }
            return ids
        }

        fun polygon(): List<Vec2> {
            val a = o["points"] as? JsonArray ?: bad("has no \"points\" list")
            val points = a.mapIndexed { i, p ->
                if (p !is JsonArray || p.size != 2) bad("needs point ${i + 1} to be a pair of numbers")
                Vec2(finite(p[0], "points"), finite(p[1], "points"))
            }
            Polygons.problem(points)?.let { bad("has a polygon that $it") }
            return points
        }

        private fun reference(e: JsonElement): String {
            val ref = string(e) ?: bad("has an input that is not a feature id")
            if (ref !in earlier) bad("uses the input \"$ref\", which is not an earlier feature")
            return ref
        }

        private fun finite(e: JsonElement?, name: String): Double {
            if (e == null) bad("has no \"$name\"")
            val v = number(e) ?: bad("needs \"$name\" to be a number")
            if (!v.isFinite()) bad("has a value in \"$name\" that is too large")
            return v
        }
    }

    private fun invalid(id: String?, message: String): Nothing =
        throw CadException(ErrorCode.INVALID, id, message)

    private fun string(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Null unless [e] is a JSON number. Overflow gives an infinity, which callers reject. */
    private fun number(e: JsonElement?): Double? {
        if (e !is JsonPrimitive || e is JsonNull || e.isString || !NUMBER.matches(e.content)) return null
        return e.content.toDouble()
    }

    private fun plain(e: JsonElement?): String = e.toString().take(40)
}
