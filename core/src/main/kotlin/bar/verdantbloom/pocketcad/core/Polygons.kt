package bar.verdantbloom.pocketcad.core

import java.math.BigDecimal
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Validation and triangulation of simple polygons, using exact orientation tests. */
object Polygons {
    /** What is wrong with [p], phrased to follow "a polygon that", or null when it is usable. */
    fun problem(p: List<Vec2>): String? {
        val n = p.size
        if (n < 3) return "has fewer than 3 points"
        for (i in 0 until n) {
            if (same(p[i], p[(i + 1) % n])) {
                return if (i == n - 1) "repeats its first point at the end" else "repeats point ${i + 1}"
            }
        }
        if ((2 until n).all { orient(p[0], p[1], p[it]) == 0 }) return "has no area"
        for (i in 0 until n) {
            // Neighbouring edges share a point; they are only wrong when they fold back on each other.
            val a = p[i]
            val b = p[(i + 1) % n]
            val c = p[(i + 2) % n]
            if (orient(a, b, c) == 0 && !between(a, b, c)) return CROSSES
        }
        for (i in 0 until n) {
            for (j in i + 2 until n) {
                if (i == 0 && j == n - 1) continue
                if (touch(p[i], p[i + 1], p[j], p[(j + 1) % n])) return CROSSES
            }
        }
        return null
    }

    /** Points in counter-clockwise order. [p] must have passed [problem]. */
    fun counterClockwise(p: List<Vec2>): List<Vec2> {
        // The lowest, then leftmost, point is a corner of the hull, so its turn gives the winding.
        val n = p.size
        val i = p.indices.minWith(compareBy({ p[it].y }, { p[it].x }))
        return if (orient(p[(i + n - 1) % n], p[i], p[(i + 1) % n]) > 0) p else p.reversed()
    }

    /**
     * Ear clipping of a counter-clockwise simple polygon into n - 2 triangles. Points in the middle
     * of a straight edge are kept, because the side walls use them too.
     */
    fun triangulate(p: List<Vec2>): IntArray = clip(p, p.indices.toList())

    /**
     * Triangles of an outline with holes, all counter-clockwise and nowhere touching. The corners are numbered in
     * order, first the outline, then hole after hole.
     */
    fun triangulate(outline: List<Vec2>, holes: List<List<Vec2>>): IntArray {
        if (holes.isEmpty()) return triangulate(outline)
        val p = outline + holes.flatten()
        var ring = outline.indices.toList()
        var from = outline.size
        val open = holes.map { h -> (from until from + h.size).toList().also { from += h.size } }
            .sortedByDescending { h -> h.maxOf { p[it].x } }.toMutableList()
        // Each hole is joined to the ring by a cut there and back. From the hole that reaches furthest right, a corner
        // of the ring is always in sight, because no other open hole can be in the way.
        while (open.isNotEmpty()) {
            val hole = open.removeAt(0)
            val h = hole.indices.maxBy { p[hole[it]].x }
            val start = p[hole[h]]
            val walls = (open + listOf(ring, hole)).flatMap { r -> r.indices.map { r[it] to r[(it + 1) % r.size] } }
            val r = ring.indices.sortedBy { start.distanceTo(p[ring[it]]) }.first { i -> opensTo(p, ring, i, start) && inSight(p, hole[h], ring[i], walls) }
            // Holes run clockwise, so that the ring keeps the solid on its left.
            val around = List(hole.size + 1) { hole[(h - it).mod(hole.size)] }
            ring = ring.subList(0, r + 1) + around + ring.subList(r, ring.size)
        }
        return clip(p, ring)
    }

    /** Is [q] on the inner side of corner [i] of the ring? A corner that a cut ends at appears more than once. */
    private fun opensTo(p: List<Vec2>, ring: List<Int>, i: Int, q: Vec2): Boolean {
        val a = p[ring[(i + ring.size - 1) % ring.size]]
        val b = p[ring[i]]
        val c = p[ring[(i + 1) % ring.size]]
        val before = orient(a, b, q) > 0
        val after = orient(b, c, q) > 0
        return if (orient(a, b, c) > 0) before && after else before || after
    }

    private fun inSight(p: List<Vec2>, from: Int, to: Int, walls: List<Pair<Int, Int>>): Boolean = walls.none { (a, b) ->
        when {
            a == from || a == to -> b != from && b != to && onSegment(p[from], p[to], p[b]) || b == from || b == to
            b == from || b == to -> onSegment(p[from], p[to], p[a])
            else -> touch(p[from], p[to], p[a], p[b])
        }
    }

    private fun onSegment(a: Vec2, b: Vec2, q: Vec2) = orient(a, b, q) == 0 && between(a, q, b)

    /** [ring] goes around the area counter-clockwise and may pass a corner again after a cut. */
    private fun clip(p: List<Vec2>, ring: List<Int>): IntArray {
        val n = ring.size
        val next = IntArray(n) { (it + 1) % n }
        val before = IntArray(n) { (it + n - 1) % n }
        val out = IntArray((n - 2) * 3)
        // Only a corner that turns inwards can lie in the way of an ear. Clipping never makes a new one.
        val inwards = (0 until n).filterTo(ArrayList()) { orient(p[ring[before[it]]], p[ring[it]], p[ring[next[it]]]) <= 0 }
        val gone = BooleanArray(n)
        var at = 0
        var left = n
        var tried = 0
        var size = 0
        while (left > 3) {
            val a = before[at]
            val c = next[at]
            if (isEar(p, ring[a], ring[at], ring[c], ring, inwards, gone)) {
                out[size++] = ring[a]
                out[size++] = ring[at]
                out[size++] = ring[c]
                gone[at] = true
                next[a] = c
                before[c] = a
                left--
                tried = 0
                inwards.removeAll { gone[it] || (it == a || it == c) && orient(p[ring[before[it]]], p[ring[it]], p[ring[next[it]]]) > 0 }
                // Skipping one gives rounder triangles than a fan from one corner.
                at = next[c]
            } else {
                check(++tried <= left) { "no ear found; the polygon is not simple" }
                at = c
            }
        }
        out[size++] = ring[before[at]]
        out[size++] = ring[at]
        out[size] = ring[next[at]]
        return out
    }

    private fun isEar(p: List<Vec2>, ia: Int, ib: Int, ic: Int, ring: List<Int>, inwards: List<Int>, gone: BooleanArray): Boolean {
        val a = p[ia]
        val b = p[ib]
        val c = p[ic]
        if (orient(a, b, c) <= 0) return false
        val left = min(a.x, min(b.x, c.x))
        val right = max(a.x, max(b.x, c.x))
        val low = min(a.y, min(b.y, c.y))
        val high = max(a.y, max(b.y, c.y))
        return inwards.none { i ->
            val k = ring[i]
            val q = p[k]
            !gone[i] && k != ia && k != ib && k != ic && q.x in left..right && q.y in low..high &&
                orient(a, b, q) >= 0 && orient(b, c, q) >= 0 && orient(c, a, q) >= 0
        }
    }

    /** Sign of the turn a, b, c: 1 is counter-clockwise, 0 is exactly straight. */
    fun orient(a: Vec2, b: Vec2, c: Vec2): Int {
        val l = (a.x - c.x) * (b.y - c.y)
        val r = (a.y - c.y) * (b.x - c.x)
        val det = l - r
        if (det.isFinite() && abs(det) > ERROR_BOUND * (abs(l) + abs(r))) return if (det > 0) 1 else -1
        val cx = BigDecimal(c.x)
        val cy = BigDecimal(c.y)
        val exactL = (BigDecimal(a.x) - cx) * (BigDecimal(b.y) - cy)
        val exactR = (BigDecimal(a.y) - cy) * (BigDecimal(b.x) - cx)
        return exactL.compareTo(exactR)
    }

    private fun same(a: Vec2, b: Vec2) = a.x == b.x && a.y == b.y

    /** For points on one line: is b inside the segment from a to c? */
    private fun between(a: Vec2, b: Vec2, c: Vec2) =
        b.x in min(a.x, c.x)..max(a.x, c.x) && b.y in min(a.y, c.y)..max(a.y, c.y)

    /** Do the closed segments ab and cd share any point? */
    private fun touch(a: Vec2, b: Vec2, c: Vec2, d: Vec2): Boolean {
        if (max(a.x, b.x) < min(c.x, d.x) || max(c.x, d.x) < min(a.x, b.x)) return false
        if (max(a.y, b.y) < min(c.y, d.y) || max(c.y, d.y) < min(a.y, b.y)) return false
        return orient(a, b, c) * orient(a, b, d) <= 0 && orient(c, d, a) * orient(c, d, b) <= 0
    }

    private const val CROSSES = "crosses or touches itself"

    /** Shewchuk's bound for the rounded 2x2 determinant: (3 + 16e)e with e = 2^-53. */
    private const val ERROR_BOUND = 3.3306690738754716e-16
}
