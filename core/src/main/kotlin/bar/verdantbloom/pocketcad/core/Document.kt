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

/** The base planes. Each has a right-handed frame: sketch x, sketch y, and the normal, along which [Sketch.offset] counts. */
enum class Plane(val x: Vec3, val y: Vec3, val normal: Vec3) {
    XY(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0)),
    XZ(Vec3(1.0, 0.0, 0.0), Vec3(0.0, 0.0, 1.0), Vec3(0.0, -1.0, 0.0)),
    YZ(Vec3(0.0, 1.0, 0.0), Vec3(0.0, 0.0, 1.0), Vec3(1.0, 0.0, 0.0));

    /** The world point at ([px], [py]) in the sketch and height [w] along the normal. */
    fun place(px: Double, py: Double, w: Double): Vec3 = when (this) {
        XY -> Vec3(px, py, w)
        XZ -> Vec3(px, -w, py)
        YZ -> Vec3(w, px, py)
    }
}

/** A flat drawing. It makes no solid by itself; a [Pad] does. */
data class Sketch(
    override val id: String,
    val plane: Plane,
    val offset: Double,
    val entities: List<Entity>,
    val constraints: List<Constraint>,
) : Feature

/** The profile of [sketch], from [h2] below its plane to [h] above it. */
data class Pad(override val id: String, val sketch: String, val h: Double, val h2: Double) : Feature {
    override val inputs get() = listOf(sketch)
}

/** Where a round or bevel goes. Top and bottom are the ends of a prism; mouth and foot are where a pad passes its sketch plane. */
enum class Place(val word: String) {
    TOP("top"), BOTTOM("bottom"), MOUTH("mouth"), FOOT("foot");

    /** At the upper of the two ends, or on the way there. */
    val isUpper get() = this == TOP || this == MOUTH
    val isAtPlane get() = this == MOUTH || this == FOOT

    /** May both be on one prism? */
    fun goesWith(o: Place) = this == o || isUpper != o.isUpper && !(isAtPlane && o.isAtPlane)
}

sealed interface RimShape {
    /** x is how far the outline is moved in, y the distance from the end; from the wall to the end. */
    val steps: List<Vec2>
}

data class RoundShape(val r: Double, val segments: Int) : RimShape {
    override val steps
        get() = List(segments + 1) { k ->
            val angle = 90.0 * k / segments
            Vec2(r * (1 - Tessellator.cosDeg(angle)), r * (1 - Tessellator.sinDeg(angle)))
        }
}

/** [d] goes into the end face, [d2] along the wall. */
data class BevelShape(val d: Double, val d2: Double) : RimShape {
    override val steps get() = listOf(Vec2(0.0, d2), Vec2(d, 0.0))
}

/** A round or bevel along the outline of a prism. Without [loops] and [sides] it takes all of it. */
data class Rim(
    override val id: String,
    val input: String,
    val at: Place,
    val shape: RimShape,
    /** Whole loops of a pad, each by the name of anything in it. */
    val loops: List<String>? = null,
    /** Single walls. */
    val sides: List<String>? = null,
) : Feature {
    override val inputs get() = listOf(input)
}

/** What a round or bevel can be put on. */
val Feature.takesRims get() = this is Box || this is Cylinder || this is Extrude || this is Pad || this is Rim

/** Everything but a sketch gives a solid. */
val Feature.isSolid get() = this !is Sketch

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
