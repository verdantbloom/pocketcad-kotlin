package bar.verdantbloom.pocketcad.app

import bar.verdantbloom.pocketcad.feedback.withoutNames
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Where this app's feedback goes. */
internal const val FEEDBACK_APP = "pocketcad-kotlin"
internal const val FEEDBACK_ORIGIN = "https://cad.verdantbloom.bar"

/** The words of the file format, which may stay in an error message. */
private val FORMAT_WORDS = setOf(
    "format", "version", "features", "root", "id", "type", "x", "y", "z", "r", "h", "segments", "points", "input", "inputs",
    "translate", "rotate",
)

/** What goes along with the user's words: counts and the error on screen, nothing out of the document. */
internal fun feedbackState(state: ModelState): JsonObject = buildJsonObject {
    put("triangles", state.mesh?.triangleCount ?: 0)
    put("features", state.document.features.size)
    put("busy", state.busy)
    put("editing", state.selected != null)
    // A model's messages quote the names in it; what a file is called is not in errorToReport at all.
    val error = state.error?.let { state.errorToReport ?: it } ?: state.failure?.message ?: state.refusal?.message
    if (error != null) put("error", withoutNames(error, FORMAT_WORDS))
}
