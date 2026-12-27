package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * The open document with its undo history. Documents never change, so the history keeps the documents themselves,
 * which share every feature that stayed the same.
 */
class Editor(document: Document, private val maxSteps: Int = 200) {
    var document = document
        private set
    private val before = ArrayDeque<Document>()
    private val after = ArrayDeque<Document>()
    private var group: Any? = null

    val canUndo get() = before.isNotEmpty()
    val canRedo get() = after.isNotEmpty()

    /**
     * Changes the document. Changes in a row with the same [group] make one undo step, so that typing "125" is not
     * three. When [edit] throws, nothing has changed.
     */
    fun change(group: Any? = null, edit: (Document) -> Document) {
        val next = edit(document)
        if (next == document) return
        if (group == null || group != this.group || before.isEmpty()) {
            before.addLast(document)
            if (before.size > maxSteps) before.removeFirst()
        }
        this.group = group
        after.clear()
        document = next
    }

    /** The next change starts a new undo step, whatever its group. */
    fun endGroup() {
        group = null
    }

    /** Takes back what was changed with this [group], as if it never happened. */
    fun revert(group: Any) {
        if (group == this.group) document = before.removeLast()
        endGroup()
    }

    fun undo() = step(before, after)

    fun redo() = step(after, before)

    private fun step(from: ArrayDeque<Document>, to: ArrayDeque<Document>) {
        endGroup()
        to.addLast(document)
        document = from.removeLastOrNull() ?: return Unit.also { to.removeLast() }
    }
}

/**
 * The work in progress as it is kept between runs of the app: the document, its file, whether it was saved, and the
 * [sketch] that was open for drawing.
 */
class Session(val document: Document, val file: String?, val changed: Boolean, val sketch: OpenSketch? = null) {
    fun write(): String = JsonObject(
        buildMap {
            if (file != null) put("file", JsonPrimitive(file))
            put("changed", JsonPrimitive(changed))
            put("document", document.source)
            sketch?.let { put("sketch", it.write()) }
        },
    ).toString()

    companion object {
        fun read(text: String): Session {
            val o = try {
                Json.parseToJsonElement(text) as? JsonObject
            } catch (e: SerializationException) {
                throw CadException(ErrorCode.INVALID, null, "The saved work is damaged", e)
            }
            val document = o?.get("document") as? JsonObject ?: throw CadException(ErrorCode.INVALID, null, "The saved work is damaged")
            return Session(
                DocumentReader.read(document),
                (o["file"] as? JsonPrimitive)?.contentOrNull,
                (o["changed"] as? JsonPrimitive)?.booleanOrNull ?: true,
                OpenSketch.read(o["sketch"]),
            )
        }
    }
}

/** What someone was doing in a sketch: which one, with which tool, and the places chosen for a curve that is not finished. */
data class OpenSketch(val id: String, val tool: String, val construction: Boolean, val placed: List<Spot>) {
    internal fun write() = JsonObject(
        mapOf(
            "id" to JsonPrimitive(id), "tool" to JsonPrimitive(tool), "construction" to JsonPrimitive(construction),
            "placed" to JsonArray(
                placed.map {
                    when (it) {
                        is Spot.On -> JsonPrimitive(it.point)
                        is Spot.At -> JsonArray(listOf(JsonPrimitive(it.x), JsonPrimitive(it.y)))
                    }
                },
            ),
        ),
    )

    internal companion object {
        private fun spot(e: JsonElement): Spot? {
            Values.string(e)?.let { return Spot.On(it) }
            val (x, y) = (e as? JsonArray)?.takeIf { it.size == 2 }?.map { Values.number(it)?.takeIf(Double::isFinite) ?: return null } ?: return null
            return Spot.At(x, y)
        }

        /** Only a convenience, so anything unexpected is no error. */
        fun read(e: JsonElement?): OpenSketch? {
            val o = e as? JsonObject ?: return null
            return OpenSketch(
                Values.string(o["id"]) ?: return null, Values.string(o["tool"]).orEmpty(), Values.flag(o["construction"]) ?: false,
                (o["placed"] as? JsonArray).orEmpty().mapNotNull(::spot),
            )
        }
    }
}
