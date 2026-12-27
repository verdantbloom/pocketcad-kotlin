package bar.verdantbloom.pocketcad.core

import java.security.MessageDigest

/** [computed] counts the features that were not already in the cache. */
class Evaluation(val mesh: Mesh, val computed: Int)

/**
 * Evaluates documents in one in-order pass. Results are cached by content, so evaluating an edited
 * document only recomputes the changed features and what depends on them. Use from one thread.
 */
class Evaluator(private val kernel: Kernel, private val cacheBytes: Long = 128L shl 20) : AutoCloseable {
    private class Entry(val mesh: Mesh) : AutoCloseable {
        var solid: KernelSolid? = null
        val bytes get() = mesh.positions.size * 8L + mesh.triangles.size * 4L
        override fun close() {
            solid?.close()
            solid = null
        }
    }

    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)

    /** [checkCancelled] runs before each feature and may throw to stop the evaluation. */
    fun evaluate(document: Document, checkCancelled: () -> Unit = {}): Evaluation {
        val needed = reachable(document)
        val keys = HashMap<String, String>()
        val entries = HashMap<String, Entry>()
        var computed = 0
        try {
            for (f in document.features) {
                if (f.id !in needed) continue
                checkCancelled()
                val key = key(f, f.inputs.map(keys::getValue))
                keys[f.id] = key
                entries[f.id] = cache[key] ?: compute(f, f.inputs.map(entries::getValue)).also {
                    cache[key] = it
                    computed++
                }
            }
        } finally {
            trim(keys.values.toSet())
        }
        val mesh = entries.getValue(document.root).mesh
        if (mesh.isEmpty) {
            throw CadException(
                ErrorCode.EMPTY_RESULT, document.root,
                "The result \"${document.root}\" is empty: nothing is left of the solid",
            )
        }
        return Evaluation(mesh, computed)
    }

    override fun close() {
        cache.values.forEach(Entry::close)
        cache.clear()
    }

    private fun compute(f: Feature, inputs: List<Entry>): Entry {
        val mesh = when (f) {
            is Box -> Tessellator.box(f)
            is Cylinder -> Tessellator.cylinder(f)
            is Sphere -> Tessellator.sphere(f)
            is Extrude -> Tessellator.extrude(f)
            is Transform -> Tessellator.transform(inputs[0].mesh, f.translate, f.rotate)
            is Combine -> return if (inputs.size == 1) Entry(inputs[0].mesh) else combine(f, inputs)
        }
        if (!mesh.isFinite()) {
            throw CadException(ErrorCode.INVALID, f.id, "Feature \"${f.id}\" is too large to compute")
        }
        return Entry(mesh)
    }

    private fun combine(f: Combine, inputs: List<Entry>): Entry = try {
        val solids = inputs.map { e -> e.solid ?: kernel.fromMesh(e.mesh).also { e.solid = it } }
        val result = kernel.combine(f.op, solids)
        try {
            Entry(result.toMesh()).also { it.solid = result }
        } catch (e: Throwable) {
            result.close()
            throw e
        }
    } catch (e: KernelException) {
        throw CadException(ErrorCode.KERNEL, f.id, "Feature \"${f.id}\" could not be computed: ${e.message}", e)
    }

    /** Drops the least recently used entries over the budget, but never the ones just used. */
    private fun trim(keep: Set<String>) {
        var total = cache.values.sumOf(Entry::bytes)
        val each = cache.entries.iterator()
        while (total > cacheBytes && each.hasNext()) {
            val (key, entry) = each.next()
            if (key in keep) continue
            total -= entry.bytes
            entry.close()
            each.remove()
        }
    }

    private fun reachable(document: Document): Set<String> {
        val needed = hashSetOf(document.root)
        // Inputs are always earlier, so one backwards pass finds everything.
        for (f in document.features.asReversed()) if (f.id in needed) needed += f.inputs
        return needed
    }

    private fun key(f: Feature, inputs: List<String>): String {
        val content = when (f) {
            is Box -> f.copy(id = "")
            is Cylinder -> f.copy(id = "")
            is Sphere -> f.copy(id = "")
            is Extrude -> f.copy(id = "")
            is Transform -> f.copy(id = "", input = "")
            is Combine -> f.copy(id = "", inputs = emptyList())
        }
        val digest = MessageDigest.getInstance("SHA-256").digest("$content$inputs".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}
