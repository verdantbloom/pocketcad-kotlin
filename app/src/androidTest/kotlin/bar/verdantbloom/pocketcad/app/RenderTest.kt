package bar.verdantbloom.pocketcad.app

import android.graphics.Bitmap
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES30
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Sphere
import bar.verdantbloom.pocketcad.core.Tessellator
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import bar.verdantbloom.pocketcad.render.ModelRenderer
import bar.verdantbloom.pocketcad.render.Scene
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Draws into an offscreen surface, so it needs a GPU but no screen. */
@RunWith(AndroidJUnit4::class)
class RenderTest {
    private val size = 512
    private val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
    private lateinit var renderer: ModelRenderer

    @Before fun openContext() {
        val version = IntArray(2)
        assertTrue(EGL14.eglInitialize(display, version, 0, version, 1))
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        val wanted = intArrayOf(
            EGL14.EGL_RENDERABLE_TYPE, 0x40, EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_DEPTH_SIZE, 24,
            EGL14.EGL_NONE,
        )
        assertTrue(EGL14.eglChooseConfig(display, wanted, 0, configs, 0, 1, count, 0) && count[0] > 0)
        val context = EGL14.eglCreateContext(
            display, configs[0], EGL14.EGL_NO_CONTEXT,
            intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 3, EGL14.EGL_NONE), 0,
        )
        val surface = EGL14.eglCreatePbufferSurface(
            display, configs[0], intArrayOf(EGL14.EGL_WIDTH, size, EGL14.EGL_HEIGHT, size, EGL14.EGL_NONE), 0,
        )
        assertTrue(EGL14.eglMakeCurrent(display, surface, surface, context))
        renderer = ModelRenderer()
        renderer.onSurfaceCreated(null, null)
        renderer.onSurfaceChanged(null, size, size)
    }

    @After fun closeContext() {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        EGL14.eglReleaseThread()
    }

    private fun pixels(): IntArray {
        renderer.onDrawFrame(null)
        assertEquals(GLES30.GL_NO_ERROR, GLES30.glGetError())
        val data = ByteBuffer.allocateDirect(size * size * 4).order(ByteOrder.LITTLE_ENDIAN)
        GLES30.glReadPixels(0, 0, size, size, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, data)
        // GL rows start at the bottom and bytes are R, G, B, A.
        return IntArray(size * size) { i ->
            val p = data.getInt(((size - 1 - i / size) * size + i % size) * 4)
            (0xFF shl 24) or ((p and 0xFF) shl 16) or (p and 0xFF00) or ((p shr 16) and 0xFF)
        }
    }

    /** The body colour is the only one with much more red than blue. */
    private fun isBody(p: Int) = ((p shr 16) and 0xFF) - (p and 0xFF) > 40 && ((p shr 8) and 0xFF) > 40

    @Test fun aSphereCoversTheRightArea() {
        val mesh = Tessellator.sphere(Sphere("s", 10.0, 128))
        // Seen from below, so that the grid does not cover it; it hides everything behind it.
        renderer.scene = Scene(mesh, OrbitCamera(pitch = -89.0, halfHeight = 20.0))
        val covered = pixels().count(::isBody).toDouble() / (size * size)
        val expected = PI * 10 * 10 / (40.0 * 40.0)
        assertTrue("covered $covered, expected $expected", abs(covered - expected) < 0.02)
    }

    @Test fun aSampleIsDrawn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val text = instrumentation.targetContext.assets.open("samples/1-bracket.pcad").use { it.readBytes().decodeToString() }
        val mesh = Evaluator(ManifoldKernel()).use { it.evaluate(DocumentReader.read(text)).mesh }
        renderer.scene = Scene(mesh, OrbitCamera().fit(mesh.bounds, size, size))
        val image = pixels()
        val out = File(instrumentation.targetContext.cacheDir, "render-test.png")
        out.outputStream().use {
            Bitmap.createBitmap(image, size, size, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val body = image.filter(::isBody)
        assertTrue("the solid fills part of the view", body.size > size * size / 10)
        assertTrue("faces have different shades", body.groupBy { it }.count { it.value.size > 500 } >= 3)
    }

    @Test fun largeMeshesDrawQuickly() {
        val mesh = Tessellator.sphere(Sphere("s", 10.0, 1000))
        var camera = OrbitCamera().fit(mesh.bounds, size, size)
        renderer.scene = Scene(mesh, camera)
        renderer.onDrawFrame(null)
        GLES30.glFinish()
        val frames = 60
        val start = System.nanoTime()
        repeat(frames) {
            camera = camera.orbit(5.0, 1.0, size)
            renderer.scene = Scene(mesh, camera)
            renderer.onDrawFrame(null)
            GLES30.glFinish()
        }
        val ms = (System.nanoTime() - start) / 1e6 / frames
        Log.i("pocketcad", "${mesh.triangleCount} triangles: $ms ms per offscreen frame at ${size}x$size")
        assertTrue("$ms ms per frame", ms < 100)
    }
}
