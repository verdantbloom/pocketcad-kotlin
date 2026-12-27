package bar.verdantbloom.pocketcad.app

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics

private enum class Shown { SAMPLES, NAME, LICENCES }

@Composable
fun MainMenu(model: ModelViewModel, state: ModelState, onFeedback: () -> Unit) {
    val open = rememberLauncherForActivityResult(OpenDocument()) { it?.let(model::openFile) }
    val saveAs = rememberLauncherForActivityResult(CreateDocument(PCAD)) { it?.let(model::saveAs) }
    val export = rememberLauncherForActivityResult(CreateDocument("model/stl")) { it?.let(model::exportStl) }
    var expanded by remember { mutableStateOf(false) }
    var shown by rememberSaveable { mutableStateOf<Shown?>(null) }
    Box {
        TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.menu)) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            @Composable fun item(text: Int, enabled: Boolean = !state.opening, action: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(text)) },
                enabled = enabled,
                onClick = {
                    expanded = false
                    action()
                },
            )
            item(R.string.new_document, action = model::newDocument)
            // File managers rarely know the .pcad type, so every file is offered.
            item(R.string.open) { open.launch(arrayOf("*/*")) }
            item(R.string.samples) { shown = Shown.SAMPLES }
            item(R.string.save) { if (state.hasFile) model.save() else saveAs.launch(fileName(state.name, "pcad")) }
            item(R.string.save_as) { saveAs.launch(fileName(state.name, "pcad")) }
            item(R.string.rename_document) { shown = Shown.NAME }
            item(R.string.export_stl, enabled = state.mesh != null && state.failure == null && !state.busy) {
                export.launch(fileName(state.name, "stl"))
            }
            item(R.string.feedback, enabled = true, action = onFeedback)
            item(R.string.licences, enabled = true) { shown = Shown.LICENCES }
        }
    }
    val close = { shown = null }
    when (shown) {
        Shown.SAMPLES -> Samples(model, close)
        Shown.NAME -> NameDialog(stringResource(R.string.rename_document), state.name, close) {
            model.setName(it.trim())
            null
        }
        Shown.LICENCES -> Licences(close)
        null -> Unit
    }
}

/** The type of a file made by Save as. A more exact one could make the system add an extension of its own. */
private const val PCAD = "application/octet-stream"

private fun fileName(name: String, extension: String) =
    name.map { if (it.isLetterOrDigit() || it in "-_ ") it else '_' }.joinToString("").trim().take(60).ifEmpty { "part" } + ".$extension"

@Composable
private fun Samples(model: ModelViewModel, onClose: () -> Unit) = AlertDialog(
    onDismissRequest = onClose,
    confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
    title = { Text(stringResource(R.string.samples).removeSuffix("…")) },
    text = {
        Column {
            for ((file, name) in model.samples) {
                TextButton(
                    onClick = {
                        onClose()
                        model.openSample(file)
                    },
                    Modifier.fillMaxWidth(),
                ) { Text(name) }
            }
        }
    },
)

/** [onName] returns what is wrong with the name, which keeps the dialog open, or null. */
@Composable
fun NameDialog(title: String, name: String, onClose: () -> Unit, onName: (String) -> String?) {
    var text by rememberSaveable { mutableStateOf(name) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    val label = stringResource(R.string.name)
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = {
            TextButton(onClick = {
                problem = onName(text)
                if (problem == null) onClose()
            }) { Text(stringResource(R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
        title = { Text(title.removeSuffix("…")) },
        text = {
            OutlinedTextField(
                text,
                onValueChange = {
                    text = it.take(200)
                    problem = null
                },
                Modifier.fillMaxWidth().semantics { contentDescription = label },
                singleLine = true,
                isError = problem != null,
                supportingText = problem?.let { { Text(it) } },
            )
        },
    )
}

/** The question before unsaved work is given up. */
@Composable
fun Unsaved(model: ModelViewModel, state: ModelState) {
    // Kept outside the dialog, so that the answer of the file picker always arrives.
    val saveAs = rememberLauncherForActivityResult(CreateDocument(PCAD)) { it?.let(model::saveAs) }
    if (state.pending == null) return
    AlertDialog(
        onDismissRequest = model::keepEditing,
        title = { Text(stringResource(R.string.unsaved_title)) },
        text = { Text(if (state.name.isBlank()) stringResource(R.string.unsaved_no_name) else stringResource(R.string.unsaved_text, state.name)) },
        confirmButton = {
            TextButton(onClick = { if (state.hasFile) model.save() else saveAs.launch(fileName(state.name, "pcad")) }) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = model::keepEditing) { Text(stringResource(R.string.cancel)) }
                TextButton(onClick = model::discard) { Text(stringResource(R.string.discard)) }
            }
        },
    )
}

@Composable
private fun Licences(onClose: () -> Unit) {
    val assets = LocalContext.current.assets
    val text = remember {
        listOf("LICENSE", "THIRD-PARTY.md").joinToString("\n\n") { file ->
            assets.open("licences/$file").use { it.readBytes().decodeToString() }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.close)) } },
        title = { Text(stringResource(R.string.licences)) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) },
    )
}
