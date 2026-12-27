package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive

class RimsTest {
    /** Enough for the solids that need no boolean. */
    private object NoKernel : Kernel {
        override fun fromMesh(mesh: Mesh) = error("no kernel here")
        override fun combine(op: BooleanOp, solids: List<KernelSolid>) = error("no kernel here")
    }

    private fun mesh(d: Document, root: String = d.root) = Evaluator(NoKernel).use { it.evaluate(d, root).mesh }

    /** The solid when it needs no kernel, which is all that finding the places asks for here. */
    private fun solids(d: Document): (String) -> Mesh? = { id -> runCatching { mesh(d, id) }.getOrNull() }

    private fun Document.requires() = source["requires"]?.jsonArray?.map { it.jsonPrimitive.content }

    /** A 20 cube, with a sketch of a 10 x 6 rectangle on [offset]. */
    private fun withRectangle(offset: Double): Document {
        val d = Edits.create(Edits.newDocument(), Plane.XY, offset).document
        return SketchEdits.addRectangle(d, "sketch1", Spot.At(-5.0, -3.0), Spot.At(5.0, 3.0), false).document
    }

    private fun places(d: Document, prism: String) = RimPlaces.of(d, solids(d)).filter { it.prism == prism }.associate { it.kind to (it.at to it.obstacle) }

    private fun fault(d: Document) = assertFailsWith<CadException> { mesh(d) }

    @Test fun everyWayOfSavingListsWhatTheFileNeeds() {
        var d = Edits.addRim(Edits.newDocument(), "box1", Place.TOP, RoundShape(2.0, 4)).document
        assertEquals(2, d.version)
        assertEquals(listOf("rims"), d.requires())
        d = Edits.create(d, Plane.XY, 0.0).document
        assertEquals(setOf("sketch", "rims"), d.requires()!!.toSet())
        for (same in listOf(
            Edits.setName(d, "other"), Edits.setNumber(d, "round1", NumberKey("r"), 3.0), Edits.rename(d, "round1", "edge"),
            DocumentReader.read(d.toJson()), Session.read(Session(d, null, true).write()).document,
            SketchEdits.addLine(d, "sketch1", Spot.At(0.0, 0.0), Spot.At(5.0, 0.0), null, false).document,
        )) assertEquals(setOf("sketch", "rims"), same.requires()!!.toSet())
        assertEquals(listOf("rims"), Edits.delete(d, "sketch1").requires())
        assertEquals(listOf("sketch"), Edits.delete(d, "round1").requires())
        val plain = Edits.delete(Edits.delete(d, "round1"), "sketch1")
        assertNull(plain.requires())
        assertEquals(1, plain.version)
        // Another app may have listed more than the file needs.
        val more = DocumentReader.read(d.source.let { it.toString().replace(Regex("\"requires\":\\[[^]]*]"), "\"requires\":[\"rims\",\"sketch\"]") })
        assertEquals(listOf("rims"), Edits.delete(more, "sketch1").requires())
        assertEquals(JsonArray(listOf("rims").map(::JsonPrimitive)), Edits.delete(more, "sketch1").source["requires"])
    }

    @Test fun volumesOfABox() {
        val box = Edits.newDocument()
        // A bevel all round leaves a frustum: h / 3 * (A + B + sqrt(A B)).
        val bevel = Edits.addRim(box, "box1", Place.TOP, BevelShape(2.0, 3.0)).document
        assertEquals(17 * 400 + 3 / 3.0 * (400 + 256 + 320), mesh(bevel).volume, 1e-6)
        // One side is a wedge.
        val side = Edits.addRim(box, "box1", Place.BOTTOM, BevelShape(2.0, 3.0), sides = listOf("x+")).document
        assertEquals(8000 - 20 * 3.0, mesh(side).volume, 1e-6)
        assertTrue(mesh(side).isClosed())
        // Both ends, in one chain.
        val both = Edits.addRim(bevel, "bevel1", Place.BOTTOM, RoundShape(4.0, 6)).document
        assertEquals(listOf("bevel1"), both.feature("round1")!!.inputs)
        assertTrue(mesh(both).isClosed() && mesh(both).volume < mesh(bevel).volume)
    }

    @Test fun faultsAreFoundWhenComputingAndTheFileStaysEditable() {
        val d = Edits.addRim(Edits.newDocument(), "box1", Place.TOP, RoundShape(2.0, 8)).document
        val large = Edits.setNumber(d, "round1", NumberKey("r"), 11.0)
        fault(large).let {
            assertEquals(ErrorCode.RIM, it.code)
            assertEquals("round1", it.featureId)
            assertTrue("does not fit" in it.message!!, it.message)
        }
        assertEquals(large, DocumentReader.read(large.toJson()))
        mesh(Edits.setNumber(large, "round1", NumberKey("r"), 9.0))
        fault(Edits.setNumber(large, "round1", NumberKey("r"), 25.0)).let { assertTrue("20 mm" in it.message!!, it.message) }
        val twice = Edits.addRim(d, "round1", Place.TOP, BevelShape(1.0, 1.0)).document
        assertEquals("bevel1", fault(twice).featureId)
        val together = Edits.addRim(d, "round1", Place.BOTTOM, BevelShape(1.0, 18.0)).document
        assertEquals(ErrorCode.RIM, fault(together).code)
    }

    @Test fun anEdgeThatIsGoneIsAFaultAtTheStepThatNeedsIt() {
        val d = Edits.pad(withRectangle(0.0), "sketch1", 10.0, 0.0, join = false).document
        val line = (d.feature("sketch1") as Sketch).entities.first { it is LineEntity }.id
        val one = Edits.addRim(d, "pad1", Place.TOP, RoundShape(1.0, 4), sides = listOf(line)).document
        mesh(one)
        val without = SketchEdits.setConstruction(one, "sketch1", listOf(line), true)
        assertEquals(ErrorCode.PROFILE, fault(without).code, "the open outline comes first")
        val renamed = DocumentReader.read(one.toJson().replace("\"sides\":[\"$line\"]", "\"sides\":[\"gone\"]"))
        assertEquals(ErrorCode.BROKEN_REF, fault(renamed).code)
        mesh(Edits.setRimEdges(renamed, "round1", null, null))
        assertFailsWith<CadException> { Edits.setRimEdges(one, "round1", null, emptyList()) }
    }

    @Test fun whereAPocketAndABossHaveTheirEdges() {
        // Cut 8 deep from the top face at z = 20.
        var d = Edits.pocket(withRectangle(20.0), "sketch1", 1.0, 8.0).document
        assertEquals(mapOf(RimKind.POCKET_OPENING to (Place.MOUTH to null), RimKind.POCKET_FLOOR to (Place.BOTTOM to null)), places(d, "pocket1-cut"))
        assertEquals(mapOf(RimKind.TOP to (Place.TOP to null), RimKind.BOTTOM to (Place.BOTTOM to null)), places(d, "box1"))
        // Cut upwards from below.
        d = Edits.pocket(withRectangle(0.0), "sketch1", 8.0, 1.0).document
        assertEquals(mapOf(RimKind.POCKET_OPENING to (Place.FOOT to null), RimKind.POCKET_FLOOR to (Place.TOP to null)), places(d, "pocket1-cut"))
        // Right through.
        d = Edits.pocket(withRectangle(20.0), "sketch1", 1.0, 21.0).document
        assertEquals(RimObstacle.NO_FLOOR, places(d, "pocket1-cut").getValue(RimKind.POCKET_FLOOR).second)
        // A sketch in the middle of the solid is not where the opening is.
        d = Edits.pocket(withRectangle(10.0), "sketch1", 11.0, 2.0).document
        assertEquals(RimObstacle.OPENING_NOT_ON_SKETCH, places(d, "pocket1-cut").getValue(RimKind.POCKET_OPENING).second)
        // A boss on top, whose lower end is hidden.
        d = Edits.pad(withRectangle(20.0), "sketch1", 5.0, 0.0, join = true).document
        assertEquals(mapOf(RimKind.BOSS_FOOT to (Place.FOOT to null), RimKind.TOP to (Place.TOP to null)), places(d, "pad1"))
        // Cylinders have no plane to measure an opening from.
        d = Edits.add(Edits.newDocument(), FeatureType.CYLINDER).document
        d = Edits.add(d, FeatureType.SUBTRACT).document
        assertEquals(RimObstacle.NOT_A_PAD, places(d, "cylinder1").getValue(RimKind.POCKET_OPENING).second)
    }

    @Test fun theStepGoesOnThePadBeforeTheCut() {
        val d = Edits.pocket(withRectangle(20.0), "sketch1", 1.0, 8.0).document
        val opening = RimPlaces.of(d, solids(d)).first { it.kind == RimKind.POCKET_OPENING }
        assertTrue(opening.lines.single().points.all { abs(it.z - 20) < 1e-9 })
        val rounded = Edits.addRim(d, opening.on, opening.at, RoundShape(1.0, 4))
        assertEquals(listOf("box1", "round1"), rounded.document.feature("pocket1")!!.inputs)
        assertEquals("pocket1", rounded.document.root)
        assertEquals(listOf("box1", "sketch1", "pocket1-cut", "round1", "pocket1"), rounded.document.features.map { it.id })
        val again = places(rounded.document, "pocket1-cut")
        assertEquals(RimObstacle.TAKEN, again.getValue(RimKind.POCKET_OPENING).second)
        assertNull(again.getValue(RimKind.POCKET_FLOOR).second)
        assertEquals(d.features, Edits.delete(rounded.document, "round1").features, "without it the cut goes on with the pad")
    }

    @Test fun edgesFollowTheMovesOfTheirSolid() {
        var d = Edits.add(Edits.newDocument(), FeatureType.TRANSFORM).document
        d = Edits.setNumber(d, "transform1", NumberKey("translate", 0), 100.0)
        val top = RimPlaces.of(d, solids(d)).first { it.kind == RimKind.TOP }
        assertEquals("box1", top.on)
        assertEquals(listOf(90.0, 110.0, 110.0, 90.0), top.lines.single().points.map { it.x })
        assertEquals(listOf("round1"), Edits.addRim(d, top.on, top.at, RoundShape(1.0, 4)).document.feature("transform1")!!.inputs)
    }

    @Test fun edgesAreFoundUnderAFinger() {
        val d = Edits.newDocument()
        val places = RimPlaces.of(d, solids(d))
        val camera = OrbitCamera(yaw = -90.0, pitch = 30.0).fit(mesh(d).bounds, 400, 400)
        fun hit(p: Vec3): RimPlaces.Hit? = camera.project(p, 400, 400).let { RimPlaces.nearest(places, mesh(d), camera, 400, 400, it.x, it.y + 2, 24.0) }
        hit(Vec3(0.0, -10.0, 20.0))!!.let { assertEquals(Place.TOP to "y-", it.place.at to it.side) }
        hit(Vec3(0.0, -10.0, 0.0))!!.let { assertEquals(Place.BOTTOM to "y-", it.place.at to it.side) }
        assertNull(hit(Vec3(0.0, -10.0, 10.0)), "the edges behind this face are hidden")
        assertEquals("y+", hit(Vec3(0.0, 10.0, 20.0))!!.side)
    }

    @Test fun insideAndOutside() {
        val box = mesh(Edits.newDocument())
        for ((p, inside) in listOf(Vec3(0.0, 0.0, 10.0) to true, Vec3(9.9, -9.9, 0.1) to true, Vec3(0.0, 0.0, 20.1) to false, Vec3(10.1, 0.0, 5.0) to false)) {
            assertEquals(inside, box.contains(p), "$p")
        }
    }

    @Test fun cornersOfASketch() {
        val d = withRectangle(0.0)
        val s = d.feature("sketch1") as Sketch
        val lines = s.entities.filterIsInstance<LineEntity>()
        val corner = lines[0].ends.first(lines[1].ends::contains)
        assertEquals(setOf(lines[0].id, lines[1].id), Corners.lines(s, listOf(corner))!!.toList().toSet())
        assertEquals(lines[0].id to lines[1].id, Corners.lines(s, listOf(lines[0].id, lines[1].id)))
        assertNull(Corners.lines(s, listOf(Edits.ORIGIN)))
        val before = SketchSolver.freedom(s)
        val done = SketchEdits.addCorner(d, "sketch1", lines[0].id, lines[1].id, Fillet(2.0, 8))
        val rounded = done.document.feature("sketch1") as Sketch
        assertEquals(before.dof, SketchSolver.freedom(rounded).dof)
        for (e in s.entities.filterIsInstance<PointEntity>()) assertEquals(e, rounded.entities.first { it.id == e.id })
        val padded = Edits.pad(done.document, "sketch1", 10.0, 0.0, join = false).document
        val straight = Edits.pad(d, "sketch1", 10.0, 0.0, join = false).document
        assertTrue(mesh(padded).volume < mesh(straight).volume && mesh(padded).isClosed())
        assertEquals("size", assertFailsWith<CornerRefused> { SketchEdits.addCorner(d, "sketch1", lines[0].id, lines[1].id, Fillet(6.0, 8)) }.reason)
    }
}
