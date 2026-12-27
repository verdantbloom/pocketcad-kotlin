package bar.verdantbloom.pocketcad.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SketchTest {
    private fun Document.sketch(id: String = "sketch1") = feature(id) as Sketch
    private fun Document.at(id: String) = SketchIndex(sketch()).point(id)
    private fun Document.dof() = SketchSolver.freedom(sketch()).dof
    private fun new() = Edits.create(Edits.newDocument(), Plane.XY, 0.0).document
    private fun Document.with(type: ConstraintType, vararg refs: String) = SketchEdits.addConstraint(this, "sketch1", type, refs.toList()).document
    private fun Document.value(type: ConstraintType, v: Double, vararg refs: String): Document {
        val k = SketchEdits.addConstraint(this, "sketch1", type, refs.toList())
        return SketchEdits.setValue(k.document, "sketch1", k.id, v)
    }

    /** From the origin to about (40, 30): points origin, p1 (40,30), p2 (40,0), p3 (0,30); lines l1..l4. */
    private fun rectangle() = SketchEdits.addRectangle(new(), "sketch1", Spot.On("origin"), Spot.At(40.0, 30.0), false).document

    private fun plate(): Document {
        var d = rectangle().value(ConstraintType.DISTANCE, 50.0, "origin", "p2")
        d = d.value(ConstraintType.DISTANCE, 20.0, "origin", "p3")
        val c = SketchEdits.addCircle(d, "sketch1", Spot.At(12.0, 9.0), Spot.At(12.0, 14.0), false)
        d = c.document
        return d
    }

    @Test fun aRectangleWithAHoleIsConstrainedStepByStep() {
        var d = rectangle()
        assertEquals(2, d.dof(), "width and height")
        d = plate()
        assertEquals(Vec2(50.0, 20.0), d.at("p1"))
        assertEquals(3, d.dof(), "the hole's place and radius")
        d = d.value(ConstraintType.DISTANCE_X, 15.0, "origin", "p4").value(ConstraintType.DISTANCE_Y, 10.0, "origin", "p4")
        d = d.value(ConstraintType.RADIUS, 4.0, "c1")
        val f = SketchSolver.freedom(d.sketch())
        assertEquals(0, f.dof)
        assertEquals(emptySet(), f.redundant)
        assertTrue(f.isSolved)
        assertEquals(Vec2(15.0, 10.0), d.at("p4"))
        assertEquals(d, DocumentReader.read(d.toJson()))
        val regions = Profiles.regions(d.sketch())
        assertEquals(1, regions.size)
        assertEquals(1, regions[0].holes.size)
        assertEquals(1000.0, Profiles.area(regions[0].outline), 1e-9)
    }

    @Test fun conflictsAndRepeatsAreNamed() {
        val d = plate()
        val before = d.toJson()
        val fixed = d.sketch().constraints.first { it.type == ConstraintType.DISTANCE }
        val e = assertFailsWith<SketchConflict> {
            val k = SketchEdits.addConstraint(d, "sketch1", ConstraintType.DISTANCE_X, listOf("p3", "p1"))
            SketchEdits.setValue(k.document, "sketch1", k.id, 70.0)
        }
        assertTrue(fixed.id in e.conflicting, "${e.conflicting}")
        assertEquals(before, d.toJson())
        val twice = d.with(ConstraintType.PARALLEL, "l1", "l3")
        val f = SketchSolver.freedom(twice.sketch())
        assertTrue(twice.sketch().constraints.last().id in f.redundant)
        assertEquals(d.dof(), f.dof)
        val reference = SketchEdits.setDriving(twice, "sketch1", twice.sketch().constraints.last().id, false)
        assertEquals(emptySet(), SketchSolver.freedom(reference.sketch()).redundant)
    }

    @Test fun draggingFollowsTheFingerAsFarAsItCan() {
        val d = rectangle()
        val free = SketchEdits.movePoint(d, "sketch1", "p1", Vec2(55.0, 12.0))
        assertEquals(55.0, free.at("p1").x, 1e-6)
        assertEquals(12.0, free.at("p3").y, 1e-6)
        assertEquals(Vec2(0.0, 0.0), free.at("origin"))
        val held = d.value(ConstraintType.DISTANCE, 40.0, "origin", "p2")
        val moved = SketchEdits.movePoint(held, "sketch1", "p1", Vec2(80.0, 12.0))
        assertEquals(40.0, moved.at("p1").x, 1e-7)
        assertEquals(12.0, moved.at("p1").y, 1e-6)
        val origin = SketchEdits.movePoint(d, "sketch1", "origin", Vec2(-5.0, 2.0))
        assertEquals(Vec2(-5.0, 2.0), origin.at("origin"), "a fixed point goes where it is put")
        assertEquals(2.0, origin.at("p2").y, 1e-9)
        assertTrue(SketchSolver.freedom(origin.sketch()).isSolved)
    }

    /** Every constraint type and form: the derivatives agree with differences of the residuals. */
    @Test fun derivativesAreExact() {
        val random = Random(7)
        var checked = 0
        for (type in ConstraintType.entries) for (form in type.forms) for (arcs in listOf(false, true)) repeat(6) {
            fun v() = random.nextDouble(-20.0, 20.0)
            val entities = ArrayList<Entity>()
            fun point(x: Double, y: Double) = "p${entities.size}".also { entities += PointEntity(it, x, y) }
            val refs = ArrayList<String>()
            for (kind in form) when (kind) {
                EntityKind.POINT -> refs += if (type == ConstraintType.TANGENT) entities.last { it.ends.isNotEmpty() }.ends[0] else point(v(), v())
                EntityKind.LINE -> {
                    val a = point(v(), v())
                    entities += LineEntity("l${entities.size}", a, point(v(), v())).also { refs += it.id }
                }
                EntityKind.CURVE -> {
                    val x = v()
                    val y = v()
                    val r = random.nextDouble(1.0, 9.0)
                    val c = point(x, y)
                    // The third ref of a tangent has to be the end of an arc or a line.
                    entities += if (arcs || form.size == 3 && form[0] == EntityKind.CURVE) {
                        ArcEntity("a${entities.size}", c, point(x + r, y), point(x, y + r), 4)
                    } else {
                        CircleEntity("c${entities.size}", c, r, 8)
                    }.also { refs += it.id }
                }
            }
            val value = if (type.value == ValueRule.NONE) null else 3.0
            val system = SketchSystem(Sketch("s", Plane.XY, 0.0, entities, listOf(Constraint("k", type, type.word, refs, value))))
            for (part in system.partition()) {
                val columns = Array(part.unknowns.size) { DoubleArray(part.rowCount) }
                val r = DoubleArray(part.rowCount)
                // Away from the start, where `fix` is not zero either.
                val q = DoubleArray(system.start.size) { system.start[it] + random.nextDouble(-0.1, 0.1) }
                system.evaluate(part, q, r, columns)
                for ((i, u) in part.unknowns.withIndex()) {
                    val high = DoubleArray(part.rowCount)
                    val low = DoubleArray(part.rowCount)
                    val h = 1e-5
                    system.evaluate(part, q.copyOf().also { it[u] += h }, high, null)
                    system.evaluate(part, q.copyOf().also { it[u] -= h }, low, null)
                    for (row in r.indices) {
                        assertEquals((high[row] - low[row]) / (2 * h), columns[i][row], 1e-5, "$type $form row $row unknown $u")
                        checked++
                    }
                }
            }
        }
        assertTrue(checked > 2000)
    }

    /** A chain of steps with 100 constraints and more, dragged at its far end. */
    @Test fun aLargeSketchStaysLive() {
        val entities = ArrayList<Entity>(listOf(PointEntity("p0", 0.0, 0.0)))
        val constraints = arrayListOf(Constraint("f", ConstraintType.FIX, "fix", listOf("p0")))
        val steps = 60
        for (i in 1..steps) {
            entities += PointEntity("p$i", 5.0 * ((i + 1) / 2), 5.0 * (i / 2))
            entities += LineEntity("l$i", "p${i - 1}", "p$i")
            val level = if (i % 2 == 1) ConstraintType.HORIZONTAL else ConstraintType.VERTICAL
            constraints += Constraint("k$i", level, level.word, listOf("l$i"))
            if (i > 2) constraints += Constraint("e$i", ConstraintType.EQUAL, "equal", listOf("l${i - 2}", "l$i"))
        }
        val s = Sketch("s", Plane.XY, 0.0, entities, constraints)
        assertEquals(2, SketchSolver.freedom(s).dof)
        var last = s
        val times = List(12) { n ->
            val start = System.nanoTime()
            last = assertIs<Solution.Solved>(SketchSolver.solve(last, listOf(Pull("p$steps", 'x', 150.0 + n), Pull("p$steps", 'y', 150.0 - n)))).sketch
            (System.nanoTime() - start) / 1e6
        }
        println("Dragging ${constraints.size} constraints, ${2 * steps + 2} unknowns: ${"%.1f".format(times.sorted()[6])} ms in the middle, ${"%.1f".format(times.max())} ms at most")
        assertEquals(161.0, SketchIndex(last).point("p$steps").x, 1e-3)
    }

    @Test fun aSolvedStartNeverMoves() {
        val s = plate().sketch()
        assertSame(s, assertIs<Solution.Solved>(SketchSolver.solve(s)).sketch)
    }

    @Test fun holesAreTriangulated() {
        for (seed in 1..200) {
            val random = Random(seed)
            fun blob(x: Double, y: Double, r: Double, n: Int) = List(n) { k ->
                val a = 2 * PI * k / n
                val at = r * random.nextDouble(0.5, 1.0)
                Vec2(x + at * cos(a), y + at * sin(a))
            }
            val outline = if (seed % 2 == 0) listOf(Vec2(0.0, 0.0), Vec2(40.0, 0.0), Vec2(40.0, 40.0), Vec2(0.0, 40.0)) else blob(20.0, 20.0, 80.0, 12)
            val holes = (0 until 16).filter { random.nextInt(3) > 0 }.map { blob(5.0 + it % 4 * 10, 5.0 + it / 4 * 10, 4.9, random.nextInt(3, 9)) }
                .filter { h -> seed % 2 == 0 || h.all { (it.x - 20) * (it.x - 20) + (it.y - 20) * (it.y - 20) < 36 * 36 } }
            val p = outline + holes.flatten()
            val t = Polygons.triangulate(outline, holes)
            assertEquals(p.size + 2 * holes.size - 2, t.size / 3, "seed $seed")
            var area = 0.0
            for (i in t.indices step 3) {
                assertTrue(Polygons.orient(p[t[i]], p[t[i + 1]], p[t[i + 2]]) > 0)
                area += Profiles.area(listOf(p[t[i]], p[t[i + 1]], p[t[i + 2]]))
            }
            assertEquals(Profiles.area(outline) - holes.sumOf { Profiles.area(it) }, area, 1e-8, "seed $seed")
        }
    }

    @Test fun drawing() {
        var d = new()
        val line = SketchEdits.addLine(d, "sketch1", Spot.On("origin"), Spot.At(30.0, 0.0), ConstraintType.HORIZONTAL, false)
        val next = SketchEdits.addLine(line.document, "sketch1", Spot.On(line.id), Spot.At(30.0, 20.0), ConstraintType.VERTICAL, true)
        d = SketchEdits.addLine(next.document, "sketch1", Spot.On(next.id), Spot.On("origin"), null, false).document
        assertEquals(listOf(false, true, false), d.sketch().entities.filterIsInstance<LineEntity>().map { it.construction })
        assertEquals(2, d.dof())
        d = SketchEdits.setConstruction(d, "sketch1", listOf("l2", "p1"), false)
        assertTrue("construction" !in d.toJson())
        assertEquals(1, Profiles.regions(d.sketch()).size)
        val c = SketchEdits.addPoint(d, "sketch1", Spot.At(50.0, 50.0))
        val s = SketchEdits.addPoint(c.document, "sketch1", Spot.At(60.0, 50.0))
        val arc = SketchEdits.addArc(s.document, "sketch1", Spot.On(c.id), Spot.On(s.id), Spot.At(50.0, 70.0), false)
        val a = SketchIndex(arc.document.sketch())[arc.id] as ArcEntity
        assertEquals(s.id, a.start, "a quarter turn to the left")
        assertEquals(Vec2(50.0, 60.0), arc.document.at(a.end))
        assertEquals(8, a.segments)
        val clockwise = SketchEdits.addArc(s.document, "sketch1", Spot.On(c.id), Spot.On(s.id), Spot.At(50.0, 30.0), false)
        assertEquals(s.id, (SketchIndex(clockwise.document.sketch())[clockwise.id] as ArcEntity).end, "ends trade places, so it stays short")
        val on = SketchEdits.addArc(s.document, "sketch1", Spot.On(c.id), Spot.On(s.id), Spot.On("p2"), false).document
        assertTrue(SketchSolver.freedom(on.sketch()).isSolved)
        assertFailsWith<CadException> { SketchEdits.addCircle(d, "sketch1", Spot.On("origin"), Spot.At(0.0, 0.0), false) }
        assertFailsWith<CadException> { SketchEdits.addLine(d, "sketch1", Spot.On("origin"), Spot.On("origin"), null, false) }
        assertFailsWith<CadException> { SketchEdits.addRectangle(d, "sketch1", Spot.On("origin"), Spot.At(5.0, 0.0), false) }
    }

    @Test fun deletingTakesWhatCannotStay() {
        val d = plate()
        val noCorner = SketchEdits.delete(d, "sketch1", listOf("p1")).sketch()
        assertTrue(noCorner.entities.none { it.id in listOf("p1", "l2", "l3") })
        assertTrue(noCorner.constraints.all { k -> k.refs.all { r -> noCorner.entities.any { it.id == r } } })
        val noCircle = SketchEdits.delete(d, "sketch1", listOf("c1")).sketch()
        assertTrue(noCircle.entities.none { it.id == "p4" }, "its centre goes too")
        assertTrue(noCircle.entities.any { it.id == "origin" })
    }

    @Test fun unknownConstraintsLockTheirSketchOnly() {
        val top = plate()
        val odd = DocumentReader.read(top.toJson().replaceFirst("\"constraints\":[", "\"constraints\":[{\"id\":\"odd\",\"type\":\"braid\",\"refs\":7,\"n\":[1]},"))
        assertEquals(1, odd.sketch().unknownConstraints.size)
        for (edit in listOf<() -> Unit>(
            { SketchEdits.addPoint(odd, "sketch1", Spot.At(1.0, 1.0)) },
            { SketchEdits.movePoint(odd, "sketch1", "p1", Vec2(1.0, 1.0)) },
            { SketchEdits.delete(odd, "sketch1", listOf("c1")) },
            { SketchEdits.delete(odd, "sketch1", listOf("c1", "odd")) },
        )) assertTrue("does not know" in assertFailsWith<CadException> { edit() }.message!!)
        val more = Edits.setNumber(odd, "box1", NumberKey("x"), 3.0)
        assertTrue("{\"id\":\"odd\",\"type\":\"braid\",\"refs\":7,\"n\":[1]}" in more.toJson())
        assertEquals(top.toJson(), SketchEdits.delete(odd, "sketch1", listOf("odd")).toJson())
    }

    @Test fun theLowestVersionIsWritten() {
        val one = Edits.newDocument()
        val two = new()
        assertEquals(2, two.version)
        assertTrue(two.toJson().startsWith("""{"format":"pocketcad","version":2,"requires":["sketch"],"""))
        assertEquals(one.toJson(), Edits.delete(two, "sketch1").toJson())
        val box = """"features":[{"id":"a","type":"box","x":1,"y":2,"z":3%s}],"root":"a""""
        fun written(top: String, field: String = "") = DocumentReader.read("""{"format":"pocketcad",$top${box.format(field)}}""")
        assertEquals(1, written(""""version":2,"requires":["sketch"],""").version)
        assertTrue("requires" !in written(""""version":2,"requires":[],""").toJson())
        for (kept in listOf(written(""""version":2,"ext":{"x":1},"""), written(""""version":2,""", ""","label":"L""""))) {
            assertTrue("\"version\":2" in kept.toJson())
            assertEquals(2, kept.version)
        }
        assertEquals("""{"format":"pocketcad","version":1,"requires":"mine",${box.format("")}}""", written(""""version":1,"requires":"mine",""").toJson())
    }

    @Test fun errorKindsComeInOrder() {
        fun code(text: String) = assertFailsWith<CadException> { DocumentReader.read(text) }.code
        assertEquals(ErrorCode.INVALID, code("""{"format":"pocketcad","version":3,"requires":["x"]}"""))
        assertEquals(ErrorCode.UNSUPPORTED, code("""{"format":"pocketcad","version":2,"requires":["x"],"features":7}"""))
        assertEquals(ErrorCode.INVALID, code("""{"format":"pocketcad","version":2,"requires":[1,"x"]}"""))
    }

    @Test fun padsAndPockets() {
        val d = plate()
        val pad = Edits.pad(d, "sketch1", 8.0, 0.0, join = false)
        assertEquals(pad.id, pad.document.root)
        val joined = Edits.pad(d, "sketch1", 8.0, 2.0, join = true).document
        assertEquals(listOf("box1", "pad1"), joined.feature(joined.root)!!.inputs)
        val pocket = Edits.pocket(d, "sketch1", 1.0, 5.0)
        assertEquals("pocket1", pocket.document.root)
        assertEquals(listOf("box1", "pocket1-cut"), pocket.document.feature("pocket1")!!.inputs)
        assertEquals("pocket2", Edits.pocket(pocket.document, "sketch1", 1.0, 5.0).id)
        assertFailsWith<CadException> { Edits.delete(pocket.document, "sketch1") }
        assertFailsWith<CadException> { Edits.setRoot(d, "sketch1") }
        assertEquals(listOf("sketch1"), Edits.inputChoices(pad.document, "pad1"))
        val renamed = Edits.rename(pad.document, "sketch1", "outline")
        assertEquals("outline", (renamed.feature("pad1") as Pad).sketch)
    }

    @Test fun pocketHeights() {
        val s = Sketch("s", Plane.XZ, 10.0, emptyList(), emptyList())
        val box = Bounds(Vec3(-10.0, -10.0, 0.0), Vec3(10.0, 10.0, 20.0))
        assertEquals(1.0 to 5.0, PocketDepth(5.0, through = false, upwards = false).heights(s, box))
        assertEquals(5.0 to 1.0, PocketDepth(5.0, through = false, upwards = true).heights(s, box))
        assertEquals(1.0 to 21.0, PocketDepth(5.0, through = true, upwards = false).heights(s, box))
        assertEquals(-10.0..10.0, Plane.XZ.heights(box))
    }

    @Test fun choicesFitTheSelection() {
        val d = plate()
        for (selected in listOf(listOf("p1"), listOf("p1", "p2"), listOf("l1"), listOf("l1", "l2"), listOf("p4", "l1"), listOf("c1"), listOf("c1", "l1"), listOf("p1", "p4", "l1"))) {
            val choices = Choices.of(d.sketch(), selected)
            assertTrue(choices.isNotEmpty(), "$selected")
            for (c in choices) assertNull(SketchReader.formProblem(c.type, c.refs) { SketchIndex(d.sketch())[it]!! }, "$c")
        }
        val offered = listOf(listOf("p1"), listOf("p1", "p4"), listOf("p1", "p4", "p2"), listOf("l1"), listOf("l1", "l2"), listOf("p4", "l1"), listOf("p1", "p4", "l1"), listOf("c1"), listOf("p1", "c1"), listOf("l1", "c1"))
            .flatMap { Choices.of(rectangleWithCircle(), it) }.map { it.type }.toSet()
        assertEquals(ConstraintType.entries.toSet(), offered)
    }

    private fun rectangleWithCircle(): Sketch {
        val s = plate().sketch()
        return s.copy(constraints = emptyList())
    }

    @Test fun aTangentKnowsWhereItsCurvesMeet() {
        var d = SketchEdits.addLine(new(), "sketch1", Spot.On("origin"), Spot.At(30.0, 0.0), null, false).document
        d = SketchEdits.addPoint(d, "sketch1", Spot.At(30.0, 10.0)).document
        d = SketchEdits.addArc(d, "sketch1", Spot.On("p2"), Spot.On("p1"), Spot.At(40.0, 12.0), false).document
        val t = Choices.of(d.sketch(), listOf("l1", "a1")).single()
        assertEquals(listOf("l1", "a1", "p1"), t.refs)
        val solved = SketchEdits.addConstraint(d, "sketch1", t.type, t.refs).document
        assertTrue(SketchSolver.freedom(solved.sketch()).isSolved)
        // Ends held together by a constraint count as well.
        d = SketchEdits.addPoint(solved, "sketch1", Spot.At(0.0, 40.0)).document
        val end = SketchEdits.addLine(d, "sketch1", Spot.On(d.sketch().entities.last().id), Spot.At(28.0, 1.0), null, false)
        d = end.document.with(ConstraintType.COINCIDENT, "p1", end.id)
        assertEquals(3, Choices.of(d.sketch(), listOf(d.sketch().entities.last { it is LineEntity }.id, "a1")).single().refs.size)
    }

    @Test fun snapping() {
        val s = rectangle().sketch()
        fun snap(x: Double, y: Double, from: Spot? = Spot.On("origin")) = Picking.snap(s, Vec2(x, y), 2.0, 1.0, from, levels = true)
        assertEquals(Spot.On("p1"), snap(39.0, 29.5).spot)
        assertEquals(Snap(Spot.At(17.0, 0.0), Vec2(17.0, 0.0), ConstraintType.HORIZONTAL), snap(17.2, 0.8))
        assertEquals(ConstraintType.VERTICAL, snap(0.6, 11.0).level)
        assertEquals(Vec2(17.0, 9.0), snap(17.2, 8.8).at)
        assertEquals(0.3, Picking.round(0.31, 0.1))
        assertEquals(listOf(0.1, 0.5, 2.0, 20.0), listOf(0.1, 0.3, 1.2, 11.0).map(Picking::gridStep))
        assertEquals("l1", Picking.nearest(s, Vec2(20.0, 0.5), 2.0)?.id)
        assertEquals("origin", Picking.nearest(s, Vec2(1.0, 0.5), 2.0)?.id)
        assertNull(Picking.nearest(s, Vec2(20.0, 15.0), 2.0))
    }

    @Test fun theViewAndTheCameraAgree() {
        val s = rectangle().sketch()
        for (plane in Plane.entries) {
            val on = s.copy(plane = plane, offset = 7.0)
            val view = SketchView.fit(on, null, 400, 700)
            val p = Vec2(13.0, 21.0)
            val at = view.toScreen(p, 400, 700)
            assertEquals(p.x, view.toSketch(at.x, at.y, 400, 700).x, 1e-9)
            val w = plane.place(p.x, p.y, 7.0)
            val m = view.camera(on, 700).clipMatrix(Vec3(0.0, 0.0, 0.0), 1000.0, 400, 700)
            val x = m[0] * w.x + m[4] * w.y + m[8] * w.z + m[12]
            val y = m[1] * w.x + m[5] * w.y + m[9] * w.z + m[13]
            assertEquals(at.x, (x + 1) * 200, 1e-2, "$plane")
            assertEquals(at.y, (1 - y) * 350, 1e-2, "$plane")
            assertEquals(p, plane.flatten(w))
            val zoomed = view.zoom(2.0, at.x, at.y, 400, 700)
            assertTrue(zoomed.toSketch(at.x, at.y, 400, 700).distanceTo(p) < 1e-9)
        }
    }

    @Test fun theOpenSketchIsKept() {
        val open = OpenSketch("sketch1", "LINE", true, listOf(Spot.On("p1"), Spot.At(1.5, -2.0)))
        assertEquals(open, Session.read(Session(new(), null, true, open).write()).sketch)
        assertNull(Session.read(Session(new(), null, true).write()).sketch)
    }

    @Test fun aCircleThroughAPointKeepsIt() {
        val d = SketchEdits.addCircle(rectangle(), "sketch1", Spot.At(20.0, 15.0), Spot.On("p1"), false).document
        assertEquals(25.0, (SketchIndex(d.sketch())["c1"] as CircleEntity).r)
        val moved = SketchEdits.movePoint(d, "sketch1", "p1", Vec2(44.0, 30.0))
        assertTrue(SketchSolver.freedom(moved.sketch()).isSolved)
    }

    @Test fun aRevertedGroupLeavesNoTrace() {
        val editor = Editor(new())
        val first = editor.document
        editor.change("a") { Edits.setName(it, "1") }
        editor.change("a") { Edits.setName(it, "12") }
        editor.revert("a")
        assertSame(first, editor.document)
        assertTrue(!editor.canUndo)
    }

    /** Whatever is drawn, constrained, dragged and deleted: the document is valid, solved and can be undone. */
    @Test fun randomSketching() {
        var done = 0
        var refused = 0
        for (seed in 1..60) {
            val random = Random(seed)
            val editor = Editor(new())
            val first = editor.document
            repeat(40) {
                val s = editor.document.sketch()
                fun v() = random.nextInt(-40, 40) / 2.0
                fun point() = s.entities.filterIsInstance<PointEntity>().randomOrNull(random)?.id ?: "nothing"
                fun spot() = if (random.nextBoolean() || s.entities.isEmpty()) Spot.At(v(), v()) else Spot.On(point())
                val spot = spot()
                val other = spot()
                try {
                    editor.change { d ->
                        when (if (s.entities.isEmpty()) 0 else random.nextInt(11)) {
                            0 -> SketchEdits.addPoint(d, "sketch1", Spot.At(v(), v())).document
                            1 -> SketchEdits.addLine(d, "sketch1", other, spot, null, random.nextBoolean()).document
                            2 -> SketchEdits.addRectangle(d, "sketch1", other, spot, false).document
                            3 -> SketchEdits.addCircle(d, "sketch1", other, spot, false).document
                            4 -> SketchEdits.addArc(d, "sketch1", other, Spot.At(v(), v()), spot, false).document
                            5 -> SketchEdits.movePoint(d, "sketch1", point(), Vec2(v(), v()))
                            6 -> SketchEdits.delete(d, "sketch1", listOf(s.entities.random(random).id))
                            else -> {
                                val c = Choices.of(s, s.entities.shuffled(random).take(random.nextInt(1, 4)).map { it.id }).randomOrNull(random)
                                if (c == null) d else SketchEdits.addConstraint(d, "sketch1", c.type, c.refs).document
                            }
                        }
                    }
                    done++
                } catch (_: CadException) {
                    refused++
                }
                val d = editor.document
                assertEquals(d, DocumentReader.read(d.toJson()))
                val f = SketchSolver.freedom(d.sketch())
                assertTrue(f.isSolved, "seed $seed: ${f.worst} in ${d.toJson()}")
                assertTrue(f.dof >= 0)
            }
            val last = editor.document
            while (editor.canUndo) editor.undo()
            assertSame(first, editor.document)
            while (editor.canRedo) editor.redo()
            assertSame(last, editor.document)
            assertNotEquals(first, last)
        }
        println("Random sketching: $done changes, $refused refused")
        assertTrue(done > 1000)
    }
}
