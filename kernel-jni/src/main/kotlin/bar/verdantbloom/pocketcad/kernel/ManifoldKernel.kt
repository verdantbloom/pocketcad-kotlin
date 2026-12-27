package bar.verdantbloom.pocketcad.kernel

import bar.verdantbloom.pocketcad.core.BooleanOp
import bar.verdantbloom.pocketcad.core.Kernel
import bar.verdantbloom.pocketcad.core.KernelException
import bar.verdantbloom.pocketcad.core.KernelSolid
import bar.verdantbloom.pocketcad.core.Mesh
import java.util.concurrent.atomic.AtomicInteger

/** Entry points in native/pocketcad_jni.cpp. The same class runs on Android and on a desktop JVM. */
internal object ManifoldNative {
    init {
        System.loadLibrary("pocketcad_kernel")
    }

    @JvmStatic external fun fromMesh(positions: DoubleArray, triangles: IntArray): Long
    @JvmStatic external fun combine(op: Int, handles: LongArray): Long
    @JvmStatic external fun toMesh(handle: Long): Array<Any>
    @JvmStatic external fun volume(handle: Long): Double
    @JvmStatic external fun close(handle: Long)
}

class ManifoldKernel : Kernel {
    private val live = AtomicInteger()

    /** Solids that have not been closed yet; tests use it to find leaks. */
    val liveSolids get() = live.get()

    override fun fromMesh(mesh: Mesh): KernelSolid = Solid(ManifoldNative.fromMesh(mesh.positions, mesh.triangles))

    override fun combine(op: BooleanOp, solids: List<KernelSolid>): KernelSolid {
        require(solids.isNotEmpty()) { "a boolean needs at least one solid" }
        val code = when (op) {
            BooleanOp.UNION -> 0
            BooleanOp.SUBTRACT -> 1
            BooleanOp.INTERSECT -> 2
        }
        return Solid(ManifoldNative.combine(code, LongArray(solids.size) { (solids[it] as Solid).open() }))
    }

    private inner class Solid(private var handle: Long) : KernelSolid {
        init {
            live.incrementAndGet()
        }

        fun open(): Long {
            if (handle == 0L) throw KernelException("this solid is already closed")
            return handle
        }

        override val volume get() = ManifoldNative.volume(open())

        override fun toMesh(): Mesh {
            val (positions, triangles) = ManifoldNative.toMesh(open())
            return Mesh(positions as DoubleArray, triangles as IntArray)
        }

        override fun close() {
            if (handle == 0L) return
            ManifoldNative.close(handle)
            handle = 0
            live.decrementAndGet()
        }
    }
}
