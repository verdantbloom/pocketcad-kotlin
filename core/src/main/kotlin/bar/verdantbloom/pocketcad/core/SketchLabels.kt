package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle on the screen, in pixels with y downwards. */
data class Area(val left: Double, val top: Double, val right: Double, val bottom: Double) {
    val width get() = right - left
    val height get() = bottom - top

    fun grown(by: Double) = Area(left - by, top - by, right + by, bottom + by)
    fun meets(o: Area) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    operator fun contains(o: Area) = left <= o.left && top <= o.top && right >= o.right && bottom >= o.bottom
    fun with(o: Area) = Area(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))

    /** Whether the segment from [a] to [b] passes through. */
    fun meets(a: Vec2, b: Vec2): Boolean {
        var from = 0.0
        var to = 1.0
        for ((p, d, range) in listOf(Triple(a.x, b.x - a.x, left to right), Triple(a.y, b.y - a.y, top to bottom))) {
            val (low, high) = range
            if (d == 0.0) {
                if (p <= low || p >= high) return false
            } else {
                val s = (low - p) / d
                val t = (high - p) / d
                from = max(from, min(s, t))
                to = min(to, max(s, t))
            }
        }
        return from < to
    }

    companion object {
        fun around(points: List<Vec2>) = Area(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
        fun around(middle: Vec2, size: Vec2) = Area(middle.x - size.x / 2, middle.y - size.y / 2, middle.x + size.x / 2, middle.y + size.y / 2)
    }
}

/** One written constraint. [lines] are the dimension line and then the two that lead to it, or nothing. */
class SketchLabel(val constraint: Constraint, val at: Vec2, val box: Area, val lines: List<Pair<Vec2, Vec2>>) {
    /** All that is drawn for it. */
    val extent get() = lines.fold(box) { b, (p, q) -> b.with(Area.around(listOf(p, q))) }
}

/**
 * Finds places for the names and sizes of constraints. They are in pixels from the origin of the sketch, y downwards,
 * so that they stay the same while the view is moved. [dp] is one dp in pixels, and [size] tells how large a text is.
 */
class SketchLabels(private val dp: Double, private val size: (Constraint) -> Vec2) {
    private class Curve(val points: List<Vec2>, val straight: Boolean) {
        val box = Area.around(points).grown(1.0)
    }

    private class Place(val at: Vec2, val lines: List<Pair<Vec2, Vec2>>, val cost: Double)

    /** Dimensions first and short ones before long ones, because they have the fewest places to choose from. */
    fun place(sketch: Sketch, scale: Double): List<SketchLabel> {
        val index = SketchIndex(sketch)
        fun screen(p: Vec2) = Vec2(p.x / scale, -p.y / scale)
        val dots = sketch.entities.filterIsInstance<PointEntity>().map { screen(it.at) }
        val middle = if (dots.isEmpty()) Vec2(0.0, 0.0) else Vec2(dots.sumOf { it.x } / dots.size, dots.sumOf { it.y } / dots.size)
        val curves = sketch.entities.filter { it !is PointEntity }.map { e ->
            val p = Profiles.points(e, index).map(::screen)
            Curve(if (e is CircleEntity) p + p[0] else p, e is LineEntity)
        }
        val done = ArrayList<SketchLabel>()

        fun choose(k: Constraint, size: Vec2, places: List<Place>) {
            fun cost(p: Place): Double {
                val box = Area.around(p.at, size).grown(GAP * dp)
                var cost = p.cost
                for (l in done) {
                    if (box.meets(l.box)) cost += 100
                    if (l.lines.any { (a, b) -> box.meets(a, b) }) cost += 8
                    if (p.lines.any { (a, b) -> l.box.meets(a, b) }) cost += 30
                    if (p.lines.isNotEmpty() && l.lines.isNotEmpty() && alongside(p.lines[0], l.lines[0])) cost += 30
                }
                for (c in curves) {
                    if (box.meets(c.box) && c.points.zipWithNext().any { (a, b) -> box.meets(a, b) }) cost += 12
                    if (c.straight && p.lines.isNotEmpty() && alongside(p.lines[0], c.points[0] to c.points[1])) cost += 12
                }
                return cost + 12 * dots.count { box.meets(Area.around(it, Vec2(6 * dp, 6 * dp))) }
            }
            var best = places[0]
            var least = Double.MAX_VALUE
            for (p in places.sortedBy { it.cost }) {
                if (p.cost >= least) break
                val c = cost(p)
                if (c < least) {
                    best = p
                    least = c
                }
            }
            done += SketchLabel(k, best.at, Area.around(best.at, size), best.lines)
        }

        val known = sketch.constraints.filter { it.type != null }
        val ends = known.filter { it.type!!.value != ValueRule.NONE }.mapNotNull { k ->
            k.refs.mapNotNull { (index[it] as? PointEntity)?.at }.takeIf { it.size == 2 }?.let { k to (screen(it[0]) to screen(it[1])) }
        }.toMap()
        fun length(k: Constraint) = ends.getValue(k).let { (a, b) ->
            when (k.type) {
                ConstraintType.DISTANCE_X -> abs(a.x - b.x)
                ConstraintType.DISTANCE_Y -> abs(a.y - b.y)
                else -> a.distanceTo(b)
            }
        }
        // Rounded, so that noise from the solver does not change the order.
        for (k in ends.keys.sortedBy { Math.rint(length(it)) }) {
            val (a, b) = ends.getValue(k)
            size(k).let { choose(k, it, beside(k.type!!, a, b, middle, it)) }
        }
        for (k in known) if (k !in ends) {
            val spot = labelSpot(index, k)?.let(::screen) ?: continue
            size(k).let { choose(k, it, near(spot, it)) }
        }
        return done
    }

    /** Dimension lines outside the shape, with the size on them. */
    private fun beside(type: ConstraintType, a: Vec2, b: Vec2, middle: Vec2, size: Vec2): List<Place> {
        val c = Vec2((a.x + b.x) / 2, (a.y + b.y) / 2)
        val out = when (type) {
            ConstraintType.DISTANCE_X -> Vec2(0.0, if (c.y >= middle.y) 1.0 else -1.0)
            ConstraintType.DISTANCE_Y -> Vec2(if (c.x >= middle.x) 1.0 else -1.0, 0.0)
            else -> {
                val length = max(a.distanceTo(b), 1e-9)
                val n = Vec2(-(b.y - a.y) / length, (b.x - a.x) / length)
                if (n.x * (c.x - middle.x) + n.y * (c.y - middle.y) >= 0) n else Vec2(-n.x, -n.y)
            }
        }
        // How far the text reaches along the normal decides how close two lines can be.
        val thick = abs(out.x) * size.x + abs(out.y) * size.y
        val places = ArrayList<Place>()
        for (level in 0..4) for (side in listOf(1.0, -1.0)) {
            val n = Vec2(out.x * side, out.y * side)
            val gap = max(26 * dp, thick / 2 + 10 * dp) + level * (thick + 8 * dp)
            fun moved(p: Vec2) = Vec2(p.x + n.x * gap, p.y + n.y * gap)
            val from: Vec2
            val to: Vec2
            when (type) {
                ConstraintType.DISTANCE_X -> {
                    val y = moved(Vec2(0.0, if (n.y > 0) max(a.y, b.y) else min(a.y, b.y))).y
                    from = Vec2(a.x, y)
                    to = Vec2(b.x, y)
                }
                ConstraintType.DISTANCE_Y -> {
                    val x = moved(Vec2(if (n.x > 0) max(a.x, b.x) else min(a.x, b.x), 0.0)).x
                    from = Vec2(x, a.y)
                    to = Vec2(x, b.y)
                }
                else -> {
                    from = moved(a)
                    to = moved(b)
                }
            }
            val lines = listOf(from to to, a to from, b to to)
            val room = from.distanceTo(to) > 3 * (abs(out.y) * size.x + abs(out.x) * size.y)
            for (part in if (room) listOf(0.5, 0.3, 0.7) else listOf(0.5)) {
                val at = Vec2(from.x + (to.x - from.x) * part, from.y + (to.y - from.y) * part)
                places += Place(at, lines, 4.0 * level + (if (side < 0) 5 else 0) + (if (part == 0.5) 0 else 2))
            }
        }
        return places
    }

    /** Around [spot]: below and to the right when nothing is in the way. */
    private fun near(spot: Vec2, size: Vec2): List<Place> {
        val places = ArrayList<Place>()
        for (across in 0..3) for (up in 0..3) {
            val dx = size.x / 2 + 12 * dp + across * (size.x + 2 * GAP * dp + 1)
            val dy = size.y / 2 + 6 * dp + up * (size.y + 2 * GAP * dp + 1)
            for ((i, q) in listOf(1 to 1, 1 to -1, -1 to 1, -1 to -1).withIndex()) {
                places += Place(Vec2(spot.x + q.first * dx, spot.y + q.second * dy), emptyList(), 4.0 * across + 5.0 * up + i)
            }
        }
        return places
    }

    /** Whether two lines run in the same direction, one on top of the other. */
    private fun alongside(one: Pair<Vec2, Vec2>, two: Pair<Vec2, Vec2>): Boolean {
        val (a, b) = one
        val length = a.distanceTo(b)
        if (length < 1) return false
        val x = (b.x - a.x) / length
        val y = (b.y - a.y) / length
        fun along(p: Vec2) = (p.x - a.x) * x + (p.y - a.y) * y
        fun off(p: Vec2) = abs((p.y - a.y) * x - (p.x - a.x) * y)
        val (c, d) = two
        return off(c) < 5 * dp && off(d) < 5 * dp && min(length, max(along(c), along(d))) - max(0.0, min(along(c), along(d))) > 1
    }

    /** Like [SketchView.fit], and with room for what is written around the drawing. */
    fun fit(sketch: Sketch, solid: Bounds?, width: Int, height: Int): SketchView {
        val first = SketchView.fit(sketch, solid, width, height)
        val shape = Area.around(SketchView.shown(sketch, solid).map { Vec2(it.x, -it.y) })
        val inside = Area(0.0, 0.0, width.toDouble(), height.toDouble()).grown(-EDGE * dp)
        var view = first
        // The texts keep their size, so in a very small window the drawing would vanish before they all fit.
        while (true) {
            val s = view.scale
            val all = place(sketch, s).fold(Area(shape.left / s, shape.top / s, shape.right / s, shape.bottom / s)) { b, l -> b.with(l.extent) }
            val o = view.toScreen(Vec2(0.0, 0.0), width, height)
            if (Area(all.left + o.x, all.top + o.y, all.right + o.x, all.bottom + o.y) in inside) return view
            view = SketchView(Vec2((all.left + all.right) / 2 * s, -(all.top + all.bottom) / 2 * s), s)
            val over = max(all.width / max(1.0, inside.width), all.height / max(1.0, inside.height))
            if (over <= 0.9999 || s >= first.scale * 3) return view
            view = view.copy(scale = min(s * max(over, 1.02), first.scale * 3))
        }
    }

    private companion object {
        /** Free space around a text, in dp. Android's high contrast text needs some of it. */
        const val GAP = 3.0
        const val EDGE = 8.0
    }
}
