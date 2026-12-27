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
    fun evaluate(document: Document, root: String = document.root, checkCancelled: () -> Unit = {}): Evaluation {
        val needed = reachable(document, root) { it.inputs }
        // A round or bevel is made from the numbers of its prism, not from its solid.
        val solids = reachable(document, root) { if (it is Rim) emptyList() else it.inputs }
        val keys = HashMap<String, String>()
        val entries = HashMap<String, Entry>()
        var computed = 0
        try {
            for (f in document.features) {
                if (f.id !in needed) continue
                checkCancelled()
                val key = key(f, f.inputs.map(keys::getValue))
                keys[f.id] = key
                if (f is Sketch || f.id !in solids) continue
                entries[f.id] = cache[key] ?: compute(f, document, entries).also {
                    cache[key] = it
                    computed++
                }
            }
        } finally {
            trim(keys.values.toSet())
        }
        val mesh = entries.getValue(root).mesh
        if (mesh.isEmpty) {
            val cause = emptied(document, root) { entries.getValue(it).mesh.isEmpty }
            throw CadException(ErrorCode.EMPTY_RESULT, cause.id, "Feature \"${cause.id}\" leaves nothing: ${whyEmpty(cause)}")
        }
        return Evaluation(mesh, computed)
    }

    override fun close() {
        cache.values.forEach(Entry::close)
        cache.clear()
    }

    /** The feature where the solid was lost, which can be an earlier one than the root. */
    private fun emptied(document: Document, root: String, isEmpty: (String) -> Boolean): Feature {
        var f = document.feature(root)!!
        while (true) {
            val before = when {
                f is Combine && f.op == BooleanOp.SUBTRACT -> f.inputs.take(1)
                f is Pad || f is Rim -> emptyList()
                else -> f.inputs
            }.firstOrNull(isEmpty) ?: return f
            f = document.feature(before)!!
        }
    }

    private fun whyEmpty(f: Feature) = when ((f as? Combine)?.op) {
        BooleanOp.SUBTRACT -> "everything is cut away"
        BooleanOp.INTERSECT -> "its inputs do not overlap"
        else -> "it has no volume"
    }

    private fun compute(f: Feature, document: Document, entries: Map<String, Entry>): Entry = try {
        when (f) {
            is Pad -> pad(f, document.feature(f.sketch) as Sketch)
            is Rim -> Entry(finite(f, Rims.mesh(document, f)))
            else -> computeUnguarded(f, f.inputs.map(entries::getValue))
        }
    } catch (e: CadException) {
        throw e
    } catch (e: RuntimeException) {
        // A fault in the geometry code must show up at the feature instead of ending the app.
        throw CadException(ErrorCode.KERNEL, f.id, "Feature \"${f.id}\" could not be computed: ${e.message ?: e.javaClass.simpleName}", e)
    }

    private fun pad(f: Pad, sketch: Sketch): Entry {
        val regions = try {
            Profiles.regions(sketch)
        } catch (e: ProfileProblem) {
            throw profileProblem(f, sketch, e)
        }
        return Entry(finite(f, Tessellator.pad(f, sketch, regions)))
    }

    private fun finite(f: Feature, mesh: Mesh?): Mesh =
        mesh?.takeIf(Mesh::isFinite) ?: throw CadException(ErrorCode.INVALID, f.id, "Feature \"${f.id}\" is too large to compute")

    private fun computeUnguarded(f: Feature, inputs: List<Entry>): Entry {
        val mesh = when (f) {
            is Box -> Tessellator.box(f)
            is Cylinder -> Tessellator.cylinder(f)
            is Sphere -> Tessellator.sphere(f)
            is Extrude -> Tessellator.extrude(f)
            is Transform -> Tessellator.transform(inputs[0].mesh, f.translate, f.rotate)
            is Sketch, is Pad, is Rim -> error("not made from solids")
            is Combine -> return if (inputs.size == 1) Entry(inputs[0].mesh) else combine(f, inputs)
        }
        return Entry(finite(f, mesh))
    }

    private fun combine(f: Combine, inputs: List<Entry>): Entry {
        val solids = inputs.map { e -> e.solid ?: kernel.fromMesh(e.mesh).also { e.solid = it } }
        val result = kernel.combine(f.op, solids)
        return try {
            Entry(result.toMesh()).also { it.solid = result }
        } catch (e: Throwable) {
            result.close()
            throw e
        }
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

    private fun reachable(document: Document, root: String, inputs: (Feature) -> List<String>): Set<String> {
        val needed = hashSetOf(root)
        // Inputs are always earlier, so one backwards pass finds everything.
        for (f in document.features.asReversed()) if (f.id in needed) needed += inputs(f)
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
            // Constraints do not change the solid by themselves; their effect is in the coordinates.
            is Sketch -> f.copy(id = "", constraints = emptyList())
            is Pad -> f.copy(id = "", sketch = "")
            is Rim -> f.copy(id = "", input = "")
        }
        val digest = MessageDigest.getInstance("SHA-256").digest("$content$inputs".toByteArray())
        return digest.joinToString("") { "%02x".format(it) }
    }
}

internal fun profileProblem(pad: Pad, sketch: Sketch, e: ProfileProblem) =
    CadException(ErrorCode.PROFILE, pad.id, "Pad \"${pad.id}\" cannot use the sketch \"${sketch.id}\": ${e.reason}", e)
