package bar.verdantbloom.pocketcad.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bar.verdantbloom.pocketcad.core.CircleEntity
import bar.verdantbloom.pocketcad.core.Constraint
import bar.verdantbloom.pocketcad.core.ConstraintType
import bar.verdantbloom.pocketcad.core.Freedom
import bar.verdantbloom.pocketcad.core.Measure
import bar.verdantbloom.pocketcad.core.NumberText
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Picking
import bar.verdantbloom.pocketcad.core.PointEntity
import bar.verdantbloom.pocketcad.core.Profiles
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.SketchIndex
import bar.verdantbloom.pocketcad.core.SketchView
import bar.verdantbloom.pocketcad.core.Snap
import bar.verdantbloom.pocketcad.core.Spot
import bar.verdantbloom.pocketcad.core.ValueRule
import bar.verdantbloom.pocketcad.core.Vec2
import bar.verdantbloom.pocketcad.core.distanceTo
import bar.verdantbloom.pocketcad.core.labelSpot
import kotlin.math.ceil
import kotlin.math.floor

/** How the 3D view has to look to lie behind the drawing, or null when nothing is being drawn. */
fun sketchCamera(model: ModelViewModel, state: ModelState, height: Int): OrbitCamera? {
    val sketch = state.sketching?.let { state.document.feature(it.id) as? Sketch } ?: return null
    return (model.sketchView ?: SketchView()).camera(sketch, height)
}

/** The finger is this far below the cross while aiming, so that it does not hide it. */
private val AIM_ABOVE = 72.dp
private val REACH = 22.dp
private const val HOLD = 250L

/** What the finger is doing right now. */
private class Aim(val snap: Snap?, val at: Vec2, val point: String? = null) {
    /** A dragged point is where the solver put it, which can be known only after the finger moved. */
    fun on(sketch: Sketch) = snap?.at ?: sketch.entities.firstNotNullOfOrNull { (it as? PointEntity)?.takeIf { p -> p.id == point }?.at } ?: at
}

/** The drawing itself, over the 3D view. Everything here is seen straight from the front of the sketch plane. */
@Composable
fun SketchCanvas(model: ModelViewModel, state: ModelState, s: Sketching, clear: Modifier) {
    val stored = state.document.feature(s.id) as? Sketch ?: return
    val sketch = s.preview ?: stored
    var size by remember { mutableStateOf(IntSize.Zero) }
    var aim by remember { mutableStateOf<Aim?>(null) }
    LaunchedEffect(size, model.sketchView == null, state.opening) {
        if (size != IntSize.Zero && model.sketchView == null) {
            model.sketchView = SketchView.fit(stored, model.state.value.mesh?.takeIf { !it.isEmpty }?.bounds, size.width, size.height)
        }
    }
    val view = model.sketchView ?: SketchView()
    val now by rememberUpdatedState(s to sketch)
    val measurer = rememberTextMeasurer(64)
    val look = Look(MaterialTheme.colorScheme, measurer)
    val description = stringResource(R.string.drawing_description)

    Box(Modifier.fillMaxSize()) {
        Canvas(
            Modifier.fillMaxSize().onSizeChanged { size = it }.semantics { contentDescription = description }.pointerInput(model) {
                val reach = REACH.toPx()
                fun view() = model.sketchView ?: SketchView()
                fun at(p: Offset) = view().toSketch(p.x.toDouble(), p.y.toDouble(), size.width, size.height)
                fun step() = Picking.gridStep(6.dp.toPx() * view().scale)
                fun snap(p: Offset, reach: Float): Snap {
                    val (state, sketch) = now
                    // The places of a curve in progress are not in the document yet.
                    val close = state.placed.dropLast(1).firstOrNull { it is Spot.At && it.on(sketch)!!.distanceTo(at(p)) <= reach * view().scale }
                    if (close != null && state.tool == Tool.LINE) return Snap(close, close.on(sketch)!!, null)
                    return Picking.snap(sketch, at(p), reach * view().scale, step(), state.placed.lastOrNull(), state.tool == Tool.LINE)
                }

                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val begin = down.position
                    val drawing = now.first.tool != Tool.SELECT
                    var mode = Mode.TAP
                    var last = begin
                    var grabbed: String? = null
                    try {
                        while (true) {
                            val event = if (mode == Mode.TAP && drawing) withTimeoutOrNull(HOLD) { awaitPointerEvent() } else awaitPointerEvent()
                            if (event == null) {
                                mode = Mode.AIM
                                aim = lift(last).let { p -> Aim(snap(p, reach / 2), at(p)) }
                                continue
                            }
                            val pressed = event.changes.count { it.pressed }
                            if (pressed >= 2 && mode != Mode.VIEW) {
                                // A second finger always means the view.
                                if (mode == Mode.DRAG) model.cancelDrag()
                                mode = Mode.VIEW
                                aim = null
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: event.changes[0]
                            when (mode) {
                                Mode.VIEW -> {
                                    val middle = event.calculateCentroid()
                                    if (middle != Offset.Unspecified) {
                                        val pan = event.calculatePan()
                                        model.sketchView = view().pan(pan.x.toDouble(), pan.y.toDouble())
                                            .zoom(event.calculateZoom().toDouble(), middle.x.toDouble(), middle.y.toDouble(), size.width, size.height)
                                    }
                                }
                                Mode.TAP -> if ((change.position - begin).getDistance() > viewConfiguration.touchSlop) {
                                    if (drawing) {
                                        mode = Mode.AIM
                                    } else {
                                        grabbed = Picking.nearest(now.second, at(begin), reach * view().scale)?.id
                                        mode = if (grabbed != null && model.startDrag(grabbed)) Mode.DRAG else if (grabbed != null) Mode.NOTHING else Mode.VIEW
                                    }
                                }
                                else -> Unit
                            }
                            last = change.position
                            if (mode == Mode.AIM) aim = lift(last).let { p -> Aim(snap(p, reach / 2), at(p)) }
                            if (mode == Mode.DRAG && change.positionChanged()) aim = follow(model, now.second, grabbed!!, at(begin), at(last), step())
                            event.changes.forEach { it.consume() }
                            if (pressed == 0) {
                                if (!change.changedToUp() && mode == Mode.TAP && change.isConsumed.not()) break
                                when (mode) {
                                    Mode.TAP -> if (drawing) model.place(snap(last, reach)) else select(model, now.second, now.first, last, view(), size, reach, at(last))
                                    Mode.AIM -> aim?.snap?.let(model::place)
                                    Mode.DRAG -> model.endDrag()
                                    else -> Unit
                                }
                                mode = Mode.NOTHING
                                break
                            }
                        }
                    } finally {
                        aim = null
                        // The gesture was taken away, such as by the system's back swipe.
                        if (mode == Mode.DRAG) model.cancelDrag()
                    }
                }
            },
        ) {
            val drawing = Drawing(this, sketch, s, view, look)
            drawing.grid()
            drawing.all(aim)
            aim?.let { drawing.loupe(it) }
        }
        Status(state, s, stored, clear)
    }
}

private enum class Mode { TAP, AIM, DRAG, VIEW, NOTHING }

private fun androidx.compose.ui.unit.Density.lift(p: Offset) = Offset(p.x, p.y - AIM_ABOVE.toPx())

/** Moves what was [grabbed] along with the finger, from corner to corner of the grid. */
private fun follow(model: ModelViewModel, sketch: Sketch, grabbed: String, from: Vec2, to: Vec2, step: Double): Aim {
    val index = SketchIndex(model.state.value.document.feature(sketch.id) as? Sketch ?: sketch)
    return when (val e = index[grabbed]) {
        is PointEntity -> {
            val x = Picking.round(e.x + to.x - from.x, step)
            val y = Picking.round(e.y + to.y - from.y, step)
            model.dragTo(x - e.x, y - e.y)
            Aim(null, to, grabbed)
        }
        is CircleEntity -> {
            val c = index.center(e)
            model.dragTo(maxOf(step, Picking.round(c.distanceTo(to), step)), 0.0)
            Aim(null, to)
        }
        else -> {
            model.dragTo(Picking.round(to.x - from.x, step), Picking.round(to.y - from.y, step))
            Aim(null, to)
        }
    }
}

private fun select(model: ModelViewModel, sketch: Sketch, s: Sketching, finger: Offset, view: SketchView, size: IntSize, reach: Float, at: Vec2) {
    val hit = Picking.nearest(sketch, at, reach * view.scale)
    if (hit is PointEntity) return model.pick(hit.id)
    val labels = Labels(sketch, view, size.width.toFloat(), size.height.toFloat(), reach / 22f)
    val label = labels.all.minByOrNull { (it.at - finger).getDistance() }?.takeIf { (it.at - finger).getDistance() < reach * 0.8f }
    when {
        label != null -> if (listOf(label.constraint.id) == s.picked) model.pick(null) else model.pickConstraint(label.constraint.id)
        hit != null -> model.pick(hit.id)
        else -> model.pick(null)
    }
}

/** How free the drawing still is, and what is wrong with it. */
@Composable
private fun Status(state: ModelState, s: Sketching, sketch: Sketch, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val refusal = state.refusal?.message
    Card(
        modifier.widthIn(max = 480.dp),
        colors = CardDefaults.cardColors(if (refusal != null) scheme.errorContainer else scheme.surface.copy(alpha = 0.85f)),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
            Text(freedomText(sketch, s.freedom), style = MaterialTheme.typography.titleSmall, color = if (isFixed(s.freedom) && sketch.entities.size > 1) fixedColor(scheme) else Color.Unspecified)
            if (refusal != null) {
                Text(stringResource(R.string.nothing_changed, refusal.removeSuffix(".")), Modifier.hiddenInPicture(), style = MaterialTheme.typography.bodySmall)
                if (s.conflict.isNotEmpty()) {
                    val names = sketch.constraints.filter { it.id in s.conflict }.map { describe(it, sketch) }
                    if (names.isNotEmpty()) {
                        Text(stringResource(R.string.in_the_way) + " " + names.joinToString("; "), Modifier.hiddenInPicture(), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

fun isFixed(freedom: Freedom?) = freedom != null && freedom.dof == 0 && freedom.isSolved

private fun fixedColor(scheme: ColorScheme) = if (isDark(scheme)) Color(0xFF7FD88A) else Color(0xFF1B7A2C)

private fun isDark(scheme: ColorScheme) = scheme.surface.run { red + green + blue } < 1.5f

@Composable
fun freedomText(sketch: Sketch, freedom: Freedom?): String = when {
    sketch.constraints.any { it.type == null } -> stringResource(R.string.unknown_constraints)
    sketch.entities.size <= 1 -> stringResource(R.string.nothing_drawn)
    freedom == null -> stringResource(R.string.checking)
    !freedom.isSolved -> stringResource(R.string.does_not_fit)
    freedom.dof == 0 -> stringResource(R.string.fully_constrained)
    else -> pluralStringResource(R.plurals.degrees_of_freedom, freedom.dof, freedom.dof)
}

val ConstraintType.label
    get() = when (this) {
        ConstraintType.COINCIDENT -> R.string.constraint_coincident
        ConstraintType.POINT_ON -> R.string.constraint_point_on
        ConstraintType.HORIZONTAL -> R.string.constraint_horizontal
        ConstraintType.VERTICAL -> R.string.constraint_vertical
        ConstraintType.PARALLEL -> R.string.constraint_parallel
        ConstraintType.PERPENDICULAR -> R.string.constraint_perpendicular
        ConstraintType.EQUAL -> R.string.constraint_equal
        ConstraintType.TANGENT -> R.string.constraint_tangent
        ConstraintType.SYMMETRIC -> R.string.constraint_symmetric
        ConstraintType.MIDPOINT -> R.string.constraint_midpoint
        ConstraintType.FIX -> R.string.constraint_fix
        ConstraintType.DISTANCE -> R.string.constraint_distance
        ConstraintType.DISTANCE_X -> R.string.constraint_distance_x
        ConstraintType.DISTANCE_Y -> R.string.constraint_distance_y
        ConstraintType.RADIUS -> R.string.constraint_radius
        ConstraintType.DIAMETER -> R.string.constraint_diameter
        ConstraintType.ANGLE -> R.string.constraint_angle
    }

/** A constraint in words: what it is, its size, and what it is about. */
@Composable
fun describe(k: Constraint, sketch: Sketch): String {
    val type = k.type ?: return stringResource(R.string.constraint_unknown, k.word)
    val size = sizeOf(k, SketchIndex(sketch))?.let { " $it" }.orEmpty()
    return "${stringResource(type.label)}$size · ${k.refs.joinToString(", ")}"
}

/** The size of a dimension as people read it: what is set, or what is measured when it does not drive. */
fun sizeOf(k: Constraint, index: SketchIndex): String? {
    val type = k.type ?: return null
    if (type.value == ValueRule.NONE) return null
    val v = if (k.driving && k.value != null) k.value!! else Measure.of(index, type, k.refs)
    return NumberText.of(Math.rint(v * 1000) / 1000 + 0.0) + if (type == ConstraintType.ANGLE) "°" else ""
}

/** Where the constraints are written on the screen. Drawing and tapping both go by this. */
private class Labels(sketch: Sketch, view: SketchView, val width: Float, val height: Float, dp: Float) {
    class Label(val constraint: Constraint, val at: Offset, val text: String, val line: Pair<Offset, Offset>?, val ends: List<Offset>)

    private val index = SketchIndex(sketch)
    val all: List<Label>

    init {
        fun screen(p: Vec2) = view.toScreen(p, width.toInt(), height.toInt()).let { Offset(it.x.toFloat(), it.y.toFloat()) }
        val points = sketch.entities.filterIsInstance<PointEntity>().map { screen(it.at) }
        val middle = if (points.isEmpty()) Offset.Zero else Offset(points.map { it.x }.average().toFloat(), points.map { it.y }.average().toFloat())
        val taken = HashMap<Any, Int>()
        all = sketch.constraints.mapNotNull { k ->
            val type = k.type ?: return@mapNotNull null
            val size = sizeOf(k, index)
            val two = k.refs.mapNotNull { (index[it] as? PointEntity)?.at }
            if (size != null && two.size == 2) {
                // A dimension line outside the shape, with the size in its middle.
                val a = screen(two[0])
                val b = screen(two[1])
                val c = (a + b) / 2f
                val normal = when (type) {
                    ConstraintType.DISTANCE_X -> Offset(0f, if (c.y >= middle.y) 1f else -1f)
                    ConstraintType.DISTANCE_Y -> Offset(if (c.x >= middle.x) 1f else -1f, 0f)
                    else -> {
                        val d = b - a
                        val n = Offset(-d.y, d.x) / maxOf(d.getDistance(), 1f)
                        val away = c - middle
                        if (n.x * away.x + n.y * away.y >= 0) n else -n
                    }
                }
                val n = taken.merge(k.refs.toSet(), 1, Int::plus)!!
                val gap = 26 * dp * n
                val from = when (type) {
                    ConstraintType.DISTANCE_X -> Offset(a.x, if (normal.y > 0) maxOf(a.y, b.y) else minOf(a.y, b.y)) + normal * gap
                    ConstraintType.DISTANCE_Y -> Offset(if (normal.x > 0) maxOf(a.x, b.x) else minOf(a.x, b.x), a.y) + normal * gap
                    else -> a + normal * gap
                }
                val to = when (type) {
                    ConstraintType.DISTANCE_X -> Offset(b.x, from.y)
                    ConstraintType.DISTANCE_Y -> Offset(from.x, b.y)
                    else -> b + normal * gap
                }
                return@mapNotNull Label(k, (from + to) / 2f, size, from to to, listOf(a, b))
            }
            val spot = labelSpot(index, k)?.let(::screen) ?: return@mapNotNull null
            val n = taken.merge("${(spot.x / 8).toInt()} ${(spot.y / 8).toInt()}", 1, Int::plus)!!
            Label(k, spot + Offset((4 + 16 * n) * dp, 14 * dp), size?.let { sign(type) + it } ?: sign(type), null, emptyList())
        }
    }

    private fun sign(type: ConstraintType) = when (type) {
        ConstraintType.COINCIDENT -> "⊙"
        ConstraintType.POINT_ON -> "∈"
        ConstraintType.HORIZONTAL -> "H"
        ConstraintType.VERTICAL -> "V"
        ConstraintType.PARALLEL -> "∥"
        ConstraintType.PERPENDICULAR -> "⊥"
        ConstraintType.EQUAL -> "="
        ConstraintType.TANGENT -> "T"
        ConstraintType.SYMMETRIC -> "S"
        ConstraintType.MIDPOINT -> "M"
        ConstraintType.FIX -> "F"
        ConstraintType.RADIUS -> "R "
        ConstraintType.DIAMETER -> "⌀ "
        else -> ""
    }
}

private class Look(scheme: ColorScheme, val measurer: TextMeasurer) {
    val dark = isDark(scheme)
    val back = scheme.surface
    val free = if (dark) Color(0xFF9CC7FF) else Color(0xFF1C5FB0)
    val fixed = fixedColor(scheme)
    val construction = if (dark) Color(0xFFB0A7C8) else Color(0xFF7A6D99)
    val picked = scheme.primary
    val wrong = scheme.error
    val label = scheme.onSurface.copy(alpha = 0.75f)
    val grid = scheme.onSurface.copy(alpha = 0.07f)
    val major = scheme.onSurface.copy(alpha = 0.16f)
    val axisX = Color(0xFFD9534F)
    val axisY = Color(0xFF4CAF50)
}

/** Draws one sketch. Kept apart from the composable, because the loupe draws everything a second time. */
private class Drawing(val on: DrawScope, val sketch: Sketch, val s: Sketching, val view: SketchView, val look: Look) {
    private val index = SketchIndex(sketch)
    private val size: Size = on.size

    private fun screen(p: Vec2) = view.toScreen(p, size.width.toInt(), size.height.toInt()).let { Offset(it.x.toFloat(), it.y.toFloat()) }
    private fun px(d: Dp) = with(on) { d.toPx() }

    fun grid() {
        val step = Picking.gridStep(px(14.dp) * view.scale)
        val low = view.toSketch(0.0, size.height.toDouble(), size.width.toInt(), size.height.toInt())
        val high = view.toSketch(size.width.toDouble(), 0.0, size.width.toInt(), size.height.toInt())
        fun lines(from: Double, to: Double, line: (Double, Color) -> Unit) {
            for (i in ceil(from / step).toLong()..floor(to / step).toLong()) line(i * step, if (i % 5 == 0L) look.major else look.grid)
        }
        lines(low.x, high.x) { x, c -> screen(Vec2(x, 0.0)).x.let { on.drawLine(c, Offset(it, 0f), Offset(it, size.height)) } }
        lines(low.y, high.y) { y, c -> screen(Vec2(0.0, y)).y.let { on.drawLine(c, Offset(0f, it), Offset(size.width, it)) } }
        val o = screen(Vec2(0.0, 0.0))
        on.drawLine(look.axisX.copy(alpha = 0.6f), Offset(0f, o.y), Offset(size.width, o.y), px(1.dp))
        on.drawLine(look.axisY.copy(alpha = 0.6f), Offset(o.x, 0f), Offset(o.x, size.height), px(1.dp))
    }

    fun all(aim: Aim?) {
        val marked = sketch.constraints.filter { it.id in s.picked }.flatMap { it.refs } + s.picked
        val wrong = sketch.constraints.filter { it.id in s.conflict }.flatMap { it.refs }.toSet()
        val dashed = PathEffect.dashPathEffect(floatArrayOf(px(7.dp), px(5.dp)))
        val plain = if (isFixed(s.freedom)) look.fixed else look.free
        for (e in sketch.entities) if (e !is PointEntity) {
            val color = when {
                e.id in marked -> look.picked
                e.id in wrong -> look.wrong
                e.construction -> look.construction
                else -> plain
            }
            on.drawPath(path(Profiles.points(e, index), e is CircleEntity), color, style = Stroke(px(if (e.id in marked) 3.5.dp else 2.dp), pathEffect = if (e.construction) dashed else null))
        }
        pending(aim)
        for (e in sketch.entities) if (e is PointEntity) {
            val at = screen(e.at)
            on.drawCircle(look.back, px(if (e.id in marked) 6.5.dp else 4.5.dp), at)
            on.drawCircle(if (e.id in marked) look.picked else if (e.id in wrong) look.wrong else plain, px(if (e.id in marked) 5.dp else 3.dp), at)
        }
        labels()
    }

    private fun path(points: List<Vec2>, closed: Boolean) = Path().apply {
        points.forEachIndexed { i, p -> screen(p).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }
        if (closed) close()
    }

    /** The curve in progress, up to the cross. */
    private fun pending(aim: Aim?) {
        val spots = s.placed.mapNotNull { it.on(sketch) }
        for (p in spots) {
            on.drawCircle(look.picked, px(5.dp), screen(p))
        }
        val to = aim?.snap?.at ?: return
        val stroke = Stroke(px(2.dp), pathEffect = PathEffect.dashPathEffect(floatArrayOf(px(3.dp), px(3.dp))))
        val first = spots.firstOrNull() ?: return
        when (s.tool) {
            Tool.RECTANGLE -> on.drawPath(path(listOf(first, Vec2(to.x, first.y), to, Vec2(first.x, to.y)), true), look.picked, style = stroke)
            Tool.CIRCLE -> on.drawCircle(look.picked, (first.distanceTo(to) / view.scale).toFloat(), screen(first), style = stroke)
            else -> on.drawPath(path(listOf(spots.last(), to), false), look.picked, style = stroke)
        }
    }

    private fun labels() {
        val dp = px(1.dp)
        for (l in Labels(sketch, view, size.width, size.height, dp).all) {
            val color = when {
                l.constraint.id in s.conflict || l.constraint.id in s.freedom?.redundant.orEmpty() -> look.wrong
                l.constraint.id in s.picked -> look.picked
                else -> look.label
            }
            l.line?.let { (a, b) ->
                val thin = color.copy(alpha = color.alpha * 0.6f)
                on.drawLine(thin, l.ends[0], a, dp)
                on.drawLine(thin, l.ends[1], b, dp)
                on.drawLine(thin, a, b, dp)
            }
            text(if (l.constraint.driving) l.text else "(${l.text})", l.at, color)
        }
    }

    private fun text(text: String, middle: Offset, color: Color) {
        val laid = look.measurer.measure(text, TextStyle(color, 13.sp))
        val corner = middle - Offset(laid.size.width / 2f, laid.size.height / 2f)
        if (corner.x > size.width || corner.y > size.height || corner.x + laid.size.width < 0 || corner.y + laid.size.height < 0) return
        on.drawRect(look.back.copy(alpha = 0.75f), corner, Size(laid.size.width.toFloat(), laid.size.height.toFloat()))
        on.drawText(laid, topLeft = corner)
    }

    /** The cross, and a circle that shows the place around it larger. */
    fun loupe(aim: Aim) {
        val at = screen(aim.on(sketch))
        val r = px(56.dp)
        val color = if (aim.snap?.spot is Spot.On) look.fixed else look.picked
        cross(at, px(14.dp), color)
        // Above the cross, or beside it where there is no room.
        val above = at.y - r - px(28.dp)
        val center = if (above - r > 0) {
            Offset(at.x.coerceIn(r + 4, size.width - r - 4), above)
        } else {
            Offset(if (at.x > size.width / 2) at.x - r - px(40.dp) else at.x + r + px(40.dp), maxOf(at.y, r + 4))
        }
        val ring = Path().apply { addOval(Rect(center, r)) }
        on.clipPath(ring) {
            drawCircle(look.back, r, center)
            // What is at the cross goes to the middle of the ring.
            translate(center.x - at.x, center.y - at.y) {
                scale(2.5f, at) {
                    Drawing(this, sketch, s, view, look).run {
                        grid()
                        all(aim)
                    }
                }
            }
            Drawing(this, sketch, s, view, look).cross(center, px(20.dp), color)
        }
        on.drawCircle(color, r, center, style = Stroke(px(2.dp)))
        val p = aim.on(sketch)
        fun short(v: Double) = NumberText.of(Math.rint(v * 1000) / 1000 + 0.0)
        text("${short(p.x)}, ${short(p.y)}", center + Offset(0f, r - px(14.dp)), look.label.copy(alpha = 1f))
    }

    fun cross(at: Offset, arm: Float, color: Color) {
        on.drawLine(color, at - Offset(arm, 0f), at + Offset(arm, 0f), px(1.5.dp))
        on.drawLine(color, at - Offset(0f, arm), at + Offset(0f, arm), px(1.5.dp))
    }
}
