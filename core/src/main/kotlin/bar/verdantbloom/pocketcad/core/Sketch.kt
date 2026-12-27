package bar.verdantbloom.pocketcad.core

/** Something drawn in a sketch. Points hold the coordinates; the curves refer to points. */
sealed interface Entity {
    val id: String

    /** Takes part in the constraints but not in the profile. */
    val construction: Boolean

    /** The points this entity is made of. */
    val points: List<String> get() = emptyList()

    /** The two points where a line or an arc ends. */
    val ends: List<String> get() = emptyList()
}

data class PointEntity(override val id: String, val x: Double, val y: Double, override val construction: Boolean = false) : Entity {
    val at get() = Vec2(x, y)
}

data class LineEntity(override val id: String, val a: String, val b: String, override val construction: Boolean = false) : Entity {
    override val points get() = listOf(a, b)
    override val ends get() = points
}

data class CircleEntity(
    override val id: String,
    val center: String,
    val r: Double,
    val segments: Int,
    override val construction: Boolean = false,
) : Entity {
    override val points get() = listOf(center)
}

/** Runs counter-clockwise from [start] to [end]. */
data class ArcEntity(
    override val id: String,
    val center: String,
    val start: String,
    val end: String,
    val segments: Int,
    override val construction: Boolean = false,
) : Entity {
    override val points get() = listOf(center, start, end)
    override val ends get() = listOf(start, end)
}

enum class EntityKind {
    POINT, LINE, CURVE;
}

val Entity.kind
    get() = when (this) {
        is PointEntity -> EntityKind.POINT
        is LineEntity -> EntityKind.LINE
        is CircleEntity, is ArcEntity -> EntityKind.CURVE
    }

enum class ValueRule { NONE, POSITIVE, ANY }

private val P = EntityKind.POINT
private val L = EntityKind.LINE
private val K = EntityKind.CURVE

/** Every constraint of the format. [forms] lists what [Constraint.refs] may be, in order. */
enum class ConstraintType(val word: String, val value: ValueRule, vararg val forms: List<EntityKind>) {
    COINCIDENT("coincident", ValueRule.NONE, listOf(P, P)),
    POINT_ON("point_on", ValueRule.NONE, listOf(P, L), listOf(P, K)),
    HORIZONTAL("horizontal", ValueRule.NONE, listOf(L), listOf(P, P)),
    VERTICAL("vertical", ValueRule.NONE, listOf(L), listOf(P, P)),
    PARALLEL("parallel", ValueRule.NONE, listOf(L, L)),
    PERPENDICULAR("perpendicular", ValueRule.NONE, listOf(L, L)),
    EQUAL("equal", ValueRule.NONE, listOf(L, L), listOf(K, K)),
    TANGENT("tangent", ValueRule.NONE, listOf(L, K), listOf(K, K), listOf(L, K, P), listOf(K, K, P)),
    SYMMETRIC("symmetric", ValueRule.NONE, listOf(P, P, L), listOf(P, P, P)),
    MIDPOINT("midpoint", ValueRule.NONE, listOf(P, L)),
    FIX("fix", ValueRule.NONE, listOf(P)),
    DISTANCE("distance", ValueRule.POSITIVE, listOf(P, P), listOf(P, L)),
    DISTANCE_X("distance_x", ValueRule.ANY, listOf(P, P)),
    DISTANCE_Y("distance_y", ValueRule.ANY, listOf(P, P)),
    RADIUS("radius", ValueRule.POSITIVE, listOf(K)),
    DIAMETER("diameter", ValueRule.POSITIVE, listOf(K)),
    ANGLE("angle", ValueRule.ANY, listOf(L, L));

    companion object {
        private val byWord = entries.associateBy { it.word }
        fun of(word: String) = byWord[word]
    }
}

/** [type] is null when this version does not know it. Then [refs] is empty, and the sketch must not be solved. */
data class Constraint(
    val id: String,
    val type: ConstraintType?,
    val word: String,
    val refs: List<String> = emptyList(),
    /** In mm, or degrees for an angle. May be missing for a reference dimension. */
    val value: Double? = null,
    val driving: Boolean = true,
)

/** One length separates "the same place" from "apart" in a sketch, in mm. */
const val SAME_PLACE = 1e-6

/** Quick access to the parts of a sketch by id. */
class SketchIndex(val sketch: Sketch) {
    private val byId = sketch.entities.associateBy { it.id }

    operator fun get(id: String): Entity? = byId[id]
    fun point(id: String): Vec2 = (byId.getValue(id) as PointEntity).at

    fun center(curve: Entity): Vec2 = when (curve) {
        is CircleEntity -> point(curve.center)
        is ArcEntity -> point(curve.center)
        else -> error("${curve.id} has no centre")
    }

    fun radius(curve: Entity): Double = when (curve) {
        is CircleEntity -> curve.r
        is ArcEntity -> point(curve.start).distanceTo(point(curve.center))
        else -> error("${curve.id} has no radius")
    }
}

val Sketch.unknownConstraints get() = constraints.filter { it.type == null }

fun Vec2.distanceTo(o: Vec2) = Math.hypot(x - o.x, y - o.y)

/** Why a drawing with these coordinates is not allowed, as (entity id, problem), or null. */
internal fun geometryProblem(index: SketchIndex): Pair<String, String>? {
    for (e in index.sketch.entities) {
        val problem = when (e) {
            is PointEntity -> null
            is LineEntity -> if (index.point(e.a).distanceTo(index.point(e.b)) > SAME_PLACE) null else "has no length"
            is CircleEntity -> if (e.r > SAME_PLACE) null else "needs a radius greater than 0"
            is ArcEntity -> {
                val c = index.point(e.center)
                val s = index.point(e.start)
                val t = index.point(e.end)
                when {
                    !(c.distanceTo(s) > SAME_PLACE) -> "needs a radius greater than 0"
                    !(s.distanceTo(t) > SAME_PLACE) -> "starts and ends at the same place"
                    !(Math.abs(c.distanceTo(s) - c.distanceTo(t)) <= SAME_PLACE) -> "has ends at different distances from its centre"
                    else -> null
                }
            }
        }
        if (problem != null) return e.id to problem
    }
    return null
}
