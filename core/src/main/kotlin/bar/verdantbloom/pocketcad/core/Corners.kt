package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.math.sin

sealed interface CornerShape

data class Fillet(val r: Double, val segments: Int) : CornerShape

/** [d] goes along the first line, [d2] along the second. */
data class Chamfer(val d: Double, val d2: Double = d) : CornerShape

/** Why the corner of two lines cannot be rounded or bevelled. [reason] is the word the format has for it. */
class CornerRefused(val reason: String, sketch: String, message: String) : CadException(ErrorCode.INVALID, sketch, message)

/** Where the corner of two lines is, and what rounding or bevelling it makes. */
object Corners {
    /** [e1] and [e2] are the ends of [one] and [two] at the corner; [t1] and [t2] are where they end afterwards. */
    class Plan(val one: LineEntity, val two: LineEntity, val e1: String, val e2: String, val t1: Vec2, val t2: Vec2, val center: Vec2, val turnsRight: Boolean)

    /** The two lines that [selected] means: themselves, or the ones that meet in one selected point. */
    fun lines(sketch: Sketch, selected: List<String>): Pair<String, String>? {
        val index = SketchIndex(sketch)
        val e = selected.mapNotNull(index::get)
        if (e.size == 2 && e.all { it is LineEntity }) return e[0].id to e[1].id
        val point = e.singleOrNull() as? PointEntity ?: return null
        val here = sketch.entities.filter { it is PointEntity && together(sketch, it.id, point.id) }.map { it.id }
        val lines = sketch.entities.filter { it is LineEntity && !it.construction && it.ends.any(here::contains) }
        return if (lines.size == 2) lines[0].id to lines[1].id else null
    }

    /** The sizes of a rounded or bevelled corner, found by its arc or line. */
    fun sizes(s: Sketch, curve: String): List<Constraint> {
        val e = s.entities.find { it.id == curve } ?: return emptyList()
        val driving = s.constraints.filter { it.driving }
        if (e is ArcEntity) return driving.filter { it.type == ConstraintType.RADIUS && it.refs == listOf(curve) }.take(1)
        if (e !is LineEntity) return emptyList()
        val corners = driving.filter { it.type == ConstraintType.POINT_ON }.map { it.refs[0] }
        return e.ends.mapNotNull { t -> driving.find { it.type == ConstraintType.DISTANCE && it.refs[1] == t && it.refs[0] in corners } }
    }

    /** One point, or two that a driving `coincident` joins directly. */
    private fun together(s: Sketch, p: String, q: String) =
        p == q || s.constraints.any { it.driving && it.type == ConstraintType.COINCIDENT && it.refs.toSet() == setOf(p, q) }

    fun plan(s: Sketch, one: String, two: String, shape: CornerShape): Plan {
        fun refuse(reason: String, message: String): Nothing = throw CornerRefused(reason, s.id, message)
        s.unknownConstraints.firstOrNull()?.let {
            refuse("locked", "This sketch has a constraint of a kind this app does not know (\"${it.word}\"). Delete that constraint to change the sketch")
        }
        if (!(SketchSolver.freedom(s).worst <= SketchSolver.SOLVED)) refuse("unsolved", "The drawing does not meet its constraints yet. Put that right first")

        val index = SketchIndex(s)
        val (l1, l2) = listOf(one, two).map { id ->
            (index[id] as? LineEntity)?.takeIf { !it.construction } ?: refuse("corner", "Only the corner of two lines can be rounded or bevelled, and \"$id\" is not a line of the outline")
        }
        val corners = if (one == two) emptyList() else l1.ends.flatMap { p -> l2.ends.filter { together(s, p, it) }.map { p to it } }
        val (e1, e2) = corners.singleOrNull() ?: refuse("corner", "\"$one\" and \"$two\" do not meet in one corner. Join their ends first")
        s.entities.find { it !== l1 && it !== l2 && !it.construction && it !is PointEntity && (e1 in it.ends || e2 in it.ends) }?.let {
            refuse("corner", "\"${it.id}\" ends in this corner too, so it cannot be rounded or bevelled")
        }

        val corner = index.point(e1)
        fun away(l: LineEntity, end: String): Pair<Vec2, Double> {
            val p = index.point(end)
            val q = index.point(if (l.a == end) l.b else l.a)
            val length = p.distanceTo(q)
            return Vec2((q.x - p.x) / length, (q.y - p.y) / length) to length
        }
        val (u1, length1) = away(l1, e1)
        val (u2, length2) = away(l2, e2)
        val cross = u1.x * u2.y - u1.y * u2.x
        if (!(abs(cross) >= LEAST_SINE)) refuse("angle", "\"$one\" and \"$two\" are nearly in line here, so there is no corner to round or bevel")

        val r = (shape as? Fillet)?.r ?: 0.0
        val (t1, t2) = when (shape) {
            is Fillet -> (r * (1 + u1.x * u2.x + u1.y * u2.y) / abs(cross)).let { it to it }
            is Chamfer -> shape.d to shape.d2
        }
        if (listOf(if (shape is Fillet) r else t1, t1, t2).any { !(it > SAME_PLACE) }) refuse("size", "The size must be greater than 0")
        for ((l, t, length) in listOf(Triple(l1, t1, length1), Triple(l2, t2, length2))) if (!(length - t > SAME_PLACE)) {
            fun mm(v: Double) = NumberText.of(Math.rint(v * 1000) / 1000)
            refuse("size", "This is too large: it takes ${mm(t)} mm of \"${l.id}\", which is only ${mm(length)} mm long. Use a smaller size")
        }
        s.constraints.find { k -> k.type == ConstraintType.TANGENT && k.refs.size == 3 && (k.refs[2] == e1 || k.refs[2] == e2) && k.refs.take(2).any { it == one || it == two } }?.let {
            refuse("tangent", "The constraint \"${it.id}\" (tangent) needs this corner. Delete it first")
        }

        val side = if (cross > 0) r else -r
        val p1 = Vec2(corner.x + t1 * u1.x, corner.y + t1 * u1.y)
        return Plan(
            l1, l2, e1, e2, p1, Vec2(corner.x + t2 * u2.x, corner.y + t2 * u2.y),
            Vec2(p1.x - side * u1.y, p1.y + side * u1.x), turnsRight = cross < 0,
        )
    }

    private val LEAST_SINE = sin(Math.toRadians(1.0))
}
