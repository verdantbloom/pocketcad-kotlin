package bar.verdantbloom.pocketcad.app

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import bar.verdantbloom.pocketcad.core.ArcEntity
import bar.verdantbloom.pocketcad.core.BevelShape
import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.Chamfer
import bar.verdantbloom.pocketcad.core.CircleEntity
import bar.verdantbloom.pocketcad.core.ConstraintChoice
import bar.verdantbloom.pocketcad.core.ConstraintType
import bar.verdantbloom.pocketcad.core.CornerRefused
import bar.verdantbloom.pocketcad.core.Document
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Editor
import bar.verdantbloom.pocketcad.core.Edits
import bar.verdantbloom.pocketcad.core.Entity
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.FeatureType
import bar.verdantbloom.pocketcad.core.Fillet
import bar.verdantbloom.pocketcad.core.LineEntity
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.NumberKey
import bar.verdantbloom.pocketcad.core.OpenSketch
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Plane
import bar.verdantbloom.pocketcad.core.PointEntity
import bar.verdantbloom.pocketcad.core.Pull
import bar.verdantbloom.pocketcad.core.Rim
import bar.verdantbloom.pocketcad.core.RimPlace
import bar.verdantbloom.pocketcad.core.RimPlaces
import bar.verdantbloom.pocketcad.core.Rims
import bar.verdantbloom.pocketcad.core.RoundShape
import bar.verdantbloom.pocketcad.core.Session
import bar.verdantbloom.pocketcad.core.Sketch
import bar.verdantbloom.pocketcad.core.SketchConflict
import bar.verdantbloom.pocketcad.core.SketchEdits
import bar.verdantbloom.pocketcad.core.SketchIndex
import bar.verdantbloom.pocketcad.core.SketchSolver
import bar.verdantbloom.pocketcad.core.SketchView
import bar.verdantbloom.pocketcad.core.Snap
import bar.verdantbloom.pocketcad.core.Solution
import bar.verdantbloom.pocketcad.core.Spot
import bar.verdantbloom.pocketcad.core.Stl
import bar.verdantbloom.pocketcad.core.Vec2
import bar.verdantbloom.pocketcad.core.unknownConstraints
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.IdentityHashMap
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Something that is wrong with one feature, or with the whole part when [featureId] is null. */
data class Problem(val featureId: String?, val message: String)

/** What waits for an answer about unsaved changes. */
sealed interface Pending {
    data object New : Pending
    data class Sample(val file: String) : Pending
    data class Open(val uri: Uri) : Pending
}

data class ModelState(
    val document: Document,
    /** The feature whose numbers are shown, or null for the list. */
    val selected: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    /** There are changes that are not in a file yet. */
    val changed: Boolean = false,
    /** Save has a file to write to. */
    val hasFile: Boolean = false,
    /** A document is being read; nothing can be edited until it is there. */
    val opening: Boolean = true,
    /** The last solid that evaluated. It stays on screen while there is a [failure]. */
    val mesh: Mesh? = null,
    val busy: Boolean = true,
    /** Why [mesh] is not the solid of [document]. */
    val failure: Problem? = null,
    /** Why the last change was not made. */
    val refusal: Problem? = null,
    /** A problem with a file. */
    val error: String? = null,
    /** For feedback: [error] without what the system said about a file, which can hold its name. */
    val errorToReport: String? = null,
    val notice: String? = null,
    /** Goes up when the view should fit the solid. */
    val generation: Int = 0,
    val pending: Pending? = null,
    /** Set while a sketch is open for drawing. */
    val sketching: Sketching? = null,
    /** Set while an edge to round or bevel is being chosen. */
    val rimming: Rimming? = null,
) {
    val name get() = document.name

    fun problemOf(id: String): String? = (refusal?.takeIf { it.featureId == id } ?: failure?.takeIf { it.featureId == id })?.message
}

/**
 * The editor belongs to the main thread, solids to one kernel thread, files to IO threads. Documents never change,
 * so they can be handed around freely.
 */
class ModelViewModel(app: Application) : AndroidViewModel(app) {
    private var editor = Editor(Edits.newDocument())
    private val _state = MutableStateFlow(ModelState(editor.document))
    val state: StateFlow<ModelState> = _state

    /** Kept here so that turning the phone does not reset the view. */
    var camera by mutableStateOf(OrbitCamera())
    var viewSize = 0 to 0
    var fittedGeneration = 0

    /** The coordinates being typed for the open extrusion, x and y in turn. They only count once they make an outline. */
    var outline by mutableStateOf<List<String>?>(null)

    /** What the drawing shows; null until it has been fitted. Kept here so that turning the phone does not reset it. */
    var sketchView by mutableStateOf<SketchView?>(null)

    /** File names of the bundled samples and the names to show for them. */
    val samples: List<Pair<String, String>> = app.assets.list(SAMPLES).orEmpty().sorted().map { file ->
        file to file.removeSuffix(".pcad").substringAfter('-').replace('-', ' ').replaceFirstChar(Char::uppercase)
    }

    // One thread owns every native solid.
    private val kernelThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val evaluator by lazy { Evaluator(ManifoldKernel()) }
    private var rebuilding: Job? = null
    private var fitWanted = false

    /** No solid of the open document has been shown yet. */
    private var fresh = true

    /** Where Save writes, and the document as it was last read or written there. Null when that is not known. */
    private var file: Uri? = null
    private var saved: Document? = null

    private var autosaving: Job? = null
    private var autosaved: Session? = null

    // Set before the start below, because that can bring back an open sketch at once.

    private class Placed(val spots: List<Spot>, val chained: Boolean)

    /** The places chosen for the next curve at each step, so that undo can go back to them. */
    private val placedAt = IdentityHashMap<Document, Placed>()

    /** The document before the number that is being typed, so that "50" is not solved by way of "5". */
    private var typedOver: Document? = null

    private class Drag(val base: Document, val entity: Entity, val wish: (dx: Double, dy: Double) -> List<Pull>) {
        var sketch: Sketch? = null
        var target: Vec2? = null
        var job: Job? = null
    }

    private var drag: Drag? = null
    private var measuring: Job? = null

    init {
        viewModelScope.launch {
            val store = autosaveFile(app)
            var problem: Exception? = null
            val session = withContext(autosaves) {
                try {
                    if (store.exists()) Session.read(store.readText()) else null
                } catch (e: Exception) {
                    // Kept aside, so that the next autosave does not overwrite it.
                    store.renameTo(File(store.path + ".unreadable"))
                    problem = e
                    null
                }
            }
            if (session != null) {
                show(session.document, session.file?.let(Uri::parse), session.changed, session.sketch)
            } else {
                try {
                    val sample = samples.first().first
                    show(withContext(Dispatchers.IO) { DocumentReader.read(readSample(sample).decodeToString()) }, null, false)
                } catch (e: Exception) {
                    if (e !is CadException && e !is IOException && e !is NoSuchElementException) throw e
                    show(Edits.newDocument(), null, false)
                }
            }
            problem?.let { e ->
                val reason = if (e is CadException) e.message.orEmpty() else e.javaClass.simpleName
                fail(text(R.string.last_work_lost, e.message.orEmpty()), text(R.string.last_work_lost, reason))
            }
        }
    }

    // Editing

    fun select(id: String?) {
        endTyping()
        outline = null
        _state.update { it.copy(selected = id?.takeIf { _ -> it.document.feature(id) != null }, refusal = null, rimming = null) }
    }

    fun add(type: FeatureType) = change(fit = true) {
        val added = Edits.add(it, type, _state.value.selected)
        added.document to added.id
    }

    // Rounding and bevelling

    /** Finds the edges that can be treated. To know what is an opening or a floor, the solids are needed. */
    fun chooseRim(bevel: Boolean) {
        if (_state.value.opening) return
        select(null)
        val document = editor.document
        _state.update { it.copy(rimming = Rimming(bevel)) }
        viewModelScope.launch {
            val places = withContext(kernelThread) {
                RimPlaces.of(document) { id ->
                    try {
                        evaluator.evaluate(document, id).mesh
                    } catch (_: CadException) {
                        null
                    } catch (_: OutOfMemoryError) {
                        null
                    }
                }
            }
            _state.update { if (it.document === document) it.copy(rimming = it.rimming?.copy(places = places)) else it }
        }
    }

    fun setBevel(on: Boolean) = _state.update { it.copy(rimming = it.rimming?.copy(bevel = on)) }

    fun cancelRim() = _state.update { it.copy(rimming = null, refusal = null) }

    /** Treats all of an edge that is still free, with the first usual size that fits. The next thing to do is to change that. */
    fun addRim(place: RimPlace) {
        val bevel = _state.value.rimming?.bevel ?: return
        val obstacle = place.obstacle
        if (obstacle != null) return explain(obstacle.reason)
        val loops = if (place.lines.all { it.free }) null else place.lines.filter { it.free }.map { it.owners[0] }
        change { d ->
            val tries = RIM_SIZES.map { size ->
                Edits.addRim(d, place.on, place.at, if (bevel) BevelShape(size, size) else RoundShape(size, Edits.ROUND_STEPS), loops)
            }
            val added = tries.firstOrNull { Rims.problem(it.document, it.document.feature(it.id) as Rim) == null } ?: tries.first()
            added.document to added.id
        }
    }

    fun setRimEdges(id: String, loops: List<String>?, sides: List<String>?) = change { Edits.setRimEdges(it, id, loops, sides) to id }

    private fun explain(message: Int) = _state.update { it.copy(rimming = it.rimming?.copy(message = message)) }

    /** A tap in the 3D view, which chooses an edge while edges are what is being chosen. */
    fun tap(x: Float, y: Float, reach: Float) {
        val s = _state.value
        if (s.sketching != null) return
        val (width, height) = viewSize
        fun near(places: List<RimPlace>, solid: Mesh?) = RimPlaces.nearest(places, solid, camera, width, height, x.toDouble(), y.toDouble(), reach.toDouble())
        if (s.rimming != null) {
            val hit = near(s.rimming.places ?: return, s.mesh) ?: return explain(R.string.no_edge_here)
            return addRim(hit.place)
        }
        val rim = s.selected?.let(s.document::feature) as? Rim ?: return
        val place = RimPlaces.of(s.document, rim) ?: return
        // The rounded floor of a pocket lies over its old edge, so what the solid hides counts here.
        val hit = near(listOf(place), null) ?: return
        val edges = RimEdges(rim, place)
        if (rim.sides != null) setRimEdges(rim.id, null, edges.toggleSide(hit.side))
        else if (place.lines.size > 1) setRimEdges(rim.id, edges.toggleLoop(hit.line), null)
    }

    fun setNumber(id: String, key: NumberKey, value: Double) = change(group = id to key) { Edits.setNumber(it, id, key, value) to id }

    fun setPoints(id: String, points: List<Vec2>) = change(group = id to "points") { Edits.setPoints(it, id, points) to id }

    fun setInput(id: String, slot: Int, input: String) = change { Edits.setInput(it, id, slot, input) to id }

    fun removeInput(id: String, slot: Int) = change { Edits.removeInput(it, id, slot) to id }

    fun rename(id: String, to: String) = change { d -> Edits.rename(d, id, to) to _state.value.selected?.let { if (it == id) to else it } }

    fun move(id: String, up: Boolean) = change { Edits.move(it, id, up) to _state.value.selected }

    fun delete(id: String) = change(fit = true) { d -> Edits.delete(d, id) to _state.value.selected?.takeIf { it != id } }

    fun setRoot(id: String) = change(fit = true) { Edits.setRoot(it, id) to _state.value.selected }

    fun setName(name: String) = change { Edits.setName(it, name) to _state.value.selected }

    /** Typing has stopped, so the next change can be undone on its own. */
    fun endTyping() {
        editor.endGroup()
        typedOver = null
    }

    /** While a curve is being drawn, this first takes back the place that was chosen last. */
    fun undo() {
        val s = _state.value.sketching
        if (s != null && s.placed.isNotEmpty() && !s.chained) place(s.placed.dropLast(1), chained = false) else travel { undo() }
    }

    fun redo() = travel { redo() }

    private fun travel(step: Editor.() -> Unit) {
        if (_state.value.opening) return
        val root = editor.document.root
        endTyping()
        drag = null
        editor.step()
        outline = null
        updateSketching { placedAt[editor.document].let { p -> it.copy(placed = p?.spots.orEmpty(), chained = p?.chained == true) } }
        if (editor.document.root != root) fitWanted = true
        refresh(_state.value.selected)
    }

    /** [edit] returns the new document and the feature to show. */
    private fun change(group: Any? = null, fit: Boolean = false, edit: (Document) -> Pair<Document, String?>) {
        if (_state.value.opening) return
        var selected = _state.value.selected
        try {
            editor.change(group) { d -> edit(d).also { selected = it.second }.first }
        } catch (e: CadException) {
            refuse(e)
            return
        }
        if (fit) fitWanted = true
        if (selected != _state.value.selected) outline = null
        refresh(selected)
    }

    private fun refuse(e: CadException) = _state.update {
        val sketching = it.sketching?.copy(conflict = (e as? SketchConflict)?.conflicting.orEmpty(), preview = null)
        it.copy(refusal = Problem(e.featureId, e.message.orEmpty()), sketching = sketching)
    }

    /** Publishes the editor's document after any change. */
    private fun refresh(selected: String?) {
        val document = editor.document
        val before = _state.value.document
        _state.update {
            it.copy(
                document = document, selected = selected?.takeIf { id -> document.feature(id) != null },
                canUndo = editor.canUndo, canRedo = editor.canRedo, changed = document != saved, refusal = null,
                sketching = it.sketching?.follow(document), rimming = null,
            )
        }
        measure()
        if (document === before) return
        rebuild()
        autosaveSoon()
    }

    private fun autosaveSoon() {
        autosaving?.cancel()
        autosaving = viewModelScope.launch {
            delay(AUTOSAVE_DELAY)
            autosave()
        }
    }

    // Sketching

    private inline fun updateSketching(crossinline change: (Sketching) -> Sketching) = _state.update { it.copy(sketching = it.sketching?.let(change)) }

    fun newSketch(plane: Plane, offset: Double) {
        val before = editor.document
        change { d -> Edits.create(d, plane, offset).let { it.document to it.id } }
        if (editor.document !== before) _state.value.selected?.let { openSketch(it, Tool.LINE) }
    }

    fun openSketch(id: String, tool: Tool = Tool.SELECT) {
        if (editor.document.feature(id) !is Sketch) return
        select(id)
        placedAt.clear()
        sketchView = null
        _state.update { it.copy(sketching = Sketching(id, tool)) }
        measure()
        autosaveSoon()
    }

    /** Leaves the drawing. Everything in it is in the document already. */
    fun closeSketch() {
        endTyping()
        drag = null
        placedAt.clear()
        _state.update { it.copy(sketching = null, refusal = null) }
        autosaveSoon()
    }

    fun setTool(tool: Tool) {
        endTyping()
        _state.update { it.copy(refusal = null, sketching = it.sketching?.copy(tool = tool, placed = emptyList(), picked = emptyList(), conflict = emptySet())) }
        autosaveSoon()
    }

    fun setConstruction(on: Boolean) {
        updateSketching { it.copy(construction = on) }
        autosaveSoon()
    }

    private fun place(spots: List<Spot>, chained: Boolean) {
        _state.update { it.copy(refusal = null, sketching = it.sketching?.copy(placed = spots, chained = chained, conflict = emptySet())) }
        autosaveSoon()
    }

    /** Ends a chain of lines, or gives up the curve that was begun. */
    fun endCurve() = place(emptyList(), chained = false)

    /** Selects one more thing in the drawing, or takes it out of the selection. Null clears it. */
    fun pick(id: String?) {
        endTyping()
        _state.update {
            val s = it.sketching ?: return
            val picked = if (id == null) emptyList() else if (id in s.picked) s.picked - id else s.pickedEntities(it.document) + id
            it.copy(refusal = null, sketching = s.copy(picked = picked, conflict = emptySet()))
        }
    }

    /** Selects a constraint, on its own. */
    fun pickConstraint(id: String) {
        endTyping()
        _state.update { it.copy(refusal = null, sketching = it.sketching?.copy(tool = Tool.SELECT, placed = emptyList(), picked = listOf(id), conflict = emptySet())) }
    }

    /** The next place of the curve that is being drawn. */
    fun place(snap: Snap) {
        val s = _state.value.sketching ?: return
        val spots = s.placed + snap.spot
        if (spots.size < s.tool.places) return place(spots, chained = false)
        val before = editor.document
        var next: Spot? = null
        change { d ->
            when (s.tool) {
                Tool.LINE -> SketchEdits.addLine(d, s.id, spots[0], spots[1], snap.level, s.construction).also {
                    // A line onto a point that was there closes the shape, so the chain ends.
                    if (snap.spot is Spot.At) next = Spot.On(it.id)
                }
                Tool.RECTANGLE -> SketchEdits.addRectangle(d, s.id, spots[0], spots[1], s.construction)
                Tool.CIRCLE -> SketchEdits.addCircle(d, s.id, spots[0], spots[1], s.construction)
                Tool.ARC -> SketchEdits.addArc(d, s.id, spots[0], spots[1], spots[2], s.construction)
                Tool.POINT -> if (snap.spot is Spot.At) SketchEdits.addPoint(d, s.id, snap.spot as Spot.At) else return@change d to s.id
                Tool.SELECT -> return@change d to s.id
            }.document to s.id
        }
        if (editor.document === before) return
        placedAt[before] = Placed(s.placed, s.chained)
        place(listOfNotNull(next), chained = next != null)
        placedAt[editor.document] = Placed(listOfNotNull(next), next != null)
    }

    private fun changeSketch(edit: (Document, String) -> Document) {
        val id = _state.value.sketching?.id ?: return
        endTyping()
        change { edit(it, id) to id }
    }

    fun constrain(choice: ConstraintChoice) {
        var added: String? = null
        changeSketch { d, id -> SketchEdits.addConstraint(d, id, choice.type, choice.refs).also { added = it.id }.document }
        added?.let(::pickConstraint)
    }

    /** Rounds or bevels the corner of two lines, with the first usual size that fits. */
    fun addCorner(lines: Pair<String, String>, bevel: Boolean) {
        var added: String? = null
        changeSketch { d, id ->
            fun attempt(size: Double) = SketchEdits.addCorner(d, id, lines.first, lines.second, if (bevel) Chamfer(size) else Fillet(size, Edits.ROUND_STEPS))
            val fits = CORNER_SIZES.firstNotNullOfOrNull { size ->
                try {
                    attempt(size)
                } catch (e: CornerRefused) {
                    if (e.reason != "size") throw e
                    null
                }
            }
            (fits ?: attempt(CORNER_SIZES.last())).also { added = it.id }.document
        }
        added?.let {
            pick(null)
            pick(it)
        }
    }

    fun setDriving(constraint: String, on: Boolean) = changeSketch { d, id -> SketchEdits.setDriving(d, id, constraint, on) }

    fun setConstruction(entities: List<String>, on: Boolean) = changeSketch { d, id -> SketchEdits.setConstruction(d, id, entities, on) }

    fun flipArc(arc: String) = changeSketch { d, id -> SketchEdits.flipArc(d, id, arc) }

    fun deleteDrawn(ids: List<String>) = changeSketch { d, id -> SketchEdits.delete(d, id, ids) }

    fun setDimension(constraint: String, v: Double) = typeInSketch(constraint) { d, id -> SketchEdits.setValue(d, id, constraint, v) }

    fun setSegments(curve: String, n: Double) = typeInSketch("$curve n") { d, id -> SketchEdits.setSegments(d, id, curve, n.toInt()) }

    fun setCircleRadius(circle: String, r: Double) = typeInSketch("$circle r") { d, id -> SketchEdits.setCircleRadius(d, id, circle, r) }

    fun movePoint(point: String, to: Vec2) = typeInSketch("$point at") { d, id -> SketchEdits.movePoint(d, id, point, to) }

    /** Every key press starts again from the drawing as it was before the typing. */
    private fun typeInSketch(what: String, edit: (Document, String) -> Document) {
        val id = _state.value.sketching?.id ?: return
        val base = typedOver ?: editor.document
        change(group = what) { edit(base, id) to id }
        if (_state.value.refusal == null) {
            typedOver = base
        } else if (typedOver != null) {
            // "5" was possible and "50" is not: go back to before the "5", and keep saying why.
            val refused = _state.value
            editor.revert(what)
            typedOver = null
            refresh(id)
            _state.update { it.copy(refusal = refused.refusal, sketching = it.sketching?.copy(conflict = refused.sketching?.conflict.orEmpty())) }
        }
    }

    /** Takes hold of a point, line or circle. False when it cannot be dragged. */
    fun startDrag(entity: String): Boolean {
        val s = _state.value.sketching ?: return false
        val base = editor.document
        val sketch = base.feature(s.id) as Sketch
        val index = SketchIndex(sketch)
        endTyping()
        val e = index[entity] ?: return false
        if (sketch.unknownConstraints.isNotEmpty()) return false
        fun held(p: String) = sketch.constraints.any { it.driving && it.type == ConstraintType.FIX && it.refs[0] == p }
        if (e is PointEntity && held(e.id)) {
            _state.update { it.copy(refusal = Problem(s.id, text(R.string.point_is_fixed))) }
            return false
        }
        val wish: (Double, Double) -> List<Pull> = when (e) {
            is PointEntity -> { dx, dy -> listOf(Pull(e.id, 'x', e.x + dx), Pull(e.id, 'y', e.y + dy)) }
            is LineEntity -> { dx, dy ->
                e.points.filterNot(::held).flatMap { p -> index.point(p).let { listOf(Pull(p, 'x', it.x + dx), Pull(p, 'y', it.y + dy)) } }
            }
            // The finger is on the rim: dx, dy is where it is, seen from the centre.
            is CircleEntity -> { dx, dy -> listOf(Pull(e.id, 'r', hypot(dx, dy).coerceAtLeast(0.01))) }
            is ArcEntity -> return false
        }
        drag = Drag(base, e, wish)
        _state.update { it.copy(refusal = null, sketching = s.copy(conflict = emptySet())) }
        return true
    }

    /** Follows the finger. Only the newest place counts when solving is slower than moving. */
    fun dragTo(dx: Double, dy: Double) {
        val drag = drag ?: return
        drag.target = Vec2(dx, dy)
        if (drag.job?.isActive == true) return
        val start = drag.base.feature(_state.value.sketching?.id ?: return) as Sketch
        drag.job = viewModelScope.launch {
            var done: Vec2? = null
            while (drag.target != done && this@ModelViewModel.drag === drag) {
                val target = drag.target!!
                val solution = withContext(Dispatchers.Default) { SketchSolver.solve(drag.sketch ?: start, drag.wish(target.x, target.y)) }
                done = target
                if (solution !is Solution.Solved || this@ModelViewModel.drag !== drag) continue
                drag.sketch = solution.sketch
                updateSketching { it.copy(preview = solution.sketch) }
            }
        }
    }

    fun endDrag() {
        val drag = drag ?: return
        viewModelScope.launch {
            drag.job?.join()
            if (this@ModelViewModel.drag !== drag) return@launch
            this@ModelViewModel.drag = null
            val sketch = drag.sketch
            if (sketch != null) change { SketchEdits.setCoordinates(it, sketch) to sketch.id }
            updateSketching { it.copy(preview = null) }
        }
    }

    fun cancelDrag() {
        drag = null
        updateSketching { it.copy(preview = null) }
    }

    /** Works out the degrees of freedom next to everything else, because a large sketch takes a while. */
    private fun measure() {
        val s = _state.value.sketching ?: return
        val sketch = editor.document.feature(s.id) as Sketch
        if (s.measured === sketch) return
        measuring?.cancel()
        measuring = viewModelScope.launch {
            val freedom = withContext(Dispatchers.Default) { if (sketch.unknownConstraints.isEmpty()) SketchSolver.freedom(sketch) else null }
            updateSketching { it.copy(freedom = freedom, measured = sketch) }
        }
    }

    /** Raises or cuts. True when it was done; otherwise [ModelState.refusal] says why not. */
    fun makeSolid(sketch: String, kind: Solid, h: Double, h2: Double): Boolean {
        val before = editor.document
        change(fit = true) { d ->
            when (kind) {
                Solid.PAD -> Edits.pad(d, sketch, h, h2, join = false)
                Solid.JOIN -> Edits.pad(d, sketch, h, h2, join = true)
                Solid.POCKET -> Edits.pocket(d, sketch, h, h2)
            }.let { it.document to it.id }
        }
        return editor.document !== before
    }

    fun setPlane(id: String, plane: Plane) = change(fit = true) { Edits.setPlane(it, id, plane) to id }

    private fun rebuild() {
        rebuilding?.cancel()
        val document = editor.document
        _state.update { it.copy(busy = true) }
        rebuilding = viewModelScope.launch {
            try {
                val mesh = withContext(kernelThread) {
                    evaluator.evaluate(document) { ensureActive() }.mesh.also { it.volume } // measured here, not while drawing
                }
                fresh = false
                val fit = fitWanted
                fitWanted = false
                _state.update { it.copy(busy = false, mesh = mesh, failure = null, generation = it.generation + if (fit) 1 else 0) }
            } catch (e: CadException) {
                failed(Problem(e.featureId, e.message.orEmpty()))
            } catch (_: OutOfMemoryError) {
                failed(Problem(null, text(R.string.not_enough_memory)))
            }
        }
    }

    /** The last good solid stays, unless it belongs to another document. */
    private fun failed(problem: Problem) = _state.update { it.copy(busy = false, failure = problem, mesh = if (fresh) null else it.mesh) }

    // Documents and files

    /** Each of these asks first when there are unsaved changes. */
    fun newDocument() = ask(Pending.New)
    fun openSample(file: String) = ask(Pending.Sample(file))
    fun openFile(uri: Uri) = ask(Pending.Open(uri))

    private fun ask(what: Pending) {
        if (_state.value.opening) return
        if (_state.value.changed) _state.update { it.copy(pending = what) } else run(what)
    }

    /** The changes may be lost. */
    fun discard() {
        val pending = _state.value.pending ?: return
        _state.update { it.copy(pending = null) }
        run(pending)
    }

    fun keepEditing() = _state.update { it.copy(pending = null) }

    private fun run(what: Pending) = when (what) {
        Pending.New -> show(Edits.newDocument(), null, false)
        is Pending.Sample -> load(null) { readSample(what.file) }
        is Pending.Open -> load(what.uri) { readFile(what.uri) }
    }

    internal fun openText(text: String) = load(null) { text.toByteArray() }

    private fun load(uri: Uri?, read: () -> ByteArray) {
        _state.update { it.copy(opening = true, error = null, notice = null) }
        viewModelScope.launch {
            try {
                val document = withContext(Dispatchers.IO) {
                    // Writing it once shows that it can also be saved.
                    DocumentReader.read(read().decodeToString()).also { it.toJson() }
                }
                show(document, uri, false)
                if (uri != null) keepAccess(uri)
            } catch (e: CadException) {
                fail(e.message.orEmpty())
            } catch (_: TooLarge) {
                fail(text(R.string.too_large))
            } catch (_: StackOverflowError) {
                fail(text(R.string.too_deep))
            } catch (_: OutOfMemoryError) {
                fail(text(R.string.not_enough_memory))
            } catch (e: IOException) {
                failFile(R.string.open_failed, e)
            } catch (e: SecurityException) {
                failFile(R.string.open_failed, e)
            }
        }
    }

    /** Starts over with [document] and an empty history. */
    private fun show(document: Document, uri: Uri?, changed: Boolean, sketch: OpenSketch? = null) {
        endTyping()
        drag = null
        placedAt.clear()
        editor = Editor(document)
        file = uri
        saved = if (changed) null else document
        fresh = true
        fitWanted = true
        outline = null
        _state.update {
            ModelState(
                document, changed = changed, hasFile = uri != null, opening = false, mesh = it.mesh, generation = it.generation,
            )
        }
        if (sketch != null && document.feature(sketch.id) is Sketch) {
            openSketch(sketch.id, Tool.entries.find { it.name == sketch.tool } ?: Tool.SELECT)
            updateSketching { it.copy(construction = sketch.construction, placed = sketch.placed).run { follow(document) ?: this } }
        }
        rebuild()
        autosave()
    }

    /** Writes to the file the document came from or was last saved to. */
    fun save() {
        file?.let(::saveAs)
    }

    /** When a question about unsaved changes is open, saving answers it. */
    fun saveAs(uri: Uri) {
        if (_state.value.opening) return
        val document = editor.document
        _state.update { it.copy(error = null, notice = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { write(uri, document.toJson().toByteArray()) }
            } catch (e: IOException) {
                keepEditing()
                return@launch failFile(R.string.save_failed, e)
            } catch (e: SecurityException) {
                keepEditing()
                return@launch failFile(R.string.save_failed, e)
            }
            file = uri
            saved = document
            keepAccess(uri)
            val pending = _state.value.pending
            _state.update {
                it.copy(changed = editor.document != document, hasFile = true, notice = text(R.string.saved), pending = null)
            }
            autosave()
            if (pending != null) ask(pending)
        }
    }

    fun exportStl(uri: Uri) {
        val mesh = _state.value.mesh ?: return
        _state.update { it.copy(error = null, notice = null) }
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { write(uri, Stl.write(mesh)) }
                _state.update { it.copy(notice = text(R.string.exported, mesh.triangleCount)) }
            } catch (e: IOException) {
                failFile(R.string.export_failed, e)
            } catch (e: SecurityException) {
                failFile(R.string.export_failed, e)
            }
        }
    }

    /** Lets Save work after the app was closed, and gives up the files that are no longer open. */
    private fun keepAccess(uri: Uri) {
        if (uri.scheme != "content") return
        val resolver = getApplication<Application>().contentResolver
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(uri, both)
        } catch (_: SecurityException) {
            // Not every app that offers files allows this. Save then asks for a place again.
        }
        for (old in resolver.persistedUriPermissions) if (old.uri != uri) {
            try {
                resolver.releasePersistableUriPermission(old.uri, both)
            } catch (_: SecurityException) {
                // It is gone already.
            }
        }
    }

    private fun readSample(file: String) = getApplication<Application>().assets.open("$SAMPLES/$file").use { it.readBytes() }

    private fun readFile(uri: Uri): ByteArray {
        val stream = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IOException("no data")
        val bytes = stream.use { it.readUpTo(MAX_FILE + 1) }
        if (bytes.size > MAX_FILE) throw TooLarge()
        return bytes
    }

    private fun write(uri: Uri, bytes: ByteArray) {
        val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no access")
        out.use { it.write(bytes) }
    }

    /** Keeps the work in progress, for when the system ends the app. */
    fun autosave() {
        autosaving?.cancel()
        if (_state.value.opening) return
        val sketch = _state.value.sketching?.run { OpenSketch(id, tool.name, construction, placed) }
        val session = Session(editor.document, file?.toString(), _state.value.changed, sketch)
        val last = autosaved
        if (
            last != null && last.document === session.document && last.file == session.file && last.changed == session.changed &&
            last.sketch == session.sketch
        ) return
        autosaved = session
        val store = autosaveFile(getApplication())
        // Not in this model's scope: the last write must finish even when the screen is closing.
        CoroutineScope(autosaves).launch {
            try {
                // A new file first, so that a crash in between cannot damage the old one.
                val next = File(store.path + ".new")
                next.writeText(session.write())
                if (!next.renameTo(store)) throw IOException("the file could not be replaced")
            } catch (e: IOException) {
                Log.e("pocketcad", "autosave failed: ${e.javaClass.simpleName}")
                _state.update { it.copy(error = text(R.string.autosave_failed), errorToReport = null) }
            }
        }
    }

    // Messages

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }

    private fun fail(message: String, toReport: String = message) =
        _state.update { it.copy(opening = false, error = message, errorToReport = toReport) }

    private fun failFile(message: Int, e: Exception) = fail(text(message, e.message.orEmpty()), text(message, e.javaClass.simpleName))

    private fun text(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    override fun onCleared() {
        // Runs after any evaluation that is still finishing; the thread then ends.
        kernelThread.executor.execute { evaluator.close() }
        kernelThread.close()
    }

    private class TooLarge : Exception()

    companion object {
        private const val SAMPLES = "samples"
        private const val MAX_FILE = 16 shl 20
        private val RIM_SIZES = listOf(1.0, 0.5, 0.2, 0.1)
        private val CORNER_SIZES = listOf(5.0, 2.0, 1.0, 0.5, 0.2, 0.1)
        private const val AUTOSAVE_DELAY = 250L

        /** One autosave at a time, in order, shared with a model that is just being replaced. */
        internal val autosaves = Dispatchers.IO.limitedParallelism(1)

        internal fun autosaveFile(context: Context) = File(context.noBackupFilesDir, "current.json")
    }
}

/** InputStream.readNBytes needs API 33. */
private fun InputStream.readUpTo(limit: Int): ByteArray {
    val out = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
