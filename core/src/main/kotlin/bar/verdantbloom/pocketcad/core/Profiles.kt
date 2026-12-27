package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** One solid piece: an outline with holes, all counter-clockwise. */
class Region(val outline: List<Vec2>, val holes: List<List<Vec2>>)

/** A closed outline. [owners] holds what each step comes from: the one from point k to the next. */
class Loop(val points: List<Vec2>, val owners: List<String>) {
    fun turned(counterClockwise: Boolean): Loop {
        val n = points.size
        if ((Polygons.counterClockwise(points) === points) == counterClockwise) return this
        return Loop(points.reversed(), List(n) { owners[(2 * n - 2 - it) % n] })
    }
}

/** Why a drawing makes no profile. [entities] are the ones to look at; [reason] names the first of them. */
class ProfileProblem(val reason: String, val entities: List<String>) : Exception(reason, null, false, false)

/** Finds the closed outlines of a sketch. Everything works on the straight segments, never on the true curves. */
object Profiles {
    /** The points of a curve from its first end to its second, or once around a circle. */
    fun points(e: Entity, index: SketchIndex): List<Vec2> = when (e) {
        is PointEntity -> listOf(e.at)
        is LineEntity -> listOf(index.point(e.a), index.point(e.b))
        is CircleEntity -> {
            val c = index.point(e.center)
            List(e.segments) { k ->
                val angle = 360.0 * k / e.segments
                Vec2(c.x + e.r * Tessellator.cosDeg(angle), c.y + e.r * Tessellator.sinDeg(angle))
            }
        }
        is ArcEntity -> {
            val c = index.point(e.center)
            val s = index.point(e.start)
            val t = index.point(e.end)
            val r = s.distanceTo(c)
            val first = atan2(s.y - c.y, s.x - c.x)
            val sweep = sweep(c, s, t)
            List(e.segments + 1) { k ->
                val angle = first + sweep * k / e.segments
                when (k) {
                    0 -> s
                    e.segments -> t
                    else -> Vec2(c.x + r * cos(angle), c.y + r * sin(angle))
                }
            }
        }
    }

    /** The angle of an arc in radians, more than 0 and at most a full turn. */
    fun sweep(c: Vec2, start: Vec2, end: Vec2): Double {
        val turn = 2 * Math.PI
        val s = (atan2(end.y - c.y, end.x - c.x) - atan2(start.y - c.y, start.x - c.x)).mod(turn)
        return if (s > 0) s else turn
    }

    /** Throws a [ProfileProblem] when any part of the drawing is not a clean closed outline. */
    fun regions(sketch: Sketch): List<Region> {
        val loops = loops(sketch)
        checkContact(loops)
        val around = around(loops.map { it.points })
        return loops.indices.filter { around[it].size % 2 == 0 }.map { i ->
            val holes = loops.indices.filter { i in around[it] && around[it].size == around[i].size + 1 }
            Region(Polygons.counterClockwise(loops[i].points), holes.map { Polygons.counterClockwise(loops[it].points) })
        }
    }

    /** The same outlines as [regions], each turned so that the solid is on its left: holes run clockwise. */
    fun outlines(sketch: Sketch): List<Loop> {
        val loops = loops(sketch)
        checkContact(loops)
        val around = around(loops.map { it.points })
        return loops.mapIndexed { i, l -> l.turned(counterClockwise = around[i].size % 2 == 0) }
    }

    /** For each loop, the others that lie around it. */
    internal fun around(loops: List<List<Vec2>>): List<Set<Int>> =
        loops.mapIndexed { i, l -> loops.indices.filterTo(HashSet()) { it != i && contains(loops[it], l[0]) } }

    private fun loops(sketch: Sketch): List<Loop> {
        val index = SketchIndex(sketch)
        val curves = sketch.entities.filter { !it.construction && it !is PointEntity }
        val loops = curves.filterIsInstance<CircleEntity>().mapTo(ArrayList()) { c -> points(c, index).let { p -> Loop(p, p.map { c.id }) } }
        val chain = curves.filter { it.ends.isNotEmpty() }
        val node = nodes(sketch, chain, index)

        val meets = LinkedHashMap<String, MutableList<Entity>>()
        for (e in chain) {
            val (a, b) = e.ends.map(node::getValue)
            if (a == b) throw ProfileProblem("\"${e.id}\" starts and ends at the same point", listOf(e.id))
            meets.getOrPut(a) { ArrayList() } += e
            meets.getOrPut(b) { ArrayList() } += e
        }
        for ((at, es) in meets) if (es.size > 2) {
            throw ProfileProblem("${es.size} lines or arcs meet at \"$at\", where only 2 can", listOf(at) + es.map { it.id })
        }
        val open = meets.filterValues { it.size == 1 }
        if (open.isNotEmpty()) {
            val (at, es) = open.entries.first()
            throw ProfileProblem("the outline is open at \"$at\", the end of \"${es[0].id}\"", open.keys.toList() + es.map { it.id })
        }

        val left = LinkedHashSet(chain)
        while (left.isNotEmpty()) {
            val first = left.first()
            val begin = node.getValue(first.ends[0])
            val points = ArrayList<Vec2>()
            val owners = ArrayList<String>()
            var e = first
            var here = begin
            do {
                left.remove(e)
                val (a, b) = e.ends.map(node::getValue)
                val forwards = here == a
                var path = points(e, index).toMutableList()
                path[0] = index.point(a)
                path[path.lastIndex] = index.point(b)
                if (!forwards) path = path.asReversed()
                for (i in 0 until path.lastIndex) {
                    points += path[i]
                    owners += e.id
                }
                here = if (forwards) b else a
                e = meets.getValue(here).first { it !== e }
            } while (here != begin)
            if (points.size < 3) throw ProfileProblem("the outline through \"${first.id}\" has no area", owners.distinct())
            loops += Loop(points, owners)
        }
        if (loops.isEmpty()) {
            val drawn = sketch.entities.firstOrNull { it.construction && it !is PointEntity } ?: sketch.entities.firstOrNull()
            val why = when {
                drawn == null -> "it is empty"
                drawn.construction -> "it has no closed outline, and \"${drawn.id}\" is only construction"
                else -> "it has no closed outline, only points such as \"${drawn.id}\""
            }
            throw ProfileProblem(why, listOfNotNull(drawn?.id))
        }
        return loops
    }

    /** The node of every used end point: the first point listed of all that lie together, directly or in a chain. */
    private fun nodes(sketch: Sketch, chain: List<Entity>, index: SketchIndex): Map<String, String> {
        val used = chain.flatMapTo(HashSet()) { it.ends }
        val order = sketch.entities.filter { it.id in used }.map { it.id }
        val parent = IntArray(order.size) { it }
        fun find(i: Int): Int {
            var at = i
            while (parent[at] != at) at = parent[at]
            return at
        }
        val at = order.map(index::point)
        val byX = order.indices.sortedBy { at[it].x }
        for ((n, i) in byX.withIndex()) {
            for (m in n + 1 until byX.size) {
                val j = byX[m]
                if (at[j].x - at[i].x > SAME_PLACE) break
                if (at[i].distanceTo(at[j]) > SAME_PLACE) continue
                val a = find(i)
                val b = find(j)
                parent[max(a, b)] = min(a, b)
            }
        }
        return order.indices.associate { order[it] to order[find(it)] }
    }

    private class Segment(val loop: Int, val at: Int, val a: Vec2, val b: Vec2, val owner: String) {
        val left get() = min(a.x, b.x)
        val right get() = max(a.x, b.x)
    }

    /** No two segments may come closer than [SAME_PLACE], except neighbours, which must not fold back. */
    internal fun checkContact(loops: List<Loop>) {
        val all = loops.flatMapIndexed { l, loop ->
            val p = loop.points
            p.indices.map { Segment(l, it, p[it], p[(it + 1) % p.size], loop.owners[it]) }
        }.sortedBy { it.left }
        for ((i, s) in all.withIndex()) {
            if (!(s.a.distanceTo(s.b) > SAME_PLACE)) throw ProfileProblem("a step of \"${s.owner}\" is too short", listOf(s.owner))
            for (j in i + 1 until all.size) {
                val t = all[j]
                if (t.left - s.right > SAME_PLACE) break
                if (min(t.a.y, t.b.y) - max(s.a.y, s.b.y) > SAME_PLACE || min(s.a.y, s.b.y) - max(t.a.y, t.b.y) > SAME_PLACE) continue
                val n = loops[s.loop].points.size
                val gap = when {
                    s.loop != t.loop -> gap(s, t)
                    t.at == (s.at + 1) % n -> min(gap(t.b, s), gap(s.a, t))
                    s.at == (t.at + 1) % n -> min(gap(s.b, t), gap(t.a, s))
                    else -> gap(s, t)
                }
                if (gap > SAME_PLACE) continue
                val both = listOf(s.owner, t.owner).distinct()
                throw ProfileProblem(
                    if (both.size == 1) "\"${both[0]}\" crosses or touches itself" else "\"${both[0]}\" crosses or touches \"${both[1]}\"", both,
                )
            }
        }
    }

    private fun gap(s: Segment, t: Segment): Double {
        val crossing = Polygons.orient(s.a, s.b, t.a) * Polygons.orient(s.a, s.b, t.b) < 0 &&
            Polygons.orient(t.a, t.b, s.a) * Polygons.orient(t.a, t.b, s.b) < 0
        return if (crossing) 0.0 else minOf(gap(s.a, t), gap(s.b, t), gap(t.a, s), gap(t.b, s))
    }

    private fun gap(p: Vec2, s: Segment) = distanceToSegment(p, s.a, s.b)

    fun distanceToSegment(p: Vec2, a: Vec2, b: Vec2): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (((p.x - a.x) * dx + (p.y - a.y) * dy) / length).coerceIn(0.0, 1.0)
        return p.distanceTo(Vec2(a.x + t * dx, a.y + t * dy))
    }

    private fun contains(loop: List<Vec2>, p: Vec2): Boolean {
        var odd = false
        for (i in loop.indices) {
            val a = loop[i]
            val b = loop[(i + 1) % loop.size]
            if ((a.y > p.y) == (b.y > p.y)) continue
            // Which side of an edge that spans this height p is on, without rounding.
            val side = Polygons.orient(a, b, p)
            if ((side > 0) == (b.y > a.y)) odd = !odd
        }
        return odd
    }

    /** Twice the area, for tests of what [regions] returns. */
    internal fun area(p: List<Vec2>) = abs(p.indices.sumOf { i -> p[i].x * p[(i + 1) % p.size].y - p[i].y * p[(i + 1) % p.size].x }) / 2
}
