package bar.verdantbloom.pocketcad.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import bar.verdantbloom.pocketcad.core.Box
import bar.verdantbloom.pocketcad.core.Cylinder
import bar.verdantbloom.pocketcad.core.Extrude
import bar.verdantbloom.pocketcad.core.Pad
import bar.verdantbloom.pocketcad.core.Rim
import bar.verdantbloom.pocketcad.core.RimKind
import bar.verdantbloom.pocketcad.core.RimObstacle
import bar.verdantbloom.pocketcad.core.RimPlace
import bar.verdantbloom.pocketcad.core.RimPlaces
import bar.verdantbloom.pocketcad.core.Rims

/** Choosing an edge. [places] is null while they are looked for; [message] answers a tap that chose nothing. */
data class Rimming(val bevel: Boolean, val places: List<RimPlace>? = null, val message: Int? = null)

/** How far from an edge a finger may be, in dp. */
const val TAP_REACH = 28f

val RimKind.label
    get() = when (this) {
        RimKind.TOP -> R.string.rim_top
        RimKind.BOTTOM -> R.string.rim_bottom
        RimKind.POCKET_OPENING -> R.string.rim_opening
        RimKind.POCKET_FLOOR -> R.string.rim_floor
        RimKind.BOSS_FOOT -> R.string.rim_foot
    }

val RimObstacle.reason
    get() = when (this) {
        RimObstacle.TAKEN -> R.string.rim_taken
        RimObstacle.END_TAKEN -> R.string.rim_end_taken
        RimObstacle.OPENING_NOT_ON_SKETCH -> R.string.rim_opening_elsewhere
        RimObstacle.NO_FLOOR -> R.string.rim_no_floor
        RimObstacle.NOT_A_PAD -> R.string.rim_not_a_pad
        RimObstacle.FOOT_NOT_ON_SKETCH -> R.string.rim_foot_elsewhere
    }

/** What a round or bevel takes, and what it would take after a change. */
class RimEdges(private val rim: Rim, private val place: RimPlace) {
    private fun has(l: RimPlace.Line) = rim.loops.let { it == null || l.owners.any(it::contains) }

    val lines get() = place.lines.filter(::has)

    val sides: List<String>
        get() = rim.sides ?: lines.flatMap { it.names }

    fun toggleSide(name: String) = if (name in sides) sides - name else sides + name

    fun toggleLoop(line: RimPlace.Line): List<String> {
        val names = lines.map { l -> l.owners.firstOrNull(rim.loops.orEmpty()::contains) ?: l.owners[0] }
        return if (has(line)) names - line.names.toSet() else names + line.owners[0]
    }

    fun isChosen(line: RimPlace.Line, side: String) = rim.sides?.contains(side) ?: has(line)
}

/** The list of edges to round or bevel. The 3D view stays in sight, because a tap there does the same. */
@Composable
fun RimPanel(model: ModelViewModel, state: ModelState, r: Rimming, modifier: Modifier, tall: Boolean, onFit: () -> Unit, onFeedback: () -> Unit) {
    BackHandler { model.cancelRim() }
    Surface(tonalElevation = 3.dp) {
        Column(modifier) {
            Column(Modifier.weight(1f, fill = tall).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.rim_title), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    FilterChip(!r.bevel, { model.setBevel(false) }, { Text(stringResource(R.string.rim_round)) })
                    FilterChip(r.bevel, { model.setBevel(true) }, { Text(stringResource(R.string.rim_bevel)) })
                }
                val small = MaterialTheme.typography.bodySmall
                val quiet = MaterialTheme.colorScheme.onSurfaceVariant
                if (r.message != null) {
                    Text(stringResource(r.message), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = small, color = MaterialTheme.colorScheme.error)
                } else {
                    Text(stringResource(R.string.rim_hint), style = small, color = quiet)
                }
                state.refusal?.let { ProblemText(it.message) }
                when {
                    r.places == null -> {
                        Text(stringResource(R.string.rim_finding), Modifier.padding(vertical = 8.dp))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    r.places.isEmpty() -> Text(stringResource(R.string.rim_none), Modifier.padding(vertical = 8.dp))
                    // Those that can be treated come first.
                    else -> for (place in r.places.sortedBy { it.obstacle != null }) PlaceRow(place) { model.addRim(place) }
                }
                Text(stringResource(R.string.rim_limits), Modifier.padding(top = 8.dp), style = small, color = quiet)
            }
            HorizontalDivider()
            ButtonBar {
                BarButton(R.string.cancel, model::cancelRim)
                BarButton(R.string.fit, onFit)
                MainMenu(model, state, onFeedback)
            }
        }
    }
}

@Composable
private fun PlaceRow(place: RimPlace, onClick: () -> Unit) {
    val obstacle = place.obstacle
    val color = if (obstacle == null) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        Modifier.fillMaxWidth().clickable(enabled = obstacle == null, onClick = onClick).heightIn(min = 48.dp).padding(vertical = 4.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(place.kind.label), color = color)
            Text(place.prism, Modifier.hiddenInPicture(), maxLines = 1, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (obstacle != null) Text(stringResource(obstacle.reason), style = MaterialTheme.typography.bodySmall, color = color)
    }
}

/** Which edges a round or bevel takes, in the editor of that step. */
@Composable
fun RimEdgeChoice(model: ModelViewModel, state: ModelState, f: Rim) {
    val place = remember(state.document, f) { RimPlaces.of(state.document, f) }
    val prism = remember(state.document, f) { Rims.chain(state.document, f).first }
    Column(Modifier.padding(bottom = 4.dp)) {
        Text(stringResource(RimPlaces.kind(state.document, f).label), style = MaterialTheme.typography.titleSmall)
        // Without an outline there is nothing to choose from, and the fault of the pad says why.
        if (place == null || prism is Cylinder && f.sides == null) return@Column
        val edges = RimEdges(f, place)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(f.loops == null && f.sides == null, { model.setRimEdges(f.id, null, null) }, { Text(stringResource(R.string.edges_all)) })
            if (prism is Pad && place.lines.size > 1 || f.loops != null) {
                FilterChip(
                    f.loops != null, { if (f.loops == null) model.setRimEdges(f.id, place.lines.map { it.owners[0] }, null) },
                    { Text(stringResource(R.string.edges_loops)) },
                )
            }
            if (prism !is Cylinder) {
                FilterChip(f.sides != null, { if (f.sides == null) model.setRimEdges(f.id, null, edges.sides) }, { Text(stringResource(R.string.edges_sides)) })
            }
        }
        if (f.loops == null && f.sides == null) return@Column
        Text(stringResource(R.string.edges_tap), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val known = place.lines.flatMap { it.names }
        val chosen = f.loops ?: f.sides.orEmpty()
        val gone = chosen - known.toSet()
        if (f.loops != null) {
            for ((i, line) in place.lines.withIndex()) {
                val names = line.names.take(3).joinToString(", ") + if (line.names.size > 3) "…" else ""
                Check(stringResource(R.string.outline_number, i + 1, names), edges.isChosen(line, ""), Modifier.hiddenInPicture()) {
                    model.setRimEdges(f.id, edges.toggleLoop(line) + gone, null)
                }
            }
        } else {
            for (name in if (prism is Extrude) known.sortedBy(String::toInt) else known) {
                val label = when (prism) {
                    is Box -> stringResource(
                        when (name) {
                            "x-" -> R.string.side_left
                            "x+" -> R.string.side_right
                            "y-" -> R.string.side_front
                            else -> R.string.side_back
                        },
                    )
                    is Extrude -> stringResource(R.string.side_number, name.toInt() + 1)
                    else -> name
                }
                Check(label, name in chosen, if (prism is Pad) Modifier.hiddenInPicture() else Modifier) { model.setRimEdges(f.id, null, edges.toggleSide(name)) }
            }
        }
        // Names that are gone can only be taken out.
        for (name in gone) Check(stringResource(R.string.edge_gone, name), true, Modifier.hiddenInPicture()) {
            val left = chosen - name
            if (f.loops != null) model.setRimEdges(f.id, left, null) else model.setRimEdges(f.id, null, left)
        }
    }
}

/** Draws the edges that can be chosen, or those of the round or bevel that is open, over the 3D view. */
@Composable
fun RimOverlay(model: ModelViewModel, state: ModelState) {
    val rim = state.selected?.let(state.document::feature) as? Rim
    val rimming = state.rimming
    if (rimming == null && rim == null) return
    val places = if (rimming != null) {
        rimming.places.orEmpty().filter { it.obstacle == null }
    } else {
        remember(state.document, rim) { listOfNotNull(rim?.let { RimPlaces.of(state.document, it) }) }
    }
    val edges = if (rimming == null && rim != null) places.firstOrNull()?.let { RimEdges(rim, it) } else null
    val on = MaterialTheme.colorScheme.tertiary
    val off = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
    Canvas(Modifier.fillMaxSize()) {
        val camera = model.camera
        val w = size.width.toInt()
        val h = size.height.toInt()
        if (w == 0 || h == 0) return@Canvas
        for (place in places) for (line in place.lines) {
            val p = line.points.map { q -> camera.project(q, w, h).let { Offset(it.x.toFloat(), it.y.toFloat()) } }
            for (k in p.indices) {
                val chosen = edges?.isChosen(line, line.owners[k]) ?: line.free
                drawLine(if (chosen) on else off, p[k], p[(k + 1) % p.size], (if (chosen) 3.dp else 1.5.dp).toPx(), StrokeCap.Round)
            }
        }
    }
}
