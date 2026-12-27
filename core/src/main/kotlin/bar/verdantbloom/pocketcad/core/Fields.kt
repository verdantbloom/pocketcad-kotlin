package bar.verdantbloom.pocketcad.core

import java.math.BigDecimal
import kotlin.math.abs

/** What a number in a feature means, and so which values it may have. */
enum class Quantity(val step: Int) {
    LENGTH(1), EXTENT(1), POSITION(1), ANGLE(15), COUNT(1), STEPS(1);

    /** What is wrong with [value], phrased to follow the name of the field, or null when it is allowed. */
    fun problem(value: Double): String? = when {
        !value.isFinite() -> "is too large"
        this == LENGTH && value <= 0 -> "must be greater than 0"
        this == EXTENT && value < 0 -> "must be 0 or more"
        this == COUNT -> count(value, DocumentReader.SEGMENTS)
        this == STEPS -> count(value, DocumentReader.STEPS)
        else -> null
    }

    private fun count(value: Double, range: IntRange) =
        if (value == Math.rint(value) && value.toInt() in range) null else "must be a whole number from ${range.first} to ${range.last}"
}

/** Where a number is stored: a field, or one entry of a field that holds a list. */
data class NumberKey(val field: String, val index: Int? = null)

data class NumberField(val key: NumberKey, val quantity: Quantity, val value: Double)

/** The single numbers of a feature, in the order to show them. The points of an extrusion are not included. */
val Feature.numbers: List<NumberField>
    get() = when (this) {
        is Box -> listOf(length("x", x), length("y", y), length("z", z))
        is Cylinder -> listOf(length("r", r), length("h", h), count(segments))
        is Sphere -> listOf(length("r", r), count(segments))
        is Extrude -> listOf(length("h", h))
        is Transform -> vector("translate", Quantity.POSITION, translate) + vector("rotate", Quantity.ANGLE, rotate)
        is Combine -> emptyList()
        is Sketch -> listOf(NumberField(NumberKey("offset"), Quantity.POSITION, offset))
        // Either height may be 0, but not both.
        is Pad -> listOf(
            NumberField(NumberKey("h"), if (h2 > 0) Quantity.EXTENT else Quantity.LENGTH, h),
            NumberField(NumberKey("h2"), if (h > 0) Quantity.EXTENT else Quantity.LENGTH, h2),
        )
        is Rim -> when (shape) {
            is RoundShape -> listOf(length("r", shape.r), NumberField(NumberKey("segments"), Quantity.STEPS, shape.segments.toDouble()))
            is BevelShape -> listOf(length("d", shape.d), length("d2", shape.d2))
        }
    }

private fun length(field: String, value: Double) = NumberField(NumberKey(field), Quantity.LENGTH, value)
private fun count(value: Int) = NumberField(NumberKey("segments"), Quantity.COUNT, value.toDouble())
private fun vector(field: String, quantity: Quantity, v: Vec3) =
    listOf(v.x, v.y, v.z).mapIndexed { i, value -> NumberField(NumberKey(field, i), quantity, value) }

/** Numbers as people type and read them. */
object NumberText {
    private val TYPED = Regex("[+-]?([0-9]+\\.?[0-9]*|\\.[0-9]+)([eE][+-]?[0-9]+)?")

    /** Null unless [text] is a number. A comma counts as the decimal point only where people write it that way. */
    fun parse(text: String, decimalComma: Boolean = false): Double? {
        val plain = text.trim().replace('\u2212', '-').let { if (decimalComma) it.replace(',', '.') else it }
        return if (TYPED.matches(plain)) plain.toDouble() else null
    }

    /** The shortest text that reads back as the same number. */
    fun of(value: Double): String =
        if (value == Math.rint(value) && abs(value) < 1e15) value.toLong().toString() else value.toString()

    /** Adds in decimal, so that 0.1 and 0.2 make 0.3. */
    fun add(value: Double, change: Int): Double = (BigDecimal(value.toString()) + BigDecimal(change)).toDouble()
}
