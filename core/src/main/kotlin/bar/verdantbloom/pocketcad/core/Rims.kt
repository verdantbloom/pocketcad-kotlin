package bar.verdantbloom.pocketcad.core

import kotlin.math.abs

/** A prism as rounds and bevels see it. Heights count from the sketch plane, or from z = 0. */
class Outline(val loops: List<Loop>, val low: Double, val high: Double, private val sketch: Sketch?) {
    fun place(p: Vec2, w: Double): Vec3 = sketch?.run { plane.place(p.x, p.y, offset + w) } ?: Vec3(p.x, p.y, w)

    /** Where the edge of [at] is before it is rounded or bevelled. */
    fun height(at: Place) = if (at.isAtPlane) 0.0 else if (at == Place.TOP) high else low
}

/**
 * Rounds and bevels along the outlines of prisms. The solid is a stack of sections: at every level the outline with its
 * chosen edges moved, and one flat face per edge between two levels.
 */
object Rims {
    /** The prism that [f] is made from, and the rounds and bevels on it up to and with [f]. */
    fun chain(d: Document, f: Feature): Pair<Feature, List<Rim>> {
        val rims = ArrayDeque<Rim>()
        var at = f
        while (at is Rim) {
            rims.addFirst(at)
            at = d.feature(at.input)!!
        }
        return at to rims
    }

    /** Every edge has a name: the entity of the sketch, or as the format calls the sides of a box, cylinder or extrude. */
    fun outline(d: Document, prism: Feature): Outline = when (prism) {
        is Box -> {
            val x = prism.x / 2
            val y = prism.y / 2
            Outline(listOf(Loop(listOf(Vec2(-x, -y), Vec2(x, -y), Vec2(x, y), Vec2(-x, y)), BOX_SIDES)), 0.0, prism.z, null)
        }
        is Cylinder -> Outline(listOf(Loop(Tessellator.ring(prism.r, prism.segments), List(prism.segments) { ROUND_SIDE })), 0.0, prism.h, null)
        // Named in the order they are written in, whichever way that goes round.
        is Extrude -> Outline(listOf(Loop(prism.points, prism.points.indices.map(Int::toString)).turned(counterClockwise = true)), 0.0, prism.h, null)
        is Pad -> {
            val sketch = d.feature(prism.sketch) as Sketch
            val loops = try {
                Profiles.outlines(sketch)
            } catch (e: ProfileProblem) {
                throw profileProblem(prism, sketch, e)
            }
            Outline(loops, 0.0 - prism.h2, prism.h, sketch)
        }
        else -> error("\"${prism.id}\" is no prism")
    }

    val BOX_SIDES = listOf("y-", "x+", "y+", "x-")
    const val ROUND_SIDE = "side"

    /** Which edges of [loops] the round or bevel takes, by their names. */
    fun chosen(rim: Rim, loops: List<Loop>): List<BooleanArray> = loops.map { l ->
        val whole = rim.sides == null && (rim.loops == null || l.owners.any(rim.loops::contains))
        BooleanArray(l.owners.size) { whole || rim.sides != null && l.owners[it] in rim.sides }
    }

    /** One round or bevel at its height. [levels] holds heights and insets, from the wall to the end. */
    private class Band(val rim: Rim, val edges: List<BooleanArray>, outline: Outline) {
        private val up = if (rim.at.isUpper) 1 else -1
        private val start = outline.height(rim.at)
        val levels = rim.shape.steps.map { (start - up * it.y + 0.0) to if (rim.at.isAtPlane) -it.x else it.x }
        val widest get() = levels.last().second

        /** How much of the wall it takes, and how much there is towards the far end. */
        val depth = rim.shape.steps[0].y
        val room = if (up > 0) start - outline.low else outline.high - start

        fun inset(w: Double): Double {
            levels.find { it.first == w }?.let { return it.second }
            if (up * (w - start) >= 0) return widest
            for ((a, b) in levels.zipWithNext()) {
                val (w0, x0) = a
                val (w1, x1) = b
                if (up * (w - w0) > 0 && up * (w1 - w) > 0) return x0 + (x1 - x0) * (w - w0) / (w1 - w0)
            }
            return 0.0
        }
    }

    private class Section(val w: Double, val loops: List<List<Vec2>>)

    /** The solid of a round or bevel with everything below it in its chain. Null when heights are lost in rounding. */
    fun mesh(d: Document, f: Rim): Mesh? {
        val (prism, _) = chain(d, f)
        val outline = outline(d, prism)
        val sections = sections(d, f, outline)
        val n = outline.loops.sumOf { it.points.size }
        val positions = DoubleArray(n * sections.size * 3)
        var at = 0
        for (s in sections) for (l in s.loops) for (p in l) {
            val q = outline.place(p, s.w)
            positions[at++] = q.x
            positions[at++] = q.y
            positions[at++] = q.z
        }
        val base = outline.place(Vec2(0.0, 0.0), 0.0).let { listOf(it.x, it.y, it.z).maxBy(::abs) }
        if (sections.zipWithNext().any { (a, b) -> !(base + b.w > base + a.w) || !(base - a.w > base - b.w) }) return null

        // Triangles that suit one end can overlap in the other, so each end gets its own.
        val around = Profiles.around(outline.loops.map { it.points })
        val bottom = cap(sections.first().loops, around)
        val top = cap(sections.last().loops, around)
        val triangles = IntArray(bottom.size + top.size + 6 * n * (sections.size - 1))
        var to = 0
        for (i in bottom.indices.reversed()) triangles[to++] = bottom[i]
        for (i in top) triangles[to++] = i + n * (sections.size - 1)
        for (level in 0 until sections.size - 1) {
            var from = level * n
            for (l in outline.loops) {
                val size = l.points.size
                for (i in 0 until size) {
                    val a = from + i
                    val b = from + (i + 1) % size
                    for (v in intArrayOf(a, b, b + n, a, b + n, a + n)) triangles[to++] = v
                }
                from += size
            }
        }
        return Mesh(positions, triangles)
    }

    /** What is wrong with [f] and the rounds and bevels below it, or null when they can be made. */
    fun problem(d: Document, f: Rim): CadException? = try {
        sections(d, f, outline(d, chain(d, f).first))
        null
    } catch (e: CadException) {
        e
    }

    /** Triangles of one end, seen from above. Loops keep the solid on their left. */
    private fun cap(loops: List<List<Vec2>>, around: List<Set<Int>>): IntArray {
        val first = loops.runningFold(0) { sum, l -> sum + l.size }
        val out = ArrayList<IntArray>()
        for (i in loops.indices) if (around[i].size % 2 == 0) {
            val holes = loops.indices.filter { i in around[it] && around[it].size == around[i].size + 1 }
            val number = loops[i].indices.map { first[i] + it } + holes.flatMap { h -> loops[h].indices.reversed().map { first[h] + it } }
            val t = Polygons.triangulate(loops[i], holes.map { loops[it].reversed() })
            out += IntArray(t.size) { number[t[it]] }
        }
        return out.fold(IntArray(0), IntArray::plus)
    }

    private fun word(rim: Rim) = if (rim.shape is RoundShape) "Round" else "Bevel"

    private fun unfit(rim: Rim, why: String): Nothing =
        throw CadException(ErrorCode.RIM, rim.id, "${word(rim)} \"${rim.id}\" does not fit: $why")

    private fun mm(v: Double) = NumberText.of(Math.rint(v * 1000) / 1000 + 0.0) + " mm"

    private fun sections(d: Document, f: Rim, outline: Outline): List<Section> {
        val (prism, rims) = chain(d, f)
        val loops = outline.loops
        // First the names, for all of them, then the sizes.
        val known = loops.flatMapTo(HashSet()) { it.owners }
        for (rim in rims) (rim.sides ?: rim.loops).orEmpty().find { it !in known }?.let {
            throw CadException(
                ErrorCode.BROKEN_REF, rim.id,
                "${word(rim)} \"${rim.id}\" is for the edge of \"$it\", which is not in the outline of \"${prism.id}\" any more. Choose its edges again",
            )
        }
        val bands = rims.map { Band(it, chosen(it, loops), outline) }
        val (upper, lower) = bands.partition { it.rim.at.isUpper }
        for (end in listOf(lower, upper)) for ((i, b) in end.withIndex()) for (other in end.take(i)) {
            if (loops.indices.any { l -> b.edges[l].any { it } && other.edges[l].any { it } }) {
                unfit(b.rim, "\"${other.rim.id}\" is on the same outline at the same end already")
            }
        }
        for (b in bands) if (!(b.depth.isFinite() && b.widest.isFinite())) unfit(b.rim, "it is too large")

        val low = heights(lower, outline.low)
        val high = heights(upper, outline.high)
        if (!(high.first() - low.last() > SAME_PLACE)) {
            val b = bands.maxBy { it.depth - it.room }
            if (b.room - b.depth <= SAME_PLACE) unfit(b.rim, "it needs more than ${mm(b.depth)} of wall, and there are ${mm(b.room)}. Use a smaller size")
            val deepest = bands.maxBy { it.depth }
            val other = bands.filter { it.rim.at.isUpper != deepest.rim.at.isUpper }.maxBy { it.depth }
            unfit(deepest.rim, "together with \"${other.rim.id}\" it leaves nothing of the wall between them. Use smaller sizes")
        }
        val directions = loops.map { l -> directions(l.points) }
        for (b in bands) for ((l, chosen) in b.edges.withIndex()) for (k in chosen.indices) {
            val before = (k + chosen.size - 1) % chosen.size
            if (chosen[before] == chosen[k] || abs(cross(directions[l][before], directions[l][k])) > STRAIGHT) continue
            val (on, off) = if (chosen[k]) k to before else before to k
            unfit(b.rim, "\"${loops[l].owners[on]}\" runs straight on into \"${loops[l].owners[off]}\", so it can only be treated together with it. Choose both")
        }

        fun section(end: List<Band>, w: Double) = Section(
            w,
            loops.mapIndexed { l, loop ->
                val insets = DoubleArray(loop.points.size)
                for (b in end) if (b.edges[l].any { it }) {
                    val x = b.inset(w)
                    for (k in insets.indices) if (b.edges[l][k]) insets[k] = x
                }
                moved(loop.points, directions[l], insets)
            },
        )
        val below = low.map { section(lower, it) }
        val above = high.map { section(upper, it) }
        if (lower.isNotEmpty()) checkWidest(loops, below.first(), lower)
        if (upper.isNotEmpty()) checkWidest(loops, above.last(), upper)
        return below + above
    }

    private fun heights(bands: List<Band>, limit: Double): List<Double> =
        (bands.flatMap { b -> b.levels.map { it.first } } + (limit + 0.0)).distinct().sorted()

    /** The outline with every edge at its widest must still be the same one, only with moved edges. */
    private fun checkWidest(old: List<Loop>, widest: Section, bands: List<Band>) {
        fun blame(names: List<String>): Rim =
            (bands.find { b -> old.indices.any { l -> old[l].owners.indices.any { b.edges[l][it] && old[l].owners[it] in names } } } ?: bands.maxBy { abs(it.widest) }).rim
        for ((was, now) in old.zip(widest.loops)) for (k in now.indices) {
            val next = (k + 1) % now.size
            val a = was.points[k]
            val b = was.points[next]
            val along = ((b.x - a.x) * (now[next].x - now[k].x) + (b.y - a.y) * (now[next].y - now[k].y)) / a.distanceTo(b)
            // The neighbours count too, because it is their move that can use up an edge that stays where it is.
            val near = listOf(k, next, (k + now.size - 1) % now.size).map { was.owners[it] }
            if (!(along > SAME_PLACE)) unfit(blame(near), "nothing would be left of \"${was.owners[k]}\". Use a smaller size")
        }
        val moved = old.zip(widest.loops) { was, now -> Loop(now, was.owners) }
        try {
            Profiles.checkContact(moved)
        } catch (e: ProfileProblem) {
            unfit(blame(e.entities), "at this size ${e.reason}. Use a smaller size")
        }
        val before = Profiles.around(old.map { it.points })
        val after = Profiles.around(widest.loops)
        for (l in old.indices) if (before[l] != after[l]) unfit(blame(old[l].owners), "one outline would pass right through another. Use a smaller size")
    }

    private fun directions(p: List<Vec2>) = p.indices.map { k ->
        val q = p[(k + 1) % p.size]
        val size = p[k].distanceTo(q)
        Vec2((q.x - p[k].x) / size, (q.y - p[k].y) / size)
    }

    private fun cross(u: Vec2, v: Vec2) = u.x * v.y - u.y * v.x

    /** Every corner goes to where the moved lines of its two edges meet; a positive inset moves an edge to its left. */
    private fun moved(p: List<Vec2>, directions: List<Vec2>, insets: DoubleArray): List<Vec2> = p.indices.map { k ->
        val before = (k + p.size - 1) % p.size
        val u1 = directions[before]
        val u2 = directions[k]
        val x1 = insets[before]
        val x2 = insets[k]
        if (x1 == 0.0 && x2 == 0.0) return@map p[k]
        if (x1 == x2) {
            val t = x1 / (1 + u1.x * u2.x + u1.y * u2.y)
            Vec2(p[k].x - t * (u1.y + u2.y), p[k].y + t * (u1.x + u2.x))
        } else {
            val sine = cross(u1, u2)
            Vec2(p[k].x + (x1 * u2.x - x2 * u1.x) / sine, p[k].y + (x1 * u2.y - x2 * u1.y) / sine)
        }
    }

    /** Below this sine, two edges are in line. */
    private const val STRAIGHT = 1e-6
}
