package bar.verdantbloom.pocketcad.app

import android.app.KeyguardManager
import android.net.Uri
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipe
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Stl
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Drives the real screen, so it is skipped while the device is locked. */
@RunWith(AndroidJUnit4::class)
class ModelScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var model: ModelViewModel

    @Before fun launch() {
        assumeFalse("the device is locked", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        forgetWork(context)
        scenario = ActivityScenario.launch(MainActivity::class.java).onActivity {
            model = ViewModelProvider(it)[ModelViewModel::class.java]
        }
        waitForSolid()
    }

    @After fun close() {
        scenario?.close()
    }

    /** Also waits for the view to fit the solid, which happens a little later. */
    private fun waitForSolid() =
        compose.waitUntil(60_000) { model.state.value.run { mesh != null && !busy } && model.camera != OrbitCamera() }

    @Test fun opensASampleAndExportsIt() {
        compose.onNodeWithText("Menu").performClick()
        compose.onNodeWithText("Samples…").performClick()
        compose.onNodeWithText("Gear").performClick()
        compose.waitUntil(60_000) { model.state.value.name == "Toothed wheel" }
        compose.onNodeWithText("Toothed wheel").assertIsDisplayed()

        val file = File(context.cacheDir, "export-test.stl")
        model.exportStl(Uri.fromFile(file))
        compose.waitUntil(60_000) { model.state.value.notice != null }
        assertEquals(model.state.value.mesh!!.triangleCount, Stl.read(file.readBytes()).triangleCount)
    }

    @Test fun showsAReadableErrorAndKeepsTheLastSolid() {
        val before = model.state.value.mesh
        model.openText(
            """{"format":"pocketcad","version":1,"name":"x","features":[{"id":"lid","type":"box","x":1,"y":0,"z":1}],"root":"lid"}""",
        )
        compose.waitUntil(60_000) { model.state.value.error != null }
        compose.onNodeWithText("Feature \"lid\" needs \"y\" to be greater than 0, but it is 0").assertIsDisplayed()
        assertEquals(before, model.state.value.mesh)
        compose.onNodeWithText("Dismiss").performClick()
        compose.waitUntil(30_000) { model.state.value.error == null }
    }

    @Test fun touchOrbitsPansZoomsAndFits() {
        val view = compose.onNodeWithContentDescription("3D view", substring = true)
        val fitted = model.camera

        view.performTouchInput { swipe(center, center + Offset(200f, 0f)) }
        val orbited = model.camera
        assertNotEquals(fitted.yaw, orbited.yaw, 1.0)
        assertEquals("orbiting must not move the target", fitted.target, orbited.target)

        view.performTouchInput {
            pinch(center - Offset(50f, 0f), center - Offset(200f, 0f), center + Offset(50f, 0f), center + Offset(200f, 0f))
        }
        val zoomed = model.camera
        assertTrue("spreading two fingers zooms in", zoomed.halfHeight < orbited.halfHeight / 2)
        assertEquals("zooming must not turn the view", orbited.yaw, zoomed.yaw, 1e-9)

        view.performTouchInput {
            val step = Offset(0f, 100f)
            pinch(center, center + step, center + Offset(150f, 0f), center + Offset(150f, 0f) + step)
        }
        assertNotEquals("two fingers pan", zoomed.target, model.camera.target)
        assertEquals("panning must not zoom", zoomed.halfHeight, model.camera.halfHeight, 1e-3 * zoomed.halfHeight)

        view.performTouchInput { doubleClick(center) }
        compose.waitUntil(30_000) { model.camera.target == fitted.target }
        assertEquals(fitted.halfHeight, model.camera.halfHeight, 1e-9)
    }
}
