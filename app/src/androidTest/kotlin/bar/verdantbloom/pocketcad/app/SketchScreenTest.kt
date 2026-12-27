package bar.verdantbloom.pocketcad.app

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.view.WindowInsets
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.intl.LocaleList
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.core.ArcEntity
import bar.verdantbloom.pocketcad.core.Area
import bar.verdantbloom.pocketcad.core.CircleEntity
import bar.verdantbloom.pocketcad.core.ConstraintType
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.LineEntity
import bar.verdantbloom.pocketcad.core.PointEntity
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.SketchView
import bar.verdantbloom.pocketcad.core.Vec2
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Draws, constrains and pads with real touches on the real screen. */
@RunWith(AndroidJUnit4::class)
class SketchScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var model: ModelViewModel
    private val state get() = model.state.value
    private val open get() = state.sketching!!
    private val sketch get() = state.document.feature("sketch1") as Sketch

    @Before fun start() {
        assumeFalse("the device is locked", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        forgetWork(context)
        launch()
    }

    @After fun close() {
        scenario?.close()
        forgetWork(context)
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java).onActivity { model = ViewModelProvider(it)[ModelViewModel::class.java] }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.waitUntil(60_000) {
            state.run {
                !opening && !busy && (sketching == null || model.sketchView != null && sketching!!.preview == null && sketching!!.measured === document.feature(sketching!!.id))
            }
        }
        compose.waitForIdle()
    }

    private fun waitUntilStill(top: () -> Float?) {
        var last = top()
        var since = System.nanoTime()
        compose.waitUntil(60_000) {
            val now = top()
            if (now == null || now != last) since = System.nanoTime()
            last = now
            System.nanoTime() - since > 500_000_000
        }
    }

    private fun press(text: String, scroll: Boolean = false) {
        if (scroll) compose.onNodeWithText(text).performScrollTo()
        waitUntilStill { compose.onAllNodesWithText(text).fetchSemanticsNodes().firstOrNull()?.boundsInWindow?.top }
        compose.onAllNodesWithText(text).onLast().performClick()
        settle()
    }

    private fun menu(item: String) {
        press("Menu")
        press(item)
    }

    private val canvas get() = compose.onNodeWithContentDescription("Drawing.", substring = true)

    private fun touch(gesture: TouchInjectionScope.(at: (Double, Double) -> Offset) -> Unit) {
        waitUntilStill { canvas.fetchSemanticsNode().boundsInWindow.bottom }
        canvas.performTouchInput {
            gesture { x, y -> model.sketchView!!.toScreen(Vec2(x, y), width, height).let { Offset(it.x.toFloat(), it.y.toFloat()) } }
        }
        settle()
    }

    /** Shows [width] mm across, or more where the drawing is not high enough for 45 mm. */
    private fun look(middle: Vec2, width: Double) {
        settle()
        val size = canvas.fetchSemanticsNode().size
        compose.runOnIdle { model.sketchView = SketchView(middle, maxOf(width / size.width, 45.0 / size.height)) }
        settle()
    }

    private fun tap(x: Double, y: Double) = touch { at -> click(at(x, y)) }

    private fun tool(name: String) = press(name, scroll = true)

    private fun type(field: String, text: String) {
        val node = compose.onNode(hasContentDescription(field) and hasSetTextAction())
        node.performScrollTo()
        node.performTextReplacement(text)
        settle()
    }

    private fun shows(text: String) = compose.waitUntil(60_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun screenshot(name: String) {
        settle()
        screenshotNow(name)
    }

    private fun screenshotNow(name: String) {
        compose.waitForIdle()
        Thread.sleep(1_000)
        File(context.cacheDir, "$name.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private val volume get() = state.mesh!!.volume
    private val dof get() = open.freedom!!.dof
    private fun circleArea(r: Double, n: Int) = n / 2.0 * r * r * sin(2 * PI / n)
    private fun of(type: ConstraintType) = sketch.constraints.last { it.type == type }

    private fun newSketch(plane: String? = null) {
        menu("New part")
        press("Add")
        press("Sketch")
        if (plane != null) press(plane)
        screenshot("sketch-new")
        press("Draw")
        assertEquals("sketch1", open.id)
        // A view with a known scale: one step of the grid is never more than 1 mm here.
        look(Vec2(18.0, 10.0), 60.0)
        settle()
    }

    /** Selects with taps, adds one constraint and types its size. */
    private fun dimension(name: String, value: String?, vararg at: Pair<Double, Double>) {
        for ((x, y) in at) tap(x, y)
        press(name, scroll = true)
        if (value != null) type(name, value)
        assertNull(state.refusal)
        press("Clear")
    }

    /** 40 x 25 with a hole of radius 5 at (12, 10), with nothing left to move. */
    private fun drawPlate() {
        tool("Rectangle")
        tap(0.0, 0.0)
        tap(30.0, 20.0)
        assertEquals(4, sketch.entities.filterIsInstance<LineEntity>().size)
        tool("Circle")
        tap(10.0, 10.0)
        tap(14.0, 10.0)
        assertEquals(4.0, sketch.entities.filterIsInstance<CircleEntity>().single().r, 0.0)
        assertEquals("two for the corner, two for the centre, one for the radius", 5, dof)
        tool("Select")
        dimension("Distance X", "40", 0.0 to 0.0, 30.0 to 20.0)
        dimension("Distance Y", "25", 0.0 to 0.0, 40.0 to 20.0)
        dimension("Distance X", "12", 0.0 to 0.0, 10.0 to 10.0)
        dimension("Distance Y", null, 0.0 to 0.0, 12.0 to 10.0)
        dimension("Diameter", "10", 12.0 to 14.0)
        assertEquals(0, dof)
        shows("Fully constrained: nothing can move")
    }

    @Test fun aPlateIsDrawnConstrainedPaddedChangedPocketedAndOpenedAgain() {
        newSketch()
        drawPlate()
        screenshot("sketch-constrained")
        press("Done")
        screenshot("sketch-make")
        press("OK")
        assertNull(state.sketching)
        assertEquals("pad1", state.document.root)
        val n = sketch.entities.filterIsInstance<CircleEntity>().single().segments
        val plate = (40 * 25 - circleArea(5.0, n)) * 10
        assertEquals(plate, volume, 1e-3)
        screenshot("sketch-pad")

        // Another width in the earlier sketch rebuilds the solid.
        model.run { compose.runOnIdle { select("sketch1") } }
        press("Edit drawing")
        val width = of(ConstraintType.DISTANCE_X).let { _ -> sketch.constraints.first { it.type == ConstraintType.DISTANCE_X } }
        compose.runOnIdle { model.pickConstraint(width.id) }
        settle()
        type("Distance X", "50")
        assertEquals(plate + 10 * 25 * 10, volume, 1e-3)
        assertEquals(0, dof)
        press("Done")

        // A pocket 4 deep from the top.
        press("‹ Features")
        press("Add")
        press("Sketch")
        press("At the end of the solid (10)")
        press("Draw")
        look(Vec2(28.0, 10.0), 58.0)
        tool("Rectangle")
        tap(25.0, 5.0)
        tap(35.0, 15.0)
        screenshot("sketch-on-solid")
        press("Done")
        press("Pocket: cut out of the result")
        type("Depth", "4")
        screenshot("sketch-pocket-dialog")
        press("OK")
        assertEquals("pocket1", state.document.root)
        val pocketed = plate + 2500 - 10 * 10 * 4
        assertEquals(pocketed, volume, 1e-3)
        screenshot("sketch-pocket")
        val done = state.document

        press("Undo")
        assertEquals("pad and subtract are one step", "pad1", state.document.root)
        assertEquals(plate + 2500, volume, 1e-3)
        press("Redo")
        assertEquals(done, state.document)
        assertEquals(pocketed, volume, 1e-3)

        val file = File(context.cacheDir, "sketch-test.pcad").also { it.delete() }
        compose.runOnIdle { model.saveAs(Uri.fromFile(file)) }
        compose.waitUntil(60_000) { !state.changed }
        assertTrue("\"version\"\\s*:\\s*2".toRegex() in file.readText())
        menu("New part")
        compose.runOnIdle { model.openFile(Uri.fromFile(file)) }
        compose.waitUntil(60_000) { state.document.root == "pocket1" }
        settle()
        assertEquals(done, state.document)
        assertEquals(done, DocumentReader.read(file.readText()))
        assertEquals(pocketed, volume, 1e-3)
        file.delete()
    }

    /** Everything that is drawn is inside the drawing, no two texts meet, and nothing else lies over it. */
    private fun nothingIsCovered(vararg status: String) {
        waitUntilStill { canvas.fetchSemanticsNode().boundsInWindow.bottom }
        val area = canvas.fetchSemanticsNode().boundsInWindow
        // The texts of the panel do not reach the drawing either.
        val names = status.toList() + listOf("Select", "Line", "Undo", "Fit", "Menu", "Done")
        for (name in names) for (node in compose.onAllNodesWithText(name, substring = name in status).fetchSemanticsNodes()) {
            assertFalse("\"$name\" lies over the drawing", node.boundsInWindow.overlaps(area))
        }
        scenario!!.onActivity {
            val bars = it.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.systemBars())
            assertTrue("the status bar lies over the drawing", area.top >= bars.top)
            assertTrue("the navigation bar lies over the drawing", area.bottom <= it.window.decorView.height - bars.bottom)
        }
        val view = model.sketchView!!
        val measurer = TextMeasurer(createFontFamilyResolver(scenarioContext), LocaleList("en"), Density(scenarioContext), LayoutDirection.Ltr)
        val labels = labelsOf(sketch, measurer, Density(scenarioContext)).place(sketch, view.scale)
        assertEquals(sketch.constraints.size, labels.size)
        val origin = view.toScreen(Vec2(0.0, 0.0), area.width.toInt(), area.height.toInt())
        val inside = Area(-origin.x, -origin.y, area.width - origin.x, area.height - origin.y)
        for ((i, l) in labels.withIndex()) {
            assertTrue("${l.constraint} is cut off", l.extent in inside)
            for (o in labels.drop(i + 1)) assertFalse("${l.constraint} and ${o.constraint} overlap", l.box.meets(o.box))
        }
        for (p in sketch.entities.filterIsInstance<PointEntity>()) {
            assertTrue(view.toScreen(p.at, area.width.toInt(), area.height.toInt()).let { it.x in 0.0..area.width.toDouble() && it.y in 0.0..area.height.toDouble() })
        }
    }

    private val scenarioContext: Context get() {
        lateinit var c: Context
        scenario!!.onActivity { c = it }
        return c
    }

    @Test fun nothingCoversTheDrawingAfterFit() {
        newSketch()
        drawPlate()
        press("Fit")
        nothingIsCovered("Fully constrained")
        screenshot("sketch-fit")
        // The longest status there is: a refusal and what stands in the way.
        compose.runOnIdle { model.pick(sketch.entities.filterIsInstance<LineEntity>()[1].id) }
        settle()
        press("Horizontal", scroll = true)
        shows("In the way:")
        press("Fit")
        nothingIsCovered("Fully constrained", "Nothing was changed", "In the way:")
        screenshot("sketch-fit-refusal")
    }

    @Test fun manyDimensionsFromOneCornerStayReadable() {
        val points = listOf("p1" to (10 to 8), "p2" to (20 to 16), "p3" to (30 to 24), "p4" to (40 to 30))
        val entities = points.joinToString("") { (id, p) -> """{"id":"$id","type":"point","x":${p.first},"y":${p.second}},""" }
        val sizes = points.joinToString("") { (id, p) ->
            """{"id":"x$id","type":"distance_x","refs":["o","$id"],"value":${p.first}},{"id":"y$id","type":"distance_y","refs":["o","$id"],"value":${p.second}},"""
        }
        val text = """{"format":"pocketcad","version":2,"name":"n","requires":["sketch"],"features":[{"id":"box1","type":"box","x":1,"y":1,"z":1},
            {"id":"sketch1","type":"sketch","plane":"XY","entities":[{"id":"o","type":"point","x":0,"y":0},$entities{"id":"p5","type":"point","x":40,"y":0},
            {"id":"l1","type":"line","a":"o","b":"p5"},{"id":"l2","type":"line","a":"p5","b":"p4"},{"id":"l3","type":"line","a":"o","b":"p4"}],
            "constraints":[$sizes{"id":"h","type":"horizontal","refs":["l1"]},{"id":"v","type":"vertical","refs":["l2"]},{"id":"f","type":"fix","refs":["o"]}]}],"root":"box1"}"""
        compose.runOnIdle { model.openText(text) }
        compose.waitUntil(60_000) { state.error != null || state.document.name == "n" }
        assertNull(state.error, state.error)
        settle()
        compose.runOnIdle { model.openSketch("sketch1") }
        settle()
        press("Fit")
        nothingIsCovered("Fully constrained")
        screenshot("sketch-crowded")
    }

    @Test fun workInTheMiddleOfASketchComesBack() {
        newSketch()
        tool("Line")
        press("Construction")
        tap(5.0, 5.0)
        tap(20.0, 5.0)
        tap(20.0, 15.0)
        val before = state
        assertEquals(2, sketch.entities.filterIsInstance<LineEntity>().count { it.construction })
        assertEquals(1, open.placed.size)
        Thread.sleep(3_000) // longer than the autosave waits
        scenario!!.close()
        launch()
        assertEquals(before.document, state.document)
        assertEquals(Tool.LINE, open.tool)
        assertEquals(before.sketching!!.placed, open.placed)
        assertTrue(open.construction)
        look(Vec2(18.0, 10.0), 60.0)
        tap(5.0, 5.0)
        assertEquals("the chain goes on and closes", 3, sketch.entities.filterIsInstance<LineEntity>().size)
        assertEquals(emptyList<Any>(), open.placed)
        scenario!!.recreate()
        settle()
        assertEquals("sketch1", open.id)
    }

    @Test fun undoTakesBackOneLineAndThenOnePlace() {
        newSketch()
        val empty = state.document
        tool("Line")
        tap(5.0, 5.0)
        tap(20.0, 5.0)
        val one = state.document
        tap(20.0, 15.0)
        press("Undo")
        assertEquals(one, state.document)
        assertEquals("the chain is back at its corner", 1, open.placed.size)
        press("Undo")
        assertEquals(empty, state.document)
        assertEquals("and at its start", 1, open.placed.size)
        press("Undo")
        assertEquals(0, open.placed.size)
        press("Redo")
        assertEquals(one, state.document)
        press("Undo")
        press("Undo")
        press("Undo")
        assertNull("the sketch itself was taken back", state.sketching)
    }

    @Test fun draggingSolvesAndKeepsWhatIsConstrained() {
        newSketch()
        tool("Rectangle")
        tap(0.0, 0.0)
        tap(30.0, 20.0)
        tool("Select")
        dimension("Distance X", "30", 0.0 to 0.0, 30.0 to 20.0)
        val before = state.document
        waitUntilStill { canvas.fetchSemanticsNode().boundsInWindow.bottom }
        canvas.performTouchInput {
            fun at(x: Double, y: Double) = model.sketchView!!.toScreen(Vec2(x, y), width, height).let { Offset(it.x.toFloat(), it.y.toFloat()) }
            down(at(30.0, 20.0))
            for (i in 1..10) moveTo(at(30.0 + 0.5 * i, 20.0 - 0.5 * i), 30)
        }
        // The finger is still down: the drawing follows, the document does not yet.
        compose.waitUntil(60_000) { open.preview?.entities.orEmpty().filterIsInstance<PointEntity>().any { it.x > 1 && kotlin.math.abs(it.y - 15) < 1e-6 } }
        assertEquals(before, state.document)
        screenshotNow("sketch-drag")
        canvas.performTouchInput { up() }
        compose.waitUntil(60_000) { state.document != before }
        settle()
        val corner = sketch.entities.filterIsInstance<PointEntity>().maxBy { it.x + it.y }
        assertEquals(30.0, corner.x, 1e-9)
        assertEquals(15.0, corner.y, 1e-6)
        press("Undo")
        assertEquals("a drag is one step", before, state.document)
        tap(0.0, 0.0)
        val fixed = state.document
        touch { at -> swipe(at(0.0, 0.0), at(6.0, 6.0), 300) }
        shows("This point is fixed")
        assertEquals(fixed, state.document)
    }

    @Test fun holdingAimsAboveTheFinger() {
        newSketch()
        tool("Point")
        val lift = 72 * context.resources.displayMetrics.density
        val count = sketch.entities.size
        waitUntilStill { canvas.fetchSemanticsNode().boundsInWindow.bottom }
        canvas.performTouchInput {
            val p = model.sketchView!!.toScreen(Vec2(10.0, 10.0), width, height)
            down(Offset(p.x.toFloat() + 60, p.y.toFloat() + lift + 40))
        }
        Thread.sleep(500)
        compose.waitForIdle()
        canvas.performTouchInput {
            val p = model.sketchView!!.toScreen(Vec2(10.0, 10.0), width, height)
            moveTo(Offset(p.x.toFloat(), p.y.toFloat() + lift), 200)
        }
        Thread.sleep(500)
        screenshot("sketch-aim")
        assertEquals("nothing before the finger leaves", count, sketch.entities.size)
        canvas.performTouchInput { up() }
        settle()
        val point = sketch.entities.last() as PointEntity
        assertEquals(Vec2(10.0, 10.0), Vec2(point.x, point.y))
    }

    @Test fun repeatedAndImpossibleConstraintsAreExplained() {
        newSketch()
        drawPlate()
        // The right side is 25 long already.
        tap(40.0, 5.0)
        press("Distance", scroll = true)
        assertEquals(setOf(of(ConstraintType.DISTANCE).id), open.freedom!!.redundant.filter { it == of(ConstraintType.DISTANCE).id }.toSet())
        press("Clear")
        shows("These repeat what the others already say")
        screenshot("sketch-redundant")
        press("Undo")
        val good = state.document
        tap(40.0, 5.0)
        press("Horizontal", scroll = true)
        shows("Nothing was changed")
        shows("In the way:")
        assertEquals(good, state.document)
        assertTrue(open.conflict.isNotEmpty())
        screenshot("sketch-conflict")
        press("Clear")
        assertEquals(good, state.document)
    }

    @Test fun everyConstraintTypeCanBeAdded() {
        val text = """{"format":"pocketcad","version":2,"name":"n","requires":["sketch"],"features":[
            {"id":"box1","type":"box","x":1,"y":1,"z":1},
            {"id":"sketch1","type":"sketch","plane":"XY","entities":[
            {"id":"p1","type":"point","x":1,"y":1},{"id":"p2","type":"point","x":11,"y":2},
            {"id":"p3","type":"point","x":2,"y":9},{"id":"p4","type":"point","x":13,"y":14},
            {"id":"p5","type":"point","x":20,"y":5},{"id":"p6","type":"point","x":28,"y":15},
            {"id":"l1","type":"line","a":"p1","b":"p2"},{"id":"l2","type":"line","a":"p3","b":"p4"},
            {"id":"c1","type":"circle","center":"p5","r":3,"segments":32},{"id":"c2","type":"circle","center":"p6","r":4,"segments":32}],"constraints":[]}],"root":"box1"}"""
        val cases = listOf(
            ConstraintType.COINCIDENT to listOf("p3", "p5"), ConstraintType.POINT_ON to listOf("p5", "l1"), ConstraintType.HORIZONTAL to listOf("l1"),
            ConstraintType.VERTICAL to listOf("p3", "p5"), ConstraintType.PARALLEL to listOf("l1", "l2"), ConstraintType.PERPENDICULAR to listOf("l1", "l2"),
            ConstraintType.EQUAL to listOf("c1", "c2"), ConstraintType.TANGENT to listOf("l1", "c1"), ConstraintType.SYMMETRIC to listOf("p5", "p6", "l1"),
            ConstraintType.MIDPOINT to listOf("p5", "l1"), ConstraintType.FIX to listOf("p1"), ConstraintType.DISTANCE to listOf("p5", "l1"),
            ConstraintType.DISTANCE_X to listOf("l1"), ConstraintType.DISTANCE_Y to listOf("p1", "p6"), ConstraintType.RADIUS to listOf("c1"),
            ConstraintType.DIAMETER to listOf("c2"), ConstraintType.ANGLE to listOf("l1", "l2"),
        )
        assertEquals("every type of the format", ConstraintType.entries.toSet(), cases.map { it.first }.toSet())
        for ((type, picks) in cases) {
            compose.runOnIdle { model.openText(text) }
            compose.waitUntil(60_000) { state.error != null || state.document.name == "n" && state.sketching == null && (state.document.feature("sketch1") as Sketch).constraints.isEmpty() }
            assertNull(state.error, state.error)
            settle()
            compose.runOnIdle {
                model.openSketch("sketch1")
                picks.forEach(model::pick)
            }
            settle()
            press(context.getString(type.label), scroll = true)
            assertNull("$type: ${state.refusal?.message}", state.refusal)
            assertEquals(type, sketch.constraints.single().type)
            assertTrue("$type holds", open.freedom!!.isSolved)
        }
    }

    @Test fun anArcAndAPointAreDrawnAndDeleted() {
        newSketch("XZ, upright, seen from the front")
        assertEquals("XZ", sketch.plane.name)
        tool("Arc")
        tap(10.0, 5.0)
        tap(20.0, 5.0)
        tap(10.0, 15.0)
        val arc = sketch.entities.filterIsInstance<ArcEntity>().single()
        tool("Line")
        tap(10.0, 15.0)
        tap(20.0, 5.0)
        assertEquals("both ends were there", 1, sketch.entities.filterIsInstance<LineEntity>().size)
        assertNotEquals(arc.start, arc.end)
        screenshot("sketch-arc")
        press("Done")
        press("OK")
        assertNull(state.failure)
        val n = arc.segments
        assertEquals((n / 2.0 * 100 * sin(PI / 2 / n) - 50) * 10, volume, 1e-3)
        press("Undo")
        compose.runOnIdle { model.openSketch("sketch1") }
        settle()
        compose.runOnIdle { model.pick(arc.id) }
        press("Delete")
        assertEquals(0, sketch.entities.filterIsInstance<ArcEntity>().size)
        press("Done")
        shows("This drawing cannot be a solid yet")
        press("Just the sketch")
        assertNull(state.sketching)
    }
}
