package bar.verdantbloom.pocketcad.render

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLSurfaceView
import android.view.GestureDetector
import android.view.MotionEvent
import bar.verdantbloom.pocketcad.core.OrbitCamera
import kotlin.math.hypot

/**
 * The 3D view. One finger orbits, two fingers pan and zoom, a double tap fits the solid. A single tap goes
 * to [onTap]. It draws only when something changed.
 */
@SuppressLint("ViewConstructor")
class ModelView(
    context: Context,
    private val onTap: (x: Float, y: Float) -> Unit = { _, _ -> },
    private val onCamera: (OrbitCamera) -> Unit,
) : GLSurfaceView(context) {
    private val renderer = ModelRenderer()
    private var fingers = 0
    private var lastX = 0f
    private var lastY = 0f
    private var lastSpan = 0f

    private val taps = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onTap(e.x, e.y)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                fit()
                return true
            }
        },
    )

    /** Fits the solid once the view has a size, used when a new document is shown. */
    private var fitWanted = false

    /** Width and height for which the camera was last right. Hand it to the next view, which can have another shape. */
    var seenSize = 0 to 0

    var scene: Scene
        get() = renderer.scene
        set(value) {
            if (value == renderer.scene) return
            renderer.scene = value
            requestRender()
        }

    init {
        setEGLContextClientVersion(3)
        setEGLConfigChooser(8, 8, 8, 0, 24, 0)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    fun fit() {
        val mesh = scene.mesh
        if (width == 0 || height == 0 || mesh == null) {
            fitWanted = true
            return
        }
        fitWanted = false
        move(scene.camera.fit(mesh.bounds, width, height))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (fitWanted) post(::fit) else move(scene.camera.resized(seenSize.first, seenSize.second, w, h))
        seenSize = w to h
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        taps.onTouchEvent(event)
        val action = event.actionMasked
        if (action == MotionEvent.ACTION_CANCEL) {
            fingers = 0
            return true
        }
        // A lifted finger is still listed in its own UP event, so leave it out.
        val lifted = if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP) event.actionIndex else -1
        val down = (0 until event.pointerCount).filter { it != lifted }.take(2)
        if (down.isEmpty()) {
            fingers = 0
            return true
        }
        val x = down.map(event::getX).average().toFloat()
        val y = down.map(event::getY).average().toFloat()
        val span = if (down.size == 2) {
            hypot(event.getX(down[0]) - event.getX(down[1]), event.getY(down[0]) - event.getY(down[1]))
        } else {
            0f
        }
        // Adding or lifting a finger only moves the reference point, so the view does not jump.
        if (action == MotionEvent.ACTION_MOVE && fingers == down.size) {
            val dx = (x - lastX).toDouble()
            val dy = (y - lastY).toDouble()
            val camera = scene.camera
            if (fingers == 1) {
                move(camera.orbit(dx, dy, height))
            } else {
                val panned = camera.pan(dx, dy, height)
                val factor = if (lastSpan > 10 && span > 10) (span / lastSpan).toDouble() else 1.0
                move(panned.zoom(factor, x.toDouble(), y.toDouble(), width, height))
            }
        }
        fingers = down.size
        lastX = x
        lastY = y
        lastSpan = span
        return true
    }

    private fun move(camera: OrbitCamera) {
        scene = scene.copy(camera = camera)
        onCamera(camera)
    }
}
