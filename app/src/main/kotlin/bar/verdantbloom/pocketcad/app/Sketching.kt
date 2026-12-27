package bar.verdantbloom.pocketcad.app

import bar.verdantbloom.pocketcad.core.Document
import bar.verdantbloom.pocketcad.core.Freedom
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.Spot

/** What a touch does in a sketch. [places] is how many of them one curve takes. */
enum class Tool(val places: Int, val label: Int) {
    SELECT(0, R.string.tool_select),
    LINE(2, R.string.tool_line),
    RECTANGLE(2, R.string.tool_rectangle),
    CIRCLE(2, R.string.tool_circle),
    ARC(3, R.string.tool_arc),
    POINT(1, R.string.tool_point),
}

/** What a sketch is turned into. */
enum class Solid { PAD, JOIN, POCKET }

/** The state of an open sketch that is not in the document. */
data class Sketching(
    val id: String,
    val tool: Tool = Tool.SELECT,
    /** New curves are construction. */
    val construction: Boolean = false,
    /** The places chosen so far for the curve that is being drawn. */
    val placed: List<Spot> = emptyList(),
    /** [placed] is the end of the line before, not something that was just chosen. */
    val chained: Boolean = false,
    /** Selected entities in the order of selecting, or one constraint. */
    val picked: List<String> = emptyList(),
    /** The drawing while something is dragged. */
    val preview: Sketch? = null,
    /** Null while it is not known, or when the sketch cannot be solved here. */
    val freedom: Freedom? = null,
    /** The sketch that [freedom] is about. */
    val measured: Sketch? = null,
    /** The constraints that stood in the way of the last change. */
    val conflict: Set<String> = emptySet(),
) {
    /** The same after the document changed: without what is gone. Null when the sketch itself is. */
    fun follow(document: Document): Sketching? {
        val sketch = document.feature(id) as? Sketch ?: return null
        val left = (sketch.entities.map { it.id } + sketch.constraints.map { it.id }).toSet()
        return copy(placed = placed.filter { it.on(sketch) != null }, picked = picked.filter(left::contains), preview = null, conflict = emptySet())
    }

    fun pickedEntities(document: Document): List<String> {
        val entities = (document.feature(id) as Sketch).entities.mapTo(HashSet()) { it.id }
        return picked.filter(entities::contains)
    }
}
