package bar.verdantbloom.pocketcad.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SketchLabelsTest {
    private fun read(entities: String, constraints: String) = DocumentReader.read(
        """{"format":"pocketcad","version":2,"name":"n","requires":["sketch"],"features":[
        {"id":"box1","type":"box","x":1,"y":1,"z":1},
        {"id":"sketch1","type":"sketch","plane":"XY","entities":[$entities],"constraints":[$constraints]}],"root":"box1"}""",
    ).feature("sketch1") as Sketch

    private fun point(id: String, x: Number, y: Number) = """{"id":"$id","type":"point","x":$x,"y":$y}"""
    private fun line(id: String, a: String, b: String) = """{"id":"$id","type":"line","a":"$a","b":"$b"}"""
    private fun rule(id: String, type: String, refs: String, value: Number? = null) =
        """{"id":"$id","type":"$type","refs":[${refs.split(" ").joinToString(",") { "\"$it\"" }}]${value?.let { ",\"value\":$it" }.orEmpty()}}"""

    /** 40 x 25 with a hole, as the screen test draws it. */
    private val plate = read(
        listOf(
            point("o", 0, 0), point("p1", 40, 25), point("p2", 40, 0), point("p3", 0, 25), point("p4", 12, 10),
            line("l1", "o", "p2"), line("l2", "p2", "p1"), line("l3", "p1", "p3"), line("l4", "p3", "o"),
            """{"id":"c1","type":"circle","center":"p4","r":5,"segments":64}""",
        ).joinToString(","),
        listOf(
            rule("k0", "fix", "o"), rule("k1", "horizontal", "l1"), rule("k2", "vertical", "l2"), rule("k3", "horizontal", "l3"), rule("k4", "vertical", "l4"),
            rule("k5", "distance_x", "o p1", 40), rule("k6", "distance_y", "o p1", 25), rule("k7", "distance_x", "o p4", 12),
            rule("k8", "distance_y", "o p4", 10), rule("k9", "diameter", "c1", 10),
        ).joinToString(","),
    )

    /** Many dimensions from one corner, and several constraints at one point. */
    private val crowded = read(
        listOf(
            point("o", 0, 0), point("p1", 10, 8), point("p2", 20, 16), point("p3", 30, 24), point("p4", 40, 30), point("p5", 40, 0),
            line("l1", "o", "p5"), line("l2", "p5", "p4"), line("l3", "o", "p4"),
        ).joinToString(","),
        (1..4).flatMap { listOf(rule("x$it", "distance_x", "o p$it", listOf(10, 20, 30, 40)[it - 1]), rule("y$it", "distance_y", "o p$it", listOf(8, 16, 24, 30)[it - 1])) }
            .plus(listOf(rule("d1", "distance", "o p4", 50), rule("h", "horizontal", "l1"), rule("v", "vertical", "l2"), rule("f", "fix", "o"), rule("q", "perpendicular", "l1 l2")))
            .joinToString(","),
    )

    private val windows = listOf(Triple(1080, 1000, 2.625), Triple(540, 480, 1.3125), Triple(1840, 1600, 2.0), Triple(700, 1200, 1.0), Triple(1500, 500, 2.625))

    private fun labels(dp: Double, font: Double) = SketchLabels(dp) { k -> Vec2((if (k.value != null) 26 else 11) * dp * font, 18 * dp * font) }

    @Test fun textsDoNotCoverEachOther() {
        for (sketch in listOf(plate, crowded)) for ((w, h, dp) in windows) for (font in listOf(1.0, 1.3)) {
            val labels = labels(dp, font)
            val all = labels.place(sketch, labels.fit(sketch, null, w, h).scale)
            assertEquals(sketch.constraints.map { it.id }.toSet(), all.map { it.constraint.id }.toSet())
            for ((i, a) in all.withIndex()) for (b in all.drop(i + 1)) {
                assertTrue(!a.box.meets(b.box), "${a.constraint.id} and ${b.constraint.id} at $w x $h, font $font")
            }
        }
    }

    @Test fun fittingShowsEveryDimension() {
        // Four dimensions beside each other do not fit in the lowest window with large texts.
        for (sketch in listOf(plate, crowded)) for ((w, h, dp) in windows) if (sketch === plate || h / dp > 200) for (font in listOf(1.0, 1.3)) {
            val labels = labels(dp, font)
            val view = labels.fit(sketch, null, w, h)
            val origin = view.toScreen(Vec2(0.0, 0.0), w, h)
            val window = Area(-origin.x, -origin.y, w - origin.x, h - origin.y)
            for (l in labels.place(sketch, view.scale)) assertTrue(l.extent in window, "${l.constraint.id} at $w x $h, font $font")
            for (p in SketchView.shown(sketch, null)) assertTrue(view.toScreen(p, w, h).let { it.x in 0.0..w.toDouble() && it.y in 0.0..h.toDouble() })
        }
    }

    @Test fun thePlateKeepsTextOffItsLines() {
        val labels = labels(2.625, 1.3)
        val view = labels.fit(plate, null, 1080, 1000)
        val index = SketchIndex(plate)
        val lines = plate.entities.filterIsInstance<LineEntity>().map { l -> listOf(l.a, l.b).map { index.point(it).let { p -> Vec2(p.x / view.scale, -p.y / view.scale) } } }
        for (l in labels.place(plate, view.scale)) for ((a, b) in lines) assertTrue(!l.box.meets(a, b), l.constraint.id)
    }

    @Test fun aWindowThatIsFarTooSmallStillShowsADrawing() {
        val view = labels(3.0, 1.3).fit(crowded, null, 200, 60)
        assertTrue(view.scale <= 3.0001 * SketchView.fit(crowded, null, 200, 60).scale)
        assertTrue(abs(view.center.x) < 100)
    }

    @Test fun aSegmentMeetsABoxOnlyWhereItPassesThrough() {
        val box = Area(0.0, 0.0, 10.0, 10.0)
        assertTrue(box.meets(Vec2(-5.0, 5.0), Vec2(15.0, 5.0)))
        assertTrue(box.meets(Vec2(2.0, 2.0), Vec2(3.0, 3.0)))
        assertTrue(!box.meets(Vec2(-5.0, 8.0), Vec2(3.0, 20.0)))
        assertTrue(!box.meets(Vec2(-5.0, 5.0), Vec2(-1.0, 5.0)))
        assertTrue(!box.meets(Vec2(12.0, 0.0), Vec2(12.0, 10.0)))
    }
}
