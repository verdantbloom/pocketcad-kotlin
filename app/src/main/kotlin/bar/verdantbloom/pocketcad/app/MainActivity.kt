package bar.verdantbloom.pocketcad.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import bar.verdantbloom.pocketcad.core.Mesh
import bar.verdantbloom.pocketcad.render.ModelView
import java.text.NumberFormat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val accent = Color(0xFFF2A840)
            val colors = if (isSystemInDarkTheme()) darkColorScheme(primary = accent) else lightColorScheme(primary = Color(0xFF8A5200))
            MaterialTheme(colorScheme = colors) { ModelScreen() }
        }
    }
}

@Composable
private fun ModelScreen(model: ModelViewModel = viewModel(), feedback: FeedbackViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val window = LocalActivity.current?.window
    var view by remember { mutableStateOf<ModelView?>(null) }

    Box(Modifier.fillMaxSize()) {
        Model(model, state) { view = it }
        Column(
            Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Summary(state)
                state.error?.let { Banner(it, isError = true, onDismiss = model::dismiss) }
                state.notice?.let { Banner(it, isError = false, onDismiss = model::dismiss) }
            }
            Toolbar(
                model, state,
                onFit = { view?.fit() },
                onFeedback = { window?.let { feedback.open(it, feedbackState(state)) } },
            )
        }
    }
    Feedback(feedback)
}

@Composable
private fun Model(model: ModelViewModel, state: ModelState, onView: (ModelView) -> Unit) {
    val dark = isSystemInDarkTheme()
    val description = stringResource(R.string.view_description)
    var view by remember { mutableStateOf<ModelView?>(null) }
    AndroidView(
        modifier = Modifier.fillMaxSize().semantics { contentDescription = description },
        factory = { context ->
            ModelView(context) { model.camera = it }.also {
                it.scene = it.scene.copy(camera = model.camera)
                view = it
                onView(it)
            }
        },
        update = {
            it.scene = it.scene.copy(mesh = state.mesh, dimmed = state.error != null, dark = dark)
            if (state.generation != model.fittedGeneration) {
                model.fittedGeneration = state.generation
                it.fit()
            }
        },
    )
    LifecycleResumeEffect(view) {
        view?.onResume()
        onPauseOrDispose { view?.onPause() }
    }
}

@Composable
private fun Summary(state: ModelState) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f))) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(
                state.name.ifBlank { stringResource(R.string.app_name) },
                Modifier.hiddenInPicture(),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            state.mesh?.let { Text(stats(it), style = MaterialTheme.typography.bodySmall) }
            if (state.busy) {
                val working = stringResource(R.string.working)
                LinearProgressIndicator(Modifier.padding(top = 6.dp).fillMaxWidth().semantics { contentDescription = working })
            }
        }
    }
}

@Composable
private fun stats(mesh: Mesh): String {
    val number = remember { NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 } }
    val lo = mesh.bounds.min
    val hi = mesh.bounds.max
    return stringResource(
        R.string.stats,
        number.format(mesh.triangleCount), number.format(mesh.volume),
        number.format(hi.x - lo.x), number.format(hi.y - lo.y), number.format(hi.z - lo.z),
    )
}

@Composable
private fun Banner(message: String, isError: Boolean, onDismiss: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isError) scheme.errorContainer else scheme.secondaryContainer,
        ),
    ) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, Modifier.weight(1f).padding(vertical = 12.dp).hiddenInPicture(), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.dismiss)) }
        }
    }
}

@Composable
private fun Toolbar(model: ModelViewModel, state: ModelState, onFit: () -> Unit, onFeedback: () -> Unit) {
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(model::openFile)
    }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("model/stl")) { uri ->
        uri?.let(model::exportStl)
    }
    var samples by remember { mutableStateOf(false) }
    var licences by rememberSaveable { mutableStateOf(false) }

    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 3.dp) {
        Row(Modifier.fillMaxWidth().padding(4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Box {
                TextButton(onClick = { samples = true }) { Text(stringResource(R.string.samples)) }
                DropdownMenu(expanded = samples, onDismissRequest = { samples = false }) {
                    for ((file, name) in model.samples) {
                        DropdownMenuItem(
                            text = { Text(name) },
                            onClick = {
                                samples = false
                                model.openSample(file)
                            },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.feedback)) },
                        onClick = {
                            samples = false
                            onFeedback()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.licences)) },
                        onClick = {
                            samples = false
                            licences = true
                        },
                    )
                }
            }
            // File managers rarely know the .pcad type, so every file is offered.
            TextButton(onClick = { open.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.open)) }
            TextButton(
                enabled = state.mesh != null && state.error == null && !state.busy,
                onClick = { export.launch("${fileName(state.name)}.stl") },
            ) { Text(stringResource(R.string.export_stl)) }
            TextButton(onClick = onFit) { Text(stringResource(R.string.fit)) }
        }
    }
    if (licences) Licences { licences = false }
}

private fun fileName(name: String) =
    name.map { if (it.isLetterOrDigit() || it in "-_ ") it else '_' }.joinToString("").trim().take(60).ifEmpty { "part" }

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
