package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

/** What a constraint with a value measures on the drawing as it is. */
object Measure {
    fun of(index: SketchIndex, type: ConstraintType, refs: List<String>): Double {
        val e = refs.map { index[it]!! }
        fun point(i: Int) = (e[i] as PointEntity).at
        return when (type) {
            ConstraintType.DISTANCE -> (e[1] as? LineEntity)?.let { abs(side(point(0), index.point(it.a), index.point(it.b))) } ?: point(0).distanceTo(point(1))
            ConstraintType.DISTANCE_X -> point(1).x - point(0).x
            ConstraintType.DISTANCE_Y -> point(1).y - point(0).y
            ConstraintType.RADIUS -> index.radius(e[0])
            ConstraintType.DIAMETER -> 2 * index.radius(e[0])
            ConstraintType.ANGLE -> {
                val (u, v) = e.map { (it as LineEntity).let { l -> minus(index.point(l.b), index.point(l.a)) } }
                Math.toDegrees(atan2(u.x * v.y - u.y * v.x, u.x * v.x + u.y * v.y))
            }
            else -> error("${type.word} has no value")
        }
    }

    private fun minus(a: Vec2, b: Vec2) = Vec2(a.x - b.x, a.y - b.y)

    private fun side(p: Vec2, a: Vec2, b: Vec2) = ((b.x - a.x) * (p.y - a.y) - (b.y - a.y) * (p.x - a.x)) / a.distanceTo(b)
}

/** A constraint that the selected entities could get. */
data class ConstraintChoice(val type: ConstraintType, val refs: List<String>)

object Choices {
    /** What makes sense for [selected], given in the order of selecting. */
    fun of(sketch: Sketch, selected: List<String>): List<ConstraintChoice> {
        val index = SketchIndex(sketch)
        val e = selected.mapNotNull(index::get)
        val points = e.filter { it.kind == EntityKind.POINT }.map { it.id }
        val lines = e.filterIsInstance<LineEntity>()
        val curves = e.filter { it.kind == EntityKind.CURVE }.map { it.id }
        val out = ArrayList<ConstraintChoice>()
        fun add(type: ConstraintType, vararg refs: String) {
            out += ConstraintChoice(type, refs.toList())
        }

        when (listOf(points.size, lines.size, curves.size)) {
            listOf(1, 0, 0) -> add(ConstraintType.FIX, points[0])
            listOf(2, 0, 0) -> {
                for (type in listOf(
                    ConstraintType.DISTANCE, ConstraintType.DISTANCE_X, ConstraintType.DISTANCE_Y, ConstraintType.COINCIDENT,
                    ConstraintType.HORIZONTAL, ConstraintType.VERTICAL,
                )) add(type, points[0], points[1])
            }
            listOf(3, 0, 0) -> add(ConstraintType.SYMMETRIC, points[0], points[1], points[2])
            listOf(0, 1, 0) -> {
                val l = lines[0]
                add(ConstraintType.DISTANCE, l.a, l.b)
                add(ConstraintType.HORIZONTAL, l.id)
                add(ConstraintType.VERTICAL, l.id)
                add(ConstraintType.DISTANCE_X, l.a, l.b)
                add(ConstraintType.DISTANCE_Y, l.a, l.b)
            }
            listOf(0, 2, 0) -> for (type in listOf(ConstraintType.PARALLEL, ConstraintType.PERPENDICULAR, ConstraintType.EQUAL, ConstraintType.ANGLE)) {
                add(type, lines[0].id, lines[1].id)
            }
            listOf(1, 1, 0) -> if (points[0] !in lines[0].ends) {
                for (type in listOf(ConstraintType.POINT_ON, ConstraintType.MIDPOINT, ConstraintType.DISTANCE)) add(type, points[0], lines[0].id)
            }
            listOf(2, 1, 0) -> if (points.none(lines[0].ends::contains)) add(ConstraintType.SYMMETRIC, points[0], points[1], lines[0].id)
            listOf(0, 0, 1) -> {
                add(ConstraintType.RADIUS, curves[0])
                add(ConstraintType.DIAMETER, curves[0])
            }
            listOf(1, 0, 1) -> if (points[0] !in index[curves[0]]!!.points) add(ConstraintType.POINT_ON, points[0], curves[0])
            listOf(0, 0, 2) -> {
                add(ConstraintType.EQUAL, curves[0], curves[1])
                out += tangent(sketch, curves[0], curves[1])
            }
            listOf(0, 1, 1) -> out += tangent(sketch, lines[0].id, curves[0])
            listOf(1, 1, 1), listOf(1, 0, 2) -> {
                val (one, two) = lines.map { it.id } + curves
                if (points[0] in index[one]!!.ends + index[two]!!.ends) add(ConstraintType.TANGENT, one, two, points[0])
            }
        }
        return out.filter { new -> sketch.constraints.none { it.driving && it.type == new.type && it.refs == new.refs } }
    }

    /** Two curves that meet in an end point need it as the third ref, however they are held together there. */
    private fun tangent(sketch: Sketch, one: String, two: String): ConstraintChoice {
        val index = SketchIndex(sketch)
        val a = index[one]!!
        val b = index[two]!!
        val held = sketch.constraints.filter { it.driving }
        val joined = held.filter { it.type == ConstraintType.COINCIDENT }.map { it.refs }
        fun together(p: String): Set<String> {
            val all = linkedSetOf(p)
            do { val before = all.size; for (pair in joined) if (pair.any(all::contains)) all += pair } while (all.size > before)
            return all
        }
        fun on(p: String, curve: Entity) = together(p).any { q -> q in curve.ends || held.any { it.type == ConstraintType.POINT_ON && it.refs == listOf(q, curve.id) } }
        val p = a.ends.firstOrNull { on(it, b) } ?: b.ends.firstOrNull { on(it, a) }
        return ConstraintChoice(ConstraintType.TANGENT, listOfNotNull(one, two, p))
    }
}

/** Where a new point would go. [level] is set when it is straight across or straight up from the point before. */
data class Snap(val spot: Spot, val at: Vec2, val level: ConstraintType?)

/** Finding things near a finger. Lengths are in mm, so [reach] depends on the zoom. */
object Picking {
    /** The nearest point within [reach], or else the nearest curve. */
    fun nearest(sketch: Sketch, at: Vec2, reach: Double): Entity? {
        val index = SketchIndex(sketch)
        val points = sketch.entities.filterIsInstance<PointEntity>()
        points.minByOrNull { it.at.distanceTo(at) }?.takeIf { it.at.distanceTo(at) <= reach }?.let { return it }
        return sketch.entities.filter { it !is PointEntity }.map { it to distance(it, index, at) }.minByOrNull { it.second }?.takeIf { it.second <= reach }?.first
    }

    private fun distance(e: Entity, index: SketchIndex, at: Vec2): Double {
        val p = Profiles.points(e, index)
        val closed = if (e is CircleEntity) p + p[0] else p
        return closed.zipWithNext().minOf { (a, b) -> Profiles.distanceToSegment(at, a, b) }
    }

    /** Points first, then level with [from], then the nearest corner of the grid. */
    fun snap(sketch: Sketch, at: Vec2, reach: Double, step: Double, from: Spot?, levels: Boolean): Snap {
        val points = sketch.entities.filterIsInstance<PointEntity>().filter { Spot.On(it.id) != from }
        points.minByOrNull { it.at.distanceTo(at) }?.takeIf { it.at.distanceTo(at) <= reach }?.let { return Snap(Spot.On(it.id), it.at, null) }
        var x = round(at.x, step)
        var y = round(at.y, step)
        val start = from?.on(sketch)
        var level: ConstraintType? = null
        if (levels && start != null) {
            if (abs(at.y - start.y) <= reach / 2 && abs(at.x - start.x) > reach) {
                y = start.y
                level = ConstraintType.HORIZONTAL
            } else if (abs(at.x - start.x) <= reach / 2 && abs(at.y - start.y) > reach) {
                x = start.x
                level = ConstraintType.VERTICAL
            }
        }
        return Snap(Spot.At(x, y), Vec2(x, y), level)
    }

    /** 1, 2 or 5 times a power of ten, at least [least]. */
    fun gridStep(least: Double): Double {
        val ten = 10.0.pow(floor(log10(least)))
        return listOf(1.0, 2.0, 5.0, 10.0).first { it * ten >= least * 0.999999 } * ten
    }

    /** The nearest multiple of [step], without the noise that 0.1 leaves behind. */
    fun round(v: Double, step: Double): Double {
        val n = Math.rint(v / step)
        return (if (step < 1) n / Math.rint(1 / step) else n * step) + 0.0
    }
}

/** What the view of a sketch shows: [center] is in the middle, and a pixel is [scale] mm wide. */
data class SketchView(val center: Vec2 = Vec2(0.0, 0.0), val scale: Double = 0.1) {
    fun toSketch(x: Double, y: Double, width: Int, height: Int) =
        Vec2(center.x + (x - width / 2.0) * scale, center.y - (y - height / 2.0) * scale)

    fun toScreen(p: Vec2, width: Int, height: Int) =
        Vec2(width / 2.0 + (p.x - center.x) / scale, height / 2.0 - (p.y - center.y) / scale)

    fun pan(dx: Double, dy: Double) = copy(center = Vec2(center.x - dx * scale, center.y + dy * scale))

    /** Keeps what is under the pixel ([x], [y]) where it is. */
    fun zoom(factor: Double, x: Double, y: Double, width: Int, height: Int): SketchView {
        val next = (scale / factor).coerceIn(1e-5, 1e3)
        val under = toSketch(x, y, width, height)
        return SketchView(Vec2(under.x - (x - width / 2.0) * next, under.y + (y - height / 2.0) * next), next)
    }

    /** The camera of the 3D view that looks straight at the plane and shows the same. */
    fun camera(sketch: Sketch, height: Int) = OrbitCamera(
        target = sketch.plane.place(center.x, center.y, sketch.offset),
        yaw = if (sketch.plane == Plane.YZ) 0.0 else -90.0,
        pitch = if (sketch.plane == Plane.XY) 90.0 else 0.0,
        halfHeight = scale * height / 2,
    )

    companion object {
        /** What has to be in sight: the drawing, the solid and the origin. */
        internal fun shown(sketch: Sketch, solid: Bounds?): List<Vec2> {
            val index = SketchIndex(sketch)
            val p = sketch.entities.flatMapTo(ArrayList()) { Profiles.points(it, index) }
            if (solid != null) for (corner in listOf(solid.min, solid.max)) p += sketch.plane.flatten(corner)
            p += Vec2(0.0, 0.0)
            return p
        }

        /** Shows all of [sketch], and of [solid] seen from its plane, with some room around. */
        fun fit(sketch: Sketch, solid: Bounds?, width: Int, height: Int): SketchView {
            val p = shown(sketch, solid)
            val left = p.minOf { it.x }
            val right = p.maxOf { it.x }
            val low = p.minOf { it.y }
            val high = p.maxOf { it.y }
            val across = if (right > left) right - left else 0.0
            val up = if (high > low) high - low else 0.0
            val least = if (across == 0.0 && up == 0.0) 60.0 else 1e-2
            val scale = maxOf(maxOf(across, least) / maxOf(1, width), maxOf(up, least) / maxOf(1, height)) * 1.35
            return SketchView(Vec2((left + right) / 2, (low + high) / 2), scale.coerceIn(1e-5, 1e3))
        }
    }
}

/** A world point as it is seen in this plane. */
fun Plane.flatten(p: Vec3) = Vec2(x.x * p.x + x.y * p.y + x.z * p.z, y.x * p.x + y.y * p.y + y.z * p.z)

/** How far [b] reaches along the normal: lowest and highest. */
fun Plane.heights(b: Bounds): ClosedFloatingPointRange<Double> {
    fun along(p: Vec3) = normal.x * p.x + normal.y * p.y + normal.z * p.z + 0.0
    return minOf(along(b.min), along(b.max))..maxOf(along(b.min), along(b.max))
}

/** Which way a pocket cuts, and how deep. Not a feature: the file only holds the pad it makes. */
data class PocketDepth(val depth: Double, val through: Boolean, val upwards: Boolean) {
    /** The heights (h, h2) of the tool. It leaves the solid by 1 mm where it starts, and also at the end when it goes [through]. */
    fun heights(sketch: Sketch, base: Bounds?): Pair<Double, Double> {
        if (through && base != null) {
            val range = sketch.plane.heights(base)
            return maxOf(1.0, Math.ceil(range.endInclusive - sketch.offset) + 1) to maxOf(1.0, Math.ceil(sketch.offset - range.start) + 1)
        }
        return if (upwards) depth to 1.0 else 1.0 to depth
    }
}

/** The points where the name or size of a constraint is written in the drawing. */
fun labelSpot(index: SketchIndex, k: Constraint): Vec2? {
    val e = k.refs.mapNotNull(index::get)
    if (e.isEmpty()) return null
    fun middle(x: Entity): Vec2 = when (x) {
        is PointEntity -> x.at
        is LineEntity -> half(index.point(x.a), index.point(x.b))
        is CircleEntity -> index.center(x).let { Vec2(it.x + x.r * cos(PI_4), it.y + x.r * sin(PI_4)) }
        is ArcEntity -> Profiles.points(x, index).let { p -> p[p.size / 2] }
    }
    if (k.type == ConstraintType.TANGENT && e.size == 3) return middle(e[2])
    if (k.type == ConstraintType.MIDPOINT || k.type == ConstraintType.POINT_ON || k.type == ConstraintType.COINCIDENT) return middle(e[0])
    return if (e.size == 1) middle(e[0]) else half(middle(e[0]), middle(e[1]))
}

private const val PI_4 = Math.PI / 4

private fun half(a: Vec2, b: Vec2) = Vec2((a.x + b.x) / 2, (a.y + b.y) / 2)
