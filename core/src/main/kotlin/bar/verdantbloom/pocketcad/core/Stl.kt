package bar.verdantbloom.pocketcad.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/** Binary STL: an 80-byte header, a count, then 50 bytes per triangle, little-endian. */
object Stl {
    private const val HEADER = 80

    fun write(mesh: Mesh): ByteArray {
        val out = ByteBuffer.allocate(Math.addExact(HEADER + 4, Math.multiplyExact(mesh.triangleCount, 50)))
            .order(ByteOrder.LITTLE_ENDIAN)
        out.put("pocketcad binary STL, millimetres".toByteArray(Charsets.US_ASCII))
        out.position(HEADER)
        out.putInt(mesh.triangleCount)
        val p = mesh.positions
        for (t in mesh.triangles.indices step 3) {
            val a = mesh.triangles[t] * 3
            val b = mesh.triangles[t + 1] * 3
            val c = mesh.triangles[t + 2] * 3
            val ux = p[b] - p[a]
            val uy = p[b + 1] - p[a + 1]
            val uz = p[b + 2] - p[a + 2]
            val vx = p[c] - p[a]
            val vy = p[c + 1] - p[a + 1]
            val vz = p[c + 2] - p[a + 2]
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            val length = sqrt(nx * nx + ny * ny + nz * nz)
            val scale = if (length > 0) 1 / length else 0.0
            out.putFloat((nx * scale).toFloat()).putFloat((ny * scale).toFloat()).putFloat((nz * scale).toFloat())
            for (v in intArrayOf(a, b, c)) for (k in 0..2) out.putFloat(p[v + k].toFloat())
            out.putShort(0)
        }
        return out.array()
    }

    /** Reads a binary STL back as separate triangles (no shared vertices). */
    fun read(bytes: ByteArray): Mesh {
        require(bytes.size >= HEADER + 4) { "too short for a binary STL" }
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = data.getInt(HEADER)
        require(count >= 0 && bytes.size.toLong() == HEADER + 4 + count * 50L) { "the size does not match the triangle count" }
        val positions = DoubleArray(count * 9)
        for (t in 0 until count) for (k in 0 until 9) {
            positions[t * 9 + k] = data.getFloat(HEADER + 4 + t * 50 + 12 + k * 4).toDouble()
        }
        return Mesh(positions, IntArray(count * 3) { it })
    }

}
