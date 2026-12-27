package bar.verdantbloom.pocketcad.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Turns primitives into meshes with exactly the vertices the shared format describes. */
object Tessellator {
    fun box(f: Box): Mesh {
        val x = f.x / 2
        val y = f.y / 2
        return prism(listOf(Vec2(-x, -y), Vec2(x, -y), Vec2(x, y), Vec2(-x, y)), f.z, fan(4))
    }

    fun cylinder(f: Cylinder): Mesh = prism(ring(f.r, f.segments), f.h, fan(f.segments))

    fun extrude(f: Extrude): Mesh {
        val p = Polygons.counterClockwise(f.points)
        return prism(p, f.h, Polygons.triangulate(p))
    }

    /** Stands [regions] of a sketch on its plane, from [Pad.h2] below it to [Pad.h] above. Null if the height is lost in rounding. */
    fun pad(f: Pad, sketch: Sketch, regions: List<Region>): Mesh? {
        val levels = doubleArrayOf(sketch.offset - f.h2, sketch.offset + f.h)
        if (!(levels[1] > levels[0])) return null
        val loops = regions.flatMap { r -> listOf(r.outline) + r.holes }
        val n = loops.sumOf { it.size }
        val positions = DoubleArray(n * 6)
        loops.flatten().forEachIndexed { i, p ->
            for (level in 0..1) {
                val at = sketch.plane.place(p.x, p.y, levels[level])
                positions[(i + level * n) * 3] = at.x
                positions[(i + level * n) * 3 + 1] = at.y
                positions[(i + level * n) * 3 + 2] = at.z
            }
        }
        val caps = regions.map { Polygons.triangulate(it.outline, it.holes) }
        val t = Triangles(2 * caps.sumOf { it.size / 3 } + 2 * n)
        var from = 0
        for ((r, cap) in regions.zip(caps)) {
            for (i in cap.indices step 3) {
                val a = from + cap[i]
                val b = from + cap[i + 1]
                val c = from + cap[i + 2]
                t.add(c, b, a)
                t.add(a + n, b + n, c + n)
            }
            for ((k, loop) in (listOf(r.outline) + r.holes).withIndex()) {
                for (i in loop.indices) {
                    // The solid is to the left of an outline, and to the right of a hole.
                    val a = from + if (k == 0) i else (i + 1) % loop.size
                    val b = from + if (k == 0) (i + 1) % loop.size else i
                    t.add(a, b, b + n)
                    t.add(a, b + n, a + n)
                }
                from += loop.size
            }
        }
        return Mesh(positions, t.array)
    }

    fun sphere(f: Sphere): Mesh {
        val n = f.segments
        val bands = (n + 1) / 2
        val last = 1 + (bands - 1) * n
        val positions = DoubleArray((last + 1) * 3)
        positions[2] = f.r
        positions[last * 3 + 2] = -f.r
        for (j in 1 until bands) {
            val polar = 180.0 * j / bands
            val z = f.r * cosDeg(polar)
            ring(f.r * sinDeg(polar), n).forEachIndexed { k, p ->
                val at = (1 + (j - 1) * n + k) * 3
                positions[at] = p.x
                positions[at + 1] = p.y
                positions[at + 2] = z
            }
        }
        val t = Triangles(2 * n * (bands - 1))
        for (k in 0 until n) {
            val next = (k + 1) % n
            t.add(0, 1 + k, 1 + next)
            for (j in 1 until bands - 1) {
                val upper = 1 + (j - 1) * n
                val lower = upper + n
                t.add(lower + k, lower + next, upper + next)
                t.add(lower + k, upper + next, upper + k)
            }
            val ring = last - n
            t.add(last, ring + next, ring + k)
        }
        return Mesh(positions, t.array)
    }

    /** p' = Rz * Ry * Rx * p + translate, about the fixed world axes. */
    fun transform(mesh: Mesh, translate: Vec3, rotate: Vec3): Mesh {
        val cx = cosDeg(rotate.x)
        val sx = sinDeg(rotate.x)
        val cy = cosDeg(rotate.y)
        val sy = sinDeg(rotate.y)
        val cz = cosDeg(rotate.z)
        val sz = sinDeg(rotate.z)
        val out = DoubleArray(mesh.positions.size)
        for (i in out.indices step 3) {
            val x = mesh.positions[i]
            val y = mesh.positions[i + 1]
            val z = mesh.positions[i + 2]
            val y1 = cx * y - sx * z
            val z1 = sx * y + cx * z
            val x2 = cy * x + sy * z1
            val z2 = -sy * x + cy * z1
            out[i] = cz * x2 - sz * y1 + translate.x
            out[i + 1] = sz * x2 + cz * y1 + translate.y
            out[i + 2] = z2 + translate.z
        }
        return Mesh(out, mesh.triangles)
    }

    /** Sine in degrees, exact at multiples of 90 so that right-angle turns stay exact. */
    fun sinDeg(degrees: Double): Double = when (val d = degrees.mod(360.0)) {
        0.0, 180.0, 360.0 -> 0.0
        90.0 -> 1.0
        270.0 -> -1.0
        else -> sin(d * PI / 180)
    }

    fun cosDeg(degrees: Double): Double = when (val d = degrees.mod(360.0)) {
        90.0, 270.0 -> 0.0
        0.0, 360.0 -> 1.0
        180.0 -> -1.0
        else -> cos(d * PI / 180)
    }

    internal fun ring(r: Double, n: Int) = List(n) { k ->
        Vec2(r * cosDeg(360.0 * k / n), r * sinDeg(360.0 * k / n))
    }

    private fun fan(n: Int) = Triangles(n - 2).also { t ->
        for (i in 1 until n - 1) t.add(0, i, i + 1)
    }.array

    /** Extrudes a counter-clockwise outline from z = 0 to z = h; [cap] triangulates the outline. */
    private fun prism(p: List<Vec2>, h: Double, cap: IntArray): Mesh {
        val n = p.size
        val positions = DoubleArray(n * 6)
        for (i in 0 until n) {
            for (level in 0..1) {
                val at = (i + level * n) * 3
                positions[at] = p[i].x
                positions[at + 1] = p[i].y
                positions[at + 2] = level * h
            }
        }
        val t = Triangles(2 * (cap.size / 3) + 2 * n)
        for (i in cap.indices step 3) {
            t.add(cap[i + 2], cap[i + 1], cap[i])
            t.add(cap[i] + n, cap[i + 1] + n, cap[i + 2] + n)
        }
        for (i in 0 until n) {
            val j = (i + 1) % n
            t.add(i, j, j + n)
            t.add(i, j + n, i + n)
        }
        return Mesh(positions, t.array)
    }

    private class Triangles(count: Int) {
        val array = IntArray(count * 3)
        private var at = 0

        fun add(a: Int, b: Int, c: Int) {
            array[at++] = a
            array[at++] = b
            array[at++] = c
        }
    }
}
