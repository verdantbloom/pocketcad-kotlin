package bar.verdantbloom.pocketcad.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bar.verdantbloom.pocketcad.core.BevelShape
import bar.verdantbloom.pocketcad.core.Combine
import bar.verdantbloom.pocketcad.core.Cylinder
import bar.verdantbloom.pocketcad.core.Document
import bar.verdantbloom.pocketcad.core.Edits
import bar.verdantbloom.pocketcad.core.Extrude
import bar.verdantbloom.pocketcad.core.Feature
import bar.verdantbloom.pocketcad.core.FeatureType
import bar.verdantbloom.pocketcad.core.NumberText
import bar.verdantbloom.pocketcad.core.Pad
import bar.verdantbloom.pocketcad.core.Rim
import bar.verdantbloom.pocketcad.core.RimPlaces
import bar.verdantbloom.pocketcad.core.RoundShape
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.Sphere
import bar.verdantbloom.pocketcad.core.Transform
import bar.verdantbloom.pocketcad.core.isSolid
import bar.verdantbloom.pocketcad.core.numbers
import bar.verdantbloom.pocketcad.core.type
import bar.verdantbloom.pocketcad.core.Box as BoxFeature

/** The list of features or the numbers of one of them, above a row of buttons that is always there. A [tall] one takes all the height. */
@Composable
fun EditorPanel(model: ModelViewModel, state: ModelState, modifier: Modifier, tall: Boolean, onFit: () -> Unit, onFeedback: () -> Unit) {
    if (state.sketching != null) return SketchPanel(model, state, state.sketching, modifier, tall, onFit, onFeedback)
    if (state.rimming != null) return RimPanel(model, state, state.rimming, modifier, tall, onFit, onFeedback)
    val selected = state.selected?.let(state.document::feature)
    var open by rememberSaveable { mutableStateOf(true) }
    BackHandler(enabled = selected != null) { model.select(null) }
    Surface(tonalElevation = 3.dp) {
        Column(modifier) {
            Column(Modifier.weight(1f, fill = tall)) {
                if (selected == null) {
                    FeatureList(model, state, open) { open = !open }
                } else {
                    // Each feature gets fresh fields, so half-typed text never moves to another one.
                    key(selected.id) { FeatureEditor(model, state, selected) }
                }
            }
            HorizontalDivider()
            ButtonBar {
                AddMenu(model, state)
                BarButton(R.string.undo, model::undo, state.canUndo)
                BarButton(R.string.redo, model::redo, state.canRedo)
                BarButton(R.string.fit, onFit)
                MainMenu(model, state, onFeedback)
            }
        }
    }
}

/** The row at the bottom of a panel. With very large letters it takes a second row instead of breaking words. */
@Composable
fun ButtonBar(buttons: @Composable () -> Unit) =
    FlowRow(Modifier.fillMaxWidth().padding(4.dp), Arrangement.SpaceEvenly) { buttons() }

/** Narrower than usual, so that five of them fit beside each other. */
@Composable
fun BarButton(text: Int, onClick: () -> Unit, enabled: Boolean = true, main: Boolean = false) {
    val label = @Composable { Text(stringResource(text), maxLines = 1, softWrap = false) }
    if (main) Button(onClick, enabled = enabled, contentPadding = PaddingValues(14.dp, 8.dp)) { label() }
    else TextButton(onClick, enabled = enabled, contentPadding = PaddingValues(8.dp)) { label() }
}

private val FeatureType.label
    get() = when (this) {
        FeatureType.BOX -> R.string.type_box
        FeatureType.CYLINDER -> R.string.type_cylinder
        FeatureType.SPHERE -> R.string.type_sphere
        FeatureType.EXTRUDE -> R.string.type_extrude
        FeatureType.TRANSFORM -> R.string.type_transform
        FeatureType.UNION -> R.string.type_union
        FeatureType.SUBTRACT -> R.string.type_subtract
        FeatureType.INTERSECT -> R.string.type_intersect
        FeatureType.SKETCH -> R.string.type_sketch
        FeatureType.PAD -> R.string.type_pad
        FeatureType.ROUND -> R.string.type_round
        FeatureType.BEVEL -> R.string.type_bevel
    }

private val FeatureType.about
    get() = when (this) {
        FeatureType.EXTRUDE -> R.string.about_extrude
        FeatureType.UNION -> R.string.about_union
        FeatureType.SUBTRACT -> R.string.about_subtract
        FeatureType.INTERSECT -> R.string.about_intersect
        FeatureType.SKETCH -> R.string.about_sketch
        FeatureType.PAD -> R.string.about_pad
        FeatureType.ROUND -> R.string.about_round
        FeatureType.BEVEL -> R.string.about_bevel
        else -> null
    }

@Composable
private fun AddMenu(model: ModelViewModel, state: ModelState) {
    var expanded by remember { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking) NewSketchDialog(model, state) { asking = false }
    Box {
        BarButton(R.string.add, { expanded = true }, enabled = !state.opening)
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            // Sketches come first, because most parts begin with one.
            for (type in FeatureType.entries.sortedByDescending { it == FeatureType.SKETCH }) {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(type.label))
                            type.about?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                        }
                    },
                    enabled = type != FeatureType.PAD || state.document.features.any { it is Sketch },
                    onClick = {
                        expanded = false
                        when (type) {
                            FeatureType.SKETCH -> asking = true
                            FeatureType.ROUND, FeatureType.BEVEL -> model.chooseRim(bevel = type == FeatureType.BEVEL)
                            else -> model.add(type)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun FeatureList(model: ModelViewModel, state: ModelState, open: Boolean, onToggle: () -> Unit) {
    val features = state.document.features
    val action = stringResource(if (open) R.string.hide_list else R.string.show_list)
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = action, onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = 16.dp),
        Arrangement.SpaceBetween,
        Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.features, features.size), style = MaterialTheme.typography.titleSmall)
        Text(if (open) "▾" else "▴")
    }
    if (!open) return
    LazyColumn {
        itemsIndexed(features, key = { _, f -> f.id }) { _, f -> FeatureRow(model, state, f) }
    }
}

@Composable
private fun FeatureRow(model: ModelViewModel, state: ModelState, f: Feature) {
    val small = MaterialTheme.typography.bodySmall
    Row(
        Modifier.fillMaxWidth().clickable { model.select(f.id) }.heightIn(min = 56.dp).padding(start = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(f.id, Modifier.weight(1f, fill = false).hiddenInPicture(), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (f.id == state.document.root) {
                    Text(stringResource(R.string.result), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(f.type.label), style = small)
                Text(
                    detail(f, state.document),
                    if (f.inputs.isEmpty()) Modifier else Modifier.hiddenInPicture(),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = small,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            state.problemOf(f.id)?.let { ProblemText(it) }
        }
        FeatureMenu(model, state, f)
    }
}

/** A message about the model. It can hold names, so it never shows in a feedback picture. */
@Composable
fun ProblemText(message: String, modifier: Modifier = Modifier) = Text(
    message,
    modifier.hiddenInPicture().semantics { liveRegion = LiveRegionMode.Polite },
    color = MaterialTheme.colorScheme.error,
    style = MaterialTheme.typography.bodySmall,
)

@Composable
private fun detail(f: Feature, document: Document): String = when (f) {
    is BoxFeature -> listOf(f.x, f.y, f.z).joinToString(" × ", transform = NumberText::of)
    is Cylinder -> "r ${NumberText.of(f.r)} · h ${NumberText.of(f.h)}"
    is Sphere -> "r ${NumberText.of(f.r)}"
    is Extrude -> "${stringResource(R.string.points_count, f.points.size)} · h ${NumberText.of(f.h)}"
    is Transform -> f.input
    is Sketch -> "${f.plane}" + if (f.offset == 0.0) "" else " · ${NumberText.of(f.offset)}"
    is Pad -> "h ${NumberText.of(f.h + f.h2)} · ${f.sketch}"
    is Rim -> when (val shape = f.shape) {
        is RoundShape -> "r ${NumberText.of(shape.r)}"
        is BevelShape -> if (shape.d == shape.d2) NumberText.of(shape.d) else "${NumberText.of(shape.d)} × ${NumberText.of(shape.d2)}"
    } + " · ${stringResource(RimPlaces.kind(document, f).label)} · ${f.input}"
    is Combine -> f.inputs.joinToString(if (f.type == FeatureType.SUBTRACT) " − " else ", ")
}

@Composable
private fun FeatureMenu(model: ModelViewModel, state: ModelState, f: Feature) {
    var expanded by remember { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    val more = stringResource(R.string.more_for, f.id)
    Box {
        TextButton({ expanded = true }, Modifier.width(56.dp).semantics { contentDescription = more }) { Text("⋮", fontWeight = FontWeight.Bold) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            @Composable fun item(text: Int, enabled: Boolean = true, action: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(text)) },
                enabled = enabled,
                onClick = {
                    expanded = false
                    action()
                },
            )
            item(R.string.rename) { renaming = true }
            // Moves and deletions that are not possible stay available, because the answer says why.
            item(R.string.move_up) { model.move(f.id, up = true) }
            item(R.string.move_down) { model.move(f.id, up = false) }
            item(R.string.make_result, enabled = f.id != state.document.root && f.isSolid) { model.setRoot(f.id) }
            item(R.string.delete) { model.delete(f.id) }
        }
    }
    if (renaming) {
        NameDialog(stringResource(R.string.rename), f.id, { renaming = false }) {
            model.rename(f.id, it.trim())
            model.state.value.refusal?.message
        }
    }
}

@Composable
private fun FeatureEditor(model: ModelViewModel, state: ModelState, f: Feature) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        TextButton({ model.select(null) }) { Text(stringResource(R.string.back_to_list)) }
        Text(
            f.id,
            Modifier.weight(1f).hiddenInPicture(),
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(stringResource(f.type.label), style = MaterialTheme.typography.bodySmall)
        FeatureMenu(model, state, f)
    }
    val problem = state.problemOf(f.id)
    val numbers = f.numbers
    // The problem has its own place above the fields, so that it does not move the one being typed in.
    if (problem != null) ProblemText(problem, Modifier.padding(16.dp, 0.dp, 16.dp, 4.dp))
    LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (f is Rim) item(key = "edges") { RimEdgeChoice(model, state, f) }
        if (f is Sketch) item(key = "sketch") { SketchFeature(model, state, f) }
        inputs(model, state, f)
        for ((i, n) in numbers.withIndex()) {
            item(key = "${n.key}") { NumberRow(model, f, n, last = i == numbers.lastIndex && f !is Extrude) }
        }
        if (f is Extrude) outline(model, f)
    }
}

private fun LazyListScope.inputs(model: ModelViewModel, state: ModelState, f: Feature) {
    itemsIndexed(f.inputs, key = { i, _ -> "input $i" }) { i, input ->
        val label = when (f.type) {
            FeatureType.TRANSFORM, FeatureType.ROUND, FeatureType.BEVEL -> stringResource(R.string.solid)
            FeatureType.PAD -> stringResource(R.string.type_sketch)
            FeatureType.SUBTRACT -> if (i == 0) stringResource(R.string.base) else stringResource(R.string.cut_away, i)
            else -> stringResource(R.string.solid_number, i + 1)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(LABEL_WIDTH))
            Choice(input, label, remember(state.document) { Edits.inputChoices(state.document, f.id) }, Modifier.weight(1f)) {
                model.setInput(f.id, i, it)
            }
            if (f is Combine) {
                val remove = stringResource(R.string.remove_input, label)
                TextButton({ model.removeInput(f.id, i) }, Modifier.width(56.dp).semantics { contentDescription = remove }) { Text("✕") }
            }
        }
    }
    if (f !is Combine) return
    item(key = "add input") {
        val free = remember(state.document) { Edits.inputChoices(state.document, f.id) - f.inputs.toSet() }
        if (free.isEmpty()) {
            Text(stringResource(R.string.no_choices), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
        } else {
            Choice(null, stringResource(R.string.add_input), free, Modifier) { model.setInput(f.id, f.inputs.size, it) }
        }
    }
}

/** A button with the chosen feature on it, or [label] when there is none yet, that opens a list of others. */
@Composable
private fun Choice(chosen: String?, label: String, choices: List<String>, modifier: Modifier, onChoice: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton({ expanded = true }, Modifier.heightIn(min = 48.dp).semantics { contentDescription = "$label ${chosen.orEmpty()}".trim() }) {
            Text(chosen ?: label, if (chosen == null) Modifier else Modifier.hiddenInPicture(), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, Modifier.widthIn(min = 160.dp)) {
            for (id in choices) {
                DropdownMenuItem(
                    text = { Text(id, fontWeight = if (id == chosen) FontWeight.Bold else null) },
                    onClick = {
                        expanded = false
                        onChoice(id)
                    },
                )
            }
        }
    }
}
