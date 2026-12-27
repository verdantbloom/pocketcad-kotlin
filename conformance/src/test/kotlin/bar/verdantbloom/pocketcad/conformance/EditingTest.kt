package bar.verdantbloom.pocketcad.conformance

import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.Document
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Editor
import bar.verdantbloom.pocketcad.core.Edits
import bar.verdantbloom.pocketcad.core.ErrorCode
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.FeatureType
import bar.verdantbloom.pocketcad.core.NumberKey
import bar.verdantbloom.pocketcad.core.numbers
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Editing with the real kernel. Expected volumes come from formulae. */
class EditingTest {
    private fun prism(n: Int, r: Double, h: Double) = n / 2.0 * r * r * sin(2 * PI / n) * h

    private fun withEvaluator(test: (Evaluator) -> Unit) {
        val kernel = ManifoldKernel()
        Evaluator(kernel).use(test)
        assertEquals(0, kernel.liveSolids)
    }

    /** A 40 x 20 x 20 block with a hole of radius 5 through it, made the way the app makes it. */
    private fun build(): Editor {
        val editor = Editor(Edits.newDocument())
        editor.change { Edits.setNumber(it, "box1", NumberKey("x"), 40.0) }
        editor.change { Edits.add(it, FeatureType.CYLINDER).document }
        editor.change { Edits.add(it, FeatureType.TRANSFORM).document }
        editor.change { Edits.setNumber(it, "transform1", NumberKey("translate", 2), -5.0) }
        editor.change { Edits.add(it, FeatureType.SUBTRACT).document }
        return editor
    }

    @Test fun fromNothingToAPartWithAHole() = withEvaluator { evaluator ->
        fun volume(d: Document) = evaluator.evaluate(d).mesh.also { assertTrue(it.isClosed()) }.volume
        val editor = build()
        val hole = prism(32, 5.0, 20.0)
        assertEquals(16000 - hole, volume(editor.document), 1e-6 * 16000)
        editor.change { Edits.setNumber(it, "box1", NumberKey("y"), 30.0) }
        assertEquals(24000 - hole, volume(editor.document), 1e-6 * 24000)
        editor.undo()
        assertEquals(16000 - hole, volume(editor.document), 1e-6 * 16000)
        editor.redo()
        val back = DocumentReader.read(editor.document.toJson())
        assertEquals(editor.document, back)
        assertEquals(24000 - hole, volume(back), 1e-6 * 24000)
    }

    @Test fun onlyWhatDependsOnAnEditIsComputedAgain() = withEvaluator { evaluator ->
        val editor = build()
        assertEquals(4, evaluator.evaluate(editor.document).computed)
        editor.change { Edits.setNumber(it, "box1", NumberKey("x"), 50.0) }
        assertEquals(2, evaluator.evaluate(editor.document).computed, "the box and the subtract")
        editor.change { Edits.setNumber(it, "transform1", NumberKey("translate", 0), 3.0) }
        assertEquals(2, evaluator.evaluate(editor.document).computed, "the transform and the subtract")
        editor.change { Edits.rename(it, "cylinder1", "drill") }
        editor.undo()
        editor.undo()
        assertEquals(0, evaluator.evaluate(editor.document).computed, "undo needs no work")
    }

    @Test fun anEmptyResultNamesTheFeatureThatLostTheSolid() = withEvaluator { evaluator ->
        fun problem(d: Document) = assertFailsWith<CadException> { evaluator.evaluate(d) }.also { assertEquals(ErrorCode.EMPTY_RESULT, it.code) }
        var d = Edits.setNumber(build().document, "cylinder1", NumberKey("r"), 100.0)
        d = Edits.add(d, FeatureType.TRANSFORM).document
        d = Edits.add(d, FeatureType.UNION, null).document
        problem(d).let {
            assertEquals("subtract1", it.featureId)
            assertEquals("Feature \"subtract1\" leaves nothing: everything is cut away", it.message)
        }
        var apart = Edits.setNumber(build().document, "transform1", NumberKey("translate", 0), 500.0)
        apart = Edits.delete(apart, "subtract1")
        apart = Edits.add(apart, FeatureType.INTERSECT).document
        assertEquals("Feature \"intersect1\" leaves nothing: its inputs do not overlap", problem(apart).message)
    }

    @Test fun sizesTooLargeToComputeAreAnError() = withEvaluator { evaluator ->
        var d = Edits.setNumber(Edits.newDocument(), "box1", NumberKey("x"), 1e308)
        d = Edits.add(d, FeatureType.TRANSFORM).document
        d = Edits.setNumber(d, "transform1", NumberKey("translate", 0), 1.7e308)
        assertEquals("transform1", assertFailsWith<CadException> { evaluator.evaluate(d) }.featureId)
    }

    /** Random edits through the real kernel give a closed solid or an error that names a feature. */
    @Test fun randomEditingNeverFailsBadly() = withEvaluator { evaluator ->
        var solids = 0
        var errors = 0
        for (seed in 1..25) {
            val random = Random(seed)
            val editor = build()
            val first = editor.document
            repeat(25) {
                val id = editor.document.features.random(random).id
                try {
                    editor.change {
                        when (random.nextInt(6)) {
                            0 -> Edits.add(it, FeatureType.entries.random(random), id).document
                            1 -> Edits.setInput(it, id, random.nextInt(it.feature(id)!!.inputs.size + 1), it.features.random(random).id)
                            2 -> Edits.delete(it, id)
                            else -> it.feature(id)!!.numbers.randomOrNull(random)
                                ?.let { n -> Edits.setNumber(it, id, n.key, random.nextInt(-10, 40) / 1.7) } ?: it
                        }
                    }
                } catch (e: CadException) {
                    assertEquals(id, e.featureId)
                }
                try {
                    assertTrue(evaluator.evaluate(editor.document).mesh.isClosed(), editor.document.toJson())
                    solids++
                } catch (e: CadException) {
                    assertTrue(editor.document.feature(e.featureId!!) != null, e.message)
                    errors++
                }
            }
            while (editor.canUndo) editor.undo()
            assertEquals(Edits.newDocument(), editor.document)
            while (editor.canRedo) editor.redo()
            assertTrue(first !== editor.document)
        }
        println("Random editing: $solids solids, $errors readable errors")
        assertTrue(solids > 300)
    }
}
