package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Reads and validates format versions 1 and 2. Every rejection is a [CadException]. */
object DocumentReader {
    val ID = Regex("[A-Za-z0-9_.-]{1,64}")
    val SEGMENTS = 3..1024

    /** The steps of an arc, or of the quarter circle of a round. */
    val STEPS = 1..1024

    /** The capabilities of version 2 that this app has. */
    private const val SKETCH = "sketch"
    private const val RIMS = "rims"

    /** What a file must list in "requires" to hold a feature of this type, or null. */
    private fun capability(type: String?): String? = when (type) {
        "sketch", "pad" -> SKETCH
        "round", "bevel" -> RIMS
        else -> null
    }

    fun read(text: String): Document {
        val json = try {
            Json.parseToJsonElement(text)
        } catch (e: SerializationException) {
            throw CadException(ErrorCode.INVALID, null, "This file is not valid JSON", e)
        }
        return read(json as? JsonObject ?: invalid(null, "This file is not a pocketcad document"))
    }

    fun read(top: JsonObject): Document {
        if (Values.string(top["format"]) != "pocketcad") {
            invalid(null, "This file is not a pocketcad document (wrong \"format\")")
        }
        val version = Values.number(top["version"]) ?: invalid(null, "The document has no valid \"version\"")
        if (version != 1.0 && version != 2.0) {
            invalid(null, "Version ${Values.plain(top["version"])} is not supported; this app reads versions 1 and 2")
        }
        // In version 1 "requires" is a field like any other unknown one.
        val requires = if (version == 2.0) requires(top) else emptyList()

        val list = top["features"] as? JsonArray ?: invalid(null, "The document has no \"features\" list")
        val seen = LinkedHashMap<String, Feature>()
        list.forEachIndexed { index, element ->
            val feature = readFeature(index, element, seen, version == 2.0, requires)
            seen[feature.id] = feature
        }

        val root = Values.string(top["root"]) ?: invalid(null, "The document has no \"root\"")
        val result = seen[root] ?: invalid(null, "The root \"$root\" is not a feature in this document")
        if (!result.isSolid) invalid(root, "The root \"$root\" is a sketch, and only a solid can be the result")
        val source = lowestVersion(top)
        return Document(Values.string(top["name"]).orEmpty(), Values.number(source["version"])!!.toInt(), seen.values.toList(), root, source)
    }

    /** Reads a sketch feature that is not part of a document. */
    fun readSketch(o: JsonObject): Sketch = readFeature(0, o, emptyMap(), isV2 = true, listOf(SKETCH)) as Sketch

    /** Judged before anything else, because a newer file may hold things that would look like mistakes. */
    private fun requires(top: JsonObject): List<String> {
        val list = top["requires"] ?: return emptyList()
        if (list !is JsonArray) invalid(null, "The document needs \"requires\" to be a list")
        val names = list.map { Values.string(it) ?: invalid(null, "The document has something in \"requires\" that is not a name") }
        val missing = names.filter { it != SKETCH && it != RIMS }
        if (missing.isNotEmpty()) {
            val what = missing.joinToString(", ") { "\"${it.take(40)}\"" }
            throw CadException(ErrorCode.UNSUPPORTED, null, "This file needs $what, which this app cannot do yet")
        }
        return names
    }

    /** The capabilities that the features of [top] need. */
    private fun needed(top: JsonObject): Set<String> =
        (top["features"] as JsonArray).mapNotNullTo(LinkedHashSet()) { capability(Values.string((it as JsonObject)["type"])) }

    /**
     * Files are written in the lowest version that can hold them, and list exactly the capabilities they need. "ext",
     * "params" and "label" only mean something in version 2, so a file that has them stays there.
     */
    internal fun lowestVersion(top: JsonObject): JsonObject {
        if (Values.number(top["version"]) == 1.0) return top
        val needed = needed(top)
        val listed = (top["requires"] as? JsonArray).orEmpty().map { Values.string(it) }
        val keep = needed.isNotEmpty() || "ext" in top || "params" in top || (top["features"] as JsonArray).any { "label" in (it as JsonObject) }
        if (keep && listed.size == needed.size && listed.containsAll(needed)) return top
        return JsonObject(
            LinkedHashMap(top).also {
                if (needed.isEmpty()) it.remove("requires") else it["requires"] = JsonArray(listed.filter(needed::contains).distinct().map(::JsonPrimitive))
                if (!keep) it["version"] = JsonPrimitive(1)
            },
        )
    }

    /** [top] as a document that may hold the features that are in it. */
    internal fun withCapabilities(top: JsonObject): JsonObject {
        val needed = needed(top)
        val isV2 = Values.number(top["version"]) == 2.0
        // What a version 1 file kept under this name never meant anything.
        val names = (top["requires"] as? JsonArray)?.takeIf { isV2 }.orEmpty()
        val missing = needed - names.map { Values.string(it) }.toSet()
        if (missing.isEmpty()) return top
        val requires = JsonArray(names + missing.map(::JsonPrimitive))
        val out = LinkedHashMap<String, JsonElement>()
        for ((key, value) in top) when (key) {
            "version" -> {
                out[key] = JsonPrimitive(2)
                out["requires"] = requires
            }
            "requires" -> Unit
            else -> out[key] = value
        }
        return JsonObject(out)
    }

    private fun readFeature(index: Int, element: JsonElement, earlier: Map<String, Feature>, isV2: Boolean, requires: List<String>): Feature {
        val where = "Feature number ${index + 1}"
        val o = element as? JsonObject ?: invalid(null, "$where is not an object")
        val id = Values.string(o["id"]) ?: invalid(null, "$where has no \"id\"")
        if (!ID.matches(id)) {
            invalid(id.take(64), "$where has a malformed id; use 1 to 64 letters, digits, '_', '.' or '-'")
        }
        if (id in earlier) invalid(id, "The id \"$id\" is used by more than one feature")

        val f = Fields(id, "Feature \"$id\"", o)
        val type = f.text("type") ?: f.bad("has no \"type\"")
        val capability = capability(type)
        if (isV2 && capability != null && capability !in requires) f.bad("is a $type, but the file does not list \"$capability\" in \"requires\"")
        return when {
            type == "box" -> Box(id, f.size("x"), f.size("y"), f.size("z"))
            type == "cylinder" -> Cylinder(id, f.size("r"), f.size("h"), f.count("segments", SEGMENTS))
            type == "sphere" -> Sphere(id, f.size("r"), f.count("segments", SEGMENTS))
            type == "extrude" -> Extrude(id, polygon(f), f.size("h"))
            type == "transform" -> Transform(id, solid(f, f.o["input"] ?: f.bad("has no \"input\""), earlier), vector(f, "translate"), vector(f, "rotate"))
            type == "union" -> Combine(id, BooleanOp.UNION, inputs(f, earlier))
            type == "subtract" -> Combine(id, BooleanOp.SUBTRACT, inputs(f, earlier))
            type == "intersect" -> Combine(id, BooleanOp.INTERSECT, inputs(f, earlier))
            isV2 && type == "sketch" -> SketchReader(f).read()
            isV2 && type == "pad" -> pad(f, earlier)
            isV2 && type == "round" -> rim(f, earlier) { RoundShape(f.size("r"), f.count("segments", STEPS)) }
            isV2 && type == "bevel" -> rim(f, earlier) { f.size("d").let { d -> BevelShape(d, if ("d2" in f.o) f.size("d2") else d) } }
            else -> f.bad("has the unknown type \"$type\"")
        }
    }

    private fun pad(f: Fields, earlier: Map<String, Feature>): Pad {
        val sketch = reference(f, f.o["sketch"] ?: f.bad("has no \"sketch\""), earlier)
        if (sketch !is Sketch) f.bad("needs \"sketch\" to name a sketch, but \"${sketch.id}\" is a solid")
        val h = f.finite("h")
        val h2 = f.finite("h2", 0.0)
        if (h < 0) f.bad("needs \"h\" to be 0 or more, but it is ${Values.plain(f.o["h"])}")
        if (h2 < 0) f.bad("needs \"h2\" to be 0 or more, but it is ${Values.plain(f.o["h2"])}")
        if (h + h2 <= 0) f.bad("needs a height: \"h\" and \"h2\" are both 0")
        if (!(h + h2).isFinite()) f.bad("has a height that is too large")
        return Pad(f.id, sketch.id, h, h2)
    }

    /** Only what cannot change with a size or a drawing is judged here. Whether it fits is found when it is computed. */
    private fun rim(f: Fields, earlier: Map<String, Feature>, shape: () -> RimShape): Rim {
        val input = reference(f, f.o["input"] ?: f.bad("has no \"input\""), earlier)
        if (!input.takesRims) f.bad("can only treat the edges of a box, cylinder, extrude or pad, and \"${input.id}\" is none of them")
        var prism = input
        val before = ArrayList<Rim>()
        while (prism is Rim) {
            before += prism
            prism = earlier.getValue(prism.input)
        }
        val at = Place.entries.find { it.word == f.text("at") } ?: f.bad("needs \"at\" to be \"top\", \"bottom\", \"mouth\" or \"foot\"")
        if (at.isAtPlane && prism !is Pad) f.bad("has \"at\" as \"${at.word}\", which only a pad has")
        before.find { !it.at.goesWith(at) }?.let { f.bad("cannot be at the \"${at.word}\", because \"${it.id}\" is at the \"${it.at.word}\"") }
        val loops = names(f, "loops")
        val sides = names(f, "sides")
        if (loops != null && sides != null) f.bad("has both \"loops\" and \"sides\"")
        if (loops != null && prism !is Pad) f.bad("has \"loops\", which only a pad has")
        return Rim(f.id, input.id, at, shape(), loops, sides)
    }

    private fun names(f: Fields, key: String): List<String>? {
        val a = f.o[key] ?: return null
        if (a !is JsonArray || a.isEmpty()) f.bad("needs \"$key\" to be a list of names")
        val names = a.map { Values.string(it) ?: f.bad("has something in \"$key\" that is not a name") }
        if (names.toSet().size != names.size) f.bad("has a name in \"$key\" twice")
        return names
    }

    private fun vector(f: Fields, name: String): Vec3 {
        val a = f.o[name] as? JsonArray
        if (a == null || a.size != 3) f.bad("needs \"$name\" to be a list of 3 numbers")
        return Vec3(f.finite(a[0], name), f.finite(a[1], name), f.finite(a[2], name))
    }

    private fun inputs(f: Fields, earlier: Map<String, Feature>): List<String> {
        val a = f.o["inputs"] as? JsonArray ?: f.bad("has no \"inputs\" list")
        if (a.isEmpty()) f.bad("has an empty \"inputs\" list")
        val ids = a.map { solid(f, it, earlier) }
        ids.groupBy { it }.values.firstOrNull { it.size > 1 }?.let { f.bad("uses the input \"${it[0]}\" more than once") }
        return ids
    }

    private fun solid(f: Fields, e: JsonElement, earlier: Map<String, Feature>): String {
        val input = reference(f, e, earlier)
        if (!input.isSolid) f.bad("uses the sketch \"${input.id}\" where it needs a solid")
        return input.id
    }

    private fun reference(f: Fields, e: JsonElement, earlier: Map<String, Feature>): Feature {
        val ref = Values.string(e) ?: f.bad("has an input that is not a feature id")
        return earlier[ref] ?: f.bad("uses the input \"$ref\", which is not an earlier feature")
    }

    private fun polygon(f: Fields): List<Vec2> {
        val a = f.o["points"] as? JsonArray ?: f.bad("has no \"points\" list")
        val points = a.mapIndexed { i, p ->
            if (p !is JsonArray || p.size != 2) f.bad("needs point ${i + 1} to be a pair of numbers")
            Vec2(f.finite(p[0], "points"), f.finite(p[1], "points"))
        }
        Polygons.problem(points)?.let { f.bad("has a polygon that $it") }
        return points
    }

    private fun invalid(id: String?, message: String): Nothing = throw CadException(ErrorCode.INVALID, id, message)
}
