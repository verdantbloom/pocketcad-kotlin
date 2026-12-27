package bar.verdantbloom.pocketcad.core

import kotlin.math.max
import kotlin.math.min

/**
 * An orthographic turntable camera with Z up. Immutable, so the UI thread can hand it to the render
 * thread. Drags are in pixels with y pointing down, as touch events report them.
 */
data class OrbitCamera(
    val target: Vec3 = Vec3(0.0, 0.0, 0.0),
    val yaw: Double = -60.0,
    val pitch: Double = 30.0,
    /** Half of the visible height in millimetres. */
    val halfHeight: Double = 50.0,
) {
    /** From the target towards the viewer. */
    val toViewer: Vec3
        get() = Vec3(cos(pitch) * cos(yaw), cos(pitch) * sin(yaw), sin(pitch))
    val right: Vec3 get() = Vec3(-sin(yaw), cos(yaw), 0.0)
    val up: Vec3
        get() = Vec3(-sin(pitch) * cos(yaw), -sin(pitch) * sin(yaw), cos(pitch))

    fun orbit(dx: Double, dy: Double, viewHeight: Int): OrbitCamera {
        val degreesPerPixel = 240.0 / viewHeight
        return copy(
            yaw = (yaw - dx * degreesPerPixel).mod(360.0),
            pitch = (pitch + dy * degreesPerPixel).coerceIn(-90.0, 90.0),
        )
    }

    fun pan(dx: Double, dy: Double, viewHeight: Int): OrbitCamera {
        val mm = 2 * halfHeight / viewHeight
        return moved(-dx * mm, dy * mm)
    }

    /** Zooms by [factor] and keeps the point under the pixel ([x], [y]) where it is. */
    fun zoom(factor: Double, x: Double, y: Double, viewWidth: Int, viewHeight: Int): OrbitCamera {
        val next = (halfHeight / factor).coerceIn(1e-3, 1e7)
        val change = 2 * (halfHeight - next) / viewHeight
        return moved((x - viewWidth / 2.0) * change, (viewHeight / 2.0 - y) * change).copy(halfHeight = next)
    }

    /** Shows all of [bounds] from the current direction. */
    fun fit(bounds: Bounds, viewWidth: Int, viewHeight: Int): OrbitCamera {
        val shorter = min(1.0, viewWidth.toDouble() / max(1, viewHeight))
        return copy(target = bounds.center, halfHeight = max(1e-3, bounds.diagonal / 2 * 1.1 / shorter))
    }

    /** Keeps what was visible in sight when the view changes its shape, such as when the keyboard opens. */
    fun resized(oldWidth: Int, oldHeight: Int, newWidth: Int, newHeight: Int): OrbitCamera {
        if (minOf(oldWidth, oldHeight, newWidth, newHeight) <= 0) return this
        fun shorter(w: Int, h: Int) = min(1.0, w.toDouble() / h)
        return copy(halfHeight = (halfHeight * shorter(oldWidth, oldHeight) / shorter(newWidth, newHeight)).coerceIn(1e-3, 1e7))
    }

    /** Where [p] is in the view, in pixels, with how far it is towards the viewer as z. */
    fun project(p: Vec3, viewWidth: Int, viewHeight: Int): Vec3 {
        val pixels = viewHeight / (2 * halfHeight)
        fun along(axis: Vec3) = (p.x - target.x) * axis.x + (p.y - target.y) * axis.y + (p.z - target.z) * axis.z
        return Vec3(viewWidth / 2.0 + along(right) * pixels, viewHeight / 2.0 - along(up) * pixels, along(toViewer))
    }

    /**
     * Column-major clip matrix for points given relative to [origin]. [depth] is how far in front of
     * and behind the target things are still drawn.
     */
    fun clipMatrix(origin: Vec3, depth: Double, viewWidth: Int, viewHeight: Int): FloatArray {
        val o = Vec3(origin.x - target.x, origin.y - target.y, origin.z - target.z)
        val rows = listOf(
            right to viewHeight / (halfHeight * viewWidth),
            up to 1 / halfHeight,
            toViewer to -1 / depth,
        )
        val m = FloatArray(16)
        rows.forEachIndexed { row, (axis, scale) ->
            m[row] = (axis.x * scale).toFloat()
            m[4 + row] = (axis.y * scale).toFloat()
            m[8 + row] = (axis.z * scale).toFloat()
            m[12 + row] = ((axis.x * o.x + axis.y * o.y + axis.z * o.z) * scale).toFloat()
        }
        m[15] = 1f
        return m
    }

    private fun moved(alongRight: Double, alongUp: Double): OrbitCamera {
        val r = right
        val u = up
        return copy(
            target = Vec3(
                target.x + r.x * alongRight + u.x * alongUp,
                target.y + r.y * alongRight + u.y * alongUp,
                target.z + r.z * alongRight + u.z * alongUp,
            ),
        )
    }

    private fun sin(degrees: Double) = Tessellator.sinDeg(degrees)
    private fun cos(degrees: Double) = Tessellator.cosDeg(degrees)
}
