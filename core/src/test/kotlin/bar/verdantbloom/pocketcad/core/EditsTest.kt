package bar.verdantbloom.pocketcad.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class EditsTest {
    /** A plate with a moved hole, with keys and spellings this version does not produce itself. */
    private val plate = DocumentReader.read(
        """{"format":"pocketcad","version":1,"name":"Plate","later":{"keep":[1,null]},"features":[""" +
            """{"id":"plate","type":"box","x":80.0,"y":50,"z":6.50,"colour":"red"},""" +
            """{"id":"drill","type":"cylinder","r":4,"h":20,"segments":32},""" +
            """{"id":"hole","type":"transform","input":"drill","translate":[1.0,2,-5],"rotate":[0,0,0],"inputs":"mine"},""" +
            """{"id":"part","type":"subtract","inputs":["plate","hole"],"note":1.10}],"root":"part"}""",
    )

    private fun Document.ids() = features.map { it.id }

    private fun refused(feature: String, vararg mentions: String, edit: () -> Unit) {
        val e = assertFailsWith<CadException> { edit() }
        assertEquals(feature, e.featureId)
        for (m in mentions) assertTrue(m in e.message.orEmpty(), "\"${e.message}\" should mention \"$m\"")
    }

    @Test fun aNewDocumentIsValidAndVersion1() {
        val d = DocumentReader.read(Edits.newDocument().toJson())
        assertEquals(listOf<Feature>(Box("box1", 20.0, 20.0, 20.0)), d.features)
        assertTrue(d.toJson().startsWith("""{"format":"pocketcad","version":1,"""))
    }

    @Test fun addsEveryType() {
        var d = Edits.newDocument()
        for (type in FeatureType.entries) {
            val added = Edits.add(d, type)
            d = added.document
            assertEquals(type, d.feature(added.id)!!.type)
            if (type != FeatureType.SKETCH) assertEquals(added.id, d.root, "a new solid is what is shown")
        }
        assertEquals(
            listOf("box1", "box2", "cylinder1", "sphere1", "extrude1", "transform1", "union1", "subtract1", "intersect1", "sketch1", "pad1", "round1", "bevel1"),
            d.ids(),
        )
        assertEquals(d, DocumentReader.read(d.toJson()))
    }

    @Test fun startingInputs() {
        var d = Edits.add(Edits.newDocument(), FeatureType.CYLINDER).document
        d = Edits.add(d, FeatureType.TRANSFORM).document
        assertEquals(listOf("cylinder1"), d.feature("transform1")!!.inputs, "the result is moved")
        assertEquals(listOf("box1"), Edits.add(d, FeatureType.TRANSFORM, on = "box1").document.features.last().inputs)
        assertEquals(listOf("box1", "transform1"), Edits.add(d, FeatureType.SUBTRACT).document.features.last().inputs)
        assertEquals(listOf("box1"), Edits.add(Edits.newDocument(), FeatureType.UNION).document.features.last().inputs)
        // The result takes part even when two other loose features come after it.
        d = Edits.setRoot(Edits.add(d, FeatureType.SPHERE).document, "box1")
        assertEquals(listOf("box1", "sphere1"), Edits.add(d, FeatureType.SUBTRACT).document.features.last().inputs)
    }

    @Test fun numbersChangeNothingElse() {
        val text = plate.toJson()
        val x = Edits.setNumber(plate, "plate", NumberKey("x"), 82.5)
        assertEquals(text.replace("\"x\":80.0", "\"x\":82.5"), x.toJson())
        val move = Edits.setNumber(plate, "hole", NumberKey("translate", 2), -7.0)
        assertEquals(text.replace("[1.0,2,-5]", "[1.0,2,-7]"), move.toJson())
        assertSame(plate, Edits.setNumber(plate, "plate", NumberKey("x"), 80.0))
        assertEquals(text, plate.toJson())
        refused("plate", "\"x\"", "greater than 0") { Edits.setNumber(plate, "plate", NumberKey("x"), 0.0) }
        refused("drill", "segments") { Edits.setNumber(plate, "drill", NumberKey("segments"), 2.0) }
        refused("plate", "\"x\"") { Edits.setNumber(plate, "plate", NumberKey("x"), Double.NaN) }
    }

    @Test fun everyNumberOfEveryTypeCanBeSet() {
        val d = FeatureType.entries.fold(Edits.newDocument()) { d, t -> Edits.add(d, t).document }
        var count = 0
        for (f in d.features) for (n in f.numbers) {
            val back = DocumentReader.read(Edits.setNumber(d, f.id, n.key, 7.0).toJson())
            assertEquals(7.0, back.feature(f.id)!!.numbers.first { it.key == n.key }.value)
            count++
        }
        assertEquals(3 + 3 + 3 + 2 + 1 + 6 + 1 + 2 + 2 + 2, count)
    }

    @Test fun quantitiesAgreeWithTheReader() {
        val d = FeatureType.entries.fold(Edits.newDocument()) { d, t -> Edits.add(d, t).document }
        for (f in d.features) for (n in f.numbers) for (v in listOf(-1.0, 0.0, 0.5, 2.0, 3.0, 1024.0, 1025.0, 1e300, Double.POSITIVE_INFINITY)) {
            val accepted = runCatching { Edits.setNumber(d, f.id, n.key, v) }.isSuccess
            assertEquals(accepted, n.quantity.problem(v) == null, "${f.id} ${n.key} $v")
        }
    }

    @Test fun outlines() {
        val d = DocumentReader.read(
            """{"format":"pocketcad","version":1,"name":"","features":[""" +
                """{"id":"e","type":"extrude","points":[[0.0,0],[4.00,0],[0,3]],"h":1,"k":2}],"root":"e"}""",
        )
        val next = Edits.setPoints(d, "e", listOf(Vec2(0.0, 0.0), Vec2(4.0, 0.0), Vec2(4.0, 3.5), Vec2(0.0, 3.0)))
        assertTrue("\"points\":[[0.0,0],[4.00,0],[4,3.5],[0,3]],\"h\":1,\"k\":2" in next.toJson(), next.toJson())
        refused("e", "fewer than 3") { Edits.setPoints(d, "e", listOf(Vec2(0.0, 0.0), Vec2(1.0, 0.0))) }
        refused("e", "crosses") { Edits.setPoints(d, "e", listOf(Vec2(0.0, 0.0), Vec2(9.0, 0.0), Vec2(2.0, 9.0), Vec2(8.0, 9.0))) }
    }

    @Test fun inputs() {
        val swapped = Edits.setInput(plate, "part", 0, "hole")
        assertEquals(listOf("hole", "plate"), swapped.feature("part")!!.inputs, "used inputs trade places")
        assertEquals(listOf("plate", "drill", "hole"), Edits.inputChoices(plate, "part"))
        assertEquals(listOf("plate"), Edits.inputChoices(plate, "drill"))
        assertEquals(listOf("plate"), Edits.removeInput(plate, "part", 1).feature("part")!!.inputs)
        refused("part", "at least one input") { Edits.removeInput(Edits.removeInput(plate, "part", 1), "part", 0) }
        refused("part", "\"plate\"") { Edits.setInput(plate, "part", 2, "plate") }
        val moved = Edits.setInput(plate, "hole", 0, "plate")
        assertEquals(listOf("plate"), moved.feature("hole")!!.inputs)
        assertTrue("\"inputs\":\"mine\"" in moved.toJson(), "a transform's unknown key is left alone")
        refused("hole", "\"part\"", "\"hole\"") { Edits.setInput(plate, "hole", 0, "part") }
        refused("drill", "another input") { Edits.setInput(plate, "drill", 0, "plate") }
    }

    @Test fun aLaterInputMovesUpWithWhatItIsBuiltFrom() {
        var d = Edits.add(plate, FeatureType.SPHERE).document
        d = Edits.add(d, FeatureType.BOX).document
        d = Edits.add(d, FeatureType.TRANSFORM, on = "sphere1").document
        assertEquals("transform1", d.root)
        val next = Edits.setInput(d, "part", 2, "transform1")
        assertEquals(listOf("plate", "drill", "hole", "sphere1", "transform1", "part", "box1"), next.ids())
        assertEquals(listOf("plate", "hole", "transform1"), next.feature("part")!!.inputs)
        assertEquals("part", next.root, "the part is the result again")
    }

    @Test fun renamingFollowsEveryUse() {
        val d = Edits.rename(Edits.rename(plate, "hole", "bore"), "part", "Lid_1.0")
        assertEquals(listOf("plate", "bore"), d.feature("Lid_1.0")!!.inputs)
        assertEquals("Lid_1.0", d.root)
        assertEquals(listOf("drill-2"), Edits.rename(plate, "drill", "drill-2").feature("hole")!!.inputs)
        assertEquals(plate, Edits.rename(Edits.rename(d, "bore", "hole"), "Lid_1.0", "part"))
        refused("hole", "already", "\"plate\"") { Edits.rename(plate, "hole", "plate") }
        for (bad in listOf("", "a b", "é", "x".repeat(65))) refused("hole", "letters") { Edits.rename(plate, "hole", bad) }
    }

    @Test fun reordering() {
        assertEquals(listOf("drill", "plate", "hole", "part"), Edits.move(plate, "plate", up = false).ids())
        assertEquals(listOf("drill", "plate", "hole", "part"), Edits.move(plate, "drill", up = true).ids())
        refused("hole", "\"hole\" is built from \"drill\"") { Edits.move(plate, "hole", up = true) }
        refused("drill", "\"hole\" is built from \"drill\"") { Edits.move(plate, "drill", up = false) }
        refused("plate", "first") { Edits.move(plate, "plate", up = true) }
        refused("part", "last") { Edits.move(plate, "part", up = false) }
    }

    @Test fun deleting() {
        refused("drill", "used by \"hole\"") { Edits.delete(plate, "drill") }
        val d = Edits.delete(plate, "part")
        assertEquals("plate", d.root, "the base is what is left")
        assertEquals(listOf("plate"), Edits.delete(Edits.delete(d, "hole"), "drill").ids())
        refused("box1", "at least one") { Edits.delete(Edits.newDocument(), "box1") }
        assertTrue("\"later\":{\"keep\":[1,null]}" in d.toJson())
    }

    @Test fun nameAndResult() {
        assertEquals("A \"new\" name", DocumentReader.read(Edits.setName(plate, "A \"new\" name").toJson()).name)
        assertEquals("drill", Edits.setRoot(plate, "drill").root)
    }

    @Test fun numberText() {
        for ((text, value) in listOf("5" to 5.0, "5." to 5.0, ".5" to 0.5, "-1.25" to -1.25, "\u22123" to -3.0, " 1e3 " to 1000.0, "+2" to 2.0)) {
            assertEquals(value, NumberText.parse(text), text)
        }
        for (text in listOf("", "-", ".", "abc", "1,5", "1 2", "0x10", "NaN", "Infinity", "1f", "1e")) assertNull(NumberText.parse(text), text)
        assertEquals(1.5, NumberText.parse("1,5", decimalComma = true))
        assertNull(NumberText.parse("1,000,5", decimalComma = true))
        assertEquals("20", NumberText.of(20.0))
        assertEquals("0", NumberText.of(-0.0))
        assertEquals(0.3, NumberText.add(-0.7, 1))
        val random = Random(1)
        repeat(1000) {
            val v = Double.fromBits(random.nextLong())
            if (v.isFinite()) assertEquals(v, NumberText.parse(NumberText.of(v)))
        }
    }

    @Test fun undoAndRedo() {
        val editor = Editor(plate)
        assertFalse(editor.canUndo || editor.canRedo)
        val states = mutableListOf(plate)
        for (i in 1..60) {
            editor.change { Edits.setNumber(it, "plate", NumberKey("x"), 100.0 + i) }
            states += editor.document
        }
        for (d in states.dropLast(1).asReversed()) {
            editor.undo()
            assertSame(d, editor.document)
        }
        editor.undo()
        assertSame(plate, editor.document)
        for (d in states.drop(1)) {
            editor.redo()
            assertSame(d, editor.document)
        }
        editor.redo()
        assertSame(states.last(), editor.document)
        editor.undo()
        editor.change { Edits.setName(it, "Other") }
        assertFalse(editor.canRedo, "a new change ends the way forward")
    }

    @Test fun typingIsOneStepAndRefusedChangesAreNone() {
        val editor = Editor(plate)
        fun type(v: Double, key: String = "x") = editor.change(key) { Edits.setNumber(it, "plate", NumberKey(key), v) }
        listOf(1.0, 12.0, 125.0).forEach { type(it) }
        type(7.0, "y")
        editor.endGroup()
        type(75.0, "y")
        assertFailsWith<CadException> { type(0.0, "y") }
        editor.change { it }
        assertEquals(75.0, (editor.document.features[0] as Box).y)
        editor.undo()
        assertEquals(7.0, (editor.document.features[0] as Box).y)
        editor.undo()
        assertEquals(Box("plate", 125.0, 50.0, 6.5), editor.document.features[0])
        editor.undo()
        assertSame(plate, editor.document)
        assertFalse(editor.canUndo)
    }

    @Test fun theHistoryHasALimit() {
        val editor = Editor(plate, maxSteps = 3)
        for (i in 1..5) editor.change { Edits.setName(it, "$i") }
        while (editor.canUndo) editor.undo()
        assertEquals("2", editor.document.name)
    }

    @Test fun sessions() {
        val s = Session.read(Session(plate, "content://x/\"1\"", true).write())
        assertEquals(plate.toJson(), s.document.toJson())
        assertEquals("content://x/\"1\"", s.file)
        assertTrue(s.changed)
        assertNull(Session.read(Session(plate, null, false).write()).file)
        for (bad in listOf("", "{", "[]", "{}", """{"document":{}}""")) assertFailsWith<CadException>(bad) { Session.read(bad) }
    }

    /** Whatever is tapped: the document stays valid, reads back the same, keeps unknown keys and can be undone. */
    @Test fun randomEditing() {
        var applied = 0
        var refused = 0
        for (seed in 1..60) {
            val random = Random(seed)
            val editor = Editor(plate)
            repeat(50) {
                val id = editor.document.features.random(random).id
                try {
                    editor.change {
                        when (random.nextInt(10)) {
                            0, 1 -> Edits.add(it, FeatureType.entries.random(random), id).document
                            2 -> Edits.delete(it, id)
                            3 -> Edits.move(it, id, random.nextBoolean())
                            4 -> Edits.rename(it, id, "n${random.nextInt(30)}")
                            5 -> Edits.setRoot(it, id)
                            6, 7 -> Edits.setInput(it, id, random.nextInt(it.feature(id)!!.inputs.size + 1), it.features.random(random).id)
                            8 -> Edits.removeInput(it, id, 0)
                            else -> it.feature(id)!!.numbers.randomOrNull(random)
                                ?.let { n -> Edits.setNumber(it, id, n.key, random.nextInt(-2, 40) / 2.0) } ?: it
                        }
                    }
                    applied++
                } catch (e: CadException) {
                    assertEquals(id, e.featureId)
                    refused++
                }
                val d = editor.document
                assertEquals(d, DocumentReader.read(d.toJson()))
                assertTrue("\"later\":{\"keep\":[1,null]}" in d.toJson())
            }
            val last = editor.document
            while (editor.canUndo) editor.undo()
            assertSame(plate, editor.document)
            while (editor.canRedo) editor.redo()
            assertSame(last, editor.document)
            assertNotEquals(plate, last)
        }
        assertTrue(applied > 1000 && refused > 200, "$applied applied, $refused refused")
    }
}
