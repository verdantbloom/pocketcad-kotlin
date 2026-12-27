package bar.verdantbloom.pocketcad.core

import kotlin.math.IEEErem
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

/** Asks for one unknown of a sketch to come as near to [target] as the constraints allow. */
class Pull(val entity: String, val key: Char, val target: Double)

sealed interface Solution {
    /** [sketch] is the very same object when nothing had to move. */
    class Solved(val sketch: Sketch) : Solution

    /** The constraints that cannot all hold. Empty when they could, but only by shrinking something to nothing. */
    class Failed(val conflicting: Set<String>) : Solution
}

/** [redundant] holds every constraint that could go without freeing anything, each one on its own. */
class Freedom(val dof: Int, val redundant: Set<String>, val worst: Double) {
    val isSolved get() = worst <= SketchSolver.SOLVED
}

/**
 * Moves the points of a sketch until its constraints hold: Levenberg-Marquardt with exact derivatives. Parts of a
 * drawing that no constraint connects are solved one by one, which keeps each system small.
 */
object SketchSolver {
    /** The largest residual of a constraint that holds. */
    const val SOLVED = 1e-8
    private const val CONFLICT = 1e-4
    private const val AIM = 1e-13

    /** How strongly a [Pull] acts next to a constraint. */
    private const val PULL = 1e-2

    /** Solves from the present coordinates. [pulls] act first, and the constraints then have the last word. */
    fun solve(sketch: Sketch, pulls: List<Pull> = emptyList()): Solution {
        val system = SketchSystem(sketch)
        val start = system.start
        if (pulls.isEmpty() && system.worst(start) <= SOLVED && isValid(sketch)) return Solution.Solved(sketch)

        var q = start.copyOf()
        if (pulls.isNotEmpty()) {
            for (p in pulls) system.pull(system.unknown(p.entity, p.key), p.target, PULL)
            minimise(system, q, 60)
            system.release()
        }
        minimise(system, q, 1000)
        if (system.worst(q) > SOLVED) {
            val conflicting = system.rowsOver(q, CONFLICT)
            q = otherWays(system, start) ?: return Solution.Failed(conflicting)
        }
        val solved = system.at(q)
        return if (isValid(solved)) Solution.Solved(solved) else Solution.Failed(emptySet())
    }

    /** A plain descent can get stuck although there is an answer. These find it more often. */
    private fun otherWays(system: SketchSystem, start: DoubleArray): DoubleArray? {
        // Bring the residuals down in small steps, so that the drawing changes gradually.
        val q = start.copyOf()
        val first = system.residuals(q)
        val steps = 20
        for (i in 1..steps) {
            system.relax(first, 1 - i / steps.toDouble())
            minimise(system, q, 30)
        }
        system.relax(first, 0.0)
        minimise(system, q, 200)
        if (system.worst(q) <= SOLVED && isValid(system.at(q))) return q
        // Leave a place where every direction looks equally bad. The same drawing always gives the same answer.
        val random = java.util.Random(1)
        val size = max(1e-3, (start.maxOrNull() ?: 0.0) - (start.minOrNull() ?: 0.0))
        for (share in listOf(1e-3, 1e-2)) {
            val moved = DoubleArray(start.size) { start[it] + size * share * random.nextGaussian() }
            minimise(system, moved, 300)
            if (system.worst(moved) <= SOLVED && isValid(system.at(moved))) return moved
        }
        return null
    }

    private fun isValid(sketch: Sketch) = sketch.entities.all { it !is PointEntity || it.x.isFinite() && it.y.isFinite() } &&
        geometryProblem(SketchIndex(sketch)) == null

    /** Degrees of freedom and redundancy at the coordinates of [sketch]. */
    fun freedom(sketch: Sketch): Freedom {
        val system = SketchSystem(sketch)
        val worst = system.worst(system.start)
        var rank = 0
        val redundant = HashSet<String>()
        for (part in system.parts(system.start)) {
            val full = rank(part.rows, part.columns)
            rank += full
            if (full == part.rows.size) continue
            for (id in part.owners.filterNotNull().distinct()) {
                val others = part.rows.indices.filter { part.owners[it] != id }.map(part.rows::get)
                if (others.size >= full && rank(others, part.columns) == full) redundant += id
            }
        }
        return Freedom(system.start.size - rank, redundant, worst)
    }

    /** Counts pivots above 1e-6 after scaling every row to length 1, taking the largest remaining row each time. */
    private fun rank(rows: List<DoubleArray>, n: Int): Int {
        val m = ArrayList<DoubleArray>()
        for (r in rows) {
            val size = length(r)
            if (size >= 1e-12) m += DoubleArray(n) { r[it] / size }
        }
        var rank = 0
        while (m.isNotEmpty()) {
            val at = m.indices.maxBy { length(m[it]) }
            val pivot = m[at]
            val size = length(pivot)
            if (size <= 1e-6) break
            rank++
            m[at] = m.last()
            m.removeAt(m.lastIndex)
            for (i in 0 until n) pivot[i] /= size
            for (row in m) repeat(2) { // the second pass removes the rounding of the first
                var dot = 0.0
                for (i in 0 until n) dot += row[i] * pivot[i]
                if (dot != 0.0) for (i in 0 until n) row[i] -= dot * pivot[i]
            }
        }
        return rank
    }

    private fun length(v: DoubleArray): Double {
        var sum = 0.0
        for (x in v) sum += x * x
        return sqrt(sum)
    }

    private fun minimise(system: SketchSystem, q: DoubleArray, limit: Int) {
        for (part in system.partition()) minimise(system, part, q, limit)
    }

    /** Least squares over the unknowns of one part, changing [q] in place. */
    private fun minimise(system: SketchSystem, part: SketchSystem.Part, q: DoubleArray, limit: Int) {
        val n = part.unknowns.size
        val m = part.rowCount
        if (n == 0 || m == 0) return
        val columns = Array(n) { DoubleArray(m) }
        val r = DoubleArray(m)
        val next = q.copyOf()
        val step = DoubleArray(n)
        var damping = 1e-3
        var cost = system.evaluate(part, q, r, columns)
        repeat(limit) {
            if (r.all { abs(it) < AIM }) return
            var better = false
            while (damping < 1e14) {
                dampedStep(columns, r, damping, step)
                for (i in 0 until n) next[part.unknowns[i]] = q[part.unknowns[i]] + step[i]
                val trial = system.evaluate(part, next, r, null)
                if (trial < cost) {
                    better = true
                    break
                }
                damping *= 10
                // The columns were used up by the step, and r holds the trial.
                system.evaluate(part, q, r, columns)
            }
            if (!better) return
            var moved = 0.0
            for (i in 0 until n) {
                val u = part.unknowns[i]
                moved = max(moved, abs(next[u] - q[u]) / (1 + abs(q[u])))
                q[u] = next[u]
            }
            damping = max(damping / 10, 1e-12)
            cost = system.evaluate(part, q, r, columns)
            if (moved < 1e-15) return
        }
    }

    /**
     * The step that minimises |J step + r|^2 + damping |step|^2, by Householder reflections on J stacked below a scaled
     * unit matrix. That avoids squaring J, which would lose half of the digits. Uses up [columns] and [r].
     */
    private fun dampedStep(columns: Array<DoubleArray>, r: DoubleArray, damping: Double, step: DoubleArray) {
        val n = columns.size
        val m = r.size
        val top = Array(n) { DoubleArray(n) }
        val right = DoubleArray(n)
        val root = sqrt(damping)
        for (i in 0 until m) r[i] = -r[i]
        for (k in 0 until n) {
            val a = columns[k]
            var square = 0.0
            for (i in 0 until m) square += a[i] * a[i]
            if (square == 0.0) {
                top[k][k] = root
                continue
            }
            val size = sqrt(damping + square)
            val head = root + size
            val scale = 2 / (head * head + square)
            top[k][k] = -size
            for (j in k + 1 until n) {
                val c = columns[j]
                var dot = 0.0
                for (i in 0 until m) dot += a[i] * c[i]
                if (dot == 0.0) continue
                val t = scale * dot
                top[k][j] = -t * head
                for (i in 0 until m) c[i] -= t * a[i]
            }
            var dot = 0.0
            for (i in 0 until m) dot += a[i] * r[i]
            val t = scale * dot
            right[k] = -t * head
            for (i in 0 until m) r[i] -= t * a[i]
        }
        for (k in n - 1 downTo 0) {
            var sum = right[k]
            for (j in k + 1 until n) sum -= top[k][j] * step[j]
            step[k] = sum / top[k][k]
        }
    }
}

/**
 * The equations of one sketch, as SPEC.md lists them. The unknowns are x and y of every point and r of every circle.
 * Which side of a line things are on, and whether circles touch from inside, is read from the start and then kept.
 */
internal class SketchSystem(private val sketch: Sketch) {
    private val index = SketchIndex(sketch)
    private val place = HashMap<String, Int>()
    val start: DoubleArray

    /** [row] is where its residuals begin, [size] how many there are, and [owner] the constraint, or null for an arc. */
    private class Equation(val owner: String?, val row: Int, val size: Int, val unknowns: Set<Int>, val write: (Work) -> Unit)

    private val equations = ArrayList<Equation>()
    private var rows = 0
    private var solid = 0
    private var goal: DoubleArray? = null

    /** What an equation reads and fills in. [slot] finds the column of an unknown. */
    private class Work(val q: DoubleArray, val r: DoubleArray, val columns: Array<DoubleArray>?, val slot: IntArray) {
        var row = 0

        fun add(offset: Int, unknown: Int, d: Double) {
            columns?.get(slot[unknown])?.let { it[row + offset] += d }
        }

        fun set(offset: Int, v: Double) {
            r[row + offset] = v
        }

        /** Adds [k] times the derivative of a point (x, y) of the residual. */
        fun move(offset: Int, point: Int, dx: Double, dy: Double) {
            add(offset, point, dx)
            add(offset, point + 1, dy)
        }
    }

    init {
        val q = ArrayList<Double>()
        for (e in sketch.entities) when (e) {
            is PointEntity -> {
                place[e.id] = q.size
                q += e.x
                q += e.y
            }
            is CircleEntity -> {
                place[e.id] = q.size
                q += e.r
            }
            else -> Unit
        }
        start = q.toDoubleArray()
        for (e in sketch.entities) if (e is ArcEntity) {
            val c = place.getValue(e.center)
            val s = place.getValue(e.start)
            val t = place.getValue(e.end)
            equation(null, 1, listOf(c, s, t)) { w ->
                w.set(0, distance(w, 0, c, t, 1.0) - distance(w, 0, c, s, -1.0))
            }
        }
        for (k in sketch.constraints) {
            check(k.type != null) { "a sketch with an unknown constraint must not be solved" }
            if (k.driving) constraint(k, k.type)
        }
        solid = equations.size
    }

    fun unknown(entity: String, key: Char) = place.getValue(entity) + if (key == 'y') 1 else 0

    /** Adds the wish that an unknown comes near [target]. */
    fun pull(unknown: Int, target: Double, weight: Double) {
        equations += Equation(null, rows, 1, setOf(unknown)) { w ->
            w.set(0, weight * (w.q[unknown] - target))
            w.add(0, unknown, weight)
        }
        rows++
    }

    fun release() {
        while (equations.size > solid) rows -= equations.removeAt(equations.lastIndex).size
    }

    /** Aims at [share] of the residuals [first] instead of at 0. */
    fun relax(first: DoubleArray, share: Double) {
        goal = if (share == 0.0) null else DoubleArray(first.size) { first[it] * share }
    }

    // Evaluation

    /** Unknowns and equations that have to do with each other. */
    class Part(val unknowns: IntArray, val equations: IntArray, val rowCount: Int, val slot: IntArray)

    class Rows(val rows: List<DoubleArray>, val owners: List<String?>, val columns: Int)

    fun partition(): List<Part> {
        val parent = IntArray(start.size) { it }
        fun find(i: Int): Int {
            var at = i
            while (parent[at] != at) {
                parent[at] = parent[parent[at]]
                at = parent[at]
            }
            return at
        }
        for (e in equations) {
            val first = find(e.unknowns.first())
            for (u in e.unknowns) parent[find(u)] = first
        }
        val slot = IntArray(start.size)
        val members = start.indices.groupBy(::find)
        val own = equations.indices.groupBy { find(equations[it].unknowns.first()) }
        return own.map { (root, es) ->
            val unknowns = members.getValue(root).toIntArray()
            unknowns.forEachIndexed { i, u -> slot[u] = i }
            Part(unknowns, es.toIntArray(), es.sumOf { equations[it].size }, slot)
        }
    }

    /** Fills in the residuals [r] and, when given, the derivatives by each unknown. Returns the sum of the squares. */
    fun evaluate(part: Part, q: DoubleArray, r: DoubleArray, columns: Array<DoubleArray>?): Double {
        columns?.forEach { it.fill(0.0) }
        val w = Work(q, r, columns, part.slot)
        var sum = 0.0
        for (i in part.equations) {
            val e = equations[i]
            e.write(w)
            for (k in 0 until e.size) {
                goal?.getOrNull(e.row + k)?.let { r[w.row + k] -= it }
                sum += r[w.row + k] * r[w.row + k]
            }
            w.row += e.size
        }
        return if (sum.isNaN()) Double.POSITIVE_INFINITY else sum
    }

    fun residuals(q: DoubleArray): DoubleArray {
        val r = DoubleArray(rows)
        val w = Work(q, r, null, IntArray(0))
        for (e in equations) {
            w.row = e.row
            e.write(w)
        }
        return r
    }

    fun worst(q: DoubleArray): Double = residuals(q).fold(0.0) { a, b -> if (b.isNaN()) Double.POSITIVE_INFINITY else max(a, abs(b)) }

    fun rowsOver(q: DoubleArray, limit: Double): Set<String> {
        val r = residuals(q)
        return equations.filter { e -> e.owner != null && (0 until e.size).any { abs(r[e.row + it]) > limit } }.mapTo(LinkedHashSet()) { it.owner!! }
    }

    fun parts(q: DoubleArray): List<Rows> = partition().map { p ->
        val columns = Array(p.unknowns.size) { DoubleArray(p.rowCount) }
        evaluate(p, q, DoubleArray(p.rowCount), columns)
        Rows(
            List(p.rowCount) { row -> DoubleArray(columns.size) { columns[it][row] } },
            p.equations.flatMap { i -> List(equations[i].size) { equations[i].owner } }, columns.size,
        )
    }

    /** The sketch with the coordinates [q]. */
    fun at(q: DoubleArray): Sketch = sketch.copy(
        entities = sketch.entities.map { e ->
            when (e) {
                is PointEntity -> place.getValue(e.id).let { e.copy(x = q[it], y = q[it + 1]) }
                is CircleEntity -> e.copy(r = q[place.getValue(e.id)])
                else -> e
            }
        },
    )

    // Equations

    private fun equation(owner: String?, size: Int, points: List<Int>, radii: List<Int> = emptyList(), write: (Work) -> Unit) {
        equations += Equation(owner, rows, size, (points.flatMap { listOf(it, it + 1) } + radii).toSet(), write)
        rows += size
    }

    /** The distance from point [a] to [b]. Adds [k] times its derivative. */
    private fun distance(w: Work, offset: Int, a: Int, b: Int, k: Double): Double {
        val dx = w.q[b] - w.q[a]
        val dy = w.q[b + 1] - w.q[a + 1]
        val size = hypot(dx, dy)
        if (w.columns != null) {
            // Points that lie together have to part in some direction.
            val ux = (if (size > 0) dx / size else 1.0) * k
            val uy = (if (size > 0) dy / size else 0.0) * k
            w.move(offset, b, ux, uy)
            w.move(offset, a, -ux, -uy)
        }
        return size
    }

    /** The signed distance of ([px], [py]) from the line through [a] and [b], positive on the left. */
    private fun side(w: Work, offset: Int, a: Int, b: Int, px: Double, py: Double, k: Double, point: (Double, Double) -> Unit): Double {
        val q = w.q
        val dx = q[b] - q[a]
        val dy = q[b + 1] - q[a + 1]
        val size = max(hypot(dx, dy), TINY)
        val nx = -dy / size
        val ny = dx / size
        val vx = px - q[a]
        val vy = py - q[a + 1]
        if (w.columns != null) {
            // How far along the line the point is decides which end turns the line more.
            val along = (vx * dx + vy * dy) / (size * size)
            point(k * nx, k * ny)
            w.move(offset, a, -k * (1 - along) * nx, -k * (1 - along) * ny)
            w.move(offset, b, -k * along * nx, -k * along * ny)
        }
        return nx * vx + ny * vy
    }

    /** Adds [k] times the derivative of the direction from point [a] to [b], in radians. */
    private fun turn(w: Work, a: Int, b: Int, k: Double) {
        if (w.columns == null) return
        val dx = w.q[b] - w.q[a]
        val dy = w.q[b + 1] - w.q[a + 1]
        val square = dx * dx + dy * dy
        if (square < TINY) return
        w.move(0, b, -dy / square * k, dx / square * k)
        w.move(0, a, dy / square * k, -dx / square * k)
    }

    /** The angle from a1-b1 counter-clockwise to a2-b2, as (cross, dot) of the two unit vectors. */
    private fun angle(q: DoubleArray, a1: Int, b1: Int, a2: Int, b2: Int): Vec2 {
        val ux = q[b1] - q[a1]
        val uy = q[b1 + 1] - q[a1 + 1]
        val vx = q[b2] - q[a2]
        val vy = q[b2 + 1] - q[a2 + 1]
        val size = max(hypot(ux, uy) * hypot(vx, vy), TINY)
        return Vec2((ux * vy - uy * vx) / size, (ux * vx + uy * vy) / size)
    }

    private inner class Round(e: Entity) {
        val center = place.getValue(if (e is ArcEntity) e.center else (e as CircleEntity).center)
        private val start = (e as? ArcEntity)?.let { place.getValue(it.start) }
        private val r = if (e is CircleEntity) place.getValue(e.id) else -1
        val points = listOfNotNull(center, start)
        val radii = if (e is CircleEntity) listOf(r) else emptyList()

        /** The radius; adds [k] times its derivative. */
        fun radius(w: Work, k: Double): Double {
            if (start != null) return distance(w, 0, center, start, k)
            w.add(0, r, k)
            return w.q[r]
        }
    }

    private fun constraint(k: Constraint, type: ConstraintType) {
        val e = k.refs.map { index[it]!! }
        val kinds = e.map { it.kind }
        fun point(i: Int) = place.getValue(k.refs[i])
        fun line(i: Int) = (e[i] as LineEntity).let { place.getValue(it.a) to place.getValue(it.b) }
        val value = k.value ?: 0.0

        /** A row that is 0 when [b] and [a] have the same x (or y), apart from [value]. */
        fun apart(a: Int, b: Int, axis: Int, value: Double) = equation(k.id, 1, listOf(a, b)) { w ->
            w.set(0, w.q[b + axis] - w.q[a + axis] - value)
            w.add(0, b + axis, 1.0)
            w.add(0, a + axis, -1.0)
        }

        /** The point m is halfway between a and b. */
        fun halfway(m: Int, a: Int, b: Int) = equation(k.id, 2, listOf(m, a, b)) { w ->
            for (axis in 0..1) {
                w.set(axis, w.q[m + axis] - (w.q[a + axis] + w.q[b + axis]) / 2)
                w.add(axis, m + axis, 1.0)
                w.add(axis, a + axis, -0.5)
                w.add(axis, b + axis, -0.5)
            }
        }

        /** The distance of point p from line i is [less] a radius or number, on the side where p starts. */
        fun beside(p: Int, i: Int, extra: List<Int>, radii: List<Int>, less: (Work) -> Double) {
            val (a, b) = line(i)
            val quiet = Work(start, DoubleArray(1), null, IntArray(0))
            val sign = if (side(quiet, 0, a, b, start[p], start[p + 1], 0.0) { _, _ -> } >= 0) 1.0 else -1.0
            equation(k.id, 1, listOf(p, a, b) + extra, radii) { w ->
                val s = side(w, 0, a, b, w.q[p], w.q[p + 1], sign) { x, y -> w.move(0, p, x, y) }
                w.set(0, sign * s - less(w))
            }
        }

        when (type) {
            ConstraintType.COINCIDENT -> {
                val p = point(0)
                val q = point(1)
                equation(k.id, 2, listOf(p, q)) { w ->
                    for (axis in 0..1) {
                        w.set(axis, w.q[q + axis] - w.q[p + axis])
                        w.add(axis, q + axis, 1.0)
                        w.add(axis, p + axis, -1.0)
                    }
                }
            }
            ConstraintType.POINT_ON -> {
                val p = point(0)
                if (kinds[1] == EntityKind.LINE) {
                    val (a, b) = line(1)
                    equation(k.id, 1, listOf(p, a, b)) { w ->
                        w.set(0, side(w, 0, a, b, w.q[p], w.q[p + 1], 1.0) { x, y -> w.move(0, p, x, y) })
                    }
                } else {
                    val c = Round(e[1])
                    equation(k.id, 1, c.points + p, c.radii) { w -> w.set(0, distance(w, 0, c.center, p, 1.0) - c.radius(w, -1.0)) }
                }
            }
            ConstraintType.HORIZONTAL, ConstraintType.VERTICAL -> {
                val (a, b) = if (kinds.size == 1) line(0) else point(0) to point(1)
                apart(a, b, if (type == ConstraintType.HORIZONTAL) 1 else 0, 0.0)
            }
            ConstraintType.PARALLEL, ConstraintType.PERPENDICULAR, ConstraintType.ANGLE -> {
                val (a1, b1) = line(0)
                val (a2, b2) = line(1)
                direction(k.id, type, a1, b1, a2, b2, Math.toRadians(value.IEEErem(360.0)))
            }
            ConstraintType.EQUAL -> if (kinds[0] == EntityKind.LINE) {
                val (a1, b1) = line(0)
                val (a2, b2) = line(1)
                equation(k.id, 1, listOf(a1, b1, a2, b2)) { w -> w.set(0, distance(w, 0, a2, b2, 1.0) - distance(w, 0, a1, b1, -1.0)) }
            } else {
                val one = Round(e[0])
                val two = Round(e[1])
                equation(k.id, 1, one.points + two.points, one.radii + two.radii) { w -> w.set(0, two.radius(w, 1.0) - one.radius(w, -1.0)) }
            }
            ConstraintType.TANGENT -> when {
                kinds.size == 3 -> {
                    val p = point(2)
                    val c = Round(e[1]).center
                    if (kinds[0] == EntityKind.LINE) {
                        val (a, b) = line(0)
                        direction(k.id, ConstraintType.PERPENDICULAR, a, b, c, p, 0.0)
                    } else {
                        direction(k.id, ConstraintType.PARALLEL, Round(e[0]).center, p, c, p, 0.0)
                    }
                }
                kinds[0] == EntityKind.LINE -> {
                    val c = Round(e[1])
                    beside(c.center, 0, c.points, c.radii) { w -> c.radius(w, -1.0) }
                }
                else -> touching(k.id, e[0], e[1])
            }
            ConstraintType.SYMMETRIC -> if (kinds[2] == EntityKind.POINT) {
                halfway(point(2), point(0), point(1))
            } else {
                val p = point(0)
                val q = point(1)
                val (a, b) = line(2)
                equation(k.id, 2, listOf(p, q, a, b)) { w ->
                    val at = w.q
                    w.set(
                        0,
                        side(w, 0, a, b, (at[p] + at[q]) / 2, (at[p + 1] + at[q + 1]) / 2, 1.0) { x, y ->
                            w.move(0, p, x / 2, y / 2)
                            w.move(0, q, x / 2, y / 2)
                        },
                    )
                    val dx = at[b] - at[a]
                    val dy = at[b + 1] - at[a + 1]
                    val size = max(hypot(dx, dy), TINY)
                    val ex = dx / size
                    val ey = dy / size
                    val vx = at[q] - at[p]
                    val vy = at[q + 1] - at[p + 1]
                    w.set(1, ex * vx + ey * vy)
                    w.move(1, q, ex, ey)
                    w.move(1, p, -ex, -ey)
                    // Turning the axis matters by as much as p and q are apart across it.
                    val across = (vy * ex - vx * ey) / size
                    w.move(1, b, -ey * across, ex * across)
                    w.move(1, a, ey * across, -ex * across)
                }
            }
            ConstraintType.MIDPOINT -> line(1).let { (a, b) -> halfway(point(0), a, b) }
            ConstraintType.FIX -> {
                val p = point(0)
                equation(k.id, 2, listOf(p)) { w ->
                    for (axis in 0..1) {
                        w.set(axis, w.q[p + axis] - start[p + axis])
                        w.add(axis, p + axis, 1.0)
                    }
                }
            }
            ConstraintType.DISTANCE -> if (kinds[1] == EntityKind.LINE) {
                beside(point(0), 1, emptyList(), emptyList()) { value }
            } else {
                val p = point(0)
                val q = point(1)
                equation(k.id, 1, listOf(p, q)) { w -> w.set(0, distance(w, 0, p, q, 1.0) - value) }
            }
            ConstraintType.DISTANCE_X -> apart(point(0), point(1), 0, value)
            ConstraintType.DISTANCE_Y -> apart(point(0), point(1), 1, value)
            ConstraintType.RADIUS, ConstraintType.DIAMETER -> {
                val c = Round(e[0])
                val times = if (type == ConstraintType.RADIUS) 1.0 else 2.0
                equation(k.id, 1, c.points, c.radii) { w -> w.set(0, times * c.radius(w, times) - value) }
            }
        }
    }

    /** The sine, the cosine, or the angle itself minus [value], between two directions. */
    private fun direction(id: String, type: ConstraintType, a1: Int, b1: Int, a2: Int, b2: Int, value: Double) =
        equation(id, 1, listOf(a1, b1, a2, b2)) { w ->
            val (cross, dot) = angle(w.q, a1, b1, a2, b2)
            val slope = when (type) {
                ConstraintType.PARALLEL -> dot.also { w.set(0, cross) }
                ConstraintType.PERPENDICULAR -> -cross.also { w.set(0, dot) }
                else -> 1.0.also { w.set(0, (atan2(cross, dot) - value).IEEErem(2 * PI)) }
            }
            turn(w, a2, b2, slope)
            turn(w, a1, b1, -slope)
        }

    /** Two circles that touch, from outside or from inside, whichever is nearer at the start. */
    private fun touching(id: String, one: Entity, two: Entity) {
        val a = Round(one)
        val b = Round(two)
        val gap = index.center(one).distanceTo(index.center(two))
        val ra = index.radius(one)
        val rb = index.radius(two)
        val outside = abs(gap - (ra + rb)) <= abs(gap - abs(ra - rb))
        val ka = if (outside || ra - rb >= 0) -1.0 else 1.0
        val kb = if (outside || ra - rb < 0) -1.0 else 1.0
        equation(id, 1, a.points + b.points, a.radii + b.radii) { w ->
            w.set(0, distance(w, 0, a.center, b.center, 1.0) + ka * a.radius(w, ka) + kb * b.radius(w, kb))
        }
    }

    private companion object {
        const val TINY = 1e-150
    }
}
