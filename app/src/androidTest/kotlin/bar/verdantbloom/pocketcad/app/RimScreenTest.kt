package bar.verdantbloom.pocketcad.app

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.core.ArcEntity
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Rim
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.SketchView
import bar.verdantbloom.pocketcad.core.Vec2
import bar.verdantbloom.pocketcad.core.Vec3
import bar.verdantbloom.pocketcad.render.ModelView
import java.io.File
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.tan
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Rounds and bevels corners and outlines with real touches on the real screen. */
@RunWith(AndroidJUnit4::class)
class RimScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var model: ModelViewModel
    private val state get() = model.state.value
    private val sketch get() = state.document.feature("sketch1") as Sketch
    private val volume get() = state.mesh!!.volume

    @Before fun start() {
        assumeFalse("the device is locked", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        forgetWork(context)
        launch()
        press("Menu")
        press("New part")
        compose.waitUntil(60_000) { state.document.root == "box1" }
        settle()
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
                val drawn = sketching?.let { model.sketchView != null && it.preview == null && it.measured === document.feature(it.id) } ?: true
                !opening && !busy && drawn && (rimming == null || rimming!!.places != null)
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

    private val canvas get() = compose.onNodeWithContentDescription("Drawing.", substring = true)

    /** Shows 60 mm across, or more where the drawing is low, and taps places of the sketch. */
    private fun look(middle: Vec2) {
        settle()
        waitUntilStill { canvas.fetchSemanticsNode().boundsInWindow.bottom }
        val size = canvas.fetchSemanticsNode().size
        compose.runOnIdle { model.sketchView = SketchView(middle, maxOf(60.0 / size.width, 45.0 / size.height)) }
        settle()
    }

    private fun tap(x: Double, y: Double) {
        waitUntilStill { canvas.fetchSemanticsNode().boundsInWindow.bottom }
        canvas.performTouchInput { click(model.sketchView!!.toScreen(Vec2(x, y), width, height).let { Offset(it.x.toFloat(), it.y.toFloat()) }) }
        settle()
    }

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
        Thread.sleep(1_000)
        File(context.cacheDir, "$name.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun open(text: String) {
        val name = "opened ${SystemClock.uptimeMillis()}"
        compose.runOnIdle { model.openText(text.replace("NAME", name)) }
        compose.waitUntil(60_000) { state.error != null || state.document.name == name }
        assertNull(state.error, state.error)
        settle()
    }

    private fun modelView(v: View): ModelView? =
        v as? ModelView ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { modelView(g.getChildAt(it)) } }

    /** A finger on the 3D view, where [p] of the part is seen. */
    private fun tapSolid(p: Vec3) {
        compose.waitUntil(60_000) { model.camera != OrbitCamera() }
        val corner = IntArray(2)
        scenario!!.onActivity { modelView(it.window.decorView)!!.getLocationOnScreen(corner) }
        val at = model.camera.project(p, model.viewSize.first, model.viewSize.second)
        val down = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to down, MotionEvent.ACTION_UP to down + 50)) {
            val e = MotionEvent.obtain(down, time, action, corner[0] + at.x.toFloat(), corner[1] + at.y.toFloat(), 0)
            e.source = InputDevice.SOURCE_TOUCHSCREEN
            assertTrue(instrumentation.uiAutomation.injectInputEvent(e, true))
            e.recycle()
        }
        Thread.sleep(600) // a single tap waits for a second one
        settle()
    }

    // Volumes from formulae that share nothing with the app's own way: moving every side of a convex outline in by x
    // changes its area to A - P x + S x², with S the sum of tan(turn / 2), and Simpson's rule is exact for that.
    private class Convex(p: List<Vec2>) {
        private val n = p.size
        private val sides = p.indices.map { Vec2(p[(it + 1) % n].x - p[it].x, p[(it + 1) % n].y - p[it].y) }
        private val area = p.indices.sumOf { p[it].x * p[(it + 1) % n].y - p[it].y * p[(it + 1) % n].x } / 2
        private val around = sides.sumOf { hypot(it.x, it.y) }
        private val turns = sides.indices.sumOf {
            val u = sides[it]
            val v = sides[(it + 1) % n]
            tan(acos(((u.x * v.x + u.y * v.y) / hypot(u.x, u.y) / hypot(v.x, v.y)).coerceIn(-1.0, 1.0)) / 2)
        }

        fun area(x: Double) = area - around * x + turns * x * x

        /** The volume from the wall to the end over steps of (inset, distance from the end). */
        fun volume(steps: List<Pair<Double, Double>>) = steps.zipWithNext().sumOf { (a, b) ->
            (a.second - b.second) / 6 * (area(a.first) + 4 * area((a.first + b.first) / 2) + area(b.first))
        }
    }

    private val steps = 8

    /** 30 x 20 with the far corner rounded. */
    private fun plate(r: Double) = Convex(
        listOf(Vec2(0.0, 0.0), Vec2(30.0, 0.0)) +
            (0..steps).map { k -> (PI / 2 * k / steps).let { Vec2(30 - r + r * cos(it), 20 - r + r * sin(it)) } } + Vec2(0.0, 20.0),
    )

    private fun rounded(outline: Convex, height: Double, r: Double) = outline.area(0.0) * (height - r) +
        outline.volume((0..steps).map { k -> (PI / 2 * k / steps).let { r * (1 - cos(it)) to r * (1 - sin(it)) } })

    @Test fun aRoundedCornerARoundedTopAndABevelledPocket() {
        press("Add")
        press("Sketch")
        press("Draw")
        look(Vec2(18.0, 10.0))
        press("Rectangle", scroll = true)
        tap(0.0, 0.0)
        tap(30.0, 20.0)
        press("Select", scroll = true)
        for ((name, size) in listOf("Distance X" to "30", "Distance Y" to "20")) {
            tap(0.0, 0.0)
            tap(30.0, 20.0)
            press(name, scroll = true)
            type(name, size)
            press("Clear")
        }
        val sharp = state.document
        tap(30.0, 20.0)
        screenshot("rim-corner-choice")
        press("Round corner", scroll = true)
        assertNull(state.refusal)
        assertEquals(steps, sketch.entities.filterIsInstance<ArcEntity>().single().segments)
        type("Radius", "4")
        assertNull(state.refusal)
        screenshot("rim-corner-rounded")
        press("Undo")
        press("Undo")
        assertEquals("the corner is one step", sharp, state.document)
        press("Redo")
        press("Redo")
        press("Done")
        press("OK")
        val straight = plate(4.0).area(0.0) * 10
        assertEquals(straight, volume, 1e-6)

        press("‹ Features")
        press("Add")
        press("Round edges", scroll = true)
        screenshot("rim-list")
        press("Top edge", scroll = true)
        val round = state.document.feature("round1") as Rim
        assertEquals("round1", state.selected)
        assertEquals("round1", state.document.root)
        assertNull("the whole outline", round.loops ?: round.sides)
        assertEquals(rounded(plate(4.0), 10.0, 1.0), volume, 1e-6)
        type("Radius", "2")
        assertEquals(rounded(plate(4.0), 10.0, 2.0), volume, 1e-6)
        screenshot("rim-top")
        val fits = state.document

        type("Radius", "12")
        shows("does not fit")
        assertEquals("round1", state.failure!!.featureId)
        screenshot("rim-too-large")
        press("Undo")
        assertNull(state.failure)
        assertEquals("the radius is as it was before the typing", 1.0, (state.document.feature("round1") as Rim).shape.steps[0].y, 0.0)
        press("Redo")
        shows("does not fit")
        type("Radius", "2")
        assertNull(state.failure)
        assertEquals(fits, state.document)
        val solid = volume

        press("‹ Features")
        press("Add")
        press("Sketch")
        press("At the end of the solid (10)")
        press("Draw")
        look(Vec2(18.0, 10.0))
        press("Rectangle", scroll = true)
        tap(5.0, 5.0)
        tap(15.0, 15.0)
        press("Done")
        press("Pocket: cut out of the result")
        type("Depth", "4")
        press("OK")
        assertNull(state.failure)
        assertEquals(solid - 400, volume, 1e-6)
        val plain = state.document
        press("‹ Features")
        press("Add")
        press("Bevel edges", scroll = true)
        shows("This edge is rounded or bevelled already")
        screenshot("rim-pocket-list")
        press("Pocket opening", scroll = true)
        // A funnel from 10 x 10 to 12 x 12, 1 deep.
        val opening = (100 + 144 + 120) / 3.0 - 100
        assertNull(state.failure)
        assertEquals(solid - 400 - opening, volume, 1e-6)
        assertEquals("the result is still the cut", "pocket1", state.document.root)
        assertEquals(listOf("round1", "bevel1"), state.document.feature("pocket1")!!.inputs)
        screenshot("rim-pocket")
        val done = state.document
        press("Undo")
        assertEquals(plain, state.document)
        assertEquals(solid - 400, volume, 1e-6)
        press("Redo")
        assertEquals(done, state.document)
        assertEquals(solid - 400 - opening, volume, 1e-6)

        val file = File(context.cacheDir, "rim-test.pcad").also { it.delete() }
        compose.runOnIdle { model.saveAs(Uri.fromFile(file)) }
        compose.waitUntil(60_000) { !state.changed }
        assertEquals(done, DocumentReader.read(file.readText()))
        assertTrue("\"rims\"" in file.readText() && "\"sketch\"" in file.readText())
        press("Menu")
        press("New part")
        compose.waitUntil(60_000) { state.document.root == "box1" }
        assertEquals(1, state.document.features.size)
        compose.runOnIdle { model.openFile(Uri.fromFile(file)) }
        compose.waitUntil(60_000) { state.document.root == "pocket1" }
        settle()
        assertEquals(done, state.document)
        assertEquals(solid - 400 - opening, volume, 1e-6)
        file.delete()
    }

    @Test fun edgesAreChosenByTappingTheSolid() {
        press("Add")
        press("Bevel edges", scroll = true)
        val top = state.rimming!!.places!!.first { it.kind.name == "TOP" }.lines.single()
        fun middle(k: Int) = top.points[k].let { a -> top.points[(k + 1) % 4].let { b -> Vec3((a.x + b.x) / 2, (a.y + b.y) / 2, (a.z + b.z) / 2) } }
        val front = (0..3).maxBy { model.camera.project(middle(it), model.viewSize.first, model.viewSize.second).y }
        screenshot("rim-tap")
        // The middle of the top face is no edge, and the app says so.
        tapSolid(Vec3(0.0, 0.0, 20.0))
        shows("No edge here can be rounded or bevelled")
        assertEquals(1, state.document.features.size)
        tapSolid(middle(front))
        assertEquals(8000 - 400 + (400 + 324 + 360) / 3.0, volume, 1e-6)
        // One side less: tapped in the list of sides, then put back by a tap on the solid.
        press("Single sides", scroll = true)
        val all = state.document
        tapSolid(middle(front))
        assertEquals(setOf(top.owners[front]), top.owners.toSet() - (state.document.feature("bevel1") as Rim).sides!!.toSet())
        // Three sides, at a distance x from the end: (20 - x)(20 - 2x), over 1 mm.
        assertEquals(8000 - 400 + (400 - 30 + 2 / 3.0), volume, 1e-6)
        screenshot("rim-sides")
        tapSolid(middle(front))
        assertEquals(volume, 8000 - 400 + (400 + 324 + 360) / 3.0, 1e-6)
        press("All around", scroll = true)
        assertNull((state.document.feature("bevel1") as Rim).sides)
        press("Undo")
        press("Undo")
        press("Undo")
        assertEquals(all, state.document)
    }

    @Test fun aRoundWithAFaultComesBackAfterTheAppWasClosed() {
        press("Add")
        press("Round edges", scroll = true)
        press("Bottom edge", scroll = true)
        type("Radius", "15")
        shows("does not fit")
        val before = state.document
        Thread.sleep(3_000) // longer than the autosave waits
        scenario!!.close()
        launch()
        assertEquals(before, state.document)
        assertEquals("round1", state.failure!!.featureId)
        compose.runOnIdle { model.select("round1") }
        type("Radius", "3")
        assertNull(state.failure)
        assertTrue(volume < 8000)
    }

    @Test fun edgesThatCannotBeTreatedAreExplained() {
        open("""{"format":"pocketcad","version":1,"name":"NAME","features":[{"id":"ball","type":"sphere","r":5,"segments":16}],"root":"ball"}""")
        press("Add")
        press("Round edges", scroll = true)
        shows("There is no edge here that can be rounded or bevelled")
        shows("Other edges cannot be rounded or bevelled yet")
        press("Cancel")
        open(
            """{"format":"pocketcad","version":1,"name":"NAME","features":[{"id":"block","type":"box","x":20,"y":20,"z":20},
            {"id":"drill","type":"cylinder","r":3,"h":30,"segments":16},{"id":"cut","type":"subtract","inputs":["block","drill"]}],"root":"cut"}""",
        )
        press("Add")
        press("Round edges", scroll = true)
        shows("only a pad knows where it meets the other solid")
        shows("so there is no floor")
        screenshot("rim-impossible")
    }

    /** An edge that is gone is a fault of its step, and can be taken out there. */
    @Test fun anEdgeThatIsGoneCanBeTakenOut() {
        open(
            """{"format":"pocketcad","version":2,"name":"NAME","requires":["rims"],"features":[{"id":"block","type":"box","x":20,"y":20,"z":20},
            {"id":"edge","type":"bevel","input":"block","at":"top","d":1,"sides":["x+","lost"]}],"root":"edge"}""",
        )
        assertEquals("edge", state.failure!!.featureId)
        compose.runOnIdle { model.select("edge") }
        shows("is not in the outline")
        press("lost (gone)", scroll = true)
        assertNull(state.failure)
        assertEquals(8000 - 10.0, volume, 1e-6)
    }

    /** At any size of screen and letters, every label below the panel is whole and on one line. */
    @Test fun buttonsBelowAreNotBroken() {
        fun check(vararg names: String) {
            val height = compose.onAllNodesWithText("Undo", useUnmergedTree = true).onLast().fetchSemanticsNode().size.height
            for (name in names) {
                val node = compose.onAllNodesWithText(name, useUnmergedTree = true).onLast().fetchSemanticsNode()
                val layout = ArrayList<TextLayoutResult>()
                node.config[SemanticsActions.GetTextLayoutResult].action!!.invoke(layout).let(::assertTrue)
                assertEquals(name, 1, layout.single().lineCount)
                assertTrue("$name is cut off", layout.single().run { getLineRight(0) - getLineLeft(0) <= node.size.width + 1 })
                assertEquals(name, height, node.size.height)
            }
        }
        check("Add", "Undo", "Redo", "Fit", "Menu")
        press("Add")
        press("Sketch")
        press("Draw")
        check("Undo", "Redo", "Fit", "Menu", "Done")
        screenshot("rim-buttons")
    }
}
