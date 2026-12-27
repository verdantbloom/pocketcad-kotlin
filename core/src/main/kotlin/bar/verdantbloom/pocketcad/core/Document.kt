package bar.verdantbloom.pocketcad.core

import kotlinx.serialization.json.JsonObject

data class Vec2(val x: Double, val y: Double)

data class Vec3(val x: Double, val y: Double, val z: Double)

sealed interface Feature {
    val id: String
    val inputs: List<String> get() = emptyList()
}

data class Box(override val id: String, val x: Double, val y: Double, val z: Double) : Feature

data class Cylinder(override val id: String, val r: Double, val h: Double, val segments: Int) : Feature

data class Sphere(override val id: String, val r: Double, val segments: Int) : Feature

data class Extrude(override val id: String, val points: List<Vec2>, val h: Double) : Feature

data class Transform(
    override val id: String,
    val input: String,
    val translate: Vec3,
    val rotate: Vec3,
) : Feature {
    override val inputs get() = listOf(input)
}

enum class BooleanOp { UNION, SUBTRACT, INTERSECT }

data class Combine(
    override val id: String,
    val op: BooleanOp,
    override val inputs: List<String>,
) : Feature

/**
 * A validated document. [source] is the JSON it was read from, kept whole so that fields this
 * version does not know survive a save.
 */
class Document internal constructor(
    val name: String,
    val version: Int,
    val features: List<Feature>,
    val root: String,
    val source: JsonObject,
) {
    /** The numbers that were not edited are written exactly as they were read. */
    fun toJson(): String = source.toString()

    fun feature(id: String): Feature? = features.find { it.id == id }

    /** The features that take [id] as an input, in document order. */
    fun usersOf(id: String): List<String> = features.filter { id in it.inputs }.map { it.id }

    override fun equals(other: Any?) = this === other || other is Document && source == other.source
    override fun hashCode() = source.hashCode()
}
