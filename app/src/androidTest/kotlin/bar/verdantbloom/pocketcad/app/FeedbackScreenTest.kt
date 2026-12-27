package bar.verdantbloom.pocketcad.app

import android.app.KeyguardManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.security.NetworkSecurityPolicy
import android.util.Base64
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import bar.verdantbloom.pocketcad.core.ConstraintChoice
import bar.verdantbloom.pocketcad.core.ConstraintType
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.feedback.Outbox
import bar.verdantbloom.pocketcad.feedback.Report
import java.io.File
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Uses the form on the real screen. Reports go to [StandInServer], never to the real service. */
@RunWith(AndroidJUnit4::class)
class FeedbackScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val queue = File(context.cacheDir, "feedback-test")
    private lateinit var server: StandInServer
    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var model: ModelViewModel

    @Before fun start() {
        assumeFalse("the device is locked", context.getSystemService(KeyguardManager::class.java).isKeyguardLocked)
        queue.deleteRecursively()
        forgetWork(context)
        serve()
        launch()
    }

    @After fun stop() {
        scenario?.close()
        if (::server.isInitialized) server.close()
        FeedbackViewModel.outboxForTests = null
        queue.deleteRecursively()
    }

    private fun serve() {
        server = StandInServer()
        FeedbackViewModel.outboxForTests = Outbox(queue, server.sender)
    }

    private fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java).onActivity {
            model = ViewModelProvider(it)[ModelViewModel::class.java]
        }
        compose.waitUntil(60_000) { model.state.value.run { mesh != null && !busy } && model.camera != OrbitCamera() }
        compose.waitForIdle()
        Thread.sleep(500) // the 3D view draws on a thread of its own
    }

    private fun waiting() = queue.listFiles().orEmpty().size
    private fun press(text: String) = compose.onNodeWithText(text).performClick()
    private fun shows(text: String) = compose.waitUntil(60_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun openForm() {
        press("Menu")
        press("Feedback")
        shows("Tell us what you think")
    }

    private fun type(text: String) = compose.onNode(hasSetTextAction()).performTextInput(text)

    private fun screenshot(name: String) {
        compose.waitForIdle()
        Thread.sleep(300)
        File(context.cacheDir, "$name.png").outputStream().use {
            instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it)
        }
    }

    private fun JsonObject.text(key: String) = getValue(key).jsonPrimitive.content

    /** The solid's colour has much more red than blue. */
    private fun isBody(p: Int) = Color.red(p) - Color.blue(p) > 40 && Color.green(p) > 40

    @Test fun sendsWordsChipAndAPictureWithTheSolid() {
        openForm()
        type("The hole is off centre")
        press("Bug")
        compose.onNodeWithText("Include a picture of the screen").assertIsOn()
        compose.onNodeWithContentDescription("The picture that will be sent").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Your message and picture will be public on GitHub. Leave out anything private.").assertIsDisplayed()
        screenshot("feedback-form")
        assertEquals("nothing goes before Send", 0, server.requests.size)
        assertEquals(0, waiting())
        press("Send")
        shows("Thank you! Sent.")
        screenshot("feedback-sent")
        press("Close")

        val request = server.requests.single()
        assertEquals("POST /api/feedback HTTP/1.1", request.line)
        assertEquals("application/json", request.headers["content-type"])
        assertEquals(FEEDBACK_ORIGIN, request.headers["origin"])
        assertEquals("test-agent", request.headers["user-agent"])
        val json = request.json
        assertEquals(
            setOf("app", "id", "text", "chip", "title", "version", "viewport", "userAgent", "time", "state", "image"), json.keys,
        )
        assertEquals(listOf(FEEDBACK_APP, "The hole is off centre", "bug", "pocketcad"), listOf("app", "text", "chip", "title").map { json.text(it) })
        assertEquals("Android ${Build.VERSION.RELEASE}; ${Build.MANUFACTURER} ${Build.MODEL}", json.text("userAgent"))
        val state = json.getValue("state").jsonObject
        assertEquals(setOf("triangles", "features", "busy", "editing"), state.keys)
        assertEquals(model.state.value.mesh!!.triangleCount, state.getValue("triangles").jsonPrimitive.int)

        val words = JsonObject(json - "image").toString()
        assertFalse("no document name", model.state.value.name in words)
        assertFalse("no device identifier", Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) in words)

        val image = json.text("image")
        assertTrue(image.startsWith("data:image/jpeg;base64,"))
        val jpeg = Base64.decode(image.substringAfter(','), Base64.DEFAULT)
        assertTrue("${jpeg.size} bytes", jpeg.size <= Report.MAX_IMAGE_BYTES)
        File(context.cacheDir, "feedback-picture.jpg").writeBytes(jpeg)
        val picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
        val w = picture.width
        val h = picture.height
        val middle = IntArray(w * (h / 2)).also { picture.getPixels(it, 0, w, 0, h / 4, w, h / 2) }
        assertTrue("the solid is in the picture", middle.count(::isBody) > middle.size / 20)
        assertTrue("with its shades", middle.filter(::isBody).map { Color.red(it) / 8 }.groupBy { it }.count { it.value.size > middle.size / 200 } >= 3)
        assertTrue("the toolbar is in the picture", (h * 3 / 4 until h).any { y -> (0 until w).map { picture.getPixel(it, y) }.distinct().size > 20 })
        // The name is painted over with plain grey.
        val top = IntArray(w * (h / 4)).also { picture.getPixels(it, 0, w, 0, 0, w, h / 4) }
        val grey = top.count { p -> listOf(Color.red(p), Color.green(p), Color.blue(p)).all { it in 130..142 } }
        assertTrue("the name is hidden: $grey", grey > w * h / 1000)
    }

    @Test fun withoutTheTickNoPictureGoes() {
        openForm()
        press("Slow")
        compose.onNodeWithText("Include a picture of the screen").performScrollTo().performClick()
        compose.onNodeWithText("Include a picture of the screen").assertIsOff()
        compose.onNodeWithContentDescription("The picture that will be sent").assertDoesNotExist()
        screenshot("feedback-no-picture")
        press("Send")
        shows("Thank you! Sent.")
        val body = server.requests.single()
        assertFalse("image" in body.json)
        assertFalse("data:" in body.body.decodeToString())
        assertEquals("slow", body.json.text("chip"))
    }

    @Test fun cancelSendsNothing() {
        openForm()
        type("Never mind")
        press("Cancel")
        compose.onNodeWithText("Tell us what you think").assertDoesNotExist()
        openForm()
        compose.onNodeWithText("Never mind").assertDoesNotExist()
        press("Send")
        shows("Please type a few words, or tap one of the buttons above.")
        scenario!!.close()
        launch()
        Thread.sleep(1_000)
        assertEquals(0, server.requests.size)
        assertEquals(0, waiting())
    }

    @Test fun turningThePhoneKeepsTheForm() {
        openForm()
        type("Half a thought")
        scenario!!.recreate()
        shows("Half a thought")
        assertEquals(0, server.requests.size)
    }

    @Test fun withoutAConnectionItIsSavedAndSentWhenTheAppIsNextOpened() {
        server.close()
        openForm()
        type("Written in a tunnel")
        press("Send")
        shows("Thank you! Saved.")
        compose.onNodeWithText("It could not be sent right now. It is saved on this phone and will be sent when you next open the app.").assertIsDisplayed()
        screenshot("feedback-saved")
        assertEquals(0, server.requests.size)
        val saved = queue.listFiles()!!.single().readBytes()
        scenario!!.close()

        serve()
        launch()
        compose.waitUntil(60_000) { server.requests.size == 1 && waiting() == 0 }
        assertTrue("the same report, with the same id", saved.contentEquals(server.requests.single().body))
    }

    @Test fun aRefusedReportStaysInTheForm() {
        server.code = 400
        openForm()
        type("Hello")
        press("Send")
        shows("The feedback service did not accept this, so it was not sent.")
        compose.onNodeWithText("Hello").assertIsDisplayed()
        assertEquals(0, waiting())
    }

    @Test fun theErrorOnScreenGoesWithoutNames() {
        model.openText(
            """{"format":"pocketcad","version":1,"name":"x","features":[{"id":"secret-lid","type":"box","x":1,"y":0,"z":1}],"root":"secret-lid"}""",
        )
        compose.waitUntil(60_000) { model.state.value.error != null }
        openForm()
        press("Confusing")
        press("Send")
        shows("Thank you! Sent.")
        assertEquals("Feature \"…\" needs \"y\" to be greater than 0, but it is 0", server.requests.single().json.getValue("state").jsonObject.text("error"))
        press("Close")

        model.openFile(Uri.fromFile(File(context.cacheDir, "secret-part.pcad")))
        compose.waitUntil(60_000) { model.state.value.run { !busy && "secret-part" in error.orEmpty() } }
        openForm()
        press("Confusing")
        press("Send")
        shows("Thank you! Sent.")
        val body = server.requests.last().json
        assertEquals("The file could not be read: FileNotFoundException", body.getValue("state").jsonObject.text("error"))
        assertFalse("secret" in JsonObject(body - "image").toString())
    }

    @Test fun namesInTheEditorStayPrivate() {
        model.openText(
            """{"format":"pocketcad","version":1,"name":"secret-part","features":[
            {"id":"secret-a","type":"box","x":9,"y":9,"z":9},{"id":"secret-b","type":"box","x":9,"y":9,"z":9},
            {"id":"secret-cut","type":"subtract","inputs":["secret-a","secret-b"]}],"root":"secret-cut"}""",
        )
        compose.waitUntil(60_000) { model.state.value.run { !busy && !opening && failure != null } }
        for (selected in listOf(null, "secret-cut")) {
            compose.runOnIdle { model.select(selected) }
            compose.waitForIdle()
            val names = compose.onAllNodesWithText("secret", substring = true, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            assertTrue("names are on screen", names.size >= 3)
            openForm()
            press("Confusing")
            press("Send")
            shows("Thank you! Sent.")
            press("Close")
            val body = server.requests.last().json
            assertFalse("secret" in JsonObject(body - "image").toString())
            assertTrue("…" in body.getValue("state").jsonObject.text("error"))
            val jpeg = Base64.decode(body.text("image").substringAfter(','), Base64.DEFAULT)
            File(context.cacheDir, "feedback-editor-${selected ?: "list"}.jpg").writeBytes(jpeg)
            val picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            val scale = picture.width.toFloat() / context.resources.displayMetrics.widthPixels
            for (at in names) {
                val y = (at.center.y * scale).toInt()
                val line = ((at.left * scale).toInt() + 2 until (at.right * scale).toInt() - 2).map { picture.getPixel(it, y) }
                assertTrue("plain grey over $at", line.all { p -> listOf(Color.red(p), Color.green(p), Color.blue(p)).all { it in 124..148 } })
            }
        }
    }

    @Test fun namesOfEdgesStayPrivate() {
        fun part(sides: String) = """{"format":"pocketcad","version":2,"name":"secret-part","requires":["sketch","rims"],"features":[
            {"id":"secret-sketch","type":"sketch","plane":"XY","entities":[
            {"id":"secret-a","type":"point","x":0,"y":0},{"id":"secret-b","type":"point","x":20,"y":0},{"id":"secret-c","type":"point","x":0,"y":20},
            {"id":"secret-l","type":"line","a":"secret-a","b":"secret-b"},{"id":"secret-m","type":"line","a":"secret-b","b":"secret-c"},
            {"id":"secret-n","type":"line","a":"secret-c","b":"secret-a"}],"constraints":[]},
            {"id":"secret-pad","type":"pad","sketch":"secret-sketch","h":10,"h2":0},
            {"id":"secret-round","type":"round","input":"secret-pad","at":"top","r":30,"segments":4,"sides":[$sides]}],"root":"secret-round"}"""
        val steps = listOf<Pair<String, () -> Unit>>(
            "too large" to { model.select("secret-round") }, "gone" to { model.select("secret-round") }, "places" to { model.chooseRim(false) },
        )
        for ((step, prepare) in steps) {
            model.openText(part(if (step == "gone") "\"secret-l\",\"secret-lost\"" else "\"secret-l\""))
            compose.waitUntil(60_000) { model.state.value.run { !busy && !opening && failure != null && ("secret-lost" in failure!!.message) == (step == "gone") } }
            compose.runOnIdle(prepare)
            compose.waitUntil(60_000) { model.state.value.rimming.let { it == null || it.places != null } }
            compose.waitForIdle()
            val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val names = compose.onAllNodesWithText("secret", substring = true, useUnmergedTree = true).fetchSemanticsNodes()
                .map { it.boundsInRoot }.filter { it.width > 8 && it.height > 8 && it.bottom <= screen.bottom }
            assertTrue("names are on screen: $step", names.isNotEmpty())
            openForm()
            press("Confusing")
            press("Send")
            shows("Thank you! Sent.")
            press("Close")
            val body = server.requests.last().json
            assertFalse(step, "secret" in JsonObject(body - "image").toString())
            assertTrue(step, "…" in body.getValue("state").jsonObject.text("error"))
            val jpeg = Base64.decode(body.text("image").substringAfter(','), Base64.DEFAULT)
            File(context.cacheDir, "feedback-rim-${step.replace(' ', '-')}.jpg").writeBytes(jpeg)
            val picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            val scale = picture.width.toFloat() / context.resources.displayMetrics.widthPixels
            for (at in names) {
                val y = (at.center.y * scale).toInt()
                val line = ((at.left * scale).toInt() + 2 until (at.right * scale).toInt() - 2).map { picture.getPixel(it, y) }
                assertTrue("$step: plain grey over $at", line.all { p -> listOf(Color.red(p), Color.green(p), Color.blue(p)).all { it in 124..148 } })
            }
        }
    }

    @Test fun namesInASketchStayPrivate() {
        model.openText(
            """{"format":"pocketcad","version":2,"name":"secret-part","requires":["sketch"],"features":[
            {"id":"box1","type":"box","x":9,"y":9,"z":9},
            {"id":"secret-sketch","type":"sketch","plane":"XY","entities":[
            {"id":"secret-a","type":"point","x":0,"y":0},{"id":"secret-b","type":"point","x":20,"y":0},
            {"id":"secret-l","type":"line","a":"secret-a","b":"secret-b"}],"constraints":[
            {"id":"secret-h","type":"horizontal","refs":["secret-l"]},
            {"id":"secret-h2","type":"horizontal","refs":["secret-a","secret-b"]},
            {"id":"secret-d","type":"distance","refs":["secret-a","secret-b"],"value":20}]}],"root":"box1"}""",
        )
        compose.waitUntil(60_000) { model.state.value.run { !busy && !opening && document.name == "secret-part" } }
        compose.runOnIdle { model.openSketch("secret-sketch") }
        // The list with repeated constraints, a selection, and a refused change that names what is in the way.
        val steps = listOf("list" to {}, "selection" to { model.pick("secret-l") }, "refusal" to {
            model.constrain(ConstraintChoice(ConstraintType.VERTICAL, listOf("secret-l")))
        })
        for ((step, prepare) in steps) {
            compose.runOnIdle(prepare)
            compose.waitUntil(60_000) { model.state.value.sketching!!.freedom != null }
            compose.waitForIdle()
            val screen = compose.onRoot().fetchSemanticsNode().boundsInRoot
            val names = compose.onAllNodesWithText("secret", substring = true, useUnmergedTree = true).fetchSemanticsNodes()
                .map { it.boundsInRoot }.filter { it.width > 8 && it.height > 8 && it.bottom <= screen.bottom }
            assertTrue("names are on screen: $step", names.isNotEmpty())
            openForm()
            press("Confusing")
            press("Send")
            shows("Thank you! Sent.")
            press("Close")
            val body = server.requests.last().json
            assertFalse(step, "secret" in JsonObject(body - "image").toString())
            val state = body.getValue("state").jsonObject
            assertEquals(3, state.getValue("entities").jsonPrimitive.int)
            if (step == "refusal") assertTrue("error" in state)
            val jpeg = Base64.decode(body.text("image").substringAfter(','), Base64.DEFAULT)
            File(context.cacheDir, "feedback-sketch-$step.jpg").writeBytes(jpeg)
            val picture = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            val scale = picture.width.toFloat() / context.resources.displayMetrics.widthPixels
            for (at in names) {
                val y = (at.center.y * scale).toInt()
                val line = ((at.left * scale).toInt() + 2 until (at.right * scale).toInt() - 2).map { picture.getPixel(it, y) }
                assertTrue("$step: plain grey over $at", line.all { p -> listOf(Color.red(p), Color.green(p), Color.blue(p)).all { it in 124..148 } })
            }
        }
    }

    @Test fun onlyEncryptedInternetAccess() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        val own = context.packageName + ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION" // AndroidX guards its own messages with it
        assertEquals(listOf("android.permission.INTERNET"), info.requestedPermissions.orEmpty().toList() - own)
        assertFalse(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted)
        assertFalse(NetworkSecurityPolicy.getInstance().isCleartextTrafficPermitted(FEEDBACK_ORIGIN.substringAfter("//")))
    }
}
