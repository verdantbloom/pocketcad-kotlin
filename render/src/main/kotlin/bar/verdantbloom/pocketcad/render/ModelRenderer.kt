package bar.verdantbloom.pocketcad.render

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.util.Log
import bar.verdantbloom.pocketcad.core.Bounds
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/** Everything one frame needs. Immutable, so any thread may replace it while another one draws. */
data class Scene(
    val mesh: Mesh? = null,
    val camera: OrbitCamera = OrbitCamera(),
    /** Set while the shown solid does not match the latest document. */
    val dimmed: Boolean = false,
    val dark: Boolean = true,
    /** Looks from here instead, without the ground grid, for as long as a sketch is drawn over the view. */
    val sketching: OrbitCamera? = null,
)

/** Draws a flat-shaded solid, a ground grid at z = 0 and the X, Y and Z axes. */
class ModelRenderer : GLSurfaceView.Renderer {
    @Volatile var scene = Scene()

    private var width = 1
    private var height = 1
    private var solidProgram = 0
    private var lineProgram = 0
    private var solid: Buffers? = null
    private var lines: Buffers? = null
    private var uploaded: Mesh? = null
    private var origin = Vec3(0.0, 0.0, 0.0)

    private class Buffers(val array: Int, val vertices: Int, val indices: Int, val count: Int)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // A new surface means a new context: every earlier GL object is gone.
        solidProgram = program(SOLID_VERTEX, SOLID_FRAGMENT)
        lineProgram = program(LINE_VERTEX, LINE_FRAGMENT)
        solid = null
        lines = null
        uploaded = null
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDepthFunc(GLES30.GL_LEQUAL)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        this.width = maxOf(1, width)
        this.height = maxOf(1, height)
        GLES30.glViewport(0, 0, this.width, this.height)
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = scene
        if (s.mesh !== uploaded || lines == null) upload(s.mesh)
        val back = if (s.dark) DARK else LIGHT
        GLES30.glClearColor(back[0], back[1], back[2], 1f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        val camera = s.sketching ?: s.camera
        val clip = camera.clipMatrix(origin, depth(camera, s.mesh?.bounds), width, height)
        solid?.let { b ->
            GLES30.glUseProgram(solidProgram)
            GLES30.glUniformMatrix4fv(at(solidProgram, "uClip"), 1, false, clip, 0)
            direction("uRight", camera.right)
            direction("uUp", camera.up)
            direction("uViewer", camera.toViewer)
            val c = if (s.sketching != null) if (s.dark) BEHIND_DARK else BEHIND_LIGHT else if (s.dimmed) DIMMED else BODY
            GLES30.glUniform3f(at(solidProgram, "uColor"), c[0], c[1], c[2])
            // Faces sit slightly behind lines that lie on them.
            GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glPolygonOffset(1f, 1f)
            draw(b, GLES30.GL_TRIANGLES)
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        }
        if (s.sketching == null) lines?.let { b ->
            GLES30.glUseProgram(lineProgram)
            GLES30.glUniformMatrix4fv(at(lineProgram, "uClip"), 1, false, clip, 0)
            GLES30.glLineWidth(2f)
            draw(b, GLES30.GL_LINES)
        }
        val error = GLES30.glGetError()
        if (error != GLES30.GL_NO_ERROR) Log.e(TAG, "OpenGL error 0x${error.toString(16)}")
    }

    private fun depth(camera: OrbitCamera, bounds: Bounds?): Double {
        val t = camera.target
        val c = bounds?.center ?: Vec3(0.0, 0.0, 0.0)
        val size = bounds?.diagonal ?: 100.0
        // The grid reaches a few model sizes from the world origin.
        return abs(t.x - c.x) + abs(t.y - c.y) + abs(t.z - c.z) + abs(c.x) + abs(c.y) + abs(c.z) + size * 4
    }

    private fun upload(mesh: Mesh?) {
        solid?.let(::delete)
        lines?.let(::delete)
        // Positions are stored relative to the solid's middle, where 32-bit floats are precise.
        origin = mesh?.bounds?.center ?: Vec3(0.0, 0.0, 0.0)
        solid = mesh?.let {
            val p = it.positions
            val o = doubleArrayOf(origin.x, origin.y, origin.z)
            buffers(FloatArray(p.size) { i -> (p[i] - o[i % 3]).toFloat() }, it.triangles, coloured = false)
        }
        val grid = gridLines(mesh?.bounds)
        lines = buffers(grid, IntArray(grid.size / 6) { it }, coloured = true)
        uploaded = mesh
    }

    /** x, y, z, r, g, b for each line end. The spacing is a power of ten that suits the solid. */
    private fun gridLines(bounds: Bounds?): FloatArray {
        val size = bounds?.diagonal ?: 100.0
        val step = 10.0.pow(floor(log10(size / 4)))
        val half = 10 * step * if (size / step > 15) 3 else 1
        val out = ArrayList<Float>()
        fun line(a: Vec3, b: Vec3, c: FloatArray) {
            for (v in listOf(a, b)) {
                out += (v.x - origin.x).toFloat()
                out += (v.y - origin.y).toFloat()
                out += (v.z - origin.z).toFloat()
                c.forEach { out += it }
            }
        }
        val n = Math.round(half / step).toInt()
        for (i in -n..n) {
            if (i == 0) continue
            val c = if (i % 10 == 0) GRID_MAJOR else GRID_MINOR
            line(Vec3(i * step, -half, 0.0), Vec3(i * step, half, 0.0), c)
            line(Vec3(-half, i * step, 0.0), Vec3(half, i * step, 0.0), c)
        }
        val zero = Vec3(0.0, 0.0, 0.0)
        line(Vec3(-half, 0.0, 0.0), zero, GRID_MAJOR)
        line(Vec3(0.0, -half, 0.0), zero, GRID_MAJOR)
        line(zero, Vec3(half, 0.0, 0.0), floatArrayOf(0.90f, 0.30f, 0.30f))
        line(zero, Vec3(0.0, half, 0.0), floatArrayOf(0.35f, 0.75f, 0.35f))
        line(zero, Vec3(0.0, 0.0, half), floatArrayOf(0.35f, 0.55f, 0.95f))
        return out.toFloatArray()
    }

    private fun buffers(vertices: FloatArray, indices: IntArray, coloured: Boolean): Buffers {
        val array = IntArray(1)
        val ids = IntArray(2)
        GLES30.glGenVertexArrays(1, array, 0)
        GLES30.glGenBuffers(2, ids, 0)
        GLES30.glBindVertexArray(array[0])
        val v = ByteBuffer.allocateDirect(vertices.size * 4).order(ByteOrder.nativeOrder())
        v.asFloatBuffer().put(vertices)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, v.capacity(), v, GLES30.GL_STATIC_DRAW)
        val i = ByteBuffer.allocateDirect(indices.size * 4).order(ByteOrder.nativeOrder())
        i.asIntBuffer().put(indices)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[1])
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, i.capacity(), i, GLES30.GL_STATIC_DRAW)
        val stride = if (coloured) 24 else 12
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        if (coloured) {
            GLES30.glEnableVertexAttribArray(1)
            GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 12)
        }
        GLES30.glBindVertexArray(0)
        return Buffers(array[0], ids[0], ids[1], indices.size)
    }

    private fun delete(b: Buffers) {
        GLES30.glDeleteVertexArrays(1, intArrayOf(b.array), 0)
        GLES30.glDeleteBuffers(2, intArrayOf(b.vertices, b.indices), 0)
    }

    private fun draw(b: Buffers, mode: Int) {
        GLES30.glBindVertexArray(b.array)
        GLES30.glDrawElements(mode, b.count, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindVertexArray(0)
    }

    private fun direction(name: String, v: Vec3) =
        GLES30.glUniform3f(at(solidProgram, name), v.x.toFloat(), v.y.toFloat(), v.z.toFloat())

    private fun at(program: Int, name: String) = GLES30.glGetUniformLocation(program, name)

    private fun program(vertex: String, fragment: String): Int {
        val program = GLES30.glCreateProgram()
        for ((type, source) in listOf(GLES30.GL_VERTEX_SHADER to vertex, GLES30.GL_FRAGMENT_SHADER to fragment)) {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, source)
            GLES30.glCompileShader(shader)
            val ok = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, ok, 0)
            check(ok[0] != 0) { "shader: ${GLES30.glGetShaderInfoLog(shader)}" }
            GLES30.glAttachShader(program, shader)
            GLES30.glDeleteShader(shader)
        }
        GLES30.glLinkProgram(program)
        val ok = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { "shader program: ${GLES30.glGetProgramInfoLog(program)}" }
        return program
    }

    private companion object {
        const val TAG = "pocketcad"
        val DARK = floatArrayOf(0.10f, 0.11f, 0.13f)
        val LIGHT = floatArrayOf(0.93f, 0.94f, 0.95f)
        val BODY = floatArrayOf(0.95f, 0.66f, 0.25f)
        val DIMMED = floatArrayOf(0.45f, 0.45f, 0.47f)
        val BEHIND_DARK = floatArrayOf(0.26f, 0.28f, 0.33f)
        val BEHIND_LIGHT = floatArrayOf(0.86f, 0.87f, 0.90f)
        val GRID_MINOR = floatArrayOf(0.35f, 0.37f, 0.40f)
        val GRID_MAJOR = floatArrayOf(0.52f, 0.54f, 0.58f)

        const val SOLID_VERTEX = """#version 300 es
layout(location = 0) in vec3 aPosition;
uniform mat4 uClip;
uniform vec3 uRight;
uniform vec3 uUp;
uniform vec3 uViewer;
out highp vec3 vView;
void main() {
    gl_Position = uClip * vec4(aPosition, 1.0);
    vView = vec3(dot(aPosition, uRight), dot(aPosition, uUp), dot(aPosition, uViewer));
}"""

        // The face normal comes from screen-space derivatives, so vertices can stay shared.
        const val SOLID_FRAGMENT = """#version 300 es
precision highp float;
in highp vec3 vView;
uniform vec3 uColor;
out vec4 color;
void main() {
    vec3 n = normalize(cross(dFdx(vView), dFdy(vView)));
    if (n.z < 0.0) n = -n;
    float light = 0.30 + 0.70 * max(0.0, dot(n, normalize(vec3(-0.30, 0.40, 0.85))));
    color = vec4(uColor * light, 1.0);
}"""

        const val LINE_VERTEX = """#version 300 es
layout(location = 0) in vec3 aPosition;
layout(location = 1) in vec3 aColor;
uniform mat4 uClip;
out vec3 vColor;
void main() {
    gl_Position = uClip * vec4(aPosition, 1.0);
    vColor = aColor;
}"""

        const val LINE_FRAGMENT = """#version 300 es
precision mediump float;
in vec3 vColor;
out vec4 color;
void main() { color = vec4(vColor, 1.0); }"""
    }
}
