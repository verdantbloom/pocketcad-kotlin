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
import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.Document
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Editor
import bar.verdantbloom.pocketcad.core.Edits
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.FeatureType
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.NumberKey
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Session
import bar.verdantbloom.pocketcad.core.Stl
import bar.verdantbloom.pocketcad.core.Vec2
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.Executors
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
    var camera = OrbitCamera()
    var viewSize = 0 to 0
    var fittedGeneration = 0

    /** The coordinates being typed for the open extrusion, x and y in turn. They only count once they make an outline. */
    var outline by mutableStateOf<List<String>?>(null)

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
                show(session.document, session.file?.let(Uri::parse), session.changed)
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
        editor.endGroup()
        outline = null
        _state.update { it.copy(selected = id?.takeIf { _ -> it.document.feature(id) != null }, refusal = null) }
    }

    fun add(type: FeatureType) = change(fit = true) {
        val added = Edits.add(it, type, _state.value.selected)
        added.document to added.id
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
    fun endTyping() = editor.endGroup()

    fun undo() = travel { undo() }

    fun redo() = travel { redo() }

    private fun travel(step: Editor.() -> Unit) {
        if (_state.value.opening) return
        val root = editor.document.root
        editor.step()
        outline = null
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
            _state.update { it.copy(refusal = Problem(e.featureId, e.message.orEmpty())) }
            return
        }
        if (fit) fitWanted = true
        if (selected != _state.value.selected) outline = null
        refresh(selected)
    }

    /** Publishes the editor's document after any change. */
    private fun refresh(selected: String?) {
        val document = editor.document
        val before = _state.value.document
        _state.update {
            it.copy(
                document = document, selected = selected?.takeIf { id -> document.feature(id) != null },
                canUndo = editor.canUndo, canRedo = editor.canRedo, changed = document != saved, refusal = null,
            )
        }
        if (document === before) return
        rebuild()
        autosaving?.cancel()
        autosaving = viewModelScope.launch {
            delay(AUTOSAVE_DELAY)
            autosave()
        }
    }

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
    private fun show(document: Document, uri: Uri?, changed: Boolean) {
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
        val session = Session(editor.document, file?.toString(), _state.value.changed)
        val last = autosaved
        if (last != null && last.document === session.document && last.file == session.file && last.changed == session.changed) return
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
