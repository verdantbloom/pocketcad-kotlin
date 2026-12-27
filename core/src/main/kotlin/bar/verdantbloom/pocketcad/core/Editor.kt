package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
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

    fun undo() = step(before, after)

    fun redo() = step(after, before)

    private fun step(from: ArrayDeque<Document>, to: ArrayDeque<Document>) {
        endGroup()
        to.addLast(document)
        document = from.removeLastOrNull() ?: return Unit.also { to.removeLast() }
    }
}

/** The work in progress as it is kept between runs of the app: the document, its file, and whether it was saved. */
class Session(val document: Document, val file: String?, val changed: Boolean) {
    fun write(): String = JsonObject(
        buildMap {
            if (file != null) put("file", JsonPrimitive(file))
            put("changed", JsonPrimitive(changed))
            put("document", document.source)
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
            )
        }
    }
}
