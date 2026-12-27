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
    fun triangulate(p: List<Vec2>): IntArray {
        val left = p.indices.toMutableList()
        val out = ArrayList<Int>((p.size - 2) * 3)
        while (left.size > 3) {
            val ear = left.indices.firstOrNull { isEar(p, left, it) }
                ?: error("no ear found; the polygon is not simple")
            out += left[(ear + left.size - 1) % left.size]
            out += left[ear]
            out += left[(ear + 1) % left.size]
            left.removeAt(ear)
        }
        out += left
        return out.toIntArray()
    }

    private fun isEar(p: List<Vec2>, left: List<Int>, i: Int): Boolean {
        val ia = left[(i + left.size - 1) % left.size]
        val ib = left[i]
        val ic = left[(i + 1) % left.size]
        val a = p[ia]
        val b = p[ib]
        val c = p[ic]
        if (orient(a, b, c) <= 0) return false
        val x = min(a.x, min(b.x, c.x))..max(a.x, max(b.x, c.x))
        val y = min(a.y, min(b.y, c.y))..max(a.y, max(b.y, c.y))
        return left.none { k ->
            val q = p[k]
            k != ia && k != ib && k != ic && q.x in x && q.y in y &&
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
