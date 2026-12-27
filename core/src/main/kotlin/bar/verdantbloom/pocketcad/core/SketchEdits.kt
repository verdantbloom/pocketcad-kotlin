package bar.verdantbloom.pocketcad.core

import bar.verdantbloom.pocketcad.core.Edits.number
import bar.verdantbloom.pocketcad.core.Edits.with
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Where a new point goes: onto a point that is there, or to coordinates. */
sealed interface Spot {
    data class On(val point: String) : Spot
    data class At(val x: Double, val y: Double) : Spot

    /** The coordinates, or null when the point is gone. */
    fun on(sketch: Sketch): Vec2? = when (this) {
        is On -> sketch.entities.firstNotNullOfOrNull { (it as? PointEntity)?.takeIf { p -> p.id == point }?.at }
        is At -> Vec2(x, y)
    }
}

/**
 * Changes to one sketch of a document, with the same rules as [Edits]: a new valid document, or a [CadException] that
 * says why not. Whatever changes a constraint also solves the sketch. A solve that fails changes nothing.
 */
object SketchEdits {
    class Drawn(val document: Document, val id: String)

    fun addPoint(d: Document, sketch: String, spot: Spot.At): Drawn = Draft(d, sketch).run {
        val id = point(spot)
        Drawn(build(), id)
    }

    /** A line between two points. [level] keeps it horizontal or vertical. Returns the point it ends at. */
    fun addLine(d: Document, sketch: String, from: Spot, to: Spot, level: ConstraintType?, construction: Boolean): Drawn = Draft(d, sketch).run {
        val start = point(from)
        val end = point(to)
        if (end == start) refuse("A line needs two different points")
        val line = line(start, end, construction)
        if (level != null) constraint(level, listOf(line))
        // Between two old points a level line may ask for a move.
        if (level != null) solve()
        Drawn(build(), end)
    }

    /** Four lines from corner [from] to the opposite corner, kept horizontal and vertical. */
    fun addRectangle(d: Document, sketch: String, from: Spot, to: Spot, construction: Boolean): Drawn = Draft(d, sketch).run {
        val start = point(from)
        val end = point(to)
        val a = at(start)
        val c = at(end)
        if (abs(a.x - c.x) <= SAME_PLACE || abs(a.y - c.y) <= SAME_PLACE) refuse("A rectangle needs a width and a height")
        val b = point(Spot.At(c.x, a.y))
        val e = point(Spot.At(a.x, c.y))
        for ((type, p, q) in listOf(
            Triple(ConstraintType.HORIZONTAL, start, b), Triple(ConstraintType.VERTICAL, b, end),
            Triple(ConstraintType.HORIZONTAL, end, e), Triple(ConstraintType.VERTICAL, e, start),
        )) constraint(type, listOf(line(p, q, construction)))
        Drawn(build(), end)
    }

    /** A circle through a place. When that is a point that was there, it stays on the circle. */
    fun addCircle(d: Document, sketch: String, center: Spot, through: Spot, construction: Boolean): Drawn = Draft(d, sketch).run {
        val c = point(center)
        val r = tidy(at(c).distanceTo(through.on(now) ?: refuse("This point is gone")))
        if (!(r > SAME_PLACE)) refuse("A circle needs a radius greater than 0")
        val id = add("c", "circle", construction, "center" to JsonPrimitive(c), "r" to number(r), "segments" to JsonPrimitive(ROUND))
        if (through is Spot.On) constraint(ConstraintType.POINT_ON, listOf(through.point, id))
        solve()
        Drawn(build(), id)
    }

    /**
     * An arc around [middle] from [from] towards [to], the short way round. The end is put at the right distance from
     * the centre; when it should be on a point that is elsewhere, both are held together and the sketch is solved.
     */
    fun addArc(d: Document, sketch: String, middle: Spot, from: Spot, to: Spot, construction: Boolean): Drawn = Draft(d, sketch).run {
        val center = point(middle)
        val start = point(from)
        val c = at(center)
        val s = at(start)
        val target = if (to is Spot.On) at(to.point) else (to as Spot.At).let { Vec2(it.x, it.y) }
        val r = c.distanceTo(s)
        val far = c.distanceTo(target)
        if (!(r > SAME_PLACE) || !(far > SAME_PLACE)) refuse("An arc needs its ends away from its centre")
        val end = if (to is Spot.On && abs(far - r) <= SketchSolver.SOLVED) {
            to.point
        } else {
            val own = point(Spot.At(tidy(c.x + (target.x - c.x) * r / far), tidy(c.y + (target.y - c.y) * r / far)))
            if (to is Spot.On) constraint(ConstraintType.COINCIDENT, listOf(own, to.point))
            own
        }
        val e = at(end)
        if (!(s.distanceTo(e) > SAME_PLACE)) refuse("An arc needs two different ends. For a full turn, draw a circle")
        val sweep = Profiles.sweep(c, s, e)
        val short = sweep <= PI + 1e-9
        val steps = max(4, Math.round(ROUND * (if (short) sweep else 2 * PI - sweep) / (2 * PI)).toInt())
        val id = add(
            "a", "arc", construction, "center" to JsonPrimitive(center), "start" to JsonPrimitive(if (short) start else end),
            "end" to JsonPrimitive(if (short) end else start), "segments" to JsonPrimitive(steps),
        )
        solve()
        Drawn(build(), id)
    }

    /** Swaps the ends of an arc, which leaves the other part of its circle. */
    fun flipArc(d: Document, sketch: String, arc: String): Document = Draft(d, sketch).run {
        edit(arc) { o -> o.with("start", o.getValue("end")).with("end", o.getValue("start")) }
        solve()
        build()
    }

    fun setConstruction(d: Document, sketch: String, ids: Collection<String>, on: Boolean): Document = Draft(d, sketch).run {
        for (e in now.entities) if (e.id in ids && e !is PointEntity && e.construction != on) {
            edit(e.id) { o -> if (on) o.with("construction", JsonPrimitive(true)) else JsonObject(o - "construction") }
        }
        build()
    }

    fun setSegments(d: Document, sketch: String, curve: String, n: Int): Document = Draft(d, sketch).run {
        edit(curve) { it.with("segments", JsonPrimitive(n)) }
        build()
    }

    /**
     * Moves a point to new coordinates, as far as the constraints let it. One held by `fix` goes there first and is
     * then held where it is, as the format says.
     */
    fun movePoint(d: Document, sketch: String, point: String, to: Vec2): Document = Draft(d, sketch).run {
        if (now.constraints.any { it.type == ConstraintType.FIX && it.driving && it.refs[0] == point }) {
            edit(point) { it.with("x", number(to.x)).with("y", number(to.y)) }
            solve()
        } else if (now.unmovedBy(point, to)) {
            edit(point) { it.with("x", number(to.x)).with("y", number(to.y)) }
        } else {
            solve(listOf(Pull(point, 'x', to.x), Pull(point, 'y', to.y)))
        }
        build()
    }

    /** Can the point go there without anything else having to move? */
    private fun Sketch.unmovedBy(point: String, to: Vec2): Boolean {
        val moved = copy(entities = entities.map { if (it.id == point) (it as PointEntity).copy(x = to.x, y = to.y) else it })
        return (SketchSolver.solve(moved) as? Solution.Solved)?.sketch === moved
    }

    fun setCircleRadius(d: Document, sketch: String, circle: String, r: Double): Document = Draft(d, sketch).run {
        solve(listOf(Pull(circle, 'r', r)))
        build()
    }

    /** Takes over the coordinates of [solved], which came from dragging. */
    fun setCoordinates(d: Document, solved: Sketch): Document = Draft(d, solved.id).run {
        take(solved)
        build()
    }

    /**
     * Adds a constraint. A size starts as what is measured now, rounded where the sketch can follow. A missing third ref
     * of a tangent is filled in when the curves meet at a point.
     */
    fun addConstraint(d: Document, sketch: String, type: ConstraintType, refs: List<String>, driving: Boolean = true): Drawn {
        val index = SketchIndex(d.feature(sketch) as Sketch)
        val value = if (type.value == ValueRule.NONE) null else Measure.of(index, type, refs)
        if (value != null && type.value == ValueRule.POSITIVE && value <= SAME_PLACE) {
            throw CadException(ErrorCode.INVALID, sketch, "These are at the same place, so there is no size to set")
        }
        fun attempt(value: Double?): Drawn = Draft(d, sketch).run {
            val id = constraint(type, refs, value, driving)
            solve()
            Drawn(build(), id)
        }
        val round = value?.let(::roundSize)
        if (value == null || round == value || round == 0.0) return attempt(value)
        return try {
            attempt(round)
        } catch (_: SketchConflict) {
            attempt(value)
        }
    }

    fun setValue(d: Document, sketch: String, constraint: String, value: Double): Document = Draft(d, sketch).run {
        edit(constraint) { it.with("value", number(value)) }
        solve()
        build()
    }

    /** A constraint that stops driving becomes a measurement. One that starts to drive holds the size as it is. */
    fun setDriving(d: Document, sketch: String, constraint: String, on: Boolean): Document = Draft(d, sketch).run {
        val k = now.constraints.first { it.id == constraint }
        if (k.driving == on) return d
        edit(constraint) { o ->
            if (!on) return@edit o.with("driving", JsonPrimitive(false))
            val free = JsonObject(o - "driving")
            if (k.type!!.value == ValueRule.NONE) free else free.with("value", number(Measure.of(SketchIndex(now), k.type, k.refs)))
        }
        solve()
        build()
    }

    /**
     * Deletes entities and constraints, with everything that cannot be without them: curves of a deleted point, and
     * constraints of a deleted entity. End points go with their last curve unless a constraint still needs them.
     */
    fun delete(d: Document, sketch: String, ids: Collection<String>): Document {
        val s = d.feature(sketch) as Sketch
        val draft = Draft(d, sketch, unlocked = s.unknownConstraints.isNotEmpty() && s.unknownConstraints.any { it.id in ids } && s.entities.none { it.id in ids })
        val gone = ids.toHashSet()
        for (e in s.entities) if (e.points.any(gone::contains)) gone += e.id
        for (k in s.constraints) if (k.refs.any(gone::contains)) gone += k.id
        val used = s.entities.filter { it.id !in gone }.flatMap { it.points } + s.constraints.filter { it.id !in gone }.flatMap { it.refs }
        for (e in s.entities) if (e.id in gone) for (p in e.points) if (p !in used) gone += p
        draft.remove(gone)
        return draft.build()
    }

    /**
     * Rounds or bevels the corner of two lines, by the rules of the format: ordinary entities and constraints, no old
     * point moves, and sizes to the corner are still measured to the sharp corner. Returns the new curve.
     */
    fun addCorner(d: Document, sketch: String, one: String, two: String, shape: CornerShape): Drawn {
        val s = d.feature(sketch) as Sketch
        val c = Corners.plan(s, one, two, shape)
        return Draft(d, sketch).run {
            fun put(p: Vec2) = point(Spot.At(tidy(p.x), tidy(p.y)))
            val t = listOf(put(c.t1), put(c.t2))
            val sides = listOf(c.one to c.e1, c.two to c.e2)
            // What means the length or the middle of a side goes on meaning the full side.
            for ((line, _) in sides) {
                val named = now.constraints.filter { (it.type == ConstraintType.EQUAL || it.type == ConstraintType.MIDPOINT) && line.id in it.refs }
                if (named.isEmpty()) continue
                val full = line(line.a, line.b, construction = true)
                for (k in named) edit(k.id) { o -> o.with("refs", JsonArray(o.getValue("refs").jsonArray.map { if (it.jsonPrimitive.content == line.id) JsonPrimitive(full) else it })) }
            }
            for ((i, side) in sides.withIndex()) {
                val (line, end) = side
                edit(line.id) { it.with(if (line.a == end) "a" else "b", JsonPrimitive(t[i])) }
            }
            val new = when (shape) {
                is Fillet -> {
                    val (from, to) = if (c.turnsRight) t else t.reversed()
                    add(
                        "a", "arc", false, "center" to JsonPrimitive(put(c.center)), "start" to JsonPrimitive(from),
                        "end" to JsonPrimitive(to), "segments" to JsonPrimitive(shape.segments),
                    )
                }
                is Chamfer -> line(t[0], t[1], construction = false)
            }
            for ((line, end) in sides) constraint(ConstraintType.POINT_ON, listOf(end, line.id))
            when (shape) {
                is Fillet -> {
                    for ((i, side) in sides.withIndex()) constraint(ConstraintType.TANGENT, listOf(side.first.id, new, t[i]))
                    constraint(ConstraintType.RADIUS, listOf(new), shape.r)
                }
                is Chamfer -> {
                    constraint(ConstraintType.DISTANCE, listOf(c.e1, t[0]), shape.d)
                    constraint(ConstraintType.DISTANCE, listOf(c.e2, t[1]), shape.d2)
                }
            }
            Drawn(build(), new)
        }
    }

    /** Circles get this many steps, as new cylinders do, and arcs their share of it. */
    const val ROUND = 32

    private fun roundSize(v: Double) = Math.rint(v * 100) / 100

    /** Takes the last traces of rounding off a computed number, far below what the solver allows. */
    private fun tidy(v: Double): Double {
        val short = Math.rint(v * 1e9) / 1e9
        return if (abs(v) < 1e5 && abs(short - v) < 1e-11) short + 0.0 else v
    }

    /** One sketch while it is being changed. */
    private class Draft(private val d: Document, private val id: String, unlocked: Boolean = false) {
        private val json = d.source.getValue("features").jsonArray.first { it.jsonObject.getValue("id").jsonPrimitive.content == id }.jsonObject
        private val entities = json.getValue("entities").jsonArray.mapTo(ArrayList()) { it.jsonObject }
        private val constraints = json["constraints"]?.jsonArray.orEmpty().mapTo(ArrayList()) { it.jsonObject }
        private val taken = (entities + constraints).mapTo(HashSet(), ::idOf)

        /** The sketch as it was before the change. */
        val now = d.feature(id) as? Sketch ?: refuse("\"$id\" is not a sketch")

        init {
            if (!unlocked) now.unknownConstraints.firstOrNull()?.let {
                refuse("This sketch has a constraint of a kind this app does not know (\"${it.word}\"). Delete that constraint to change the sketch")
            }
        }

        fun refuse(message: String): Nothing = throw CadException(ErrorCode.INVALID, id, message)

        private fun idOf(o: JsonObject) = o.getValue("id").jsonPrimitive.content

        private fun freeId(word: String) = generateSequence(1) { it + 1 }.map { "$word$it" }.first(taken::add)

        fun at(point: String): Vec2 = entities.first { idOf(it) == point }.let {
            Vec2(Values.number(it["x"])!!, Values.number(it["y"])!!)
        }

        fun add(word: String, type: String, construction: Boolean, vararg fields: Pair<String, JsonElement>): String {
            val own = freeId(word)
            val o = linkedMapOf("id" to JsonPrimitive(own), "type" to JsonPrimitive(type), *fields)
            if (construction) o["construction"] = JsonPrimitive(true)
            entities += JsonObject(o)
            return own
        }

        fun point(spot: Spot): String = when (spot) {
            is Spot.On -> spot.point
            is Spot.At -> add("p", "point", false, "x" to number(spot.x), "y" to number(spot.y))
        }

        fun line(a: String, b: String, construction: Boolean) = add("l", "line", construction, "a" to JsonPrimitive(a), "b" to JsonPrimitive(b))

        fun constraint(type: ConstraintType, refs: List<String>, value: Double? = null, driving: Boolean = true): String {
            val own = freeId("k")
            val o = linkedMapOf<String, JsonElement>(
                "id" to JsonPrimitive(own), "type" to JsonPrimitive(type.word), "refs" to JsonArray(refs.map(::JsonPrimitive)),
            )
            if (value != null) o["value"] = number(value)
            if (!driving) o["driving"] = JsonPrimitive(false)
            constraints += JsonObject(o)
            return own
        }

        fun edit(own: String, block: (JsonObject) -> JsonObject) {
            for (list in listOf(entities, constraints)) list.replaceAll { if (idOf(it) == own) block(it) else it }
        }

        fun remove(ids: Set<String>) {
            for (list in listOf(entities, constraints)) list.removeAll { idOf(it) in ids }
        }

        private fun read(): Sketch = Edits.setSketch(d, id, entities, constraints).feature(id) as Sketch

        fun solve(pulls: List<Pull> = emptyList()) {
            val s = read()
            when (val solution = SketchSolver.solve(s, pulls)) {
                is Solution.Solved -> if (solution.sketch !== s) take(solution.sketch)
                is Solution.Failed -> throw SketchConflict(
                    id,
                    if (solution.conflicting.isEmpty()) "The sketch has no answer for this near its present shape" else "These constraints cannot all be true at once",
                    solution.conflicting,
                )
            }
        }

        /** Coordinates that stay the same keep the way they were written. */
        fun take(s: Sketch) {
            val moved = s.entities.associateBy { it.id }
            entities.replaceAll { o ->
                val new = when (val e = moved[idOf(o)]) {
                    is PointEntity -> listOf("x" to e.x, "y" to e.y)
                    is CircleEntity -> listOf("r" to e.r)
                    else -> emptyList()
                }
                new.fold(o) { at, (key, v) -> if (Values.number(o[key]) == v) at else at.with(key, number(tidy(v))) }
            }
        }

        fun build(): Document = Edits.setSketch(d, id, entities, constraints)
    }
}
