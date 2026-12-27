package bar.verdantbloom.pocketcad.core

/** What an end of a prism is in the part, for the people who choose it. */
enum class RimKind { TOP, BOTTOM, POCKET_OPENING, POCKET_FLOOR, BOSS_FOOT }

/** Why an edge cannot be rounded or bevelled. */
enum class RimObstacle {
    /** Another step has all of it already. */
    TAKEN,
    /** A step at the same end of the prism is in the way. */
    END_TAKEN,
    /** The sketch of the pocket is not on a face of the solid. */
    OPENING_NOT_ON_SKETCH,
    /** The cut goes right through. */
    NO_FLOOR,
    /** Only a pad knows where it leaves the other solid. */
    NOT_A_PAD,
    /** The boss does not stand on its sketch plane. */
    FOOT_NOT_ON_SKETCH,
}

/**
 * One outline of a prism that could be rounded or bevelled. [on] is the feature that the new step goes on. [lines] are
 * the closed loops of the edge where they are in the finished part, each with the names of its edges.
 */
class RimPlace(val prism: String, val on: String, val at: Place, val kind: RimKind, val obstacle: RimObstacle?, val lines: List<Line>) {
    /** [free] is false when another step has this loop already. Point k and the next one are the ends of edge k. */
    class Line(val points: List<Vec3>, val owners: List<String>, val free: Boolean) {
        /** One name for each edge or curve, in order. */
        val names get() = owners.distinct()
    }
}

/**
 * Finds the outlines that rounds and bevels can go on. The steps always go on the prism, before it is cut out, joined
 * or moved, so for a pocket or boss it has to be found out which end of its pad is which edge of the part.
 */
object RimPlaces {
    /** [solid] gives the mesh of an earlier feature, or null when it has none. */
    fun of(d: Document, solid: (String) -> Mesh?): List<RimPlace> {
        val needed = hashSetOf(d.root)
        for (f in d.features.asReversed()) if (f.id in needed) needed += f.inputs
        return d.features.filter { it.id in needed && it.takesRims && it !is Rim }.flatMap { of(d, it, needed, solid) }
    }

    /** The place of a round or bevel that is there already, or null when its outline cannot be made. */
    fun of(d: Document, rim: Rim): RimPlace? {
        val (prism, _) = Rims.chain(d, rim)
        val outline = outlineOrNull(d, prism) ?: return null
        return RimPlace(prism.id, rim.id, rim.at, kind(d, rim), null, lines(outline, rim.at, Way(d, rim, null).moves) { true })
    }

    /** What the edge of a round or bevel is in the part. */
    fun kind(d: Document, rim: Rim): RimKind = when (Way(d, rim, null).op) {
        BooleanOp.SUBTRACT -> if (rim.at.isAtPlane) RimKind.POCKET_OPENING else RimKind.POCKET_FLOOR
        else -> if (rim.at.isAtPlane) RimKind.BOSS_FOOT else if (rim.at == Place.TOP) RimKind.TOP else RimKind.BOTTOM
    }

    class Hit(val place: RimPlace, val line: RimPlace.Line, val side: String)

    /**
     * The edge under the pixel ([x], [y]), at most [reach] pixels away. Edges that [solid] hides do not count, and of
     * those that are about as near it is the one in front.
     */
    fun nearest(places: List<RimPlace>, solid: Mesh?, camera: OrbitCamera, width: Int, height: Int, x: Double, y: Double, reach: Double): Hit? {
        class Near(val hit: Hit, val away: Double, val at: Vec3, val depth: Double)

        val near = ArrayList<Near>()
        for (place in places) for (line in place.lines) {
            val p = line.points.map { camera.project(it, width, height) }
            for (k in p.indices) {
                val next = (k + 1) % p.size
                val a = p[k]
                val b = p[next]
                val length = (b.x - a.x) * (b.x - a.x) + (b.y - a.y) * (b.y - a.y)
                val t = if (length == 0.0) 0.0 else (((x - a.x) * (b.x - a.x) + (y - a.y) * (b.y - a.y)) / length).coerceIn(0.0, 1.0)
                fun between(from: Double, to: Double) = from + t * (to - from)
                val away = Vec2(x, y).distanceTo(Vec2(between(a.x, b.x), between(a.y, b.y)))
                if (away > reach) continue
                val from = line.points[k]
                val to = line.points[next]
                near += Near(Hit(place, line, line.owners[k]), away, Vec3(between(from.x, to.x), between(from.y, to.y), between(from.z, to.z)), between(a.z, b.z))
            }
        }
        val shown = if (solid == null || solid.isEmpty) near else near.filterNot { solid.blocks(it.at, camera.toViewer, solid.bounds.diagonal * 1e-3) }
        val best = shown.minOfOrNull { it.away } ?: return null
        return shown.filter { it.away <= best + reach / 3 }.maxBy { it.depth }.hit
    }

    private fun outlineOrNull(d: Document, prism: Feature) = try {
        Rims.outline(d, prism)
    } catch (_: CadException) {
        null
    }

    /** What happens to the solid of [from]: how it is moved, and then the first solid it is cut out of or joined to. */
    private class Way(d: Document, from: Feature, needed: Set<String>?) {
        val moves = ArrayList<Transform>()
        var op: BooleanOp? = null
        var base: String? = null

        /** How many of [moves] come before the boolean. */
        var movesBefore = 0

        init {
            var at = from
            while (true) {
                val user = d.features.firstOrNull { at.id in it.inputs && (needed == null || it.id in needed) } ?: break
                if (user is Transform) moves += user
                if (op == null && user is Combine && user.inputs.size > 1 && user.inputs[0] != at.id && user.op != BooleanOp.INTERSECT) {
                    op = user.op
                    base = user.inputs[0]
                    movesBefore = moves.size
                }
                at = user
            }
        }
    }

    private fun move(points: List<Vec3>, moves: List<Transform>): List<Vec3> {
        val start = Mesh(DoubleArray(points.size * 3) { points[it / 3].run { if (it % 3 == 0) x else if (it % 3 == 1) y else z } }, IntArray(0))
        val p = moves.fold(start) { mesh, t -> Tessellator.transform(mesh, t.translate, t.rotate) }.positions
        return List(points.size) { Vec3(p[it * 3], p[it * 3 + 1], p[it * 3 + 2]) }
    }

    private fun lines(o: Outline, at: Place, moves: List<Transform>, free: (Loop) -> Boolean) =
        o.loops.map { l -> RimPlace.Line(move(l.points.map { o.place(it, o.height(at)) }, moves), l.owners, free(l)) }

    private fun of(d: Document, prism: Feature, needed: Set<String>, solid: (String) -> Mesh?): List<RimPlace> {
        val outline = outlineOrNull(d, prism) ?: return emptyList()
        // The steps that lead to the result; others may use the same prism.
        val rims = ArrayList<Rim>()
        while (true) {
            val last = rims.lastOrNull() ?: prism
            rims += d.features.firstOrNull { it is Rim && it.input == last.id && it.id in needed } as Rim? ?: break
        }
        val end = rims.lastOrNull() ?: prism
        val way = Way(d, end, needed)
        val before = way.moves.take(way.movesBefore)
        val base = way.base?.let(solid)?.takeIf { !it.isEmpty }

        /** Beside the middle of the edges, in the material around them: is there any of the other solid at this height? */
        fun beside(w: Double): List<Boolean> {
            val size = outline.loops.maxOf { l -> l.points.maxOf { p -> p.distanceTo(l.points[0]) } }
            val off = maxOf(size * 1e-4, 1e-4)
            val at = outline.loops.flatMap { l ->
                // A few are enough, and a circle can have a thousand.
                val step = maxOf(1, l.points.size / 16)
                (l.points.indices step step).map { k ->
                    val p = l.points[k]
                    val q = l.points[(k + 1) % l.points.size]
                    val length = p.distanceTo(q)
                    outline.place(Vec2((p.x + q.x) / 2 + (q.y - p.y) / length * off, (p.y + q.y) / 2 - (q.x - p.x) / length * off), w)
                }
            }
            return move(at, before).map(base!!::contains)
        }

        /**
         * Is the surface of the other solid in the sketch plane, on the side that [at] is for? A mouth widens a pocket
         * inside the material below the plane; a foot widens a boss in the open above it.
         */
        fun onSurface(at: Place): Boolean {
            val near = maxOf(outline.high - outline.low, 1.0) * 1e-4
            val inside = if ((at == Place.MOUTH) == (way.op == BooleanOp.SUBTRACT)) -near else near
            return beside(inside).zip(beside(-inside)).any { (a, b) -> a && !b }
        }

        /** Is some of the other solid right behind this end? */
        fun covered(at: Place): List<Boolean> {
            val near = maxOf(outline.high - outline.low, 1.0) * 1e-4
            return beside(if (at == Place.TOP) outline.high + near else outline.low - near)
        }

        fun place(at: Place, kind: RimKind, obstacle: RimObstacle? = null): RimPlace {
            val here = rims.filter { it.at == at }.map { Rims.chosen(it, outline.loops) }
            fun free(l: Loop) = here.none { edges -> edges[outline.loops.indexOf(l)].any { it } }
            val why = obstacle ?: when {
                rims.any { !it.at.goesWith(at) } -> RimObstacle.END_TAKEN
                outline.loops.none(::free) -> RimObstacle.TAKEN
                else -> null
            }
            return RimPlace(prism.id, end.id, at, kind, why, lines(outline, at, way.moves, ::free))
        }

        val op = way.op ?: return listOf(place(Place.TOP, RimKind.TOP), place(Place.BOTTOM, RimKind.BOTTOM))
        val atPlane = if (op == BooleanOp.SUBTRACT) RimKind.POCKET_OPENING else RimKind.BOSS_FOOT
        val out = ArrayList<RimPlace>()
        // Without the other solid nothing can be measured. The longer part of a pad is then taken for the pocket or boss.
        val surface = if (prism !is Pad) null else listOf(Place.MOUTH, Place.FOOT).firstOrNull {
            if (base != null) onSurface(it) else (it == Place.MOUTH) == (prism.h2 > prism.h)
        }
        out += when {
            surface != null -> place(surface, atPlane)
            prism !is Pad -> place(Place.TOP, atPlane, RimObstacle.NOT_A_PAD)
            else -> place(Place.MOUTH, atPlane, if (op == BooleanOp.SUBTRACT) RimObstacle.OPENING_NOT_ON_SKETCH else RimObstacle.FOOT_NOT_ON_SKETCH)
        }
        val ends = listOf(Place.TOP, Place.BOTTOM)
        if (op == BooleanOp.SUBTRACT) {
            val floors = ends.filter { at -> if (base != null) covered(at).any { it } else surface == null || at.isUpper != surface.isUpper }
            for (at in floors) out += place(at, RimKind.POCKET_FLOOR)
            if (floors.isEmpty()) out += place(Place.BOTTOM, RimKind.POCKET_FLOOR, RimObstacle.NO_FLOOR)
        } else {
            for (at in ends) if (if (base != null) covered(at).any { !it } else surface == null || at.isUpper != surface.isUpper) {
                out += place(at, if (at == Place.TOP) RimKind.TOP else RimKind.BOTTOM)
            }
        }
        return out
    }
}
