package bar.verdantbloom.pocketcad.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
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

/** The panel sits below the 3D view on a phone and beside it on a wide screen, so the solid is always in sight. */
@Composable
private fun ModelScreen(model: ModelViewModel = viewModel(), feedback: FeedbackViewModel = viewModel()) {
    val state by model.state.collectAsStateWithLifecycle()
    val window = LocalActivity.current?.window
    var view by remember { mutableStateOf<ModelView?>(null) }
    LifecycleStartEffect(model) { onStopOrDispose { model.autosave() } }

    val panel = @Composable { modifier: Modifier, wide: Boolean ->
        EditorPanel(
            model, state, modifier, tall = wide,
            onFit = { if (state.sketching != null) model.sketchView = null else view?.fit() },
            onFeedback = { window?.let { feedback.open(it, feedbackState(state)) } },
        )
    }
    val scene = @Composable { modifier: Modifier, sides: WindowInsetsSides, below: WindowInsetsSides, most: Dp ->
        val clear = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(sides))
        val s = state.sketching
        Column(modifier) {
            // A drawing keeps clear of the system bars and has its status below it, so that nothing lies over it.
            Box(Modifier.weight(1f).then(if (s != null) clear else Modifier)) {
                Model(model, state) { view = it }
                if (s == null) RimOverlay(model, state)
                if (s != null) {
                    SketchCanvas(model, state, s)
                } else {
                    Column(clear.padding(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { Messages(model, state) }
                }
            }
            if (s != null) SketchStatus(state, s, Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(below)).heightIn(max = most))
        }
    }
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().imePadding()) {
            val most = maxHeight * 0.45f
            val status = maxHeight * 0.25f
            if (maxWidth >= 600.dp) {
                Row(Modifier.fillMaxSize()) {
                    scene(Modifier.weight(1f).fillMaxHeight(), WindowInsetsSides.Top + WindowInsetsSides.Start, WindowInsetsSides.Bottom + WindowInsetsSides.Start, status)
                    panel(
                        Modifier.width(360.dp).fillMaxHeight()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Vertical + WindowInsetsSides.End)),
                        true,
                    )
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    scene(Modifier.weight(1f).fillMaxWidth(), WindowInsetsSides.Top + WindowInsetsSides.Horizontal, WindowInsetsSides.Horizontal, status)
                    panel(
                        Modifier.fillMaxWidth()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                            .heightIn(max = most),
                        false,
                    )
                }
            }
        }
    }
    Unsaved(model, state)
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
            lateinit var created: ModelView
            val reach = TAP_REACH * context.resources.displayMetrics.density
            ModelView(context, onTap = { x, y -> model.tap(x, y, reach) }) {
                model.camera = it
                model.viewSize = created.width to created.height
            }.also {
                created = it
                it.scene = it.scene.copy(camera = model.camera)
                it.seenSize = model.viewSize
                view = it
                onView(it)
            }
        },
        update = {
            it.scene = it.scene.copy(mesh = state.mesh, dimmed = state.failure != null, dark = dark, sketching = sketchCamera(model, state, it.height))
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

/** What lies over the 3D view: the name and size of the part, and what went wrong. */
@Composable
private fun Messages(model: ModelViewModel, state: ModelState) {
    Summary(state)
    state.failure?.let { problem ->
        Card(
            Modifier.widthIn(max = 480.dp).clickable(enabled = problem.featureId != null) { model.select(problem.featureId) },
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        ) {
            Text(
                problem.message,
                Modifier.padding(16.dp, 10.dp).hiddenInPicture().semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
    state.error?.let { Banner(it, isError = true, onDismiss = model::dismiss) }
    state.notice?.let { Banner(it, isError = false, onDismiss = model::dismiss) }
}

@Composable
private fun Summary(state: ModelState) {
    Card(
        Modifier.widthIn(max = 480.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).width(IntrinsicSize.Max)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    state.name.ifBlank { stringResource(R.string.app_name) },
                    Modifier.weight(1f, fill = false).hiddenInPicture(),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.changed) {
                    Text(stringResource(R.string.not_saved), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
                }
            }
            state.mesh?.let { Text(stats(it), style = MaterialTheme.typography.bodySmall) }
            // Always takes its place, so that the card does not jump with every key.
            Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(4.dp)) {
                if (state.busy || state.opening) {
                    val working = stringResource(R.string.working)
                    LinearProgressIndicator(Modifier.fillMaxWidth().semantics { contentDescription = working })
                }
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
        Modifier.widthIn(max = 480.dp),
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
