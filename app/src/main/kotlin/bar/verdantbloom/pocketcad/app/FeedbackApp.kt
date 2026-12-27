package bar.verdantbloom.pocketcad.app

import bar.verdantbloom.pocketcad.core.ConstraintType
import bar.verdantbloom.pocketcad.core.Sketch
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
    "translate", "rotate", "requires", "sketch", "pad", "plane", "offset", "XY", "XZ", "YZ", "h2", "entities", "constraints", "refs", "value",
    "driving", "construction", "a", "b", "center", "start", "end", "round", "bevel", "rims", "at", "top", "bottom", "mouth", "foot", "d", "d2", "loops", "sides",
) + ConstraintType.entries.map { it.word }

/** What goes along with the user's words: counts and the error on screen, nothing out of the document. */
internal fun feedbackState(state: ModelState): JsonObject = buildJsonObject {
    put("triangles", state.mesh?.triangleCount ?: 0)
    put("features", state.document.features.size)
    put("busy", state.busy)
    put("editing", state.selected != null)
    state.sketching?.let { s ->
        val sketch = state.document.feature(s.id) as? Sketch
        put("tool", s.tool.name.lowercase())
        put("entities", sketch?.entities?.size ?: 0)
        put("constraints", sketch?.constraints?.size ?: 0)
        s.freedom?.let { put("degreesOfFreedom", it.dof) }
    }
    // A model's messages quote the names in it; what a file is called is not in errorToReport at all.
    val error = state.error?.let { state.errorToReport ?: it } ?: state.failure?.message ?: state.refusal?.message
    if (error != null) put("error", withoutNames(error, FORMAT_WORDS))
}
