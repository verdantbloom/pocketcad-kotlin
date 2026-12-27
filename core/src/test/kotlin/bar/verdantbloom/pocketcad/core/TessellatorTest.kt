package bar.verdantbloom.pocketcad.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TessellatorTest {
    private val sizes = (3..40) + listOf(63, 64, 65, 255, 1023, 1024)

    private fun check(mesh: Mesh, volume: Double, what: String) {
        assertTrue(mesh.isClosed(), "$what is closed")
        assertTrue(abs(mesh.volume / volume - 1) < 1e-9, "$what has volume ${mesh.volume}, expected $volume")
    }

    @Test fun box() {
        val m = Tessellator.box(Box("b", 10.0, 20.0, 30.0))
        check(m, 6000.0, "box")
        assertEquals(Bounds(Vec3(-5.0, -10.0, 0.0), Vec3(5.0, 10.0, 30.0)), m.bounds)
    }

    @Test fun cylinderMatchesFormula() {
        for (n in sizes) {
            check(Tessellator.cylinder(Cylinder("c", 5.0, 12.0, n)), n / 2.0 * 25 * sin(2 * PI / n) * 12, "cylinder $n")
        }
    }

    @Test fun sphereMatchesFormula() {
        for (n in sizes) {
            val m = (n + 1) / 2
            fun a(j: Int) = 10 * sin(PI * j / m)
            fun z(j: Int) = 10 * cos(PI * j / m)
            val sum = (0 until m).sumOf { j -> (z(j) - z(j + 1)) * (a(j) * a(j) + a(j) * a(j + 1) + a(j + 1) * a(j + 1)) }
            val mesh = Tessellator.sphere(Sphere("s", 10.0, n))
            check(mesh, n / 6.0 * sin(2 * PI / n) * sum, "sphere $n")
            assertEquals(2 + (m - 1) * n, mesh.vertexCount)
        }
    }

    @Test fun extrudeAcceptsEitherWindingAndStraightPoints() {
        val l = listOf(Vec2(0.0, 0.0), Vec2(15.0, 0.0), Vec2(30.0, 0.0), Vec2(30.0, 10.0), Vec2(10.0, 10.0), Vec2(10.0, 20.0), Vec2(0.0, 20.0))
        for (shift in l.indices) {
            val p = l.drop(shift) + l.take(shift)
            check(Tessellator.extrude(Extrude("e", p, 5.0)), 2000.0, "L from $shift")
            check(Tessellator.extrude(Extrude("e", p.reversed(), 5.0)), 2000.0, "clockwise L from $shift")
        }
    }

    @Test fun extrudeHandlesRandomStarShapes() {
        val random = Random(1)
        repeat(300) { round ->
            // One point per direction around the origin always gives a simple polygon.
            val n = random.nextInt(3, 60)
            val p = List(n) { k ->
                val r = random.nextDouble(1.0, 100.0)
                Vec2(r * cos(2 * PI * k / n), r * sin(2 * PI * k / n))
            }
            assertEquals(null, Polygons.problem(p))
            val area = p.indices.sumOf { val q = p[(it + 1) % n]; p[it].x * q.y - q.x * p[it].y } / 2
            check(Tessellator.extrude(Extrude("e", p, 3.0)), area * 3, "star $round")
        }
    }

    @Test fun transformKeepsVolumeAndUsesTheRightOrder() {
        val b = Tessellator.box(Box("b", 10.0, 20.0, 30.0))
        check(Tessellator.transform(b, Vec3(7.0, -3.0, 4.0), Vec3(30.0, 40.0, 50.0)), 6000.0, "turned box")
        // X first lays the box along -Y, then Z turns it to +X.
        val m = Tessellator.transform(b, Vec3(0.0, 0.0, 0.0), Vec3(90.0, 0.0, 90.0))
        assertEquals(Bounds(Vec3(0.0, -5.0, -10.0), Vec3(30.0, 5.0, 10.0)), m.bounds)
    }

    @Test fun farAwaySolidsKeepTheirVolume() {
        val m = Tessellator.transform(Tessellator.box(Box("b", 1.0, 1.0, 1.0)), Vec3(1e6, 1e6, 1e6), Vec3(0.0, 0.0, 0.0))
        check(m, 1.0, "far box")
    }

    @Test fun closednessCheckFindsProblems() {
        val m = Tessellator.box(Box("b", 1.0, 1.0, 1.0))
        assertTrue(!Mesh(m.positions, m.triangles.copyOf(m.triangles.size - 3)).isClosed(), "missing triangle")
        val flipped = m.triangles.copyOf().also { t -> t[0] = m.triangles[1]; t[1] = m.triangles[0] }
        assertTrue(!Mesh(m.positions, flipped).isClosed(), "flipped triangle")
        assertTrue(!Mesh(m.positions, m.triangles + m.triangles).isClosed(), "doubled surface")
    }
}
