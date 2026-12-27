package bar.verdantbloom.pocketcad.core

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sqrt

data class Bounds(val min: Vec3, val max: Vec3) {
    val center get() = Vec3((min.x + max.x) / 2, (min.y + max.y) / 2, (min.z + max.z) / 2)
    val diagonal: Double
        get() {
            val x = max.x - min.x
            val y = max.y - min.y
            val z = max.z - min.z
            return sqrt(x * x + y * y + z * z)
        }
}

/** An indexed triangle mesh. The arrays are owned by the mesh and must not be changed. */
class Mesh(val positions: DoubleArray, val triangles: IntArray) {
    val vertexCount get() = positions.size / 3
    val triangleCount get() = triangles.size / 3
    val isEmpty get() = triangles.isEmpty()

    val bounds: Bounds by lazy {
        check(!isEmpty) { "an empty mesh has no bounds" }
        val lo = DoubleArray(3) { Double.POSITIVE_INFINITY }
        val hi = DoubleArray(3) { Double.NEGATIVE_INFINITY }
        for (v in triangles) for (k in 0..2) {
            val c = positions[v * 3 + k]
            if (c < lo[k]) lo[k] = c
            if (c > hi[k]) hi[k] = c
        }
        Bounds(Vec3(lo[0], lo[1], lo[2]), Vec3(hi[0], hi[1], hi[2]))
    }

    /** Signed volume; positive when the triangles face outwards. */
    val volume: Double by lazy {
        if (isEmpty) return@lazy 0.0
        // Measuring from the middle of the solid keeps precision when it is far from the origin.
        val c = bounds.center
        var sum = 0.0
        for (t in triangles.indices step 3) {
            val a = triangles[t] * 3
            val b = triangles[t + 1] * 3
            val d = triangles[t + 2] * 3
            val ax = positions[a] - c.x
            val ay = positions[a + 1] - c.y
            val az = positions[a + 2] - c.z
            val bx = positions[b] - c.x
            val by = positions[b + 1] - c.y
            val bz = positions[b + 2] - c.z
            val dx = positions[d] - c.x
            val dy = positions[d + 1] - c.y
            val dz = positions[d + 2] - c.z
            sum += ax * (by * dz - bz * dy) + ay * (bz * dx - bx * dz) + az * (bx * dy - by * dx)
        }
        sum / 6
    }

    /** True when every directed edge appears once and its opposite appears once. */
    fun isClosed(): Boolean {
        val n = vertexCount.toLong()
        val edges = LongArray(triangles.size)
        for (t in triangles.indices step 3) for (k in 0..2) {
            val a = triangles[t + k]
            val b = triangles[t + (k + 1) % 3]
            if (a == b || a !in 0 until vertexCount) return false
            edges[t + k] = a * n + b
        }
        edges.sort()
        for (i in 1 until edges.size) if (edges[i] == edges[i - 1]) return false
        return edges.all { e -> edges.binarySearch(e % n * n + e / n) >= 0 }
    }

    /** Is [p] inside this closed solid? By the solid angle that the triangles cover, which needs no special cases. */
    fun contains(p: Vec3): Boolean {
        var sum = 0.0
        val v = DoubleArray(9)
        fun dot(i: Int, j: Int) = v[i] * v[j] + v[i + 1] * v[j + 1] + v[i + 2] * v[j + 2]
        for (t in triangles.indices step 3) {
            for (k in 0..2) {
                val at = triangles[t + k] * 3
                v[k * 3] = positions[at] - p.x
                v[k * 3 + 1] = positions[at + 1] - p.y
                v[k * 3 + 2] = positions[at + 2] - p.z
            }
            val a = sqrt(dot(0, 0))
            val b = sqrt(dot(3, 3))
            val c = sqrt(dot(6, 6))
            val volume = v[0] * (v[4] * v[8] - v[5] * v[7]) + v[1] * (v[5] * v[6] - v[3] * v[8]) + v[2] * (v[3] * v[7] - v[4] * v[6])
            sum += 2 * atan2(volume, a * b * c + dot(0, 3) * c + dot(3, 6) * a + dot(6, 0) * b)
        }
        return sum > 2 * PI
    }

    /** Does the ray from [p] in the direction [u], of length 1, meet a triangle further away than [near]? */
    fun blocks(p: Vec3, u: Vec3, near: Double): Boolean {
        for (t in triangles.indices step 3) {
            val a = triangles[t] * 3
            val b = triangles[t + 1] * 3
            val c = triangles[t + 2] * 3
            val e1x = positions[b] - positions[a]
            val e1y = positions[b + 1] - positions[a + 1]
            val e1z = positions[b + 2] - positions[a + 2]
            val e2x = positions[c] - positions[a]
            val e2y = positions[c + 1] - positions[a + 1]
            val e2z = positions[c + 2] - positions[a + 2]
            val hx = u.y * e2z - u.z * e2y
            val hy = u.z * e2x - u.x * e2z
            val hz = u.x * e2y - u.y * e2x
            val det = e1x * hx + e1y * hy + e1z * hz
            if (det == 0.0) continue
            val sx = p.x - positions[a]
            val sy = p.y - positions[a + 1]
            val sz = p.z - positions[a + 2]
            val v = (sx * hx + sy * hy + sz * hz) / det
            val qx = sy * e1z - sz * e1y
            val qy = sz * e1x - sx * e1z
            val qz = sx * e1y - sy * e1x
            val w = (u.x * qx + u.y * qy + u.z * qz) / det
            if (v >= 0 && w >= 0 && v + w <= 1 && (e2x * qx + e2y * qy + e2z * qz) / det > near) return true
        }
        return false
    }

    fun isFinite() = positions.all { it.isFinite() }
}
