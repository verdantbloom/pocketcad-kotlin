package bar.verdantbloom.pocketcad.app

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.core.DocumentReader
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Starts the next launch as if the app was new. Waits for writes that are still under way. */
internal fun forgetWork(context: Context) = runBlocking {
    withContext(ModelViewModel.autosaves) { ModelViewModel.autosaveFile(context).delete() }
}

/** Makes and changes parts with the real screen. */
@RunWith(AndroidJUnit4::class)
class EditorScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var model: ModelViewModel
    private val state get() = model.state.value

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
        scenario = ActivityScenario.launch(MainActivity::class.java).onActivity {
            model = ViewModelProvider(it)[ModelViewModel::class.java]
        }
        settle()
    }

    private fun settle() {
        compose.waitForIdle()
        compose.waitUntil(60_000) { state.run { !opening && !busy } }
        compose.waitForIdle()
    }

    /** The keyboard moves the panel while it opens and closes; a tap in between would miss. */
    private fun waitUntilStill(text: String) {
        fun top() = compose.onAllNodesWithText(text).fetchSemanticsNodes().firstOrNull()?.boundsInWindow?.top
        var last = top()
        var since = System.nanoTime()
        compose.waitUntil(60_000) {
            val now = top()
            if (now == null || now != last) since = System.nanoTime()
            last = now
            System.nanoTime() - since > 500_000_000
        }
    }

    private fun press(text: String) {
        waitUntilStill(text)
        compose.onNodeWithText(text).performClick()
        settle()
    }

    private fun pressIcon(description: String) {
        compose.onNodeWithContentDescription(description).performClick()
        settle()
    }

    private fun menu(item: String) {
        press("Menu")
        press(item)
    }

    private fun add(type: String) {
        press("Add")
        compose.onAllNodesWithText(type).onLast().performClick() // the list behind the menu can show the same word
        settle()
    }

    /** Opens a feature from the list. Its own row comes before those of the features built from it. */
    private fun open(id: String) {
        compose.onAllNodesWithText(id).onFirst().performClick()
        settle()
        assertEquals(id, state.selected)
    }

    private fun type(field: String, text: String) {
        val node = hasContentDescription(field) and hasSetTextAction()
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(node)
        compose.onNode(node).performTextReplacement(text)
        settle()
    }

    private fun shows(text: String) = compose.waitUntil(60_000) {
        compose.onAllNodesWithText(text, substring = true).fetchSemanticsNodes().isNotEmpty()
    }

    private fun screenshot(name: String) {
        settle()
        Thread.sleep(1_000) // the 3D view draws on a thread of its own
        File(context.cacheDir, "$name.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private val volume get() = state.mesh!!.volume

    private fun prism(r: Double, h: Double, n: Int = 32) = n / 2.0 * r * r * sin(2 * PI / n) * h

    /** A 40 x 30 x 10 plate with a hole of radius 5 at x = 8, made only by tapping and typing. */
    private fun makePlate() {
        menu("New part")
        open("box1")
        type("Size X", "40")
        type("Size Y", "30")
        type("Size Z", "10")
        add("Cylinder")
        type("Radius", "5")
        add("Move / turn")
        assertEquals(listOf("cylinder1"), state.document.feature("transform1")!!.inputs)
        type("Move X", "8")
        type("Move Z", "-5")
        add("Subtract")
        assertEquals(listOf("box1", "transform1"), state.document.feature("subtract1")!!.inputs)
        assertEquals("subtract1", state.document.root)
        assertNull(state.failure)
    }

    @Test fun makesAPartChangesItSavesItAndOpensItAgain() {
        makePlate()
        screenshot("editor-cut")
        assertEquals(12_000 - prism(5.0, 10.0), volume, 0.01)

        press("‹ Features")
        screenshot("editor-list")
        open("cylinder1")
        val before = state.document
        type("Radius", "6")
        screenshot("editor-number")
        assertEquals(12_000 - prism(6.0, 10.0), volume, 0.01)
        val after = state.document
        press("Undo")
        assertEquals(before, state.document)
        assertEquals(12_000 - prism(5.0, 10.0), volume, 0.01)
        press("Redo")
        assertEquals(after, state.document)
        assertEquals(12_000 - prism(6.0, 10.0), volume, 0.01)
        compose.onNodeWithText("Redo").assertIsNotEnabled()

        val file = File(context.cacheDir, "editor-test.pcad").also { it.delete() }
        compose.onNodeWithText("Not saved").assertIsDisplayed()
        compose.runOnIdle { model.saveAs(Uri.fromFile(file)) }
        shows("Saved")
        assertFalse(state.changed)
        assertEquals(after, DocumentReader.read(file.readText()))
        type("Radius", "7")
        val third = state.document
        menu("Save")
        compose.waitUntil(60_000) { !state.changed }
        assertEquals(third, DocumentReader.read(file.readText()))

        menu("New part")
        assertEquals(8_000.0, volume, 1e-6)
        compose.runOnIdle { model.openFile(Uri.fromFile(file)) }
        compose.waitUntil(60_000) { state.document == third }
        settle()
        assertEquals(12_000 - prism(7.0, 10.0), volume, 0.01)
        file.delete()
    }

    @Test fun everyFeatureTypeCanBeAdded() {
        menu("New part")
        for ((label, id) in listOf(
            "Box" to "box2", "Cylinder" to "cylinder1", "Sphere" to "sphere1", "Extrude" to "extrude1", "Move / turn" to "transform1",
            "Union" to "union1", "Subtract" to "subtract1", "Intersect" to "intersect1",
        )) {
            add(label)
            assertEquals(id, state.selected)
            assertEquals(id, state.document.root)
            compose.onNodeWithContentDescription("More for $id").assertIsDisplayed()
        }
    }

    @Test fun anImpossibleNumberIsExplainedAndTheLastSolidStays() {
        makePlate()
        press("‹ Features")
        open("cylinder1")
        val before = state.document
        val mesh = state.mesh
        type("Radius", "0")
        compose.onNodeWithText("Radius must be greater than 0. It is still 5.").assertIsDisplayed()
        type("Radius", "")
        compose.onNodeWithText("Enter a number for Radius. It is still 5.").assertIsDisplayed()
        type("Segments", "2")
        compose.onNodeWithText("Segments must be a whole number from 3 to 1024. It is still 32.").assertIsDisplayed()
        assertEquals(before, state.document)
        assertEquals(mesh, state.mesh)
    }

    @Test fun aFailedRebuildNamesTheFeatureAndKeepsTheLastSolid() {
        makePlate()
        press("‹ Features")
        open("cylinder1")
        val good = state.mesh
        type("Radius", "100")
        compose.waitUntil(60_000) { state.failure != null }
        assertEquals("subtract1", state.failure!!.featureId)
        assertEquals(good, state.mesh)
        press("‹ Features")
        screenshot("editor-failure")
        assertEquals("over the view and at the feature", 2, compose.onAllNodesWithText(state.failure!!.message).fetchSemanticsNodes().size)
        press("Undo")
        assertNull(state.failure)
        assertEquals(12_000 - prism(5.0, 10.0), volume, 0.01)
    }

    @Test fun featuresAreRenamedMovedAndDeletedWhereTheFormatAllows() {
        makePlate()
        press("‹ Features")
        pressIcon("More for box1")
        press("Rename…")
        compose.onNodeWithContentDescription("Name").performTextReplacement("two words")
        press("OK")
        shows("A feature name has 1 to 64 letters")
        compose.onNodeWithContentDescription("Name").performTextReplacement("plate")
        press("OK")
        assertEquals(listOf("plate", "transform1"), state.document.feature("subtract1")!!.inputs)

        pressIcon("More for plate")
        press("Move down")
        assertEquals(listOf("cylinder1", "plate", "transform1", "subtract1"), state.document.features.map { it.id })
        pressIcon("More for cylinder1")
        press("Delete")
        shows("\"cylinder1\" cannot be deleted, because it is used by \"transform1\"")
        assertEquals(4, state.document.features.size)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("subtract1"))
        pressIcon("More for subtract1")
        press("Delete")
        assertEquals("plate", state.document.root)
        assertEquals(12_000.0, volume, 1e-6)
    }

    @Test fun theOutlineOfAnExtrusionIsEdited() {
        menu("New part")
        add("Extrude")
        assertEquals(4_000.0, volume, 1e-6)
        type("X of point 2", "40")
        shows("Outline")
        type("X of point 3", "40")
        assertEquals(5_000.0, volume, 1e-6)
        screenshot("editor-outline")
        val good = state.document
        type("Y of point 3", "-5")
        assertEquals("a crossed outline is not used", good, state.document)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Outline, in mm"))
        shows("The last good outline is still used.")
        type("Y of point 3", "10")
        assertEquals(good, state.document)
        press("Undo")
        assertEquals("only the last change is undone", 4_500.0, volume, 1e-6)
    }

    @Test fun unsavedWorkIsNotLostWithoutAsking() {
        makePlate()
        val work = state.document
        menu("New part")
        shows("Save your changes?")
        screenshot("editor-unsaved")
        press("Cancel")
        assertEquals(work, state.document)
        menu("New part")
        press("Discard")
        assertEquals(listOf("box1"), state.document.features.map { it.id })
        assertFalse(state.changed)
        compose.onNodeWithText("Undo").assertIsNotEnabled()
    }

    @Test fun workComesBackAfterTheAppWasClosed() {
        makePlate()
        val work = state.document
        scenario!!.close()
        launch()
        assertEquals(work, state.document)
        assertTrue("still not saved to a file", state.changed)
        assertEquals(12_000 - prism(5.0, 10.0), volume, 0.01)
    }

    @Test fun turningThePhoneKeepsTheEditor() {
        makePlate()
        val work = state.document
        scenario!!.recreate()
        settle()
        assertEquals("subtract1", state.selected)
        assertEquals(work, state.document)
        compose.onNodeWithText("Undo").assertIsEnabled()
        press("Undo")
        assertNotNull(state.mesh)
    }
}
