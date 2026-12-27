package bar.verdantbloom.pocketcad.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import bar.verdantbloom.pocketcad.core.CadException
import bar.verdantbloom.pocketcad.core.DocumentReader
import bar.verdantbloom.pocketcad.core.Evaluator
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.core.OrbitCamera
import bar.verdantbloom.pocketcad.core.Stl
import bar.verdantbloom.pocketcad.kernel.ManifoldKernel
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class ModelState(
    val name: String = "",
    /** The last solid that evaluated. It stays on screen while [error] is shown. */
    val mesh: Mesh? = null,
    val busy: Boolean = false,
    val error: String? = null,
    /** For feedback: [error] without what the system said about a file, which can hold its name. */
    val errorToReport: String? = null,
    val notice: String? = null,
    /** Goes up with each new solid, so the view knows when to fit. */
    val generation: Int = 0,
)

class ModelViewModel(app: Application) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(ModelState())
    val state: StateFlow<ModelState> = _state

    /** Kept here so that turning the phone does not reset the view. */
    var camera = OrbitCamera()
    var fittedGeneration = 0

    /** File names of the bundled samples and the names to show for them. */
    val samples: List<Pair<String, String>> = app.assets.list(SAMPLES).orEmpty().sorted().map { file ->
        file to file.removeSuffix(".pcad").substringAfter('-').replace('-', ' ').replaceFirstChar(Char::uppercase)
    }

    // One thread owns every native solid.
    private val kernelThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val evaluator by lazy { Evaluator(ManifoldKernel()) }
    private var job: Job? = null

    init {
        samples.firstOrNull()?.let { openSample(it.first) }
    }

    fun openSample(file: String) = load {
        getApplication<Application>().assets.open("$SAMPLES/$file").use { it.readBytes() }
    }

    fun openFile(uri: Uri) = load {
        val stream = getApplication<Application>().contentResolver.openInputStream(uri) ?: throw IOException("no data")
        stream.use { input ->
            val bytes = input.readNBytesCompat(MAX_FILE + 1)
            if (bytes.size > MAX_FILE) throw TooLarge()
            bytes
        }
    }

    fun openText(text: String) = load { text.toByteArray() }

    fun exportStl(uri: Uri) {
        val mesh = _state.value.mesh ?: return
        viewModelScope.launch {
            val message = try {
                withContext(Dispatchers.IO) {
                    val out = getApplication<Application>().contentResolver.openOutputStream(uri, "wt")
                        ?: throw IOException("no access")
                    out.use { it.write(Stl.write(mesh)) }
                }
                text(R.string.exported, mesh.triangleCount)
            } catch (e: IOException) {
                text(R.string.export_failed, e.message.orEmpty())
            } catch (e: SecurityException) {
                text(R.string.export_failed, e.message.orEmpty())
            }
            _state.update { it.copy(notice = message) }
        }
    }

    fun dismiss() = _state.update { it.copy(error = null, notice = null) }

    private fun load(read: () -> ByteArray) {
        job?.cancel()
        _state.update { it.copy(busy = true, error = null, notice = null) }
        job = viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) { read() }
                val (name, mesh) = withContext(kernelThread) {
                    val document = DocumentReader.read(bytes.decodeToString())
                    document.name to evaluator.evaluate(document) { ensureActive() }.mesh
                }
                _state.update {
                    ModelState(name = name, mesh = mesh, generation = it.generation + 1)
                }
            } catch (e: CadException) {
                fail(e.message.orEmpty())
            } catch (e: TooLarge) {
                fail(text(R.string.too_large))
            } catch (e: IOException) {
                fail(text(R.string.open_failed, e.message.orEmpty()), text(R.string.open_failed, e.javaClass.simpleName))
            } catch (e: SecurityException) {
                fail(text(R.string.open_failed, e.message.orEmpty()), text(R.string.open_failed, e.javaClass.simpleName))
            } catch (e: OutOfMemoryError) {
                fail(text(R.string.not_enough_memory))
            }
        }
    }

    private fun fail(message: String, toReport: String = message) =
        _state.update { it.copy(busy = false, error = message, errorToReport = toReport) }

    private fun text(id: Int, vararg args: Any) = getApplication<Application>().getString(id, *args)

    override fun onCleared() {
        // Runs after any evaluation that is still finishing; the thread then ends.
        kernelThread.executor.execute { evaluator.close() }
        kernelThread.close()
    }

    private class TooLarge : Exception()

    private companion object {
        const val SAMPLES = "samples"
        const val MAX_FILE = 16 shl 20
    }
}

/** InputStream.readNBytes needs API 33. */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
