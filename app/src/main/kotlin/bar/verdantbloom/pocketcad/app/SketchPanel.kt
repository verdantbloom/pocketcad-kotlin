package bar.verdantbloom.pocketcad.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bar.verdantbloom.pocketcad.core.ArcEntity
import bar.verdantbloom.pocketcad.core.Choices
import bar.verdantbloom.pocketcad.core.CircleEntity
import bar.verdantbloom.pocketcad.core.Constraint
import bar.verdantbloom.pocketcad.core.ConstraintType
import bar.verdantbloom.pocketcad.core.Corners
import bar.verdantbloom.pocketcad.core.Entity
import bar.verdantbloom.pocketcad.core.NumberText
import bar.verdantbloom.pocketcad.core.Plane
import bar.verdantbloom.pocketcad.core.PocketDepth
import bar.verdantbloom.pocketcad.core.PointEntity
import bar.verdantbloom.pocketcad.core.ProfileProblem
import bar.verdantbloom.pocketcad.core.Profiles
import bar.verdantbloom.pocketcad.core.Quantity
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.ValueRule
import bar.verdantbloom.pocketcad.core.Vec2
import bar.verdantbloom.pocketcad.core.heights
import kotlin.math.abs

/** The tools of an open sketch, and what can be done with the selection. */
@Composable
fun SketchPanel(model: ModelViewModel, state: ModelState, s: Sketching, modifier: Modifier, tall: Boolean, onFit: () -> Unit, onFeedback: () -> Unit) {
    val sketch = state.document.feature(s.id) as? Sketch ?: return
    var finishing by rememberSaveable { mutableStateOf(false) }
    fun done() {
        val drawn = sketch.entities.any { it !is PointEntity }
        if (drawn && state.document.usersOf(s.id).isEmpty()) finishing = true else model.closeSketch()
    }
    BackHandler {
        when {
            s.placed.isNotEmpty() -> model.endCurve()
            s.picked.isNotEmpty() -> model.pick(null)
            s.tool != Tool.SELECT -> model.setTool(Tool.SELECT)
            else -> done()
        }
    }
    if (finishing) {
        MakeSolidDialog(model, state, sketch, onLater = { model.closeSketch() }, onClose = { finishing = false }) { model.closeSketch() }
    }
    Surface(tonalElevation = 3.dp) {
        Column(modifier) {
            // The tools stay in one row that scrolls, so that they are always at the same place.
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                for (tool in Tool.entries) {
                    FilterChip(s.tool == tool, { model.setTool(tool) }, { Text(stringResource(tool.label)) })
                }
            }
            Column(Modifier.weight(1f, fill = tall).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
                when {
                    s.tool != Tool.SELECT -> Hints(model, s)
                    s.picked.isNotEmpty() -> key(s.picked) { Picked(model, state, s, sketch) }
                    else -> Constraints(model, s, sketch)
                }
            }
            HorizontalDivider()
            ButtonBar {
                BarButton(R.string.undo, model::undo, state.canUndo || s.placed.isNotEmpty() && !s.chained)
                BarButton(R.string.redo, model::redo, state.canRedo)
                BarButton(R.string.fit, onFit)
                MainMenu(model, state, onFeedback)
                BarButton(R.string.done, ::done, enabled = s.preview == null, main = true)
            }
        }
    }
}

@Composable
private fun Hints(model: ModelViewModel, s: Sketching) {
    val hint = when (s.tool) {
        Tool.LINE -> if (s.placed.isEmpty()) R.string.hint_line_first else if (s.chained) R.string.hint_line_chain else R.string.hint_line_next
        Tool.RECTANGLE -> if (s.placed.isEmpty()) R.string.hint_rectangle_first else R.string.hint_rectangle_next
        Tool.CIRCLE -> if (s.placed.isEmpty()) R.string.hint_circle_first else R.string.hint_circle_next
        Tool.ARC -> listOf(R.string.hint_arc_first, R.string.hint_arc_start, R.string.hint_arc_end)[s.placed.size.coerceAtMost(2)]
        else -> R.string.hint_point
    }
    Text(stringResource(hint), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.hint_aim), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (s.tool != Tool.POINT) FilterChip(s.construction, { model.setConstruction(!s.construction) }, { Text(stringResource(R.string.construction)) })
        if (s.placed.isNotEmpty()) OutlinedButton(model::endCurve) { Text(stringResource(R.string.end_curve)) }
    }
}

@Composable
private fun Constraints(model: ModelViewModel, s: Sketching, sketch: Sketch) {
    val small = MaterialTheme.typography.bodySmall
    Text(stringResource(R.string.hint_select), Modifier.padding(vertical = 4.dp), style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    val redundant = s.freedom?.redundant.orEmpty()
    if (redundant.isNotEmpty()) {
        ProblemText(stringResource(R.string.repeated) + " " + sketch.constraints.filter { it.id in redundant }.map { describe(it, sketch) }.joinToString("; "))
    }
    Text(stringResource(R.string.constraints_count, sketch.constraints.size), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.titleSmall)
    if (sketch.constraints.isEmpty()) Text(stringResource(R.string.no_constraints), style = small)
    for (k in sketch.constraints) key(k.id) {
        val text = describe(k, sketch)
        Row(Modifier.fillMaxWidth().clickable { model.pickConstraint(k.id) }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f).hiddenInPicture(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!k.driving) Text(stringResource(R.string.measured), style = small)
            if (k.id in redundant) Text(stringResource(R.string.repeats), color = MaterialTheme.colorScheme.error, style = small)
            Remove(stringResource(R.string.delete_named, text)) { model.deleteDrawn(listOf(k.id)) }
        }
    }
}

@Composable
private fun Remove(description: String, onClick: () -> Unit) =
    TextButton(onClick, Modifier.width(56.dp).semantics { contentDescription = description }) { Text("✕") }

@Composable
private fun Picked(model: ModelViewModel, state: ModelState, s: Sketching, sketch: Sketch) {
    val constraint = sketch.constraints.find { it.id == s.picked[0] }
    val entities = s.picked.mapNotNull { id -> sketch.entities.find { it.id == id } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val names = constraint?.let { describe(it, sketch) } ?: entities.joinToString(", ") { it.id }
        Text(
            if (constraint == null) stringResource(R.string.selected_count, names) else names,
            Modifier.weight(1f).hiddenInPicture(), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall,
        )
        TextButton({ model.pick(null) }) { Text(stringResource(R.string.clear_selection)) }
        TextButton({ model.deleteDrawn(s.picked) }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
    }
    if (constraint != null) Dimension(model, s, constraint) else Entities(model, sketch, s, entities)
}

@Composable
private fun Dimension(model: ModelViewModel, s: Sketching, k: Constraint, sizeOnly: Boolean = false) {
    val type = k.type ?: return
    fun now() = (model.state.value.document.feature(s.id) as? Sketch)?.constraints?.find { it.id == k.id }?.value ?: k.value ?: 0.0
    if (type.value != ValueRule.NONE && k.driving) {
        val quantity = if (type == ConstraintType.ANGLE) Quantity.ANGLE else if (type.value == ValueRule.POSITIVE) Quantity.LENGTH else Quantity.POSITION
        ValueRow(model, stringResource(type.label), k.value ?: 0.0, quantity, last = true, current = ::now, mayDiffer = true) { model.setDimension(k.id, it) }
    }
    if (sizeOnly) return
    if (k.id in s.freedom?.redundant.orEmpty()) ProblemText(stringResource(R.string.repeats))
    if (type.value != ValueRule.NONE) {
        Check(stringResource(R.string.measured_only), !k.driving) { model.setDriving(k.id, !it) }
    }
}

@Composable
internal fun Check(text: String, on: Boolean, modifier: Modifier = Modifier, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    modifier.fillMaxWidth().toggleable(on, enabled, Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp),
    Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
) {
    Checkbox(on, onCheckedChange = null, enabled = enabled)
    Text(text)
}

@Composable
private fun Entities(model: ModelViewModel, sketch: Sketch, s: Sketching, entities: List<Entity>) {
    if (sketch.constraints.any { it.type == null }) return Text(stringResource(R.string.unknown_constraints), style = MaterialTheme.typography.bodySmall)
    val choices = remember(sketch, s.picked) { Choices.of(sketch, s.picked) }
    val corner = remember(sketch, s.picked) { Corners.lines(sketch, s.picked) }
    // The sizes of a corner that is rounded or bevelled already are found at its arc or line.
    for (k in entities.singleOrNull()?.let { Corners.sizes(sketch, it.id) }.orEmpty()) key(k.id) { Dimension(model, s, k, sizeOnly = true) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (corner != null) {
            Button({ model.addCorner(corner, bevel = false) }) { Text(stringResource(R.string.round_corner)) }
            OutlinedButton({ model.addCorner(corner, bevel = true) }) { Text(stringResource(R.string.bevel_corner)) }
        }
        for (c in choices) OutlinedButton({ model.constrain(c) }) { Text(stringResource(c.type.label)) }
        val curves = entities.filter { it !is PointEntity }
        if (curves.isNotEmpty()) {
            val all = curves.all { it.construction }
            FilterChip(all, { model.setConstruction(curves.map { it.id }, !all) }, { Text(stringResource(R.string.construction)) })
        }
        (entities.singleOrNull() as? ArcEntity)?.let { TextButton({ model.flipArc(it.id) }) { Text(stringResource(R.string.flip_arc)) } }
    }
    if (choices.isEmpty() && corner == null) Text(stringResource(R.string.no_constraint_fits), style = MaterialTheme.typography.bodySmall)
    fun now(id: String) = (model.state.value.document.feature(s.id) as? Sketch)?.entities?.find { it.id == id }
    when (val e = entities.singleOrNull()) {
        is PointEntity -> {
            fun at() = (now(e.id) as? PointEntity ?: e).at
            ValueRow(model, stringResource(R.string.place_x), e.x, Quantity.POSITION, false, { at().x }, mayDiffer = true) { model.movePoint(e.id, Vec2(it, at().y)) }
            ValueRow(model, stringResource(R.string.place_y), e.y, Quantity.POSITION, true, { at().y }, mayDiffer = true) { model.movePoint(e.id, Vec2(at().x, it)) }
        }
        is CircleEntity -> {
            fun c() = now(e.id) as? CircleEntity ?: e
            ValueRow(model, stringResource(R.string.radius), e.r, Quantity.LENGTH, false, { c().r }, mayDiffer = true) { model.setCircleRadius(e.id, it) }
            ValueRow(model, stringResource(R.string.segments), e.segments.toDouble(), Quantity.COUNT, true, { c().segments.toDouble() }) { model.setSegments(e.id, it) }
        }
        is ArcEntity -> ValueRow(
            model, stringResource(R.string.segments), e.segments.toDouble(), Quantity.COUNT, true,
            { ((now(e.id) as? ArcEntity ?: e).segments).toDouble() },
            // An arc may be a single chord.
            problem = { if (it in 1.0..2.0 && it == Math.rint(it)) null else Quantity.COUNT.problem(it)?.replace(" 3 ", " 1 ") },
        ) { model.setSegments(e.id, it) }
        else -> Unit
    }
}

private val Plane.about
    get() = when (this) {
        Plane.XY -> R.string.plane_xy
        Plane.XZ -> R.string.plane_xz
        Plane.YZ -> R.string.plane_yz
    }

@Composable
private fun <T> Radios(options: List<Pair<T, String>>, chosen: T, onChoice: (T) -> Unit) {
    for ((option, text) in options) Row(
        Modifier.fillMaxWidth().selectable(option == chosen, role = Role.RadioButton) { onChoice(option) }.heightIn(min = 48.dp),
        Arrangement.spacedBy(8.dp), Alignment.CenterVertically,
    ) {
        RadioButton(option == chosen, onClick = null)
        Text(text)
    }
}

@Composable
fun NewSketchDialog(model: ModelViewModel, state: ModelState, onClose: () -> Unit) {
    var plane by rememberSaveable { mutableStateOf(Plane.XY) }
    var offset by rememberSaveable { mutableStateOf("0") }
    val value = parse(offset)?.takeIf { Quantity.POSITION.problem(it) == null }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.new_sketch)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Radios(Plane.entries.map { it to stringResource(it.about) }, plane) { plane = it }
                PlainNumberRow(stringResource(R.string.plane_offset), offset, Quantity.POSITION, true) { offset = it }
                // The usual place for a pocket.
                val end = state.mesh?.takeIf { !it.isEmpty && state.failure == null }?.let { plane.heights(it.bounds).endInclusive }
                if (end != null) {
                    val text = NumberText.of(Math.rint(end * 1e6) / 1e6 + 0.0)
                    TextButton({ offset = text }) { Text(stringResource(R.string.at_far_side, text)) }
                }
            }
        },
        confirmButton = {
            TextButton({
                onClose()
                model.newSketch(plane, value!!)
            }, enabled = value != null) { Text(stringResource(R.string.start_drawing)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Asks what a finished sketch becomes. [onLater] leaves it as it is, when that is a choice. */
@Composable
fun MakeSolidDialog(model: ModelViewModel, state: ModelState, sketch: Sketch, onLater: (() -> Unit)?, onClose: () -> Unit, onDone: () -> Unit) {
    val solid = state.mesh?.takeIf { !it.isEmpty && state.failure == null }?.bounds
    val range = solid?.let(sketch.plane::heights)
    var kind by rememberSaveable { mutableStateOf(Solid.PAD) }
    var height by rememberSaveable { mutableStateOf("10") }
    var below by rememberSaveable { mutableStateOf("0") }
    var depth by rememberSaveable { mutableStateOf("5") }
    var through by rememberSaveable { mutableStateOf(false) }
    // Towards the side where most of the solid is.
    var upwards by rememberSaveable { mutableStateOf(range != null && abs(range.endInclusive - sketch.offset) > abs(range.start - sketch.offset)) }
    var refusal by rememberSaveable { mutableStateOf<String?>(null) }
    val problem = remember(sketch) {
        try {
            Profiles.regions(sketch)
            null
        } catch (e: ProfileProblem) {
            e.reason
        }
    }
    val heights = if (kind == Solid.POCKET) {
        parse(depth)?.takeIf { through || Quantity.LENGTH.problem(it) == null }?.let { PocketDepth(it, through && solid != null, upwards).heights(sketch, solid) }
    } else {
        val h = parse(height)?.takeIf { Quantity.EXTENT.problem(it) == null }
        val h2 = parse(below)?.takeIf { Quantity.EXTENT.problem(it) == null }
        if (h != null && h2 != null && h + h2 > 0) h to h2 else null
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.make_solid_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (problem != null) {
                    ProblemText(stringResource(R.string.cannot_use_yet, problem))
                    return@Column
                }
                Radios(
                    listOf(
                        Solid.PAD to stringResource(R.string.solid_pad), Solid.JOIN to stringResource(R.string.solid_join),
                        Solid.POCKET to stringResource(R.string.solid_pocket),
                    ),
                    kind,
                ) { kind = it }
                if (kind == Solid.POCKET) {
                    Check(stringResource(R.string.through_all), through && solid != null, enabled = solid != null) { through = it }
                    if (!through || solid == null) {
                        PlainNumberRow(stringResource(R.string.depth), depth, Quantity.LENGTH, true) { depth = it }
                        Check(stringResource(R.string.cut_upwards), upwards) { upwards = it }
                    }
                } else {
                    PlainNumberRow(stringResource(R.string.height), height, Quantity.EXTENT, false) { height = it }
                    PlainNumberRow(stringResource(R.string.height_below), below, Quantity.EXTENT, true) { below = it }
                }
                refusal?.let { ProblemText(it) }
            }
        },
        confirmButton = {
            if (problem == null) TextButton({
                val (h, h2) = heights!!
                if (model.makeSolid(sketch.id, kind, h, h2)) {
                    onClose()
                    onDone()
                } else {
                    refusal = model.state.value.refusal?.message
                }
            }, enabled = heights != null) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = {
            Row {
                TextButton(onClose) { Text(stringResource(R.string.cancel)) }
                if (onLater != null) TextButton({
                    onClose()
                    onLater()
                }) { Text(stringResource(R.string.only_sketch)) }
            }
        },
    )
}

/** What the feature editor shows for a sketch, above its offset. */
@Composable
fun SketchFeature(model: ModelViewModel, state: ModelState, sketch: Sketch) {
    var making by rememberSaveable { mutableStateOf(false) }
    if (making) MakeSolidDialog(model, state, sketch, onLater = null, onClose = { making = false }) {}
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button({ model.openSketch(sketch.id) }) { Text(stringResource(R.string.edit_drawing)) }
            OutlinedButton({ making = true }) { Text(stringResource(R.string.make_solid)) }
        }
        Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.plane), Modifier.width(LABEL_WIDTH))
            for (plane in Plane.entries) FilterChip(sketch.plane == plane, { model.setPlane(sketch.id, plane) }, { Text(plane.name) })
        }
    }
}
