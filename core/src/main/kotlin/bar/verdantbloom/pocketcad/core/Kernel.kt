package bar.verdantbloom.pocketcad.core

/** A solid held by a kernel. It owns native memory, so it must be closed. */
interface KernelSolid : AutoCloseable {
    val volume: Double
    fun toMesh(): Mesh
}

/** The boolean engine. Calls may throw [KernelException]. Not safe for use from several threads. */
interface Kernel {
    fun fromMesh(mesh: Mesh): KernelSolid

    /** For [BooleanOp.SUBTRACT] the first solid is the base and the rest are removed from it. */
    fun combine(op: BooleanOp, solids: List<KernelSolid>): KernelSolid
}
