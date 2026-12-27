package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class StlTest {
    @Test fun readsBackWhatItWrites() {
        val mesh = Tessellator.sphere(Sphere("s", 10.0, 32))
        val bytes = Stl.write(mesh)
        assertEquals(84 + 50 * mesh.triangleCount, bytes.size)
        assertTrue(String(bytes, 0, 80, Charsets.US_ASCII).startsWith("pocketcad"))
        val back = Stl.read(bytes)
        assertEquals(mesh.triangleCount, back.triangleCount)
        assertTrue(abs(back.volume / mesh.volume - 1) < 1e-6)
    }

    @Test fun writesOutwardUnitNormals() {
        val bytes = Stl.write(Tessellator.box(Box("b", 2.0, 2.0, 2.0)))
        val data = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        // The first triangle belongs to the bottom face.
        assertEquals(listOf(0f, 0f, -1f), List(3) { data.getFloat(84 + it * 4) + 0f })
    }

    @Test fun refusesATruncatedFile() {
        val bytes = Stl.write(Tessellator.box(Box("b", 2.0, 2.0, 2.0)))
        assertFailsWith<IllegalArgumentException> { Stl.read(bytes.copyOf(bytes.size - 1)) }
    }
}
