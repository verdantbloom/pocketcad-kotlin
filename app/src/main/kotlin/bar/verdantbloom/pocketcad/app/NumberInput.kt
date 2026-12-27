package bar.verdantbloom.pocketcad.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import bar.verdantbloom.pocketcad.core.Extrude
import bar.verdantbloom.pocketcad.core.Feature
import bar.verdantbloom.pocketcad.core.NumberField
import bar.verdantbloom.pocketcad.core.NumberText
import bar.verdantbloom.pocketcad.core.Polygons
import bar.verdantbloom.pocketcad.core.Quantity
import bar.verdantbloom.pocketcad.core.Vec2
import bar.verdantbloom.pocketcad.core.numbers
import java.text.DecimalFormatSymbols

val LABEL_WIDTH = 96.dp

internal fun parse(text: String) = NumberText.parse(text, decimalComma = DecimalFormatSymbols.getInstance().decimalSeparator == ',')

private val NumberField.label
    get() = when (key.field) {
        "x" -> R.string.size_x
        "y" -> R.string.size_y
        "z" -> R.string.size_z
        "r" -> R.string.radius
        "h" -> R.string.height
        "h2" -> R.string.height_below
        "d" -> R.string.bevel_across
        "d2" -> R.string.bevel_along
        "offset" -> R.string.plane_offset
        "segments" -> R.string.segments
        "translate" -> listOf(R.string.move_x, R.string.move_y, R.string.move_z)[key.index!!]
        else -> listOf(R.string.turn_x, R.string.turn_y, R.string.turn_z)[key.index!!]
    }

/** One number of a feature. */
@Composable
fun NumberRow(model: ModelViewModel, f: Feature, n: NumberField, last: Boolean) = ValueRow(
    model, stringResource(n.label), n.value, n.quantity, last,
    // The screen can be a frame behind the model, so typing is compared with the model itself.
    current = { model.state.value.document.feature(f.id)?.numbers?.find { it.key == n.key }?.value ?: n.value },
) { model.setNumber(f.id, n.key, it) }

val Quantity.unit
    @Composable get() = when (this) {
        Quantity.LENGTH, Quantity.EXTENT, Quantity.POSITION -> stringResource(R.string.mm)
        Quantity.ANGLE -> stringResource(R.string.degrees)
        Quantity.COUNT, Quantity.STEPS -> ""
    }

/**
 * A number with its name and buttons for one step. Every key press that makes a usable number goes into the model at
 * once; anything else stays in the field with the reason below it, and the model keeps its last number. With
 * [mayDiffer] the model can answer with another number than the one typed, which then shows when the field is left.
 */
@Composable
fun ValueRow(
    model: ModelViewModel,
    label: String,
    shown: Double,
    quantity: Quantity,
    last: Boolean,
    current: () -> Double,
    mayDiffer: Boolean = false,
    problem: (Double) -> String? = quantity::problem,
    onValue: (Double) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(NumberText.of(shown)) }
    var typing by remember { mutableStateOf(false) }
    LaunchedEffect(shown) { if (!(typing && mayDiffer) && parse(text) != current()) text = NumberText.of(current()) }

    fun set(value: Double) {
        if (problem(value) == null) onValue(value)
    }
    fun step(by: Int) {
        val next = NumberText.add(current(), by)
        set(next)
        text = NumberText.of(if (mayDiffer) current() else next)
    }

    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.width(LABEL_WIDTH).clearAndSetSemantics { })
            StepButton("−", stringResource(R.string.less, label)) { step(-quantity.step) }
            NumberInput(
                text, label, Modifier.weight(1f).padding(horizontal = 4.dp), unit = quantity.unit, last = last,
                onLeave = {
                    typing = false
                    if (mayDiffer || parse(text) == current()) text = NumberText.of(current())
                    model.endTyping()
                },
            ) {
                typing = true
                text = it
                parse(it)?.let(::set)
            }
            StepButton("+", stringResource(R.string.more, label)) { step(quantity.step) }
        }
        val value = parse(text)
        val still = NumberText.of(shown)
        if (value == null) {
            ProblemText(stringResource(R.string.enter_a_number, label, still))
        } else {
            problem(value)?.let { ProblemText(stringResource(R.string.bad_number, label, it, still)) }
        }
    }
}

/** A number that belongs to a dialog instead of the model. */
@Composable
fun PlainNumberRow(label: String, text: String, quantity: Quantity, last: Boolean, onText: (String) -> Unit) = Column {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(LABEL_WIDTH).clearAndSetSemantics { })
        NumberInput(text, label, Modifier.weight(1f), quantity.unit, last, onLeave = {}, onText)
    }
    val value = parse(text)
    val problem = if (value == null) stringResource(R.string.needs_a_number, label) else quantity.problem(value)?.let { "$label $it." }
    if (problem != null) ProblemText(problem)
}

@Composable
private fun StepButton(sign: String, description: String, onClick: () -> Unit) = FilledTonalButton(
    onClick,
    Modifier.width(56.dp).height(48.dp).semantics { contentDescription = description },
    shape = MaterialTheme.shapes.small,
) { Text(sign, style = MaterialTheme.typography.titleMedium) }

/** A small number field that selects everything when it is tapped, so that typing replaces the old number. */
@Suppress("DEPRECATION") // The text belongs to the caller, which the newer kind of field does not support.
@Composable
private fun NumberInput(
    text: String,
    label: String,
    modifier: Modifier,
    unit: String,
    last: Boolean,
    onLeave: () -> Unit,
    onText: (String) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var field by remember { mutableStateOf(TextFieldValue(text)) }
    var focused by remember { mutableStateOf(false) }
    val shown = if (field.text == text) field else TextFieldValue(text, TextRange(text.length))
    LaunchedEffect(focused) {
        if (!focused) return@LaunchedEffect
        val before = text
        withFrameNanos { } // the tap itself places the cursor first
        if (field.text == before || field.text != text) field = TextFieldValue(text, TextRange(0, text.length))
    }
    BasicTextField(
        shown,
        onValueChange = {
            val new = it.text.take(40)
            field = if (new == it.text) it else TextFieldValue(new, TextRange(new.length))
            if (new != text) onText(new)
        },
        modifier.height(48.dp).semantics { contentDescription = label }.onFocusChanged {
            if (focused && !it.isFocused) onLeave()
            focused = it.isFocused
        },
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = scheme.onSurface),
        cursorBrush = SolidColor(scheme.primary),
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = if (last) ImeAction.Done else ImeAction.Next),
        decorationBox = { inner ->
            Row(
                Modifier.border(BorderStroke(if (focused) 2.dp else 1.dp, if (focused) scheme.primary else scheme.outline), MaterialTheme.shapes.small)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { inner() }
                if (unit.isNotEmpty()) Text(unit, color = scheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

private fun coordinates(points: List<Vec2>) = points.flatMap { listOf(NumberText.of(it.x), NumberText.of(it.y)) }

private fun toPoints(texts: List<String>): List<Vec2>? {
    val numbers = texts.map { parse(it)?.takeIf(Double::isFinite) ?: return null }
    return numbers.chunked(2) { (x, y) -> Vec2(x, y) }
}

/** The points of an extrusion. They are applied together, because moving two corners can cross the outline in between. */
fun LazyListScope.outline(model: ModelViewModel, f: Extrude) {
    fun current() = model.outline ?: coordinates((model.state.value.document.feature(f.id) as? Extrude ?: f).points)
    fun change(texts: List<String>) {
        model.outline = texts
        val points = toPoints(texts) ?: return
        if (Polygons.problem(points) == null) model.setPoints(f.id, points)
    }
    val texts = model.outline ?: coordinates(f.points)

    item(key = "outline") {
        Column(Modifier.padding(top = 8.dp)) {
            Text(stringResource(R.string.points), style = MaterialTheme.typography.titleSmall)
            val points = toPoints(texts)
            if (points == null) {
                ProblemText(stringResource(R.string.outline_numbers))
            } else {
                Polygons.problem(points)?.let { ProblemText(stringResource(R.string.outline_problem, it)) }
            }
        }
    }
    items(texts.size / 2, key = { "point $it" }) { i ->
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            Text("${i + 1}", Modifier.width(24.dp).clearAndSetSemantics { })
            for (k in 0..1) {
                val at = 2 * i + k
                NumberInput(
                    texts[at], stringResource(if (k == 0) R.string.point_x else R.string.point_y, i + 1), Modifier.weight(1f),
                    unit = if (k == 0) "X" else "Y", last = at == texts.lastIndex, onLeave = model::endTyping,
                ) { new -> change(current().toMutableList().also { if (at < it.size) it[at] = new }) }
            }
            val add = stringResource(R.string.add_point, i + 1)
            TextButton(
                {
                    model.endTyping()
                    // Halfway to the next point, which does not change the shape.
                    toPoints(current())?.takeIf { i < it.size }?.let { p ->
                        val next = p[(i + 1) % p.size]
                        val half = coordinates(listOf(Vec2((p[i].x + next.x) / 2, (p[i].y + next.y) / 2)))
                        change(current().toMutableList().also { it.addAll(2 * i + 2, half) })
                    }
                },
                Modifier.width(48.dp).semantics { contentDescription = add },
            ) { Text("+") }
            val remove = stringResource(R.string.remove_point, i + 1)
            TextButton(
                {
                    model.endTyping()
                    change(current().filterIndexed { j, _ -> j / 2 != i })
                },
                Modifier.width(48.dp).semantics { contentDescription = remove },
            ) { Text("✕") }
        }
    }
}
