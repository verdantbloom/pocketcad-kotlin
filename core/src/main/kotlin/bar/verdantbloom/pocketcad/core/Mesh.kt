package bar.verdantbloom.pocketcad.core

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

    fun isFinite() = positions.all { it.isFinite() }
}
