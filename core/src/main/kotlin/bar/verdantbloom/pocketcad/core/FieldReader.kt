package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** Strict access to JSON values: a string holding a number is not a number. */
internal object Values {
    private val NUMBER = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

    fun string(e: JsonElement?): String? = (e as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** Null unless [e] is a JSON number. Overflow gives an infinity, which callers reject. */
    fun number(e: JsonElement?): Double? {
        if (e !is JsonPrimitive || e is JsonNull || e.isString || !NUMBER.matches(e.content)) return null
        return e.content.toDouble()
    }

    fun flag(e: JsonElement?): Boolean? = (e as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    fun plain(e: JsonElement?): String = e.toString().take(40)
}

/** The fields of one object in feature [id]. [what] names the object in messages, and [own] is its own id. */
internal class Fields(val id: String, val what: String, val o: JsonObject, val own: String = id) {
    fun bad(problem: String): Nothing = throw CadException(ErrorCode.INVALID, id, "$what $problem")

    fun text(name: String): String? = Values.string(o[name])

    /** A missing number is [default], or an error when there is none. */
    fun finite(name: String, default: Double? = null): Double = finite(o[name] ?: return default ?: bad("has no \"$name\""), name)

    fun finite(e: JsonElement, name: String): Double {
        val v = Values.number(e) ?: bad("needs \"$name\" to be a number")
        if (!v.isFinite()) bad("has a value in \"$name\" that is too large")
        return v
    }

    fun size(name: String): Double {
        val v = finite(name)
        if (v <= 0.0) bad("needs \"$name\" to be greater than 0, but it is ${Values.plain(o[name])}")
        return v
    }

    fun count(name: String, range: IntRange): Int {
        val v = finite(name)
        if (v != Math.rint(v) || v < range.first || v > range.last) {
            bad("needs \"$name\" to be a whole number from ${range.first} to ${range.last}, but it is ${Values.plain(o[name])}")
        }
        return v.toInt()
    }

    fun flag(name: String, default: Boolean): Boolean =
        Values.flag(o[name] ?: return default) ?: bad("needs \"$name\" to be true or false")
}
