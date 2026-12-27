package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OrbitCameraTest {
    private val w = 1000
    private val h = 2000
    private val zero = Vec3(0.0, 0.0, 0.0)

    /** Pixel position and depth of a world point. */
    private fun OrbitCamera.project(p: Vec3): List<Double> {
        val m = clipMatrix(zero, 1000.0, w, h)
        val c = (0..2).map { m[it] * p.x + m[4 + it] * p.y + m[8 + it] * p.z + m[12 + it] }
        return listOf((c[0] + 1) / 2 * w, (1 - c[1]) / 2 * h, c[2])
    }

    private fun close(a: List<Double>, b: List<Double>) =
        assertTrue(a.zip(b).all { (x, y) -> abs(x - y) < 0.01 }, "$a should be $b")

    @Test fun looksFromTheFrontWithZUp() {
        val c = OrbitCamera(yaw = -90.0, pitch = 0.0, halfHeight = 100.0)
        close(c.project(zero), listOf(500.0, 1000.0, 0.0))
        close(c.project(Vec3(10.0, 0.0, 0.0)), listOf(600.0, 1000.0, 0.0))
        close(c.project(Vec3(0.0, 0.0, 10.0)), listOf(500.0, 900.0, 0.0))
        assertTrue(c.project(Vec3(0.0, -10.0, 0.0))[2] < 0, "nearer things have smaller depth")
    }

    @Test fun panFollowsTheFingers() {
        val c = OrbitCamera()
        val before = c.project(zero)
        val after = c.pan(30.0, -50.0, h).project(zero)
        close(after.take(2), listOf(before[0] + 30, before[1] - 50))
    }

    @Test fun zoomKeepsThePointUnderTheFingers() {
        val c = OrbitCamera(yaw = -90.0, pitch = 0.0)
        val p = Vec3(12.0, 0.0, 20.0)
        val (x, y) = c.project(p)
        val zoomed = c.zoom(3.0, x, y, w, h)
        close(zoomed.project(p).take(2), listOf(x, y))
        assertEquals(c.halfHeight / 3, zoomed.halfHeight, 1e-12)
    }

    @Test fun orbitStopsAtThePoles() {
        assertEquals(90.0, OrbitCamera().orbit(0.0, 1e6, h).pitch)
        assertEquals(-90.0, OrbitCamera().orbit(0.0, -1e6, h).pitch)
    }

    @Test fun fitShowsEveryCorner() {
        val b = Bounds(Vec3(10.0, 20.0, 30.0), Vec3(110.0, 40.0, 35.0))
        val c = OrbitCamera().fit(b, w, h)
        for (x in listOf(10.0, 110.0)) for (y in listOf(20.0, 40.0)) for (z in listOf(30.0, 35.0)) {
            val (px, py) = c.project(Vec3(x, y, z))
            assertTrue(px in 0.0..w.toDouble() && py in 0.0..h.toDouble())
        }
    }

    @Test fun aFittedSolidStaysFittedWhenTheViewChangesShape() {
        val bounds = Bounds(Vec3(-20.0, -15.0, 0.0), Vec3(20.0, 15.0, 10.0))
        val sizes = listOf(1080 to 700, 1080 to 1500, 1500 to 900, 900 to 900)
        for ((w, h) in sizes) for ((w2, h2) in sizes) {
            val fitted = OrbitCamera().fit(bounds, w, h)
            assertEquals(fitted.fit(bounds, w2, h2).halfHeight, fitted.resized(w, h, w2, h2).halfHeight, 1e-9)
        }
        assertEquals(OrbitCamera(), OrbitCamera().resized(0, 0, 100, 100))
    }
}
