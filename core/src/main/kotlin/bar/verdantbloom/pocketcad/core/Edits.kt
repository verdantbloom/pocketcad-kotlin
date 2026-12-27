package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Every feature type of format version 1. [word] is its name in the file. */
enum class FeatureType(val word: String) {
    BOX("box"), CYLINDER("cylinder"), SPHERE("sphere"), EXTRUDE("extrude"), TRANSFORM("transform"),
    UNION("union"), SUBTRACT("subtract"), INTERSECT("intersect"),
}

val Feature.type: FeatureType
    get() = when (this) {
        is Box -> FeatureType.BOX
        is Cylinder -> FeatureType.CYLINDER
        is Sphere -> FeatureType.SPHERE
        is Extrude -> FeatureType.EXTRUDE
        is Transform -> FeatureType.TRANSFORM
        is Combine -> when (op) {
            BooleanOp.UNION -> FeatureType.UNION
            BooleanOp.SUBTRACT -> FeatureType.SUBTRACT
            BooleanOp.INTERSECT -> FeatureType.INTERSECT
        }
    }

/**
 * Changes to a document. Each one returns a new, valid document and leaves the old one alone, or throws a
 * [CadException] that says in plain words why it is not possible. They work on the JSON, so that whatever this
 * version does not know stays where it is.
 */
object Edits {
    class Added(val document: Document, val id: String)

    /** Version 1 has no empty document, so a new one starts with a box, as in the browser app. */
    fun newDocument(name: String = "Untitled"): Document = DocumentReader.read(
        JsonObject(
            linkedMapOf(
                "format" to JsonPrimitive("pocketcad"),
                "version" to JsonPrimitive(1),
                "name" to JsonPrimitive(name),
                "features" to JsonArray(listOf(feature("box1", FeatureType.BOX, *BOX_SIZE))),
                "root" to JsonPrimitive("box1"),
            ),
        ),
    )

    /**
     * Appends a feature with starting values and makes it the result, so that it is what is shown. A transform
     * takes [on], or else the result; a boolean takes the last two features that nothing uses yet.
     */
    fun add(d: Document, type: FeatureType, on: String? = null): Added {
        val id = generateSequence(1) { it + 1 }.map { "${type.word}$it" }.first { d.feature(it) == null }
        val fields = when (type) {
            FeatureType.BOX -> BOX_SIZE
            FeatureType.CYLINDER -> arrayOf("r" to number(5.0), "h" to number(30.0), "segments" to number(32.0))
            FeatureType.SPHERE -> arrayOf("r" to number(10.0), "segments" to number(32.0))
            FeatureType.EXTRUDE -> arrayOf("points" to points(L_SHAPE), "h" to number(10.0))
            FeatureType.TRANSFORM -> arrayOf(
                "input" to JsonPrimitive(on ?: d.root), "translate" to numbers(0.0, 0.0, 0.0), "rotate" to numbers(0.0, 0.0, 0.0),
            )
            else -> arrayOf("inputs" to JsonArray(looseEnds(d).map(::JsonPrimitive)))
        }
        return Added(build(d, json(d) + feature(id, type, *fields), root = id), id)
    }

    private fun looseEnds(d: Document): List<String> {
        val loose = d.features.map { it.id }.filter { d.usersOf(it).isEmpty() }
        val last = loose.takeLast(2)
        return if (d.root in loose && d.root !in last) listOf(d.root, last.last()) else last
    }

    fun setNumber(d: Document, id: String, key: NumberKey, value: Double): Document {
        val field = need(d, id).numbers.first { it.key == key }
        if (field.value == value) return d
        return change(d, id) { o ->
            val new = if (key.index == null) number(value) else o.getValue(key.field).jsonArray.with(key.index, number(value))
            o.with(key.field, new)
        }
    }

    fun setPoints(d: Document, id: String, points: List<Vec2>): Document {
        if ((need(d, id) as Extrude).points == points) return d
        Polygons.problem(points)?.let { refuse(id, "The outline of \"$id\" $it") }
        return change(d, id) { o ->
            val old = o.getValue("points").jsonArray
            // Coordinates that stay the same keep the way they were written.
            fun keep(i: Int, k: Int, v: Double) = old.getOrNull(i)?.jsonArray?.get(k)?.takeIf { it.jsonPrimitive.double == v } ?: number(v)
            o.with("points", JsonArray(points.mapIndexed { i, p -> JsonArray(listOf(keep(i, 0, p.x), keep(i, 1, p.y))) }))
        }
    }

    /** The features that may take [slot] of [id]: all but itself and those built from it. */
    fun inputChoices(d: Document, id: String): List<String> {
        val dependent = hashSetOf(id)
        for (f in d.features) if (f.inputs.any(dependent::contains)) dependent += f.id
        return d.features.map { it.id }.filter { it !in dependent }
    }

    /**
     * Puts [input] into [slot]; the slot after the last one adds an input. An input that is already used in another
     * slot trades places. One that comes later in the list is moved up, together with what it is built from.
     */
    fun setInput(d: Document, id: String, slot: Int, input: String): Document {
        val f = need(d, id)
        if (f.inputs.getOrNull(slot) == input) return d
        if (slot >= f.inputs.size && f !is Combine) refuse(id, "\"$id\" cannot take another input")
        if (input !in inputChoices(d, id)) refuse(id, "\"$input\" is built from \"$id\", so \"$id\" cannot use it")
        val inputs = f.inputs.toMutableList()
        val other = inputs.indexOf(input)
        when {
            slot < inputs.size -> {
                if (other >= 0) inputs[other] = inputs[slot]
                inputs[slot] = input
            }
            other >= 0 -> refuse(id, "\"$id\" already uses \"$input\"")
            else -> inputs += input
        }
        val features = json(d)
        val at = d.features.indexOf(f)
        val needed = hashSetOf(input)
        for (e in d.features.asReversed()) if (e.id in needed) needed += e.inputs
        val (up, rest) = features.indices.drop(at).partition { d.features[it].id in needed }
        val order = features.take(at) + up.map(features::get) + rest.map(features::get)
        val changed = order.map { if (idOf(it) == id) withInputs(it, inputs) else it }
        val next = build(d, changed)
        // The input was only the result while nothing used it yet.
        return if (d.root == input && d.usersOf(input).isEmpty()) build(next, json(next), root = end(next, id)) else next
    }

    fun removeInput(d: Document, id: String, slot: Int): Document {
        val inputs = need(d, id).inputs
        if (inputs.size < 2) refuse(id, "\"$id\" needs at least one input")
        return change(d, id) { withInputs(it, inputs.filterIndexed { i, _ -> i != slot }) }
    }

    fun rename(d: Document, id: String, to: String): Document {
        need(d, id)
        if (id == to) return d
        if (!DocumentReader.ID.matches(to)) {
            refuse(id, "A feature name has 1 to 64 letters, digits, '-', '_' or '.', and no spaces or accents")
        }
        if (d.feature(to) != null) refuse(id, "Another feature is already called \"$to\"")
        val features = json(d).zip(d.features) { o, f ->
            val own = if (f.id == id) o.with("id", JsonPrimitive(to)) else o
            if (id in f.inputs) withInputs(own, f.inputs.map { if (it == id) to else it }) else own
        }
        return build(d, features, root = if (d.root == id) to else d.root)
    }

    fun move(d: Document, id: String, up: Boolean): Document {
        val from = d.features.indexOf(need(d, id))
        val to = if (up) from - 1 else from + 1
        if (to !in d.features.indices) refuse(id, "\"$id\" is already the ${if (up) "first" else "last"} feature")
        val (first, second) = if (up) d.features[to] to d.features[from] else d.features[from] to d.features[to]
        if (first.id in second.inputs) refuse(id, "\"${second.id}\" is built from \"${first.id}\", so it must stay after it")
        return build(d, json(d).toMutableList().also { it.add(to, it.removeAt(from)) })
    }

    /** Deleting the result makes its first input the result, or else the last feature that is left. */
    fun delete(d: Document, id: String): Document {
        val f = need(d, id)
        val users = d.usersOf(id)
        if (users.isNotEmpty()) refuse(id, "\"$id\" cannot be deleted, because it is used by ${users.joinToString(" and ") { "\"$it\"" }}")
        if (d.features.size == 1) refuse(id, "A part needs at least one feature, so the last one cannot be deleted")
        val left = json(d).filter { idOf(it) != id }
        return build(d, left, root = if (d.root != id) d.root else f.inputs.firstOrNull() ?: idOf(left.last()))
    }

    fun setRoot(d: Document, id: String): Document = if (id == d.root) d else build(d, json(d), root = need(d, id).id)

    fun setName(d: Document, name: String): Document =
        if (name == d.name) d else DocumentReader.read(d.source.with("name", JsonPrimitive(name)))

    /** Follows the features built from [id] for as long as there is exactly one. */
    private fun end(d: Document, id: String): String {
        var at = id
        while (true) at = d.usersOf(at).singleOrNull() ?: return at
    }

    private fun need(d: Document, id: String) = d.feature(id) ?: refuse(id, "There is no feature called \"$id\"")

    private fun refuse(id: String, message: String): Nothing = throw CadException(ErrorCode.INVALID, id, message)

    private fun json(d: Document): List<JsonObject> = d.source.getValue("features").jsonArray.map { it.jsonObject }

    private fun idOf(o: JsonObject) = o.getValue("id").jsonPrimitive.content

    private fun change(d: Document, id: String, block: (JsonObject) -> JsonObject) =
        build(d, json(d).map { if (idOf(it) == id) block(it) else it })

    private fun build(d: Document, features: List<JsonObject>, root: String = d.root): Document =
        DocumentReader.read(d.source.with("features", JsonArray(features)).with("root", JsonPrimitive(root)))

    private fun withInputs(o: JsonObject, inputs: List<String>) =
        if (o.getValue("type").jsonPrimitive.content == FeatureType.TRANSFORM.word) {
            o.with("input", JsonPrimitive(inputs.single()))
        } else {
            o.with("inputs", JsonArray(inputs.map(::JsonPrimitive)))
        }

    /** Replaces a value without changing the order of the keys. */
    private fun JsonObject.with(key: String, value: JsonElement) = JsonObject(LinkedHashMap(this).also { it[key] = value })

    private fun JsonArray.with(index: Int, value: JsonElement) = JsonArray(mapIndexed { i, old -> if (i == index) value else old })

    private fun feature(id: String, type: FeatureType, vararg fields: Pair<String, JsonElement>) =
        JsonObject(linkedMapOf("id" to JsonPrimitive(id), "type" to JsonPrimitive(type.word), *fields))

    private fun number(v: Double): JsonPrimitive = if (v == Math.rint(v) && Math.abs(v) < 1e15) JsonPrimitive(v.toLong()) else JsonPrimitive(v)

    private fun numbers(vararg v: Double) = JsonArray(v.map(::number))

    private fun points(p: List<Vec2>) = JsonArray(p.map { numbers(it.x, it.y) })

    private val BOX_SIZE = arrayOf<Pair<String, JsonElement>>("x" to number(20.0), "y" to number(20.0), "z" to number(20.0))
    private val L_SHAPE = listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0), Vec2(30.0, 10.0), Vec2(10.0, 10.0), Vec2(10.0, 20.0), Vec2(0.0, 20.0))
}
